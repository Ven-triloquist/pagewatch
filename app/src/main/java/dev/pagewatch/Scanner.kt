package dev.pagewatch

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** A status/label option found on the page, e.g. "Beschikbaar" (span.status.available), 17 times. */
data class Option(val selector: String, val text: String?, val label: String, val key: String, val count: Int) {
    fun toPick() = Pick(selector, text, label, key)
}

/** A group of options that share one kind of element, e.g. every span.status on the page. */
data class Family(val kind: String, val base: String, val total: Int, val options: List<Option>, val endKey: String?)

data class Discovery(val families: List<Family>, val next: String?, val pages: Int)

/** Result of a full check. */
data class Outcome(val total: Int, val pages: Int, val perPage: List<Int>)

/** [code]: "no_items", "timeout", ...; [detail]: where it happened, for the history screen. */
class ScanException(val code: String, val detail: String? = null) : Exception(code)

private val END_WORDS = Regex("offline|uitverkocht|sold.?out|unavailable|niet.?beschikbaar|out.?of.?stock|gesloten|closed", RegexOption.IGNORE_CASE)

object Web {
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private var script: String? = null

    fun script(ctx: Context): String =
        script ?: ctx.assets.open("scanner.js").bufferedReader().use { it.readText() }.also { script = it }

    /** A WebView set up the same way for the setup screen and for background checks. */
    @SuppressLint("SetJavaScriptEnabled")
    fun create(ctx: Context, desktop: Boolean): WebView {
        CookieManager.getInstance().setAcceptCookie(true)
        return WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            setDesktop(this, desktop)
            webViewClient = WebViewClient()
            // Keep the page renderer at normal priority even when the page is not on screen;
            // otherwise Android may freeze it during background checks.
            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            resumeTimers()
        }
    }

    /** Desktop mode: a desktop browser's user agent and a wide page, so the site shows its desktop layout. */
    fun setDesktop(web: WebView, desktop: Boolean) {
        web.settings.userAgentString = if (desktop) DESKTOP_UA else null
        web.settings.useWideViewPort = desktop
        web.settings.loadWithOverviewMode = desktop
    }

    /** Gives an off-screen WebView a real size, so the page lays out like in a desktop window. */
    fun layoutOffscreen(web: WebView) {
        val w = View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY)
        val h = View.MeasureSpec.makeMeasureSpec(3000, View.MeasureSpec.EXACTLY)
        web.measure(w, h)
        web.layout(0, 0, 1400, 3000)
    }
}

/** Runs scanner.js calls in one WebView. Every call must happen on the main thread. */
class PageSession(private val web: WebView, private val script: String) {

    /** What the session is doing right now, e.g. "page 2: waiting until the list is stable". */
    var phase: String = "loading page"

    /** JavaScript calls that got no answer within 15 s (a frozen or very slow page). */
    var stalls = 0

