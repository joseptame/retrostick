package com.retrostick.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer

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
    private val cache = HashMap<String, Map<String, DoubleArray>?>()

    /** The webapp's looseKey: display title, no accents, no leading «the», letters and digits only. */
    fun key(name: String): String =
        Normalizer.normalize(displayTitle(name).lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("^the |, the\\b"), "")
            .replace(Regex("[^a-z0-9]"), "")

    /** The console's times, downloaded again after a week. Blocking; null without one. */
    private fun index(context: Context, console: Console): Map<String, DoubleArray>? {
        cache[console.id]?.let { return it }
        val file = indexFile(context, console)
        val fresh = file.isFile && System.currentTimeMillis() - file.lastModified() < INDEX_DAYS * 86_400_000
        if (!fresh) runCatching {
            val conn = ShopApi.open("${BuildConfig.WEBAPP_URL}/db/time-${console.id}.json")
            try {
                if (conn.responseCode == 200 && conn.contentType?.startsWith("application/json") == true) {
                    val text = conn.inputStream.bufferedReader().readText()
                    file.parentFile?.mkdirs()
                    file.writeText(text)
                }
            } finally {
                conn.disconnect()
            }
        }
        val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return null
        val games = json.optJSONObject("games") ?: return null
        val out = HashMap<String, DoubleArray>()
        val keys = games.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val arr = games.optJSONArray(k) ?: continue
            out[k] = doubleArrayOf(arr.num(0), arr.num(1), arr.num(2))
        }
        cache[console.id] = out
        return out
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

    /** Pre-downloads a console's index off the UI thread (called when the RetroShop catalog loads). */
    fun warm(context: Context, console: Console) {
        index(context, console)
        if (console.id == "gbc") CONSOLES.firstOrNull { it.id == "gb" }?.let { index(context, it) }
    }

    private fun durations(a: DoubleArray): Durations? {
        val d = Durations(a[0].takeIf { it > 0 }, a[1].takeIf { it > 0 }, a[2].takeIf { it > 0 })
        return if (d.any) d else null
    }

    /** «7 h» / «1,8 h», Spanish decimal, never «unas 7 h». */
    fun hours(h: Double): String {
        val whole = h == Math.floor(h) && !java.lang.Double.isInfinite(h)
        return if (whole) "${h.toInt()} h" else String.format(java.util.Locale.US, "%.1f", h).replace('.', ',') + " h"
    }
}
