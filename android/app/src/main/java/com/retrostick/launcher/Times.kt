package com.retrostick.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Cuánto dura un juego (HowLongToBeat): the webapp's /db/time-<console>.json (pwa/scripts/build-times.ts), kept a
 * week. The ficha and Detalles show the three times, and RetroShop's «⏱ Duración» filter reads the Historia one.
 *
 * The keys are the webapp's looseKey, which also drops a leading «the» (names.ts). Android's own looseKey (Shop.kt)
 * keeps it, so [key] here matches the webapp exactly for «The Legend of Zelda…» to line up.
 */
object Times {
    private const val INDEX_DAYS = 7L

    /** [historia, extras, completo] in hours, null when HowLongToBeat has none. */
    class Durations(val historia: Double?, val extras: Double?, val completo: Double?) {
        val any get() = historia != null || extras != null || completo != null
    }

    private fun dir(context: Context) = File(context.filesDir, "times")
    private fun indexFile(context: Context, console: Console) = File(dir(context), "index-${console.id}.json")

    /** Parsed index kept for the session (the RetroShop filter reads it for every game). */
    private val cache = ConcurrentHashMap<String, Map<String, DoubleArray>>()

    /** The webapp's looseKey: display title, no accents, no leading «the», letters and digits only. */
    fun key(name: String): String =
        Normalizer.normalize(displayTitle(name).lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("^the |, the\\b"), "")
            .replace(Regex("[^a-z0-9]"), "")

    /** The console's times from the copy on the stick, never the network (read from the UI thread); null without one. */
    private fun index(context: Context, console: Console): Map<String, DoubleArray>? =
        cache[console.id] ?: read(context, console)?.also { cache[console.id] = it }

    private fun read(context: Context, console: Console): Map<String, DoubleArray>? {
        val json = runCatching { JSONObject(indexFile(context, console).readText()) }.getOrNull() ?: return null
        val games = json.optJSONObject("games") ?: return null
        val out = HashMap<String, DoubleArray>()
        val keys = games.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val arr = games.optJSONArray(k) ?: continue
            out[k] = doubleArrayOf(arr.num(0), arr.num(1), arr.num(2))
        }
        return out
    }

    /** Downloads the console's times when there are none or they're a week old. Blocking; true if new ones arrived. */
    private fun refresh(context: Context, console: Console): Boolean {
        val file = indexFile(context, console)
        if (file.isFile && System.currentTimeMillis() - file.lastModified() < INDEX_DAYS * 86_400_000) return false
        return runCatching {
            val conn = ShopApi.open("${BuildConfig.WEBAPP_URL}/db/time-${console.id}.json")
            try {
                if (conn.responseCode != 200 || conn.contentType?.startsWith("application/json") != true) return false
                val text = conn.inputStream.bufferedReader().readText()
                file.parentFile?.mkdirs()
                file.writeText(text)
            } finally {
                conn.disconnect()
            }
            read(context, console)?.also { cache[console.id] = it } != null
        }.getOrDefault(false)
    }

    private fun JSONArray.num(i: Int): Double = if (isNull(i)) -1.0 else optDouble(i)

    /**
     * The times of a title. Game Boy Color sets often include original Game Boy games, so for GBC the Game Boy
     * data fills in what the GBC data lacks.
     */
    fun ofTitle(context: Context, console: Console, title: String): Durations? {
        val own = index(context, console)
        val k = key(title)
        own?.get(k)?.let { return durations(it) }
        if (console.id == "gbc") {
            val gb = CONSOLES.firstOrNull { it.id == "gb" }?.let { index(context, it) }
            gb?.get(k)?.let { return durations(it) }
        }
        return null
    }

    /** The game's times, by its title. */
    fun of(context: Context, game: Game): Durations? = ofTitle(context, game.console, game.title)

    /**
     * Brings a console's times up to date and loads them, off the UI thread (RetroShop's catalog, Detalles).
     * True if new ones were downloaded.
     */
    fun warm(context: Context, console: Console): Boolean {
        val needed = listOfNotNull(console, CONSOLES.firstOrNull { it.id == "gb" }.takeIf { console.id == "gbc" })
        // Every one of them, even after the first that brings something new
        val updated = needed.map { refresh(context, it) }
        needed.forEach { index(context, it) }
        return true in updated
    }

    private fun durations(a: DoubleArray): Durations? {
        val d = Durations(a[0].takeIf { it > 0 }, a[1].takeIf { it > 0 }, a[2].takeIf { it > 0 })
        return if (d.any) d else null
    }

    /** «7 h» / «1,8 h», Spanish decimal, never «unas 7 h». */
    fun hours(h: Double): String {
        // Rounded to tenths before looking for a decimal: 12.98 is «13 h», not «13,0 h»
        val tenths = Math.round(h * 10)
        return if (tenths % 10 == 0L) "${tenths / 10} h" else "${tenths / 10},${tenths % 10} h"
    }
}
