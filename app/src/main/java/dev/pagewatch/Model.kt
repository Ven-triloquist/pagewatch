package dev.pagewatch

import org.json.JSONArray
import org.json.JSONObject

/** One thing to count on the page: elements matching [selector], optionally only those whose text is [text]. */
data class Pick(val selector: String, val text: String?, val label: String, val key: String) {
    fun toJson(): JSONObject = JSONObject()
        .put("selector", selector).put("text", text ?: JSONObject.NULL).put("label", label).put("key", key)

    /** The form scanner.js expects. */
    fun toJs(): JSONObject = JSONObject().put("selector", selector).put("text", text ?: JSONObject.NULL)

    companion object {
        fun from(o: JSONObject) = Pick(
            selector = o.getString("selector"),
            text = o.optStringOrNull("text"),
            label = o.optString("label", o.getString("selector")),
            key = o.optString("key", o.getString("selector")),
        )
    }
}

enum class Op(val symbol: String) {
    GE("≥"), GT(">"), EQ("="), LE("≤"), LT("<"),

    /** Compared with the previous successful check instead of a fixed number. */
    CHANGES("↕"), RISES("↑"), FALLS("↓");

    val change: Boolean get() = this == CHANGES || this == RISES || this == FALLS

    /** [prev]: count of the previous successful check (only used by the change conditions; null = none yet). */
    fun test(value: Int, threshold: Int, prev: Int? = null) = when (this) {
        GE -> value >= threshold
        GT -> value > threshold
        EQ -> value == threshold
        LE -> value <= threshold
        LT -> value < threshold
        CHANGES -> prev != null && value != prev
        RISES -> prev != null && value > prev
        FALLS -> prev != null && value < prev
    }
}

/**
 * One check. [detail]: per-page counts ("12 + 9 + 0") on success, or where it got stuck on failure.
 * [durationMs]: how long the check took.
 */
data class CheckResult(
    val time: Long,
    val count: Int,
    val pages: Int,
    val met: Boolean,
    val error: String?,
    val detail: String? = null,
    val durationMs: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject().put("time", time).put("count", count).put("pages", pages)
        .put("met", met).put("error", error ?: JSONObject.NULL)
        .put("detail", detail ?: JSONObject.NULL).put("durationMs", durationMs)

    companion object {
        fun from(o: JSONObject) = CheckResult(
            o.getLong("time"), o.optInt("count"), o.optInt("pages"), o.optBoolean("met"), o.optStringOrNull("error"),
            o.optStringOrNull("detail"), o.optLong("durationMs", 0),
        )
    }
}

data class Monitor(
    val id: String,
    val name: String,
    val url: String,
    val intervalMin: Int,
    /** Selector for every item of the chosen group (all statuses), used to wait for the page and to detect page changes. */
    val base: String,
    /** What is counted. */
    val picks: List<Pick>,
    /** Every status of the group seen at setup; a page with none of them ends the page walk. */
    val known: List<Pick>,
    /** Status like "Offline": a page with only this ends the page walk. */
    val end: Pick?,
    val op: Op,
    val threshold: Int,
    val walkPages: Boolean,
    val maxPages: Int,
    val desktop: Boolean,
    val enabled: Boolean,
    val notifyWhenOver: Boolean,
    val sentence: String = "",
    /** Notify at every check while the condition is met, not only when it starts being met. */
    val repeatWhileMet: Boolean = true,
    val lastMet: Boolean? = null,
    val failures: Int = 0,
    val history: List<CheckResult> = emptyList(),
) {
    val last: CheckResult? get() = history.firstOrNull()

    /** Latest check that worked (the baseline for "changes"). */
    val lastGood: CheckResult? get() = history.firstOrNull { it.error == null }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("url", url).put("intervalMin", intervalMin)
        .put("base", base)
        .put("picks", JSONArray(picks.map { it.toJson() }))
        .put("known", JSONArray(known.map { it.toJson() }))
        .put("end", end?.toJson() ?: JSONObject.NULL)
        .put("op", op.name).put("threshold", threshold)
        .put("walkPages", walkPages).put("maxPages", maxPages).put("desktop", desktop)
        .put("enabled", enabled).put("notifyWhenOver", notifyWhenOver).put("sentence", sentence)
        .put("repeatWhileMet", repeatWhileMet)
        .put("lastMet", lastMet ?: JSONObject.NULL).put("failures", failures)
        .put("history", JSONArray(history.map { it.toJson() }))

    companion object {
        fun from(o: JSONObject) = Monitor(
            id = o.getString("id"),
            name = o.getString("name"),
            url = o.getString("url"),
            intervalMin = o.optInt("intervalMin", 15),
            base = o.getString("base"),
            picks = o.getJSONArray("picks").objects().map(Pick::from),
            known = o.optJSONArray("known")?.objects()?.map(Pick::from) ?: emptyList(),
            end = o.optJSONObject("end")?.let(Pick::from),
            op = runCatching { Op.valueOf(o.getString("op")) }.getOrDefault(Op.GE),
            threshold = o.optInt("threshold", 1),
            walkPages = o.optBoolean("walkPages", true),
            maxPages = o.optInt("maxPages", 10),
            desktop = o.optBoolean("desktop", true),
            enabled = o.optBoolean("enabled", true),
            notifyWhenOver = o.optBoolean("notifyWhenOver", false),
            sentence = o.optString("sentence", ""),
            repeatWhileMet = o.optBoolean("repeatWhileMet", true),
            lastMet = if (o.isNull("lastMet") || !o.has("lastMet")) null else o.getBoolean("lastMet"),
            failures = o.optInt("failures", 0),
            history = o.optJSONArray("history")?.objects()?.map(CheckResult::from) ?: emptyList(),
        )
    }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONObject.optStringOrNull(name: String): String? = if (isNull(name)) null else optString(name)
