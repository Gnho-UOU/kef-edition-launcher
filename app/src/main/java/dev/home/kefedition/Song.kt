package dev.home.kefedition

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Android lets an app see what is playing only if it may also read notifications. The launcher does not want those:
 * it disconnects at once, so none are ever delivered, and keeps only the right to ask for the song.
 */
class SongAccess : NotificationListenerService() {
    override fun onListenerConnected() = requestUnbind()
}

class Song(val title: String, val artist: String, val length: Long, val art: Bitmap?, private val state: PlaybackState) {
    fun position() = (state.position + ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong())
        .coerceIn(0, length.coerceAtLeast(0))
}

/** The song that any app on this TV is playing. Without the permission there is never one. */
class SongSource(private val c: Context, private val onChange: () -> Unit) {
    private val sessions = c.getSystemService(MediaSessionManager::class.java)
    private val access = ComponentName(c, SongAccess::class.java)
    private var players = emptyList<MediaController>()
    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()); onChange() }
    private val onPlayer = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = onChange()
        override fun onPlaybackStateChanged(s: PlaybackState?) = onChange()
    }

    fun start() = try {
        sessions.addOnActiveSessionsChangedListener(onSessions, access)
        follow(sessions.getActiveSessions(access))
    } catch (e: SecurityException) {
        android.util.Log.i("KefEdition", "no permission to see the song")
        Unit
    }

    fun stop() {
        sessions.removeOnActiveSessionsChangedListener(onSessions)
        follow(emptyList())
    }

    private fun follow(now: List<MediaController>) {
        players.forEach { it.unregisterCallback(onPlayer) }
        players = now.onEach { it.registerCallback(onPlayer) }
    }

    fun song(): Song? = players.firstNotNullOfOrNull { p ->
        val s = p.playbackState?.takeIf { it.state == PlaybackState.STATE_PLAYING || it.state == PlaybackState.STATE_BUFFERING }
        val m = p.metadata
        val title = m?.run { getString(MediaMetadata.METADATA_KEY_TITLE) ?: getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
        if (s == null || title.isNullOrBlank()) null else Song(
            shortTitle(title),
            m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
            m.getLong(MediaMetadata.METADATA_KEY_DURATION),
            m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART),
            s,
        )
    }
}

/** Title, artist and time, where the greeting is otherwise. */
class SongView(c: Context, fonts: Fonts) : View(c) {
    /** 0 while nothing plays, 1 while a song has this place. */
    var part = 0f
        set(v) { field = v; invalidate() }
    var time = ""
        set(v) { if (field != v) { field = v; if (part > 0f) invalidate() } }
    private var title: CharSequence = ""
    private var artist: CharSequence = ""
    private var fresh = 1f // a new song comes in from below
    private var animator: ValueAnimator? = null

    private val big = TextPaint(textPaint(fonts, 300, TITLE, INK, -.02f))
    private val mid = TextPaint(textPaint(fonts, 400, 32f, COPPER_SOFT, -.01f))
    private val small = textPaint(fonts, 400, 24f, DIM).apply { fontFeatureSettings = "'tnum'" } // the digits stand still

    fun show(s: Song) {
        if (s.title == contentTitle && s.artist == contentArtist) return
        contentTitle = s.title; contentArtist = s.artist
        contentDescription = "재생 중: ${s.title}, ${s.artist}"
        big.textSize = TITLE
        big.textSize = (TITLE * ROOM / big.measureText(s.title)).coerceIn(44f, TITLE)
        title = TextUtils.ellipsize(s.title, big, ROOM, TextUtils.TruncateAt.END)
        artist = TextUtils.ellipsize(s.artist, mid, ROOM, TextUtils.TruncateAt.END)
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600; interpolator = EASE
            addUpdateListener { fresh = it.animatedValue as Float; invalidate() }
            start()
        }
    }
    private var contentTitle = ""
    private var contentArtist = ""

    override fun onDraw(c: Canvas) {
        val on = part * fresh
        if (on <= 0f) return
        val a = (on * 255).toInt()
        big.alpha = a; mid.alpha = a; small.alpha = a
        c.translate(0f, -TOP + 22f * (1f - on))
        c.drawText(title, 0, title.length, 94f, 574f, big)
        c.drawText(artist, 0, artist.length, 96f, 630f, mid)
        c.drawText(time, 97f, 688f, small)
    }

    companion object {
        const val TOP = 480; const val W = 830; const val H = 240 // its place on the screen
        private const val TITLE = 64f
        private const val ROOM = 690f
    }
}

/** How far the song is: a dial around the left side of the driver, opposite the volume. */
class PlayedView(c: Context) : View(c) {
    /** 0 while nothing plays, 1 while a song has this place. */
    var part = 0f
        set(v) { field = v; invalidate() }
    private var played = 0f // where the needle is
    private var goal = 0f
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val ticks = List(TICKS + 1) { line(it / TICKS.toFloat(), 1.095, 1.15) }

