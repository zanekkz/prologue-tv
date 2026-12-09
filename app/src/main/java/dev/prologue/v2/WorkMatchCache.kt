package dev.prologue.v2

import android.content.Context
import org.json.JSONObject

/** Stores match hints only. Playback addresses and credentials never enter this cache. */
internal class WorkMatchCache(context: Context, name: String) {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    data class Entry(val value: String, val negative: Boolean)

    fun get(key: String): Entry? = read(prefs.getString(key, null))?.let { item ->
        if (item.optLong("expires") <= System.currentTimeMillis()) null
        else Entry(item.optString("value"), item.optBoolean("negative"))
    }

    fun put(key: String, entry: Entry, ttlMs: Long) {
        val now = System.currentTimeMillis()
        val edit = prefs.edit().putString(key, JSONObject().put("expires", now + ttlMs)
            .put("value", entry.value).put("negative", entry.negative).toString())
        prefs.all.asSequence().filter { it.key != key }
            .map { it.key to (read(it.value as? String)?.optLong("expires") ?: 0L) }
            .sortedByDescending { it.second }.forEachIndexed { index, (oldKey, expires) ->
                if (expires <= now || index >= 255) edit.remove(oldKey)
            }
        edit.apply()
    }

    fun remove(key: String) { prefs.edit().remove(key).apply() }

    private fun read(raw: String?): JSONObject? = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
}
