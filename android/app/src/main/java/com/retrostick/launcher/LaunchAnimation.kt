package com.retrostick.launcher

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Retro Ajustes → Animación al jugar: before a game opens, its console drawn over the screen you are on (blurred
 * behind it) with the cartridge or disc going
 * in, the pilot lighting up and its sound (assets/launch/launch.html). OK, A, B or Back skip it.
 */
object LaunchAnimation {
    private const val PREF = "launchAnimation"

    // In the "home" preferences, so the stick's copy (Backup) brings it back
    private fun prefs(context: Context) = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(PREF, true)
    fun toggle(context: Context) = prefs(context).edit().putBoolean(PREF, !enabled(context)).apply()
    fun label(context: Context) = if (enabled(context)) "Activada" else "Desactivada"

    private val main = Handler(Looper.getMainLooper())
    private var loader: CoverLoader? = null

    /**
     * Shows the animation of [game] and calls [onEnd] once it has played or been skipped; at once when switched off.
     * The returned dialog stays up: the caller closes it when the game has covered the screen.
     */
    fun show(activity: Activity, game: Game, onEnd: () -> Unit): Dialog? {
        if (!enabled(activity)) { onEnd(); return null }
        // A stick without a working WebView just opens the game
        val web = runCatching { WebView(activity) }.onFailure { Log.w("RetroStick", "Launch animation", it) }.getOrNull()
        if (web == null) { onEnd(); return null }
        val covers = loader ?: CoverLoader(activity.applicationContext).also { loader = it }
        val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        // Taken before the dialog covers it
        val behind = blurred(activity)

        var ended = false
        var started = false
        var ready = false
        var cover: String? = null
        var shot: String? = null
        val end = Runnable {
            if (ended) return@Runnable
            ended = true
            web.evaluateJavascript("hush()", null)
            onEnd()
        }
        val start = Runnable {
            if (started || ended || !ready) return@Runnable
            started = true
            val total = if (game.console.id in HANDHELDS) HANDHELD_MS else CONSOLE_MS
            val options = JSONObject()
                .put("console", game.console.id)
                .put("title", game.title)
                .put("system", game.console.name)
                .put("cover", cover.orEmpty())
                .put("shot", shot.orEmpty())
                .put("volume", Sounds.level.volume.toDouble())
                .put("total", total)
            web.evaluateJavascript("launch($options)", null)
            main.removeCallbacks(end)
            main.postDelayed(end, total)
        }

        // The pictures: the box art on the cartridge or disc and, for a handheld's screen, a capture of the game
        val capture = if (game.console.id in HANDHELDS) {
            Fichas.cached(activity, game.title, game.console.id)?.info?.screenshots?.firstOrNull()
        } else null
        var waiting = if (capture == null) 1 else 2
        fun arrived() { if (--waiting == 0 && ready) start.run() }
        covers.load(game, PICTURE_PX, first = true) { cover = it?.let(::dataUrl); arrived() }
        if (capture != null) covers.loadUrl(capture, PICTURE_PX, first = true) { shot = it?.let(::dataUrl); arrived() }

        web.setBackgroundColor(Color.TRANSPARENT)
        web.isFocusable = false
        web.settings.javaScriptEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (ready) return
                ready = true
                // Pictures still missing after a moment: it plays without them
                if (waiting == 0) start.run() else main.postDelayed(start, PICTURES_MS)
            }
        }
        val backdrop = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            if (behind != null) setImageBitmap(behind) else setBackgroundColor(SHADE)
        }
        dialog.setContentView(FrameLayout(activity).apply {
            addView(backdrop, FrameLayout.LayoutParams(-1, -1))
            addView(web, FrameLayout.LayoutParams(-1, -1))
        })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setWindowAnimations(0)
            setLayout(-1, -1)
        }
        // The screen blurs and darkens where it is, and the console comes up over it
        listOf(backdrop, web).forEach { it.alpha = 0f; it.animate().alpha(1f).setDuration(FADE_MS).start() }
        dialog.setCancelable(false)
        dialog.setOnKeyListener { _, code, event ->
            if (code in SKIP_KEYS && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) end.run()
            code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN && code != KeyEvent.KEYCODE_VOLUME_MUTE
        }
        dialog.setOnDismissListener {
            main.removeCallbacks(start)
            main.removeCallbacks(end)
            web.destroy()
        }
        dialog.show()
        web.loadUrl("file:///android_asset/launch/launch.html")
        // Whatever happens to the page, the game opens
        main.postDelayed(end, GIVE_UP_MS)
        return dialog
    }

    /** The screen as it is now, small, blurred and darkened (Android 9 has no blur of its own for views). */
    private fun blurred(activity: Activity): Bitmap? = runCatching {
        val screen = activity.window.decorView
        val w = screen.width / SHRINK
        val h = screen.height / SHRINK
        val small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(small)
        canvas.scale(1f / SHRINK, 1f / SHRINK)
        screen.draw(canvas)
        var from = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        var to = IntArray(w * h)
        // Three rounds of averaging along the rows, then the columns: close to a Gaussian blur
        repeat(3) {
            average(from, to, h, w, w, 1)
            average(to, from, w, h, 1, w)
        }
        small.setPixels(from, 0, w, 0, 0, w, h)
        Canvas(small).drawColor(SHADE)
        small
    }.onFailure { Log.w("RetroStick", "Blur behind the launch animation", it) }.getOrNull()

    /** Each pixel of [lines] lines becomes the average of its neighbours along its line. */
    private fun average(from: IntArray, to: IntArray, lines: Int, length: Int, nextLine: Int, next: Int) {
        for (line in 0 until lines) {
            val start = line * nextLine
            var r = 0
            var g = 0
            var b = 0
            fun add(i: Int, sign: Int) {
                val c = from[start + i.coerceIn(0, length - 1) * next]
                r += sign * Color.red(c)
                g += sign * Color.green(c)
                b += sign * Color.blue(c)
            }
            for (i in -RADIUS..RADIUS) add(i, 1)
            for (i in 0 until length) {
                to[start + i * next] = Color.rgb(r / (2 * RADIUS + 1), g / (2 * RADIUS + 1), b / (2 * RADIUS + 1))
                add(i + RADIUS + 1, 1)
                add(i - RADIUS, -1)
            }
        }
    }

    private fun dataUrl(bitmap: Bitmap): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private val HANDHELDS = setOf("gb", "gbc", "gba")
    private val SKIP_KEYS = setOf(
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK,
    )
    private const val SHRINK = 6
    private const val RADIUS = 3
    private val SHADE = Color.argb(150, 8, 6, 20)
    private const val FADE_MS = 350L
    private const val PICTURE_PX = 400
    private const val PICTURES_MS = 700L
    private const val CONSOLE_MS = 2_900L
    private const val HANDHELD_MS = 3_900L
    private const val GIVE_UP_MS = 7_000L
}