    private fun line(at: Float, from: Double, to: Double): FloatArray { // from the bottom up, like the volume
        val d = 180 + SPAN - 2 * SPAN * at
        val a = driverPoint(from, d); val b = driverPoint(to, d)
        return floatArrayOf(a.first, a.second, b.first, b.second)
    }

    fun show(v: Float) {
        if (abs(v - goal) < FINE) return
        goal = v
        if (part <= 0f) played = v
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (part <= 0f) return
        // With the song it creeps; to another place in the song, or to the next song, it swings over.
        if (abs(goal - played) < 5 * FINE) played = goal else { played += (goal - played) * .1f; postInvalidateOnAnimation() }
        c.translate(-LEFT.toFloat(), -TOP.toFloat())
        fun alpha(color: Int, by: Float) = (color and 0xFFFFFF) or (((color ushr 24) * part * by).toInt() shl 24)
        tick.strokeWidth = 2.2f
        ticks.forEachIndexed { i, l ->
            val at = i / TICKS.toFloat()
            val clear = (abs(at - played) * TICKS * 1.6f - .6f).coerceIn(0f, 1f) // gone under the needle, back in copper behind it
            if (clear == 0f) return@forEachIndexed
            tick.color = if (at < played) alpha(copper(at), .8f * clear) else alpha(0x26FFFFFF, clear)
            c.drawLines(l, tick)
        }
        tick.strokeWidth = 3f
        tick.color = alpha(0xFFFFE3CB.toInt(), 1f)
        c.drawLines(line(played, 1.075, 1.185), tick)
    }

    companion object {
        const val LEFT = 850; const val TOP = 110; const val W = 140; const val H = 570 // its place on the screen
        private const val TICKS = 50
        private const val SPAN = 38.0
        private const val FINE = .0004f // a fifth of a pixel
    }
}

/** The driver with the album cover laid on its cone. The cone can move; the tweeter in its middle and the frame stay. */
class ConeView(c: Context) : View(c) {
    /** What moves, with a hole in the middle, and the tweeter that stands still behind the hole. */
    class Driver(val cone: Bitmap, val tweeter: Bitmap)

