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
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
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
private const val STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
private const val VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"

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
 * A busy TV, as after it starts, may look at a press only when the button is up again. Then it takes the press as well,
 * moves the volume and shows its popup, before the press comes here.
 * As it always runs, it also keeps [AppButtons] listening.
 */
class VolumeService : AccessibilityService() {
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val fonts by lazy { Fonts(this) }
    private val main = Handler(Looper.getMainLooper())
    private val hide = Runnable { hide() }
    private val onChange = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { // on a thread of its own: only the exact time tells a request from an answer
            val at = SystemClock.uptimeMillis()
            main.post { if (running != null) onChange(i, at) }
        }
    }
    private val ear = HandlerThread("volume", Process.THREAD_PRIORITY_URGENT_DISPLAY)
    private val buttons = AppButtons()
    private val unit by lazy { UnitView(this, fonts).apply { show(volume()) } }
    private var open = false // the unit's window is there
    private var last = 0 // the volume last reported, when, and the one before that
    private var lastAt = 0L
    private var before = 0
    private val requests by lazy { Requests(audio.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    private var byPhone = false // who asked for the goal: another app, for a phone, or the buttons
    private var patch: ImageView? = null
    private val unpatch = Runnable { unpatch() }
    private var boxUntil = 0L // TCL's box may be on the screen until then
    private val lead = Runnable { lead() }
    private var steppedAt = 0L
    private var tries = 0 // steps still allowed on the way to the goal, so that another app cannot keep this going
    private var unheard = 0 // waits for the news of a change; it may never come, as when the speakers were away
    private var checked = false // whether the goal has been reached once and only has to last

    override fun onServiceConnected() {
        ear.start()
        registerReceiver(onChange, volumeChanges(), null, Handler(ear.looper))
        buttons.listen(this)
        running = this
        last = requests.real
        Looper.myQueue().addIdleHandler { unit; false } // made ahead, to be there at once
    }

    private fun onChange(i: Intent, at: Long) {
        unheard = 0
        val now = volume()
        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (level != last) { before = last; last = level; lastAt = at }
        val told = if (i.getIntExtra(STREAM, -1) == AudioManager.STREAM_MUSIC) i.getIntExtra(VALUE, -1) else -1 // two can come in 10 ms
        if (told >= 0 && i.action != MUTE && now.arc && !now.muted && requests.asked(told, at, goal, goal != null && !byPhone)) {
            aim(told, true)
            // The TV has made one step, whatever was asked for. Its report calls the next one.
            checked = true
            steppedAt = SystemClock.uptimeMillis()
            main.postDelayed(lead, LAST)
            return
        }
        unit.show(now)
        if (checked) { main.removeCallbacks(lead); main.post(lead) } // the TV now and then sends a step twice
        // The TV shows its own box for 3 seconds from here, whoever asked for the mute.
        if (i.action == MUTE) expectBox(HOLD + 200)
    }

    override fun onUnbind(i: Intent?): Boolean {
        running = null
        aim(null)
        main.removeCallbacksAndMessages(null)
        unregisterReceiver(onChange)
        ear.quitSafely()
        unregisterReceiver(buttons)
        hide()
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
        if (e.action == KeyEvent.ACTION_DOWN) {
            val rest = if (lastAt > e.eventTime) before else last // the volume when the button went down
            val taken = SystemClock.uptimeMillis() - e.eventTime > LATE || audio.getStreamVolume(AudioManager.STREAM_MUSIC) != rest
            // Only after the answer: the TV waits half a second for it, then takes the press itself.
            main.post { if (taken) expectBox(HOLD, true); step(change, if (taken) rest else null) }
            if (change != AudioManager.ADJUST_TOGGLE_MUTE) repeat(change, REPEATS, FIRST_REPEAT)
        }
        return true
    }

    /** Goes on while the button stays down: a button taken here gets no repeats from the system. */
    private fun repeat(change: Int, left: Int, wait: Long) {
        if (left > 0) main.postDelayed({ step(change); repeat(change, left - 1, NEXT_REPEAT) }, REPEAT, wait)
    }

    private fun step(change: Int, rest: Int? = null) {
        val now = volume()
        // A press that the TV took as well looked like a request at first.
        val from = goal.takeUnless { byPhone && rest != null } ?: rest ?: now.level
        if (change == AudioManager.ADJUST_TOGGLE_MUTE || now.muted || !now.arc) {
            aim(null)
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, change, 0)
        } else {
            if (rest != null) steppedAt = SystemClock.uptimeMillis() // the TV has just made this step
            aim((from + if (change == AudioManager.ADJUST_RAISE) VOLUME_STEP else -VOLUME_STEP).coerceIn(0, now.top))
            main.postDelayed(lead, steppedAt + PACE - SystemClock.uptimeMillis())
        }
        if (change == AudioManager.ADJUST_TOGGLE_MUTE || !now.arc) expectBox(HOLD) else if (homePicture == 0) appear(HOLD)
    }

    private fun aim(level: Int?, phone: Boolean = false) {
        main.removeCallbacks(lead)
        goal = level
        byPhone = phone
        checked = false
        tries = if (level == null) 0 else abs(level - requests.real) / VOLUME_STEP + SPARE
        unit.show(volume())
        onGoal?.invoke()
    }

    /** Brings the speakers one step nearer to the goal, and lets go of it once it has lasted. */
    private fun lead() {
        main.removeCallbacks(lead)
        val wait = requests.busy - SystemClock.uptimeMillis()
        if (wait > 0) { main.postDelayed(lead, wait); return }
        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val next = stepTo(level, goal ?: return)
        val now = volume()
        if (!now.arc || now.muted) aim(null) // the goal was for the speakers, which have gone
        else if (level != requests.last && unheard++ < 4) main.postDelayed(lead, 50) // just changed, perhaps by a new request: hear it first
        else if (next != null && tries > 0) {
            tries--
            checked = false
            steppedAt = SystemClock.uptimeMillis()
            requests.sending(next, steppedAt)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
            main.postDelayed(lead, PACE)
        } else if (!checked || SystemClock.uptimeMillis() < steppedAt + LAST) {
            checked = true
            main.postDelayed(lead, LAST)
        } else {
            requests.settled(level)
            aim(null)
        }
    }

    private fun expectBox(time: Long, there: Boolean = false) {
        boxUntil = SystemClock.uptimeMillis() + time
        hideBox(there)
    }

    private fun hideBox(there: Boolean = false) {
        val left = boxUntil - SystemClock.uptimeMillis()
        if (left <= 0) return
        if (homePicture == 0) return appear(left, there)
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

    // Drawn without the graphics chip (see the manifest): over an app it would first have to start again, a third of a second.
    private fun overlay(w: Int, h: Int) = LayoutParams(w, h, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)

    private fun appear(time: Long, atOnce: Boolean = false) {
        if (!open) {
            open = true
            // The system fades the window. Alpha set on the unit itself does nothing without the graphics chip.
            windows.addView(unit, overlay(UnitView.W, UnitView.H).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                windowAnimations = if (atOnce) R.style.UnitAtOnce else R.style.Unit
            })
        }
        main.removeCallbacks(hide)
        main.postDelayed(hide, time)
    }

    private fun hide() {
        if (!open) return
        main.removeCallbacks(hide)
        open = false
        windows.removeViewImmediate(unit)
    }

    companion object {
        private const val HOLD = 3000L // as long as TCL's own popup
        private const val LATE = 30L // shorter than a press; without delay a press is here within 5 ms
        private const val FIRST_REPEAT = 400L
        private const val NEXT_REPEAT = PACE
        private const val LAST = 1000L // from the last step; by then the TV has reported, and apps have answered the change
        private const val SPARE = 8 // Spotify has been seen to undo seven steps in a row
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
