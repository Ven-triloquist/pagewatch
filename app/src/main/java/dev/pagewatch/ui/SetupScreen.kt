package dev.pagewatch.ui

import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.pagewatch.CheckResult
import dev.pagewatch.Checks
import dev.pagewatch.Discovery
import dev.pagewatch.Family
import dev.pagewatch.MAX_PAGES
import dev.pagewatch.Monitor
import dev.pagewatch.Op
import dev.pagewatch.Option
import dev.pagewatch.PageSession
import dev.pagewatch.Pick
import dev.pagewatch.R
import dev.pagewatch.Runner
import dev.pagewatch.ScanException
import dev.pagewatch.Sentence
import dev.pagewatch.Store
import dev.pagewatch.Texts
import dev.pagewatch.Web
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Three steps:
 * 1. a sentence and/or web address,
 * 2. the page itself (the user can close pop-ups), then "Scan",
 * 3. what to count, the condition, how often; test and save.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(editId: String?, onBack: () -> Unit, onSaved: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val editing = remember(editId) { editId?.let { Store.get(it) } }

    var step by remember { mutableStateOf(if (editing != null) 3 else 1) }
    var sentence by remember { mutableStateOf(editing?.sentence ?: "") }
    var url by remember { mutableStateOf(editing?.url ?: "") }
    var name by remember { mutableStateOf(editing?.name ?: "") }
    var intervalMin by remember { mutableStateOf(editing?.intervalMin ?: 15) }
    var op by remember { mutableStateOf(editing?.op ?: Op.GE) }
    var thresholdText by remember { mutableStateOf(editing?.threshold?.toString() ?: "1") }
    var walkPages by remember { mutableStateOf(editing?.walkPages ?: true) }
    var maxPagesText by remember { mutableStateOf(editing?.maxPages?.toString() ?: "25") }
    var desktop by remember { mutableStateOf(editing?.desktop ?: true) }
    var notifyWhenOver by remember { mutableStateOf(editing?.notifyWhenOver ?: false) }
    var repeatWhileMet by remember { mutableStateOf(editing?.repeatWhileMet ?: true) }
    var customSelector by remember { mutableStateOf("") }

    // Result of the scan (or, when editing, the group stored in the monitor).
    var discovery by remember {
        mutableStateOf(editing?.let { m ->
            Discovery(
                families = listOf(Family(if (m.picks.any { it.key == "items" }) "items" else "class", m.base, 0, m.known.ifEmpty { m.picks }.map { Option(it.selector, it.text, it.label, it.key, -1) }, m.end?.key)),
                next = if (m.walkPages) "›" else null,
                pages = 0,
            )
        })
    }
    var familyIndex by remember { mutableStateOf(0) }
    val picked = remember { mutableStateListOf<String>().apply { editing?.picks?.forEach { add(it.key) } } }

    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var test by remember { mutableStateOf<CheckResult?>(null) }

    // Address the WebView is on right now; some sites send you elsewhere (e.g. when you decline cookies).
    var pageUrl by remember { mutableStateOf("") }
    val web = remember {
        Web.create(ctx, desktop).apply {
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { pageUrl = url ?: "" }
                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) { pageUrl = url ?: "" }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { web.destroy() } }

    fun applySentence() {
        val p = Sentence.parse(sentence)
        if (url.isBlank()) p.url?.let { url = it }
        p.intervalMin?.let { intervalMin = it }
        p.op?.let { op = it }
        p.threshold?.let { thresholdText = it.toString() }
    }

    fun normalizedUrl(): String = url.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }

    fun siteOf(u: String): String = Uri.parse(u).host?.lowercase()?.removePrefix("www.") ?: ""

    fun onSite(): Boolean {
        val here = siteOf(pageUrl)
        val target = siteOf(normalizedUrl())
        return here.isEmpty() || pageUrl.startsWith("about:") || here == target || here.endsWith(".$target")
    }

    fun onScanned(found: Discovery) {
        // A list of cards/rows is one option: "items in the list".
        val d = found.copy(families = found.families.map { f ->
            if (f.kind == "items") f.copy(options = f.options.map { it.copy(label = ctx.getString(R.string.list_items)) }) else f
        })
        discovery = d
        picked.clear()
        // Pick the group and statuses the sentence mentions, if any.
        val idx = d.families.indexOfFirst { Sentence.mentioned(sentence, it.options).isNotEmpty() }
        familyIndex = if (idx >= 0) idx else 0
        d.families.getOrNull(familyIndex)?.let { f ->
            Sentence.mentioned(sentence, f.options).forEach { picked.add(it.key) }
            if (f.kind == "items") picked.add("items")
        }
        walkPages = d.next != null
        if (name.isBlank()) name = Uri.parse(normalizedUrl()).host?.removePrefix("www.") ?: ""
        step = 3
    }

    fun draft(): Monitor? {
        val d = discovery
        val fam = d?.families?.getOrNull(familyIndex)
        val threshold = thresholdText.toIntOrNull() ?: if (op.change) 0 else return null
        val maxPages = maxPagesText.toIntOrNull()?.coerceIn(1, MAX_PAGES) ?: 25
        val (base, picks, known, end) = if (fam != null) {
            val picks = fam.options.filter { it.key in picked }.map { it.toPick() }
            if (picks.isEmpty()) return null
            Quad(fam.base, picks, fam.options.map { it.toPick() }, fam.options.firstOrNull { it.key == fam.endKey }?.toPick())
        } else {
            val sel = customSelector.trim()
            if (sel.isEmpty()) return null
            val p = Pick(sel, null, sel, sel)
            Quad(sel, listOf(p), listOf(p), null)
        }
        return Monitor(
            id = editing?.id ?: UUID.randomUUID().toString().take(8),
            name = name.ifBlank { Uri.parse(normalizedUrl()).host ?: url },
            url = normalizedUrl(),
            intervalMin = intervalMin,
            base = base,
            picks = picks,
            known = known,
            end = end,
            op = op,
            threshold = threshold,
            walkPages = walkPages && d?.next != null || (fam == null && walkPages),
            maxPages = maxPages,
            desktop = desktop,
            enabled = editing?.enabled ?: true,
            notifyWhenOver = notifyWhenOver,
            sentence = sentence,
            repeatWhileMet = repeatWhileMet,
            lastMet = editing?.lastMet,
            failures = editing?.failures ?: 0,
            history = editing?.history ?: emptyList(),
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (editing != null) R.string.edit_monitor else R.string.new_monitor)) },
                navigationIcon = {
                    IconButton(onClick = { if (step > 1 && editing == null) step-- else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().imePadding()) {
            when (step) {
                // ---------- 1. sentence + address ----------
                1 -> Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StepTitle(1, stringResource(R.string.step1_title))
                    OutlinedTextField(
                        value = sentence,
                        onValueChange = { sentence = it },
                        label = { Text(stringResource(R.string.sentence_label)) },
                        placeholder = { Text(stringResource(R.string.sentence_example)) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val parsed = remember(sentence) { Sentence.parse(sentence) }
                    if (sentence.isNotBlank()) {
                        Text(
                            stringResource(
                                R.string.understood,
                                parsed.url ?: "–",
                                parsed.intervalMin?.let { Texts.interval(ctx, it) } ?: "–",
                                when {
                                    parsed.op == null -> "–"
                                    parsed.op.change -> parsed.op.symbol
                                    else -> "${parsed.op.symbol} ${parsed.threshold}"
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = url.ifBlank { parsed.url ?: "" },
                        onValueChange = { url = it },
                        label = { Text(stringResource(R.string.url_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = desktop, onCheckedChange = { desktop = it })
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.desktop_mode), style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        onClick = {
                            applySentence()
                            Web.setDesktop(web, desktop)
                            web.loadUrl(normalizedUrl())
                            error = null
                            step = 2
                        },
                        enabled = (url.isNotBlank() || Sentence.parse(sentence).url != null),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.open_page)) }
                }

                // ---------- 2. the page ----------
                2 -> Column(Modifier.fillMaxSize()) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            stringResource(R.string.step2_hint),
                            Modifier.fillMaxWidth().padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    // Which site this is, with reload.
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            siteOf(pageUrl).ifEmpty { siteOf(normalizedUrl()) },
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (onSite()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                        IconButton(onClick = { web.loadUrl(normalizedUrl()) }) {
                            Icon(Icons.Default.Refresh, stringResource(R.string.reload))
                        }
                    }
                    if (!onSite()) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    stringResource(R.string.left_site, siteOf(pageUrl), siteOf(normalizedUrl())),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Button(onClick = { web.loadUrl(normalizedUrl()) }, modifier = Modifier.padding(top = 8.dp)) {
                                    Text(stringResource(R.string.back_to, siteOf(normalizedUrl())))
                                }
                            }
                        }
                    }
                    AndroidView(
                        factory = { (web.parent as? ViewGroup)?.removeView(web); web },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    Column(Modifier.padding(12.dp)) {
                        error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(
                                onClick = { onScanned(Discovery(emptyList(), null, 1)) },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            ) { Text(stringResource(R.string.use_selector)) }
                        }
                        Button(
                            onClick = {
                                error = null
                                busy = ctx.getString(R.string.scanning_page, 1)
                                scope.launch {
                                    try {
                                        val d = PageSession(web, Web.script(ctx)).discover(8) { n ->
                                            busy = ctx.getString(R.string.scanning_page, n)
                                        }
                                        if (d.families.isEmpty()) error = ctx.getString(R.string.nothing_found_page)
                                        else onScanned(d)
                                    } catch (e: ScanException) {
                                        error = ctx.getString(R.string.nothing_found_page)
                                    } finally {
                                        busy = null
                                    }
                                }
                            },
                            enabled = busy == null && onSite(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (busy != null) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                Spacer(Modifier.width(8.dp))
                                Text(busy ?: "")
                            } else {
                                Icon(Icons.Default.Search, null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.scan_page))
                            }
                        }
                    }
                }

                // ---------- 3. what to count, condition, interval ----------
                else -> Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val d = discovery
                    StepTitle(3, stringResource(R.string.step3_title))
                    if (d == null || d.families.isEmpty()) {
                        Text(stringResource(R.string.nothing_found), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = customSelector,
                            onValueChange = { customSelector = it },
                            label = { Text(stringResource(R.string.css_selector)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        if (d.pages > 1) {
                            Text(stringResource(R.string.scanned_pages, d.pages), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (d.families.size > 1) {
                            Text(stringResource(R.string.choose_group), style = MaterialTheme.typography.labelLarge)
                            d.families.forEachIndexed { i, f ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    RadioButton(selected = familyIndex == i, onClick = {
                                        familyIndex = i; picked.clear(); if (f.kind == "items") picked.add("items")
                                    })
                                    Column {
                                        Text(
                                            f.options.take(4).joinToString(" · ") { it.label } + if (f.options.size > 4) " …" else "",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        f.example?.takeIf { f.kind == "items" && it.isNotBlank() }?.let {
                                            Text(stringResource(R.string.for_example, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        val fam = d.families.getOrNull(familyIndex)
                        if (fam != null) {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                                Column(Modifier.padding(8.dp)) {
                                    Text(stringResource(R.string.count_these), Modifier.padding(8.dp), style = MaterialTheme.typography.labelLarge)
                                    fam.options.forEach { o ->
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Checkbox(checked = o.key in picked, onCheckedChange = { on -> if (on) picked.add(o.key) else picked.remove(o.key) })
                                            Text(o.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                            if (o.count >= 0) Text(o.count.toString(), Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text(stringResource(R.string.notify_when), style = MaterialTheme.typography.labelLarge)
                    OpChips(op) { op = it }
                    if (op.change) {
                        Text(stringResource(R.string.change_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        OutlinedTextField(
                            value = thresholdText,
                            onValueChange = { thresholdText = it.filter(Char::isDigit).take(5) },
                            label = { Text(stringResource(R.string.threshold)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Text(stringResource(R.string.how_often), style = MaterialTheme.typography.labelLarge)
                    IntervalChips(intervalMin) { intervalMin = it }

                    val fam = d?.families?.getOrNull(familyIndex)
                    if (d?.next != null || fam == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = walkPages, onCheckedChange = { walkPages = it })
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.walk_pages), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (walkPages) {
                            val endLabel = fam?.options?.firstOrNull { it.key == fam.endKey }?.label
                            Text(
                                if (endLabel != null) stringResource(R.string.stop_rule_end, endLabel) else stringResource(R.string.stop_rule_none),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = maxPagesText,
                                onValueChange = { maxPagesText = it.filter(Char::isDigit).take(2) },
                                label = { Text(stringResource(R.string.max_pages)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = repeatWhileMet, onCheckedChange = { repeatWhileMet = it })
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.repeat_while_met), style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = notifyWhenOver, onCheckedChange = { notifyWhenOver = it })
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.notify_over), style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (editing != null) {
                        OutlinedButton(onClick = {
                            web.loadUrl(normalizedUrl()); step = 2
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rescan)) }
                    }

                    // Test runs exactly like a background check (off-screen page).
                    val m = draft()
                    test?.let { r ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Text(
                                if (r.error != null) Texts.error(ctx, r.error)
                                else stringResource(
                                    when {
                                        op.change -> R.string.test_change
                                        r.met -> R.string.test_met
                                        else -> R.string.test_not_met
                                    },
                                    r.count, r.pages,
                                ),
                                Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            onClick = {
                                val dm = m ?: return@OutlinedButton
                                busy = ctx.getString(R.string.testing)
                                test = null
                                scope.launch {
                                    val now = System.currentTimeMillis()
                                    test = try {
                                        val o = Runner.check(ctx, dm)
                                        CheckResult(now, o.total, o.pages, dm.op.test(o.total, dm.threshold, dm.lastGood?.count), null)
                                    } catch (e: ScanException) {
                                        CheckResult(now, 0, 0, false, e.code)
                                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                                        CheckResult(now, 0, 0, false, "timeout")
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        CheckResult(now, 0, 0, false, e.message ?: e.javaClass.simpleName)
                                    } finally {
                                        busy = null
                                    }
                                }
                            },
                            enabled = m != null && busy == null,
                            modifier = Modifier.weight(1f),
                        ) { Text(busy ?: stringResource(R.string.test)) }
                        Button(
                            onClick = {
                                val dm = m ?: return@Button
                                Store.save(dm)
                                Checks.schedule(ctx, dm)
                                Checks.checkNow(ctx, dm.id)
                                onSaved(dm.id)
                            },
                            enabled = m != null && busy == null,
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.save)) }
                    }
                    if (m == null) {
                        Text(stringResource(R.string.pick_something), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

private data class Quad(val base: String, val picks: List<Pick>, val known: List<Pick>, val end: Pick?)

@Composable
private fun StepTitle(n: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(34.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Gradients.header),
            contentAlignment = Alignment.Center,
        ) {
            Text(n.toString(), color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun OpChips(op: Op, onChange: (Op) -> Unit) {
    val labels = mapOf(
        Op.GE to R.string.op_ge, Op.GT to R.string.op_gt, Op.EQ to R.string.op_eq, Op.LE to R.string.op_le, Op.LT to R.string.op_lt,
        Op.CHANGES to R.string.op_changes, Op.RISES to R.string.op_rises, Op.FALLS to R.string.op_falls,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Op.entries.forEach { o ->
            FilterChip(selected = op == o, onClick = { onChange(o) }, label = { Text("${o.symbol}  ${stringResource(labels.getValue(o))}") })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun IntervalChips(value: Int, onChange: (Int) -> Unit) {
    val ctx = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Sentence.intervals.forEach { min ->
            FilterChip(selected = value == min, onClick = { onChange(min) }, label = { Text(Texts.interval(ctx, min)) })
        }
    }
}