    /** 0 while nothing plays, 1 while a song has this place. */
    var part = 0f
        set(v) { field = v; invalidate() }
    private var driver: Driver? = null
    private var old: Driver? = null
    private var grown = 1f // the new cover spreads from the middle of the cone to its edge
    private var animator: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val beat = Beat()
    private val pulse = Pulse()
    private var out = 0f
    private var odd = false
    /** Follows the bass of whatever is playing. Off, it costs nothing. */
    var moving = false
        set(v) {
            if (field == v) return
            field = v
            if (v) { beat.start(); Choreographer.getInstance().postFrameCallback(onFrame) }
            else { Choreographer.getInstance().removeFrameCallback(onFrame); beat.stop(); out = 0f; invalidate() }
        }
    private val onFrame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            Choreographer.getInstance().postFrameCallback(this)
            odd = !odd
            if (odd) pulse.hear(if (grown < 1f) 0f else beat.bass()) // still while the cover changes
            val to = pulse.move()
            if (abs(to - out) > .025f) // a quarter of a pixel
                { out = to; invalidate() }
        }
    }

    fun clear() { animator?.cancel(); driver = null; old = null; invalidate() }

    fun show(d: Driver) {
        old = driver; driver = d
        grown = 0f
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = if (old == null) 0 else 250 // the cone comes to rest
            duration = 1100; interpolator = EASE
            addUpdateListener { grown = it.animatedValue as Float; if (grown == 1f) old = null; invalidate() }
            start()
        }
    }

    // How the picture bends: with the cone, less and less over the rubber, not at all at the frame.
    private val still = FloatArray(2 * (ACROSS + 1) * (DOWN + 1)) { (if (it % 2 == 0) it / 2 % (ACROSS + 1) * AREA.width() / ACROSS.toFloat() else it / 2 / (ACROSS + 1) * AREA.height() / DOWN.toFloat()) }
    private val way = FloatArray(still.size).also { way ->
        val a = driverPoint(0.0, 0.0); val b = driverPoint(0.0, 0.0, .08 + PUSH) // out of the screen is to the left here
        val nearer = (driverPoint(1.0, 0.0, .08 + PUSH).first - b.first) / (driverPoint(1.0, 0.0).first - a.first) - 1
        val onCone = still.copyOf()
        Matrix().also { CONE_HERE.invert(it) }.mapPoints(onCone)
        for (i in way.indices step 2) {
            val t = ((1.27f - hypot(onCone[i], onCone[i + 1])) / .2f).coerceIn(0f, 1f)
            val with = t * t * (3 - 2 * t)
            way[i] = with * (b.first - a.first + nearer * (still[i] - (1251 - AREA.left)))
            way[i + 1] = with * (b.second - a.second + nearer * (still[i + 1] - (417 - AREA.top)))
        }
    }
    private val bent = FloatArray(still.size)

    private fun draw(c: Canvas, d: Driver) {
        c.drawBitmap(d.tweeter, (MIDDLE.left - AREA.left).toFloat(), (MIDDLE.top - AREA.top).toFloat(), paint)
        for (i in bent.indices) bent[i] = still[i] + out * way[i]
        c.drawBitmapMesh(d.cone, ACROSS, DOWN, bent, 0, null, 0, paint)
    }

    override fun onDraw(c: Canvas) {
        if (part <= 0f) return
        paint.alpha = (part * 255).toInt()
        old?.let { draw(c, it) }
        val new = driver ?: return
        if (grown >= 1f) return draw(c, new)
        val reach = .4f + .85f * grown // from under the tweeter to past the edge, for the soft end
        val edge = RadialGradient(0f, 0f, reach, intArrayOf(Color.BLACK, Color.BLACK, 0), floatArrayOf(0f, .8f, 1f), Shader.TileMode.CLAMP).apply { setLocalMatrix(CONE_HERE) }
        paint.shader = ComposeShader(BitmapShader(new.cone, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP), edge, PorterDuff.Mode.DST_IN)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }

    companion object {
        private const val PUSH = .045 // how far out, where the driver's radius is 1
        private const val ACROSS = 24; private const val DOWN = 28
        val AREA = Rect(905, 20, 1600, 812) // the driver in the background pictures, with the rubber around the cone
        private val MIDDLE = Rect(1110, 220, 1441, 604)

        // Measured in bg_night.png: circles seen at an angle, as centre x and y, half width, half height, lean.
        private val CONE_HERE = circleTo(1251f, 417f, 262f, 303f, 5738f)
        private val HUB_HERE = circleTo(1275.5f, 412f, 134f, 155.5f, 1500f)

        /** From a circle of radius 1 to an ellipse in AREA, with the least shear. */
        private fun circleTo(x: Float, y: Float, w: Float, h: Float, lean: Float): Matrix {
            val s = sqrt(w * w * h * h - lean * lean)
            val t = sqrt(w * w + h * h + 2 * s)
            return Matrix().apply { setValues(floatArrayOf((w * w + s) / t, lean / t, x - AREA.left, lean / t, (h * h + s) / t, y - AREA.top, 0f, 0f, 1f)) }
        }

        /** Lays the cover on the cone and gives it the light that falls there in the given background. Slow. */
        fun paint(c: Context, art: Bitmap?, background: Int): Driver {
            val decoder = c.resources.openRawResource(background).use { BitmapRegionDecoder.newInstance(it, false)!! }
            val light = decoder.decodeRegion(AREA, BitmapFactory.Options())
            decoder.recycle()
            fun empty() = Bitmap.createBitmap(AREA.width(), AREA.height(), Bitmap.Config.ARGB_8888)
            fun Canvas.on(m: Matrix, draw: Canvas.() -> Unit) { save(); concat(m); draw(); restore() }
            /** A round piece of a picture. */
            fun Canvas.disc(of: Bitmap, m: Matrix, radius: Float) = on(m) {
                drawCircle(0f, 0f, radius, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    shader = BitmapShader(of, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().also { m.invert(it) }) }
                })
            }

            val whole = empty()
            val k = Canvas(whole)
            k.drawBitmap(light, 0f, 0f, null)
            if (art != null) {
                val cover = empty()
                val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val picture = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
                val side = minOf(picture.width, picture.height) * 47 / 50 /* some covers have a thin frame */; val x = (picture.width - side) / 2; val y = (picture.height - side) / 2
                Canvas(cover).apply {
                    on(CONE_HERE) { drawBitmap(picture, Rect(x, y, x + side, y + side), RectF(-1f, -1f, 1f, 1f), p) }
                    p.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    p.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
                        setSaturation(.35f) // some of the light's copper
                        postConcat(ColorMatrix(floatArrayOf(1.4f, 0f, 0f, 0f, 34f, 0f, 1.4f, 0f, 0f, 34f, 0f, 0f, 1.4f, 0f, 34f, 0f, 0f, 0f, 1f, 0f)))
                    })
                    drawBitmap(light, 0f, 0f, p)
                    p.colorFilter = null
                    p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN); p.alpha = 41
                    drawBitmap(light, 0f, 0f, p) // a little of the copper shines through
                }
                k.disc(cover, CONE_HERE, .995f)
                cover.recycle()
                if (picture !== art) picture.recycle()
            }
            // The hole for the tweeter, and the shadow that the cone's inner edge throws into it.
            k.on(HUB_HERE) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                drawCircle(0f, 0f, .985f, p)
                p.xfermode = null
                p.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0, 0, 0x99000000.toInt()), floatArrayOf(0f, .9f, 1f), Shader.TileMode.CLAMP)
                drawCircle(0f, 0f, .99f, p)
            }
            val behind = empty()
            Canvas(behind).apply {
                on(HUB_HERE) { drawCircle(0f, 0f, 1.15f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF050302.toInt() }) }
                disc(light, HUB_HERE, .975f)
            }
            val tweeter = Bitmap.createBitmap(behind, MIDDLE.left - AREA.left, MIDDLE.top - AREA.top, MIDDLE.width(), MIDDLE.height())
            light.recycle(); behind.recycle()
            return Driver(whole.onGpu(), tweeter.onGpu())
        }
    }
}
