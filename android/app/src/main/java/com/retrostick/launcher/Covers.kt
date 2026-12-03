package com.retrostick.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.util.LruCache
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Box art from libretro-thumbnails (README 7.5), cached on disk and in memory. */
class CoverLoader(context: Context) {
    private val app = context.applicationContext
    private val dir = File(context.filesDir, "covers")
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    // What is already on the stick never waits behind a download: each has its own threads, and the cover the
    // user is looking at has its own too. Loads of the same game or console index take turns on a lock so they
    // never race on the same files.
    private class Lane(disk: Int, net: Int) {
        val disk: ExecutorService = Executors.newFixedThreadPool(disk)
        val net: ExecutorService = Executors.newFixedThreadPool(net)
    }
    private val normal = Lane(disk = 2, net = 4)
    private val urgent = Lane(disk = 2, net = 3)
    private val idle = Executors.newSingleThreadExecutor { work ->
        Thread { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }
    }
    private fun <T> locked(key: String, block: () -> T): T = synchronized(locks.getOrPut(key) { Any() }) { block() }
    private val main = Handler(Looper.getMainLooper())

    /**
     * Calls [onLoaded] on the main thread with the cover, or null when there is none. A request whose [wanted]
     * has turned false before its turn (the user moved on) is dropped, without calling back. [first] is for the
     * cover in front of the user: it doesn't queue behind the rest.
     */
    fun load(game: Game, sizePx: Int, wanted: () -> Boolean = ALWAYS, first: Boolean = false, onLoaded: (Bitmap?) -> Unit) {
        val memKey = "${game.key}@$sizePx"
        request(memKey, sizePx, wanted, first, { cached(game) }, { knownMissing(game) && igdbCover(game) == null }, { locked(game.key) { coverFile(game) } }, onLoaded)
    }

    /**
     * A cover by URL (RetroShop: the webapp already picked it), cached on disk by URL. Falls back to the
     * original image when the resizing CDN fails, and to GitHub when it's one of libretro's.
     */
    fun loadUrl(url: String, sizePx: Int, wanted: () -> Boolean = ALWAYS, first: Boolean = false, onLoaded: (Bitmap?) -> Unit) {
        request("$url@$sizePx", sizePx, wanted, first, { urlCache(url).takeIf { it.length() > 0 } }, { false }, { locked(url) { urlFile(url) } }, onLoaded)
    }

    /** Covers already on the stick, read into memory ahead of time (the tabs next to this one). Nothing is downloaded. */
    fun preload(games: List<Game>, sizePx: Int, wanted: () -> Boolean) {
        games.forEach { game ->
            idle.execute {
                val memKey = "${game.key}@$sizePx"
                if (!wanted() || memory.get(memKey) != null) return@execute
                guarded(memKey) { cached(game)?.let { decode(it, sizePx) } }?.let { memory.put(memKey, it) }
            }
        }
    }

    /** From memory at once; else from the stick's copy; else, without one, downloaded ([fetched]). */
    private fun request(
        memKey: String, sizePx: Int, wanted: () -> Boolean, first: Boolean,
        copy: () -> File?, missing: () -> Boolean, fetched: () -> File?, onLoaded: (Bitmap?) -> Unit,
    ) {
        memory.get(memKey)?.let { onLoaded(it); return }
        val lane = if (first) urgent else normal
        fun deliver(bitmap: Bitmap?) {
            if (bitmap != null) memory.put(memKey, bitmap)
            main.post { onLoaded(bitmap) }
        }
        lane.disk.execute {
            if (!wanted()) return@execute
            // A copy that doesn't decode may be half way through a download: that one is waited for below
            val bitmap = guarded(memKey) { copy()?.let { decode(it, sizePx) } }
            when {
                bitmap != null -> deliver(bitmap)
                missing() -> deliver(null)
                else -> lane.net.execute { if (wanted()) deliver(guarded(memKey) { fetched()?.let { decode(it, sizePx) } }) }
            }
        }
    }

    /** A picture is never worth closing the app: whatever goes wrong with one, it just isn't shown. */
    private fun <T> guarded(what: String, block: () -> T?): T? =
        runCatching(block).onFailure { Log.w(TAG, "cover $what", it) }.getOrNull()

