package com.retrostick.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The screensaver (Screensaver.kt): full-screen captures of the games on the stick, slowly zooming, with the clock
 * and each game's name. Any button, stick or touch goes back to where you were. Design: A in
 * https://claude.ai/artifact/1EZ4vgGhcJmzrmAG5vmtzG
 */
class ScreensaverActivity : Activity() {
    private class Slide(val game: Game, val url: String)

    private val main = Handler(Looper.getMainLooper())
    private val covers by lazy { CoverLoader(this) }
    private lateinit var pictures: List<ImageView>
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var clock: TextView
    private var slides = listOf<Slide>()
    private var index = -1
    private var front = 0
    private var misses = 0
    private var closed = false

    private val advance = Runnable { next() }
    private val tick = object : Runnable {
        override fun run() {
            clock.text = DateFormat.getTimeFormat(this@ScreensaverActivity).format(Date())
            main.postDelayed(this, 10_000)
        }
    }
    // After a long while the TV may sleep again, as it would without the screensaver
    private val letSleep = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        build()
        Thread {
            // Games with captures in their ficha, the ones played first in line
            val found = runCatching { Library(this).scan().values.flatten() }.getOrDefault(emptyList()).mapNotNull { g ->
                val shots = Fichas.cached(this, g.title, g.console.id)?.info?.screenshots.orEmpty().take(4)
                if (shots.isEmpty()) null else g to shots.shuffled()
            }.shuffled().sortedByDescending { it.first.lastPlayed > 0 }
            // A capture of each game, then the second of each, and so on
            val all = (0 until 4).flatMap { round -> found.mapNotNull { (g, shots) -> shots.getOrNull(round)?.let { Slide(g, it) } } }
            main.post { if (!isDestroyed) { slides = all; if (all.isEmpty()) empty() else next() } }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        main.post(tick)
        main.postDelayed(letSleep, AWAKE_MS)
        if (slides.isNotEmpty() && index >= 0) main.postDelayed(advance, SLIDE_MS)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacksAndMessages(null)
    }

    private fun build() {
        pictures = List(2) { ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f } }
        title = text(28f, Color.WHITE, R.font.inter_extrabold)
        sub = text(15f, Color.parseColor("#CFC9F5"), R.font.inter_regular)
        clock = text(42f, Color.WHITE, R.font.inter_bold)
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(sub)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            pictures.forEach { addView(it, FrameLayout.LayoutParams(-1, -1)) }
            addView(View(this@ScreensaverActivity).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#73080614"), Color.TRANSPARENT, Color.TRANSPARENT, Color.parseColor("#EB080614")),
                )
            }, FrameLayout.LayoutParams(-1, -1))
            addView(clock, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(30), dp(45), 0) })
            addView(info, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(45), 0, dp(45), dp(38)) })
        })
    }

    /** No captures yet (no games, or their fichas not fetched): the name and the clock on a dark screen. */
    private fun empty() {
        title.text = "RetroStick"
        sub.text = "Pulsa cualquier botón"
    }

    private fun next() {
        main.removeCallbacks(advance)
        if (slides.isEmpty() || closed) return
        index = (index + 1) % slides.size
        val slide = slides[index]
        covers.loadUrl(slide.url, resources.displayMetrics.widthPixels, first = true) { bitmap ->
            if (isDestroyed || closed) return@loadUrl
            if (bitmap == null) {
                // Not on the stick and no internet: the next one, and after a round of misses just the name
                if (++misses < slides.size) main.postDelayed(advance, 300) else empty()
                return@loadUrl
            }
            misses = 0
            show(slide, BitmapDrawable(resources, bitmap).apply {
                // Pixel art stays sharp; the 3D consoles' captures are smoothed
                isFilterBitmap = slide.game.console.id in SMOOTH
            })
            main.postDelayed(advance, SLIDE_MS)
        }
    }

    private fun show(slide: Slide, picture: BitmapDrawable) {
        val old = pictures[front]
        front = 1 - front
        val new = pictures[front]
        new.animate().cancel()
        new.setImageDrawable(picture)
        new.scaleX = 1f
        new.scaleY = 1f
        new.alpha = 0f
        new.bringToFrontOf(old)
        new.animate().alpha(1f).setDuration(FADE_MS).start()
        android.animation.ValueAnimator.ofFloat(1f, 1.09f).apply {
            duration = SLIDE_MS + FADE_MS
            interpolator = LinearInterpolator()
            addUpdateListener { v -> (v.animatedValue as Float).let { new.scaleX = it; new.scaleY = it } }
            start()
        }
        old.animate().alpha(0f).setStartDelay(FADE_MS).setDuration(0).start()
        title.text = slide.game.title
        sub.text = listOfNotNull(
            slide.game.console.name,
            slide.game.lastPlayed.takeIf { it > 0 }?.let { "última partida el " + SimpleDateFormat("d MMM", Locale("es", "ES")).format(Date(it)) },
        ).joinToString(" · ")
    }

    /** The two pictures take turns on top, staying under the shade, the clock and the name. */
    private fun ImageView.bringToFrontOf(other: ImageView) {
        val parent = parent as FrameLayout
        if (parent.indexOfChild(this) > parent.indexOfChild(other)) return
        parent.removeView(this)
        parent.addView(this, parent.indexOfChild(other) + 1, FrameLayout.LayoutParams(-1, -1))
    }

    // Anything wakes it up; the whole press stays here, so the screen below doesn't act on it
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP) close()
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) close()
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (Screensaver.moved(event)) close()
        return true
    }

    private fun close() {
        if (closed) return
        closed = true
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun text(sp: Float, color: Int, face: Int) = TextView(this).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = resources.getFont(face)
        setShadowLayer(18f, 0f, 3f, Color.BLACK)
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val SLIDE_MS = 8_000L
        const val FADE_MS = 1_200L
        const val AWAKE_MS = 30 * 60_000L
        val SMOOTH = setOf("n64", "psx")
    }
}
