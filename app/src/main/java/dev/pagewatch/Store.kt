package dev.pagewatch

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray

/** Monitors are kept as one JSON array in SharedPreferences. */
object Store {
    private const val KEY = "monitors"
    private lateinit var prefs: SharedPreferences

    /** Bumped on every change, so Compose screens that read it redraw (also for changes made by the worker). */
    val version = mutableIntStateOf(0)

    /** Ids of monitors being checked right now. */
    val running = mutableStateListOf<String>()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> version.intValue++ }

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("pagewatch", Context.MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    @Synchronized
    fun all(): List<Monitor> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching { JSONArray(raw).objects().map(Monitor::from) }.getOrDefault(emptyList())
    }

    fun get(id: String): Monitor? = all().firstOrNull { it.id == id }

    @Synchronized
    fun save(m: Monitor) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == m.id }
        if (i >= 0) list[i] = m else list.add(m)
        write(list)
    }

    /** Read-modify-write of one monitor, so a check result never overwrites edits made meanwhile. */
    @Synchronized
    fun update(id: String, change: (Monitor) -> Monitor) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = change(list[i])
        write(list)
    }

    @Synchronized
    fun delete(id: String) = write(all().filter { it.id != id })

    private fun write(list: List<Monitor>) {
        prefs.edit().putString(KEY, JSONArray(list.map { it.toJson() }).toString()).apply()
    }
}
