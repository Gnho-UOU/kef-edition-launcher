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
import kotlin.math.abs

class Volume(val level: Int, val top: Int, val muted: Boolean, val arc: Boolean) {
    val name get() = if (arc) SPEAKERS else "음량"
}

fun Context.volume(): Volume {
    val am = getSystemService(AudioManager::class.java)
    val music = AudioManager.STREAM_MUSIC
    val arc = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .any { it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == AudioDeviceInfo.TYPE_HDMI_EARC }
    return Volume(VolumeService.goal ?: am.getStreamVolume(music), am.getStreamMaxVolume(music), am.isStreamMute(music), arc)
}

private const val MUTE = "android.media.STREAM_MUTE_CHANGED_ACTION"

/** System broadcasts without a public constant. */
fun volumeChanges() = IntentFilter().apply {
    addAction("android.media.VOLUME_CHANGED_ACTION"); addAction(MUTE)
}

/**
 * Handles the volume buttons. TCL's popup has no number for the KEF speakers, so the volume is changed without asking
 * for it and [UnitView] is shown instead, also while the speakers are not there: after the TV wakes, they come and go for
 * up to half a minute. For a mute, and perhaps without the speakers, the popup comes anyway: over an app [UnitView] hides
 * it, and at home, which has its own dial, a piece of the home background does.
 * Without this service the buttons go to the TV as usual.
 * The TV can only tell the speakers "one step up" or "one step down". It merges presses less than 0.3 s apart, and an
 * app like Spotify may set the volume it saw a moment ago, which turns the speakers back. So the presses move a [goal]
 * here, and the speakers are led there one step at a time until they report it.
 * As it always runs, it also keeps [AppButtons] listening.
 */
class VolumeService : AccessibilityService() {
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val fonts by lazy { Fonts(this) }
    private val main = Handler(Looper.getMainLooper())
    private val hide = Runnable { hide() }
    private val onChange = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val now = volume()
            unit?.show(now)
            if (checked) { main.removeCallbacks(lead); main.post(lead) } // the TV now and then sends a step twice
            // The TV shows its own box for 3 seconds from here, whoever asked for the mute.
            if (i.action == MUTE) expectBox(HOLD + 200)
        }
    }
    private val buttons = AppButtons()
    private var unit: UnitView? = null
    private var patch: ImageView? = null
    private val unpatch = Runnable { unpatch() }
    private var boxUntil = 0L // TCL's box may be on the screen until then
    private val lead = Runnable { lead() }
    private var steppedAt = 0L
    private var tries = 0 // steps still allowed on the way to the goal, so that another app cannot keep this going
    private var checked = false // whether the goal has been reached once and only has to last

    override fun onServiceConnected() {
        registerReceiver(onChange, volumeChanges())
        buttons.listen(this)
        running = this
    }

    override fun onUnbind(i: Intent?): Boolean {
        running = null
        aim(null)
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
        if (e.action == KeyEvent.ACTION_DOWN) step(change, if (change == AudioManager.ADJUST_TOGGLE_MUTE) 0 else REPEATS, FIRST_REPEAT)
        return true
    }

    /** Changes the volume once, and again while the button stays down: a button taken here gets no repeats from the system. */
    private fun step(change: Int, left: Int, wait: Long) {
        val now = volume()
        if (change == AudioManager.ADJUST_TOGGLE_MUTE || now.muted || !now.arc) {
            aim(null)
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, change, 0)
        } else {
            aim((now.level + if (change == AudioManager.ADJUST_RAISE) VOLUME_STEP else -VOLUME_STEP).coerceIn(0, now.top))
            main.postDelayed(lead, steppedAt + PACE - SystemClock.uptimeMillis())
        }
        if (change == AudioManager.ADJUST_TOGGLE_MUTE || !now.arc) expectBox(HOLD) else if (homePicture == 0) appear(HOLD)
        if (left > 0) main.postDelayed({ step(change, left - 1, NEXT_REPEAT) }, REPEAT, wait)
    }

    private fun aim(level: Int?) {
        main.removeCallbacks(lead)
        goal = level
        checked = false
        tries = if (level == null) 0 else abs(level - audio.getStreamVolume(AudioManager.STREAM_MUSIC)) / VOLUME_STEP + SPARE
        unit?.show(volume())
        onGoal?.invoke()
    }

    /** Brings the speakers one step nearer to the goal, and lets go of it once it has lasted. */
    private fun lead() {
        val next = stepTo(audio.getStreamVolume(AudioManager.STREAM_MUSIC), goal ?: return)
        if (!volume().arc) aim(null) // the goal was for the speakers, which have gone
        else if (next != null && tries > 0) {
            tries--
            checked = false
            steppedAt = SystemClock.uptimeMillis()
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
            main.postDelayed(lead, PACE)
        } else if (!checked || SystemClock.uptimeMillis() < steppedAt + LAST) {
            checked = true
            main.postDelayed(lead, LAST)
        } else aim(null)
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
        private const val PACE = 350L // the speakers report the new volume 0.33 s after a step
        private const val NEXT_REPEAT = PACE
        private const val LAST = 1000L // from the last step; by then the TV has reported, and apps have answered the change
        private const val SPARE = 4
        private const val REPEATS = 10 // a limit, so that a lost release (remote's battery) cannot run up to full volume
        private val REPEAT = Any()
        private var running: VolumeService? = null

        /** The volume asked for with the buttons while the speakers are on their way to it. */
        var goal: Int? = null
            private set
        var onGoal: (() -> Unit)? = null

        private val BOX = Rect(1700, 488, 1844, 592) // TCL's box, with a small margin

        /** The home background now on the screen, 0 while the home screen with its dial is not. */
        var homePicture = 0
            set(v) { if (v != field) { field = v; running?.onHomeChanged() } }
    }
}
