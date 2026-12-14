package dev.pagewatch

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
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
data class Family(val kind: String, val base: String, val total: Int, val options: List<Option>, val endKey: String?, val example: String? = null)

data class Discovery(val families: List<Family>, val next: String?, val pages: Int)

/** Result of a full check. */
data class Outcome(val total: Int, val pages: Int, val perPage: List<Int>)

/** [code]: "no_items", "timeout", ...; [detail]: where it happened, for the history screen. */
class ScanException(val code: String, val detail: String? = null) : Exception(code)

/** Most pages a check walks through. */
const val MAX_PAGES = 60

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

    /** Where page-by-page progress goes during a check (the app log). */
    var log: (String) -> Unit = {}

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
                example = f.optStringOrNull("example"),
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
        val max = if (m.walkPages) m.maxPages.coerceIn(1, MAX_PAGES) else 1
        while (perPage.size < max) {
            phase = "page ${perPage.size + 1}: waiting until the list is stable"
            val p = waitStable(m, sig)
            log("page ${perPage.size + 1}: ${p.base} items, ${p.sum} counted, ${p.end} end status, ${p.known} known" +
                (if (p.timedOut) " (never stable)" else "") + (if (stalls > 0) ", $stalls slow answers" else ""))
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
    /**
     * Checks the page. If nothing could be counted, it waits a moment and tries once more with a
     * fresh page that skips the browser cache (a stale cached page or a network hiccup right after
     * the phone wakes up can leave the list empty).
     */
    suspend fun check(ctx: Context, m: Monitor): Outcome = try {
        attempt(ctx, m, 1)
    } catch (e: ScanException) {
        if (e.code != "no_items") throw e
        AppLog.i("[${m.name}] nothing counted; trying again in 15 s without cache")
        delay(15_000)
        attempt(ctx, m, 2)
    }

    private suspend fun attempt(ctx: Context, m: Monitor, n: Int): Outcome = withContext(Dispatchers.Main) {
        val tag = "[${m.name}]" + if (n > 1) " (try $n)" else ""
        val web = Web.create(ctx.applicationContext, m.desktop)
        if (n > 1) web.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        var loadError: String? = null
        val subErrors = mutableListOf<String>()
        var subErrorCount = 0
        val started = SystemClock.elapsedRealtime()
        var finished = false
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!finished) {
                    finished = true
                    AppLog.i("$tag page loaded in ${(SystemClock.elapsedRealtime() - started) / 1000} s: ${short(url)}")
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                val what = "${error?.description} ${short(request?.url?.toString())}"
                if (request?.isForMainFrame == true) {
                    loadError = error?.description?.toString()
                    AppLog.i("$tag page error: $what")
                } else {
                    subErrorCount++
                    if (subErrors.size < 4) subErrors += what
                }
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
                val code = response?.statusCode ?: 0
                val what = "HTTP $code ${short(request?.url?.toString())}"
                if (request?.isForMainFrame == true) {
                    loadError = "HTTP $code"
                    AppLog.i("$tag page answered $what")
                } else {
                    subErrorCount++
                    if (subErrors.size < 4) subErrors += what
                }
            }
        }
        val session = PageSession(web, Web.script(ctx))
        session.log = { AppLog.i("$tag $it") }
        AppLog.i("$tag loading ${short(m.url)}" + if (n > 1) " (no cache)" else "")
        try {
            Web.layoutOffscreen(web)
            web.loadUrl(m.url)
            val o = withTimeout(limitMs(m)) { session.count(m) }
            if (subErrorCount > 0) AppLog.i("$tag $subErrorCount failed requests on the page, e.g. ${subErrors.joinToString(" | ")}")
            o
        } catch (e: TimeoutCancellationException) {
            AppLog.i("$tag gave up after ${limitMs(m) / 60_000} min: ${session.phase}")
            throw ScanException("timeout", listOfNotNull(session.phase, loadError).joinToString("; "))
        } catch (e: ScanException) {
            if (subErrorCount > 0) AppLog.i("$tag $subErrorCount failed requests on the page, e.g. ${subErrors.joinToString(" | ")}")
            if (e.code == "no_items") runCatching { AppLog.i("$tag what the page showed: ${describe(session, m)}") }
            val err = loadError
            throw if (err != null) ScanException(e.code, listOfNotNull(e.detail, "load error: $err").joinToString("; ")) else e
        } finally {
            web.stopLoading()
            web.destroy()
        }
    }

    /** Title, address, whether the browser thinks it is online, and the start of the text: why was the list empty? */
    private suspend fun describe(session: PageSession, m: Monitor): String {
        val base = JSONObject.quote(m.base)
        val o = session.js(
            """({title: document.title, href: location.href, ready: document.readyState, online: navigator.onLine,
               len: document.body ? document.body.innerText.length : -1, items: document.querySelectorAll($base).length,
               text: document.body ? document.body.innerText.replace(/\s+/g, ' ').slice(0, 240) : ''})"""
        ) as? JSONObject ?: return "no answer from the page"
        return "title \"${o.optString("title")}\", ${short(o.optString("href"))}, ${o.optString("ready")}, " +
            "online ${o.optBoolean("online")}, ${o.optInt("items")} items, ${o.optInt("len")} characters of text: " +
            "\"${o.optString("text")}\""
    }

    /** 4 minutes, plus 15 s for every page after the 10th (long lists such as 20 pages of notices). */
    private fun limitMs(m: Monitor): Long =
        240_000L + if (m.walkPages) (m.maxPages.coerceIn(1, MAX_PAGES) - 10).coerceAtLeast(0) * 15_000L else 0L

    /** Host and path only, cut to a readable length. */
    private fun short(url: String?): String {
        if (url == null) return "?"
        val u = url.substringBefore('?').removePrefix("https://").removePrefix("http://")
        return if (u.length > 90) u.take(90) + "…" else u
    }
}
