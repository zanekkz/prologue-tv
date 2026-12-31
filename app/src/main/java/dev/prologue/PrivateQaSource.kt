package dev.prologue

import android.content.Context
import android.content.SharedPreferences
import dev.prologue.playback.WatchHistory
import org.json.JSONObject

/** Seed a private QA-only source from a debug asset, without a network request or plugin execution. */
internal object PrivateQaSource {
    private const val SEEDED = "private_qa_source_seeded_v1"
    private const val ASSET = "private-qa-source.json"

    fun seed(context: Context, history: WatchHistory, prefs: SharedPreferences) {
        if (!BuildConfig.DEBUG || context.packageName != "dev.prologue.test" ||
            prefs.getBoolean(SEEDED, false)) return

        runCatching {
            val fixture = context.assets.open(ASSET).bufferedReader().use { JSONObject(it.readText()) }
            val url = fixture.getString("subscription")
            val origin = fixture.getString("origin")
            require(okhttp3.HttpUrl.parse(url)?.scheme() == "https")
            require(okhttp3.HttpUrl.parse(origin)?.scheme() == "https")
            if (history.customConfigurations().none { it.subscription == url }) {
                val adapter = SourceAdapter(context.applicationContext)
                try {
                    adapter.importBody(fixture.getJSONObject("config").toString(), origin, url)
                    history.saveCustomConfiguration(adapter.snapshot(0).copy(index = -1))
                } finally {
                    adapter.close()
                }
            }
            prefs.edit().putBoolean(SEEDED, true).apply()
        }.onFailure {
            // Missing or incompatible debug fixture must never block opening the app.
            android.util.Log.w("ProloguePrivateQa", "Test source not seeded: ${it.javaClass.simpleName}")
        }
    }
}