    suspend fun js(expr: String): Any? {
        val done = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { cont ->
                web.evaluateJavascript("$script\n;JSON.stringify($expr)") { raw ->
                    val value = runCatching {
                        val outer = if (raw == null || raw == "null") null else JSONTokener(raw).nextValue()
                        (outer as? String)?.let { JSONTokener(it).nextValue() }
                    }.getOrNull()
                    if (cont.isActive) cont.resume(Box(value))
                }
            }
        }
        if (done == null) {
            stalls++
            if (stalls >= 3) throw ScanException("timeout", "$phase; the page stopped responding")
        }
        return done?.value
    }

    private class Box(val value: Any?)

    // ---- setup: find what can be counted ----

    suspend fun discoverOnce(): Discovery? {
        val o = js("__PW.discover()") as? JSONObject ?: return null
        val fams = o.optJSONArray("families")?.objects()?.map { f ->
            Family(
                kind = f.optString("kind"),
                base = f.getString("base"),
                total = f.optInt("total"),
                options = f.getJSONArray("options").objects().map {
                    Option(it.getString("selector"), it.optStringOrNull("text"), it.optString("label"), it.optString("key"), it.optInt("count"))
                },
                endKey = f.optStringOrNull("endKey"),
            )
        } ?: emptyList()
        return Discovery(fams, o.optStringOrNull("next"), 1)
    }

    /**
     * Scans the first page and, if there is a "next" button, the pages after it, so statuses
     * that only appear further down (like "Bezet" or "Offline") can be picked too.
     */
    suspend fun discover(maxPages: Int, onPage: (Int) -> Unit): Discovery {
        var first: Discovery? = null
        for (i in 0 until 40) {
            first = discoverOnce()
            if (first != null && first.families.isNotEmpty()) break
            delay(700)
        }
        val start = first ?: throw ScanException("no_items")
        if (start.families.isEmpty() || start.next == null || maxPages <= 1) return start
        var merged = start.families
        var pages = 1
        val base = merged.first().base
        var sig = js("__PW.signature(${JSONObject.quote(base)})") as? String
        while (pages < maxPages) {
            if (js("__PW.clickNext()") != true) break
            onPage(pages + 1)
            if (!waitForChange(base, sig)) break
            delay(1200)
            val d = discoverOnce() ?: break
            merged = merge(merged, d.families)
            pages++
            sig = js("__PW.signature(${JSONObject.quote(base)})") as? String
            // Stop once a page is only the "end" status (e.g. all offline).
            val fam = merged.firstOrNull { it.base == base }
            val endKey = fam?.endKey
            if (endKey != null) {
                val pageFam = d.families.firstOrNull { it.base == base }
                if (pageFam != null && pageFam.options.all { it.key == endKey }) break
            }
        }
        return Discovery(merged, start.next, pages)
    }

    private suspend fun waitForChange(base: String, before: String?): Boolean {
        for (i in 0 until 25) {
            delay(600)
            val now = js("__PW.signature(${JSONObject.quote(base)})") as? String
            if (now != null && now != before && !now.startsWith("#")) return true
        }
        return false
    }

    private fun merge(a: List<Family>, b: List<Family>): List<Family> {
        val out = LinkedHashMap<String, Family>()
        for (f in a + b) {
            val prev = out[f.base]
            if (prev == null) { out[f.base] = f; continue }
            val opts = LinkedHashMap<String, Option>()
            for (o in prev.options + f.options) {
                val p = opts[o.key]
                opts[o.key] = if (p == null) o else p.copy(count = p.count + o.count)
            }
            val all = opts.values.sortedByDescending { it.count }
            val endKey = prev.endKey ?: f.endKey
                ?: all.firstOrNull { END_WORDS.containsMatchIn(it.label) || END_WORDS.containsMatchIn(it.key) }?.key
            out[f.base] = prev.copy(total = prev.total + f.total, options = all, endKey = endKey)
        }
        return out.values.sortedByDescending { it.total }
    }

    // ---- checks: count what the monitor asks for ----

    private class Page(val sum: Int, val base: Int, val end: Int, val known: Int, val sig: String, val timedOut: Boolean)

    private suspend fun waitStable(m: Monitor, prevSig: String?): Page {
        val opts = JSONArray(m.picks.map { it.toJs() }).toString()
        val known = JSONArray(m.known.map { it.toJs() }).toString()
        val end = m.end?.toJs()?.toString() ?: "null"
        val base = JSONObject.quote(m.base)
        var last = -1
        var stable = 0
        var c: JSONObject? = null
        var sig = ""
        for (i in 0 until 50) {
            val now = js("__PW.count($opts, $base, $end, $known)") as? JSONObject
            c = now
            sig = js("__PW.signature($base)") as? String ?: ""
            val moved = prevSig == null || sig != prevSig
            val n = now?.optInt("base") ?: 0
            if (now != null && moved && n > 0 && n == last && now.optString("ready") == "complete") {
                if (++stable >= 3) return Page(now.optInt("sum"), n, now.optInt("end"), now.optInt("known"), sig, false)
            } else {
                stable = 0
            }
            last = n
            delay(600)
        }
        return Page(c?.optInt("sum") ?: 0, c?.optInt("base") ?: 0, c?.optInt("end") ?: 0, c?.optInt("known") ?: 0, sig, true)
    }

    suspend fun count(m: Monitor): Outcome {
        var total = 0
        val perPage = mutableListOf<Int>()
        var sig: String? = null
        val max = if (m.walkPages) m.maxPages.coerceIn(1, 40) else 1
        while (perPage.size < max) {
            phase = "page ${perPage.size + 1}: waiting until the list is stable"
            val p = waitStable(m, sig)
            if (p.timedOut) {
                if (perPage.isEmpty()) {
                    if (p.base == 0) throw ScanException("no_items", "page 1: no items matching ${m.base}")
                    // the page kept changing; count what is there
                } else if (p.base == 0 || p.sig == sig) {
                    break // the "next" click did not lead to another page
                }
            }
            total += p.sum
            perPage += p.sum
            sig = p.sig
            if (!m.walkPages) break
            val atEnd = if (m.end != null) p.base > 0 && p.end == p.base else p.known == 0
            if (atEnd) break
            phase = "page ${perPage.size}: ${p.base} items, ${p.sum} counted; going to the next page"
            if (js("__PW.clickNext()") != true) break
        }
        return Outcome(total, perPage.size, perPage)
    }
}

/** Background check: loads the page in an off-screen WebView and counts. */
object Runner {
    suspend fun check(ctx: Context, m: Monitor): Outcome = withContext(Dispatchers.Main) {
        val web = Web.create(ctx.applicationContext, m.desktop)
        var loadError: String? = null
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) loadError = error?.description?.toString()
            }
        }
        val session = PageSession(web, Web.script(ctx))
        try {
            Web.layoutOffscreen(web)
            web.loadUrl(m.url)
            withTimeout(240_000) { session.count(m) }
        } catch (e: TimeoutCancellationException) {
            throw ScanException("timeout", listOfNotNull(session.phase, loadError).joinToString("; "))
        } catch (e: ScanException) {
            val err = loadError
            throw if (err != null) ScanException(e.code, listOfNotNull(e.detail, "load error: $err").joinToString("; ")) else e
        } finally {
            web.stopLoading()
            web.destroy()
        }
    }
}
