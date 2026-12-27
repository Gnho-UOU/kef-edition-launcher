package dev.home.kefedition

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapRegionDecoder
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageView

class Volume(val level: Int, val top: Int, val muted: Boolean, val arc: Boolean)

fun Context.volume(): Volume {
    val am = getSystemService(AudioManager::class.java)
    val music = AudioManager.STREAM_MUSIC
    val arc = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .any { it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == AudioDeviceInfo.TYPE_HDMI_EARC }
    return Volume(am.getStreamVolume(music), am.getStreamMaxVolume(music), am.isStreamMute(music), arc)
}

private const val MUTE = "android.media.STREAM_MUTE_CHANGED_ACTION"

/** System broadcasts without a public constant. */
fun volumeChanges() = IntentFilter().apply {
    addAction("android.media.VOLUME_CHANGED_ACTION"); addAction(MUTE)
}

/**
 * Handles the volume buttons while the sound goes to the KEF speakers. TCL's popup has no number for them, so the
 * volume is changed without asking for it and [UnitView] is shown instead. For a mute the popup comes anyway: over an
 * app [UnitView] hides it, and at home, which has its own dial, a piece of the home background does.
 * Without ARC, or without this service, the buttons go to the TV as usual.
 * As it always runs, it also keeps [AppButtons] listening.
 */
class VolumeService : AccessibilityService() {
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val fonts by lazy { Fonts(this) }
    private val main = Handler(Looper.getMainLooper())
    private val hide = Runnable { hide() }
    private val onChange = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val now = volume()
            unit?.show(now)
            // The TV shows its own box for 3 seconds from here, whoever asked for the mute.
            if (i.action == MUTE && now.arc) expectBox(HOLD + 200)
        }
    }
    private val buttons = AppButtons()
    private var unit: UnitView? = null
    private var patch: ImageView? = null
    private val unpatch = Runnable { unpatch() }
    private var boxUntil = 0L // TCL's box may be on the screen until then
    private var taken = false // whether the press now in progress is ours, so that its release goes the same way

    override fun onServiceConnected() {
        registerReceiver(onChange, volumeChanges())
        buttons.listen(this)
        running = this
    }

    override fun onUnbind(i: Intent?): Boolean {
        running = null
        main.removeCallbacksAndMessages(null)
        unregisterReceiver(onChange)
        unregisterReceiver(buttons)
        unit?.let { windows.removeViewImmediate(it) }
        unit = null
        unpatch()
        return false
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onKeyEvent(e: KeyEvent): Boolean {
        val change = when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
            KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            KeyEvent.KEYCODE_VOLUME_MUTE -> AudioManager.ADJUST_TOGGLE_MUTE
            else -> return false
        }
        main.removeCallbacksAndMessages(REPEAT)
        if (e.action != KeyEvent.ACTION_DOWN) return taken
        taken = volume().arc
        if (taken) step(change, if (change == AudioManager.ADJUST_TOGGLE_MUTE) 0 else REPEATS, FIRST_REPEAT)
        return taken
    }

    /** Changes the volume once, and again while the button stays down: a button taken here gets no repeats from the system. */
    private fun step(change: Int, left: Int, wait: Long) {
        getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, change, 0)
        if (change == AudioManager.ADJUST_TOGGLE_MUTE) expectBox(HOLD) else if (homePicture == 0) appear(HOLD)
        if (left > 0) main.postDelayed({ step(change, left - 1, NEXT_REPEAT) }, REPEAT, wait)
    }

    private fun expectBox(time: Long) {
        boxUntil = SystemClock.uptimeMillis() + time
        hideBox()
    }

    private fun hideBox() {
        val left = boxUntil - SystemClock.uptimeMillis()
        if (left <= 0) return
        if (homePicture == 0) return appear(left)
        if (patch == null) patch()
        main.removeCallbacks(unpatch)
        main.postDelayed(unpatch, left)
    }

    private fun onHomeChanged() {
        unpatch()
        if (homePicture != 0) hide()
        hideBox()
    }

    /** Lays the home background over the place of TCL's box, where the home screen shows nothing else. */
    private fun patch() {
        val picture = resources.openRawResource(homePicture).use { BitmapRegionDecoder.newInstance(it, false)!! }
        val v = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; setImageBitmap(picture.decodeRegion(BOX, null)) }
        picture.recycle()
        windows.addView(v, overlay(BOX.width(), BOX.height()).apply { gravity = Gravity.TOP or Gravity.START; x = BOX.left; y = BOX.top })
        patch = v
    }

    private fun unpatch() {
        main.removeCallbacks(unpatch)
        patch?.let { windows.removeViewImmediate(it) }
        patch = null
    }

    private fun overlay(w: Int, h: Int) = LayoutParams(w, h, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)

    private fun appear(time: Long) {
        if (unit == null) open()
        main.removeCallbacks(hide)
        main.postDelayed(hide, time)
    }

    private fun open() {
        val v = UnitView(this, fonts).apply { show(volume()); alpha = 0f; scaleX = .94f; scaleY = .94f }
        windows.addView(v, overlay(UnitView.W, UnitView.H).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL })
        unit = v
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(EASE)
    }

    private fun hide() {
        val v = unit ?: return
        main.removeCallbacks(hide)
        unit = null
        v.animate().alpha(0f).scaleX(.94f).scaleY(.94f).setDuration(220).withEndAction { windows.removeViewImmediate(v) }
    }

    companion object {
        private const val HOLD = 3000L // as long as TCL's own popup
        private const val FIRST_REPEAT = 400L
        private const val NEXT_REPEAT = 160L // the TV's own pace
        private const val REPEATS = 20 // a limit, so that a lost release (remote's battery) cannot run up to full volume
        private val REPEAT = Any()
        private var running: VolumeService? = null

        private val BOX = Rect(1700, 488, 1844, 592) // TCL's box, with a small margin

        /** The home background now on the screen, 0 while the home screen with its dial is not. */
        var homePicture = 0
            set(v) { if (v != field) { field = v; running?.onHomeChanged() } }
    }
}