    private fun coverCache(game: Game) = File(dir, "${game.console.id}/${game.baseName}.png")
    private fun missingMark(game: Game) = File(dir, "${game.console.id}/${game.baseName}.none")
    private fun cached(game: Game) = coverCache(game).takeIf { it.length() > 0 }
    private fun knownMissing(game: Game) = missingMark(game).let { it.exists() && System.currentTimeMillis() - it.lastModified() < RETRY_MISSING_MS }

    private fun urlCache(url: String): File {
        val name = java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, "url/$name.img")
    }

    /** Blocking: downloads an image by URL into the disk cache (nothing decoded), for the fichas' prefetch. */
    fun prefetchUrl(url: String) { guarded(url) { locked(url) { urlFile(url) } } }

    private fun urlFile(url: String): File? {
        val local = urlCache(url)
        local.parentFile?.mkdirs()
        if (local.length() > 0) return local
        val missing = File(local.parentFile, "${local.nameWithoutExtension}.none")
        if (missing.exists() && System.currentTimeMillis() - missing.lastModified() < RETRY_MISSING_MS) return null
        val original = Regex("""[?&]url=([^&]+)""").find(url)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        fun asGiven() = fetch(url, local).let { if (it == Result.ERROR && original != null) fetch(original, local) else it }
        val libretro = LIBRETRO.find(original ?: url)?.destructured
        val result = if (libretro == null) asGiven() else {
            val (system, folder, file) = libretro
            fromLibretro({ asGiven() }, { fromGitHub(decodePath(system).replace(' ', '_'), folder, decodePath(file), local) })
        }
        return when (result) {
            Result.OK -> local
            Result.NOT_FOUND -> { missing.writeText(""); null }
            Result.ERROR -> null
        }
    }

    private fun coverFile(game: Game): File? {
        val local = coverCache(game)
        local.parentFile?.mkdirs()
        if (local.length() > 0) return local
        if (knownMissing(game)) return fromIgdb(game)
        val missing = missingMark(game)

        val names = locked("index/${game.console.id}") { boxartIndex(game.console) }?.let { listOfNotNull(bestBoxart(game.lookupName, it)) }
            ?: candidateNames(game.lookupName)
        for (name in names) {
            when (download(game.console.thumbnailSystem, name, local)) {
                Result.OK -> return local
                Result.NOT_FOUND -> continue
                // Offline or server error: try again next time instead of settling for another variant.
                Result.ERROR -> return fromIgdb(game)
            }
        }
        missing.writeText("")
        return fromIgdb(game)
    }

    /** IGDB's cover, from the game's ficha. Kept apart from the box art, which is still asked for later. */
    private fun igdbCover(game: Game) = Fichas.cached(app, game.title, game.console.id)?.info?.coverUrl
    private fun fromIgdb(game: Game) = igdbCover(game)?.let { url -> locked(url) { urlFile(url) } }

    private enum class Result { OK, NOT_FOUND, ERROR }

    /** Box art names available for a console (cached for a week), or null when GitHub can't be reached. */
    private fun boxartIndex(console: Console): List<String>? {
        val cache = File(dir, "${console.id}/index.txt")
        if (cache.exists() && System.currentTimeMillis() - cache.lastModified() < RETRY_MISSING_MS) {
            return cache.readLines()
        }
        val names = fetchIndex(console.thumbnailSystem)
            ?: return if (cache.exists()) cache.readLines() else null
        cache.writeText(names.joinToString("\n"))
        return names
    }

    private fun fetchIndex(system: String): List<String>? {
        val api = "https://api.github.com/repos/libretro-thumbnails/$system/git/trees"
        val root = getJson("$api/master") ?: return null
        val tree = root.getJSONArray("tree")
        val sha = (0 until tree.length()).map { tree.getJSONObject(it) }
            .firstOrNull { it.getString("path") == "Named_Boxarts" }?.getString("sha") ?: return null
        val boxarts = getJson("$api/$sha")?.getJSONArray("tree") ?: return null
        return (0 until boxarts.length()).map { boxarts.getJSONObject(it).getString("path") }
            .filter { it.endsWith(".png") }.map { it.removeSuffix(".png") }
    }

    private fun getJson(url: String): JSONObject? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 20000
        conn.setRequestProperty("User-Agent", "RetroStick-Launcher")
        if (conn.responseCode == 200) JSONObject(conn.inputStream.bufferedReader().readText()) else null
    } catch (e: Exception) {
        null
    }

    /**
     * Box art from libretro's thumbnail server (it follows the repos' symlinks, used for "(Disc 1)" names),
     * resized to a ~30 KB WebP by the wsrv.nl CDN, or straight from it (full PNG) if the CDN fails; and from
     * their repository on GitHub.
     */
    private fun download(system: String, name: String, target: File): Result {
        val direct = "https://thumbnails.libretro.com/${enc(system.replace('_', ' '))}/Named_Boxarts/${enc(name)}.png"
        return fromLibretro(
            { fetch(resized(direct), target).let { if (it == Result.ERROR) fetch(direct, target) else it } },
            { fromGitHub(system, "Named_Boxarts", "$name.png", target) },
        )
    }

    /**
     * libretro's server first while it answers, GitHub when it fails; without the server (it ran out of space in
     * late November 2026, libretro-thumbnails#174) GitHub alone, until it is back.
     */
    private fun fromLibretro(server: () -> Result, repository: () -> Result): Result {
        if (!serverUp()) return repository()
        val first = server()
        return if (first == Result.OK) first else worst(first, repository())
    }

    /** Whether libretro's server gives out a cover it always had; asked again every half hour. */
    private fun serverUp(): Boolean = synchronized(PROBE) {
        if (System.currentTimeMillis() - probedAt > PROBE_MS) {
            up = runCatching {
                val conn = URL(PROBE).openConnection() as HttpURLConnection
                conn.requestMethod = "HEAD"
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.responseCode == 200
            }.getOrDefault(false)
            probedAt = System.currentTimeMillis()
        }
        up
    }

    /**
     * An image of libretro-thumbnails straight from its repository. There a symlink comes as a small text with the
     * name of the file it points to, followed once.
     */
    private fun fromGitHub(system: String, folder: String, file: String, target: File): Result {
        var name = file
        // What a symlink brings is not the picture: it only reaches [target] once it is one (others read it)
        val part = File.createTempFile("github", ".part", target.parentFile)
        try {
            repeat(2) {
                val raw = "https://raw.githubusercontent.com/libretro-thumbnails/$system/master/$folder/${enc(name)}"
                if (fetch(resized(raw), target) == Result.OK) return Result.OK
                // githack serves the same files; GitHub itself if githack stumbles
                val githack = raw.replace("raw.githubusercontent.com", "rawcdn.githack.com")
                val result = fetch(githack, part).let { if (it == Result.ERROR) fetch(raw, part) else it }
                if (result != Result.OK) return result
                if (isImage(part)) return if (part.renameTo(target)) Result.OK else Result.ERROR
                name = part.readText().trim()
                if (!name.endsWith(".png") || '/' in name) return Result.NOT_FOUND
            }
            return Result.NOT_FOUND
        } finally {
            part.delete()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun decodePath(s: String) = java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    private fun resized(url: String) = "https://wsrv.nl/?url=${enc(url)}&w=600&output=webp&q=82"

    private fun isImage(f: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        .also { BitmapFactory.decodeFile(f.path, it) }.outWidth > 0

    /** Of two failures, «couldn't ask» wins over «there is none»: only the latter is remembered for a week. */
    private fun worst(a: Result, b: Result) = if (b == Result.OK) b else if (a == Result.ERROR) a else b

    /** One more try after a hiccup (a timeout, the CDN asking to slow down). */
    private fun fetch(address: String, target: File): Result =
        fetchOnce(address, target).let {
            if (it != Result.ERROR) it else { Thread.sleep(700); fetchOnce(address, target) }
        }

    private fun fetchOnce(address: String, target: File): Result {
        val url = URL(address)
        val tmp = File.createTempFile("cover", ".part", target.parentFile)
        return try {
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", "RetroStick-Launcher")
            when (conn.responseCode) {
                200 -> {
                    conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    if (tmp.renameTo(target)) Result.OK else Result.ERROR
                }
                404 -> Result.NOT_FOUND
                else -> Result.ERROR.also { Log.w(TAG, "${conn.responseCode} $address") }
            }
        } catch (e: Exception) {
            Log.w(TAG, "$address: $e")
            Result.ERROR
        } finally {
            tmp.delete()
        }
    }

    private fun decode(file: File, sizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    companion object {
        private const val TAG = "Covers"
        private const val PROBE = "https://thumbnails.libretro.com/Nintendo%20-%20Super%20Nintendo%20Entertainment%20System/Named_Boxarts/Super%20Mario%20World%20%28Europe%29.png"
        private const val PROBE_MS = 30L * 60 * 1000
        private var probedAt = 0L
        private var up = false
        private val ALWAYS: () -> Boolean = { true }
        /** Shared by every screen's loader: they write the same files. */
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private const val RETRY_MISSING_MS = 7L * 24 * 3600 * 1000
        private val LIBRETRO = Regex("""^https://thumbnails.libretro.com/([^/]+)/(Named_[A-Za-z]+)/([^/?]+)$""")

        private val EUROPEAN = Regex("""\((?:[^)]*[ ,])?(Europe|Spain)[,)]""")
        private val SPANISH = Regex("""\((?:[^)]*[ ,])?Spain[,)]""")
        private val UNRELEASED = Regex("""\((Beta|Proto|Demo|Sample|Kiosk)""", RegexOption.IGNORE_CASE)

        private fun safeName(baseName: String) = baseName.replace(Regex("""[&*/:`<>?\\|"]"""), "_")
        private fun titleOf(name: String) = name.replace(Regex("""\s*\(.*$"""), "").lowercase()

        /**
         * The user prefers European covers whenever one exists:
         * exact European name > Spanish release > other European > exact name > any other region.
         */
        fun bestBoxart(baseName: String, index: List<String>): String? {
            val safe = safeName(baseName)
            val title = titleOf(safe)
            return index.filter { titleOf(it) == title && (it == safe || !UNRELEASED.containsMatchIn(it)) }
                .minWithOrNull(compareBy<String>({
                    val euro = EUROPEAN.containsMatchIn(it)
                    when {
                        it == safe && euro -> 0
                        SPANISH.containsMatchIn(it) -> 1
                        euro -> 2
                        it == safe -> 3
                        else -> 4
                    }
                }, { it.length }))
        }

        /** Without the GitHub index: full name, without the language list, then common European/USA names. */
        fun candidateNames(baseName: String): List<String> {
            val safe = safeName(baseName)
            val noLanguages = safe.replace(Regex("""\s*\((?:[A-Z][a-z](?:-[A-Z][a-z])?,?)+\)"""), "")
            val title = safe.replace(Regex("""\s*\(.*$"""), "")
            return listOf(safe, noLanguages, "$title (Europe)", "$title (USA, Europe)", "$title (USA)").distinct()
        }
    }
}

private val logoCovers = LruCache<String, Bitmap>(16)

/**
 * Stand-in cover for a game without box art: the console's logo in white, a little above the middle
 * (the card's title sits at the bottom), on a transparent square drawn over the card's own background.
 */
fun logoCover(context: Context, console: Console, sizePx: Int): Bitmap {
    val key = "${console.id}@$sizePx"
    logoCovers.get(key)?.let { return it }
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val logo = context.getDrawable(console.logoWhite ?: console.logo)!!.mutate()
    if (console.logoWhite == null) logo.setColorFilter(android.graphics.Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
    logo.alpha = 230
    val aspect = logo.intrinsicWidth.toFloat() / logo.intrinsicHeight.coerceAtLeast(1)
    val w = minOf(sizePx * 0.72f, sizePx * 0.24f * aspect)
    val h = w / aspect
    val left = (sizePx - w) / 2
    val top = sizePx * 0.38f - h / 2
    logo.setBounds(left.toInt(), top.toInt(), (left + w).toInt(), (top + h).toInt())
    logo.draw(android.graphics.Canvas(bmp))
    logoCovers.put(key, bmp)
    return bmp
}
