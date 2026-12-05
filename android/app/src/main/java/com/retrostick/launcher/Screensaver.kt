package com.retrostick.launcher

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import kotlin.math.abs

class RetroStickApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Screensaver.install(this)
    }
}

/**
 * Salvapantallas (Retro Ajustes → Salvapantallas): after a while without touching the remote or a pad on any of the
 * launcher's screens, [ScreensaverActivity] shows pictures of the games on the stick. Never over a game (RetroArch is
 * another app), a dialog, a trailer, the welcome assistant, a manual being read or the RetroAchievements login.
 */
object Screensaver {
    /** Minutes to choose from; 0 = off */
    val OPTIONS = listOf(5, 10, 15, 20, 30, 0)
    private const val DEFAULT = 5
    private const val PREF = "saverMinutes"

    // In the "home" preferences, so the stick's copy (Backup) brings it back
    private fun prefs(context: Context) = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    fun minutes(context: Context) = prefs(context).getInt(PREF, DEFAULT)
    fun setMinutes(context: Context, minutes: Int) = prefs(context).edit().putInt(PREF, minutes).apply()
    fun label(minutes: Int) = if (minutes == 0) "Desactivado" else "$minutes minutos"

    private val main = Handler(Looper.getMainLooper())
    private var current: Activity? = null
    private var keptOn = false
    private val show = Runnable { start() }

    private fun excluded(a: Activity) =
        a is ScreensaverActivity || a is SetupActivity || a is ManualActivity || a is RaLoginActivity

    fun install(app: Application) = app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (excluded(activity)) return
            current = activity
            val callback = activity.window.callback
            if (callback !is Watcher) activity.window.callback = Watcher(callback)
            arm()
        }

        override fun onActivityPaused(activity: Activity) {
            if (current !== activity) return
            main.removeCallbacks(show)
            keepOn(activity, false)
            current = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    })

    /** Starts counting again from now. */
    private fun arm() {
        main.removeCallbacks(show)
        val activity = current ?: return
        val wait = minutes(activity) * 60_000L
        if (wait == 0L) return keepOn(activity, false)
        // The TV would turn the screen off (or show its own screensaver) before ours: kept on until ours starts
        val system = Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0)
        keepOn(activity, system > 0 && wait >= system - 30_000)
        main.postDelayed(show, wait)
    }

    private fun keepOn(activity: Activity, on: Boolean) {
        if (on == keptOn) return
        keptOn = on
        if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun start() {
        val activity = current ?: return
        // A dialog on top or a trailer playing: asked again later
        if (!activity.hasWindowFocus() || playingVideo(activity.window.decorView)) return arm()
        activity.startActivity(Intent(activity, ScreensaverActivity::class.java))
        activity.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun playingVideo(v: View): Boolean =
        v.isShown && (v is android.webkit.WebView || v is ViewGroup && (0 until v.childCount).any { playingVideo(v.getChildAt(it)) })

    /** A stick or the pad's D-pad moved for real (not the small drift of a resting stick). */
    fun moved(e: MotionEvent) = intArrayOf(
        MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
        MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y,
    ).any { abs(e.getAxisValue(it)) > 0.5f }

    /** Sees every key and movement on a screen before the screen does, to start counting again. */
    private class Watcher(private val screen: Window.Callback) : Window.Callback by screen {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            arm()
            return screen.dispatchKeyEvent(event)
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            arm()
            return screen.dispatchTouchEvent(event)
        }

        override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
            if (moved(event)) arm()
            return screen.dispatchGenericMotionEvent(event)
        }

        // Back from a dialog
        override fun onWindowFocusChanged(hasFocus: Boolean) {
            if (hasFocus) arm()
            screen.onWindowFocusChanged(hasFocus)
        }
    }
}
