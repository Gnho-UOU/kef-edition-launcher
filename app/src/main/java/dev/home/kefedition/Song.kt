package dev.home.kefedition

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.KeyEvent
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Android lets an app see what is playing only if it may also read notifications. The launcher does not want those:
 * it disconnects at once, so none are ever delivered, and keeps only the right to ask for the song.
 */
class SongAccess : NotificationListenerService() {
    override fun onListenerConnected() = requestUnbind()
}

class Song(val title: String, val artist: String, val length: Long, val art: Bitmap?, private val state: PlaybackState, val playing: Boolean) {
    fun position() = (state.position + if (playing) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0)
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

    // What was paused here stays on the home screen for a while, to go on from there. Paused elsewhere, it goes.
    private var held: MediaSession.Token? = null
    private var heldAt = 0L
    private var current: MediaController? = null

    fun skip(forward: Boolean) { current?.transportControls?.run { if (forward) skipToNext() else skipToPrevious() } }

    fun pause() { held = current?.sessionToken; heldAt = SystemClock.elapsedRealtime(); current?.transportControls?.pause() }

    fun play() { current?.transportControls?.play() }

    private fun state(p: MediaController) = p.playbackState?.takeIf {
        when (it.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> true
            PlaybackState.STATE_PAUSED -> p.sessionToken == held && SystemClock.elapsedRealtime() - heldAt < HOLD
            else -> false
        }
    }

    fun song(): Song? = players.firstNotNullOfOrNull { p ->
        val s = state(p)
        val playing = s != null && s.state != PlaybackState.STATE_PAUSED
        if (playing && p.sessionToken == held && SystemClock.elapsedRealtime() - heldAt > 2000) held = null // it went on, here or elsewhere
        val m = p.metadata
        val title = m?.run { getString(MediaMetadata.METADATA_KEY_TITLE) ?: getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
        if (s == null || title.isNullOrBlank()) null else Song(
            shortTitle(title),
            m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
            m.getLong(MediaMetadata.METADATA_KEY_DURATION),
            m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART),
            s, playing,
        ).also { current = p }
    }

    private companion object { const val HOLD = 5 * 60_000L }
}

/** Title, artist and time, where the greeting is otherwise. */
class SongView(c: Context, fonts: Fonts) : View(c) {
    /** 0 while nothing plays, 1 while a song has this place. */
    var part = 0f
        set(v) { field = v; invalidate() }
    /** 1 while the song is paused. */
    var rest = 0f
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
        val a = (on * (1f - .45f * rest) * 255).toInt()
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
    /** 1 while the song is paused. */
    var rest = 0f
        set(v) { field = v; invalidate() }
    private var played = 0f // where the needle is
    private var goal = 0f
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val ticks = List(TICKS + 1) { line(it / TICKS.toFloat(), 1.095, 1.15) }
    // The ticks away from the needle, kept as a picture: they change only when the needle passes one.
    private val far = RenderNode("ticks").apply { setPosition(0, 0, W, H); setUseCompositingLayer(true, null) }
    private var farAt = -1
    private var farPart = 0f
    private var farRest = 0f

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
        val below = floor(played * TICKS).toInt() // the needle is between this tick and the next
        if (below != farAt || part != farPart || rest != farRest || !far.hasDisplayList()) {
            farAt = below; farPart = part; farRest = rest
            val k = far.beginRecording(W, H)
            k.translate(-LEFT.toFloat(), -TOP.toFloat())
            for (i in 0..TICKS) if (i != below && i != below + 1) drawTick(k, i)
            far.endRecording()
        }
        c.drawRenderNode(far)
        c.translate(-LEFT.toFloat(), -TOP.toFloat())
        for (i in below..minOf(below + 1, TICKS)) drawTick(c, i)
        tick.strokeWidth = 3f
        tick.color = alpha(0xFFFFE3CB.toInt(), 1f - .3f * rest)
        c.drawLines(line(played, 1.075, 1.185), tick)
    }

    private fun alpha(color: Int, by: Float) = (color and 0xFFFFFF) or (((color ushr 24) * part * by).toInt() shl 24)

    private fun drawTick(c: Canvas, i: Int) {
        val at = i / TICKS.toFloat()
        val clear = (abs(at - played) * TICKS * 1.6f - .6f).coerceIn(0f, 1f) // gone under the needle, back in copper behind it
        if (clear == 0f) return
        tick.strokeWidth = 2.2f
        tick.color = if (at < played) alpha(copper(at), .8f * clear * (1f - .6f * rest)) else alpha(0x26FFFFFF, clear)
        c.drawLines(ticks[i], tick)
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
    class Driver(val cone: Bitmap, val tweeter: Bitmap) {
        fun free() { cone.recycle(); tweeter.recycle() } // at once: left to the garbage collector, it stays for minutes
    }

    /** 0 while nothing plays, 1 while a song has this place. */
    var part = 0f
        set(v) { field = v; invalidate() }
    /** 1 while the song is paused: the light on the cover goes down. */
    var rest = 0f
        set(v) { field = v; invalidate() }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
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

    fun clear() { animator?.cancel(); old?.free(); driver?.free(); driver = null; old = null; invalidate() }

    fun show(d: Driver) {
        old?.free()
        old = driver; driver = d
        grown = 0f
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = if (old == null) 0 else 250 // the cone comes to rest
            duration = 1100; interpolator = EASE
            addUpdateListener { grown = it.animatedValue as Float; if (grown == 1f) { old?.free(); old = null }; invalidate() }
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
        drawCover(c)
        if (rest <= 0f) return
        for ((path, dark) in listOf(CONE_ONLY to .66f, TWEETER to .35f)) {
            shade.color = 0xFF040302.toInt(); shade.alpha = (rest * part * dark * 255).toInt()
            c.drawPath(path, shade)
        }
    }

    private fun drawCover(c: Canvas) {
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

        private fun disc(m: Matrix, radius: Float) = Path().apply { addCircle(0f, 0f, radius, Path.Direction.CW); transform(m) }
        private val TWEETER = disc(HUB_HERE, .985f)
        private val CONE_ONLY = disc(CONE_HERE, .995f).apply { op(TWEETER, Path.Op.DIFFERENCE) }

        /** Lays the cover on the cone and gives it the light that falls there in the given background. Slow. */
        fun paint(c: Context, art: Bitmap?, background: Int): Driver {
            val decoder = c.resources.openRawResource(background).use { BitmapRegionDecoder.newInstance(it, false)!! }
            val light = decoder.decodeRegion(AREA, BitmapFactory.Options())
            decoder.recycle()
            fun empty() = Bitmap.createBitmap(AREA.width(), AREA.height(), Bitmap.Config.ARGB_8888)
            fun Canvas.on(m: Matrix, draw: Canvas.() -> Unit) { save(); concat(m); draw(); restore() }
            /** Leaves only a round piece. A shader would draw it in one step, but keeps its picture in memory. */
            fun Canvas.cut(m: Matrix, radius: Float) = drawPath(
                disc(m, radius).apply { toggleInverseFillType() },
                Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) },
            )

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
                    cut(CONE_HERE, .995f)
                }
                k.drawBitmap(cover, 0f, 0f, null)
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
            val tweeter = Bitmap.createBitmap(MIDDLE.width(), MIDDLE.height(), Bitmap.Config.ARGB_8888)
            Canvas(tweeter).apply {
                translate((AREA.left - MIDDLE.left).toFloat(), (AREA.top - MIDDLE.top).toFloat())
                drawBitmap(light, 0f, 0f, null)
                cut(HUB_HERE, .975f)
                on(HUB_HERE) { drawCircle(0f, 0f, 1.15f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF050302.toInt(); xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER) }) }
            }
            light.recycle()
            return Driver(whole.onGpu(), tweeter.onGpu())
        }
    }
}

/**
 * The driver as a set of buttons: Left and Right for the songs before and after, OK to pause.
 * Its signs lie on the rubber around the cone, seen at the same angle.
 */
class SongButtons(c: Context, fonts: Fonts) : FocusView(c) {
    var onSkip: (forward: Boolean) -> Unit = {}
    var playing = true
        set(v) { field = v; contentDescription = "곡 조작. 확인: ${if (v) "일시정지" else "재생"}, 왼쪽: 이전 곡, 오른쪽: 다음 곡"; invalidate() }
    private var ring: Bitmap? = null
    private var hot: Matrix? = null // the sign just pressed
    private var heat = 0f
    private var animator: ValueAnimator? = null
    private val picture = Paint()
    private val signs = HashMap<Pair<Matrix, Path>, RenderNode>() // kept as pictures: their curves take long to draw
    private val sign = Paint(Paint.ANTI_ALIAS_FLAG)
    private val key = textPaint(fonts, 500, 21f, COPPER_LIGHT)
    private val word = textPaint(fonts, 500, 21f, DIM)
    private val glow = Paint().apply { shader = RadialGradient(0f, 0f, 3f, 0xFFF0AA6E.toInt(), 0x00F0965A, Shader.TileMode.CLAMP) }

    /** Slow. Call it off the main thread; until then there are only the signs. */
    fun prepare() {
        if (ring != null) return
        val b = Bitmap.createBitmap(RING_W, RING_H, Bitmap.Config.ARGB_8888)
        val k = Canvas(b).apply { translate(-LEFT.toFloat(), 0f) }
        val seat = Paint().apply { shader = RadialGradient(0f, 0f, 2.3f, intArrayOf(0xDB080605.toInt(), 0x99080605.toInt(), 0x00080605), floatArrayOf(.26f, .7f, 1f), Shader.TileMode.CLAMP) }
        for (m in listOf(BEFORE, AFTER, PAUSE)) { k.save(); k.concat(m); k.drawCircle(0f, 0f, 2.3f, seat); k.restore() } // hides the ribs under the sign
        val frame = Path().apply {
            for (i in 0 until 180) driverPoint(1.035, 2.0 * i).let { (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
            close()
        }
        val p = ringPaint(14f, 900f, 60f, 1600f, 800f).apply { alpha = 140; maskFilter = BlurMaskFilter(30f, BlurMaskFilter.Blur.NORMAL) }
        k.drawPath(frame, p)
        p.strokeWidth = 3.6f; p.alpha = 255; p.maskFilter = null
        k.drawPath(frame, p)
        val done = b.onGpu()
        post { ring = done; invalidate() }
    }

    /** Without a song nobody sees the ring. */
    fun release() { ring?.recycle(); ring = null }

    private fun press(m: Matrix) {
        hot = m
        animator?.cancel()
        animator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 550; interpolator = EASE_IN_OUT
            addUpdateListener { heat = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun performClick(): Boolean { press(PAUSE); return super.performClick() }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return super.onKeyDown(code, e)
        if (e.repeatCount == 0) (code == KeyEvent.KEYCODE_DPAD_RIGHT).let { press(if (it) AFTER else BEFORE); onSkip(it) }
        return true
    }

    override fun onFocusChanged(gain: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gain, direction, previous)
        z = 0f // stays behind the dock and the buttons at the top
    }

    override fun onDraw(c: Canvas) {
        if (focus <= 0f) return
        c.translate(-LEFT.toFloat(), 0f)
        ring?.let { picture.alpha = (focus * 255).toInt(); c.drawBitmap(it, LEFT.toFloat(), 0f, picture) }
        draw(c, BEFORE, SKIP, true)
        draw(c, AFTER, SKIP, false)
        draw(c, PAUSE, if (playing) BARS else ARROW, false)
        drawHelp(c)
    }

    /** What the keys do, from the right edge to the left, on the line where the dock names an app. */
    private fun drawHelp(c: Canvas) {
        key.alpha = (focus * 255).toInt(); word.alpha = key.alpha
        var x = 1824f
        fun text(s: String, p: Paint) { x -= p.measureText(s); c.drawText(s, x, LINE, p) }
        fun arrow(way: Float) {
            x -= 14f
            c.save(); c.translate(x + 7f, LINE - 7.5f); c.scale(7f * way, 7f); c.drawPath(ARROW, key); c.restore()
        }
        arrow(1f); x -= 10f; text("다음 곡", word)
        x -= 34f; text(if (playing) "일시정지" else "재생", word); x -= 9f; text("확인", key)
        x -= 34f; text("이전 곡", word); x -= 10f; arrow(-1f)
    }

    private fun draw(c: Canvas, at: Matrix, path: Path, mirrored: Boolean) {
        val on = if (hot === at) heat else 0f
        if (on > 0f) return drawSign(c, at, path, mirrored, on, focus)
        val kept = signs.getOrPut(at to path) { RenderNode("sign").apply { setUseCompositingLayer(true, null) } }
        if (!kept.hasDisplayList()) { // new, or emptied by the system while it was not on the screen
            val box = RectF().also { Path(path).apply { transform(Matrix(at).apply { if (mirrored) preScale(-1f, 1f) }) }.computeBounds(it, true) }
            val place = Rect().also { box.roundOut(it); it.inset(-2, -2) }
            kept.setPosition(place)
            val k = kept.beginRecording(place.width(), place.height())
            k.translate(-place.left.toFloat(), -place.top.toFloat())
            drawSign(k, at, path, mirrored, 0f, 1f)
            kept.endRecording()
        }
        kept.alpha = focus
        c.drawRenderNode(kept)
    }

    private fun drawSign(c: Canvas, at: Matrix, path: Path, mirrored: Boolean, on: Float, focus: Float) {
        c.save()
        c.concat(at)
        if (on > 0f) { glow.alpha = (on * focus * 140).toInt(); c.drawCircle(0f, 0f, 3f, glow) }
        val s = 1f - .1f * on
        c.scale(if (mirrored) -s else s, s)
        sign.color = Color.rgb((226 + 29 * on).toInt(), (173 + 67 * on).toInt(), (134 + 92 * on).toInt())
        sign.alpha = (focus * 255).toInt()
        c.drawPath(path, sign)
        c.restore()
    }

    companion object {
        const val LEFT = 860; const val W = 1824 - LEFT; const val H = 1080 // its place on the screen
        private const val RING_W = 790; private const val RING_H = 807 // down to the dock
        private const val LINE = 1034f
        private val EASE_IN_OUT = PathInterpolator(.4f, 0f, .4f, 1f)

        /** Where a sign lies: from its own units, half its height, to the screen. */
        private fun place(degrees: Double, size: Double): Matrix {
            val x = .905 * cos(Math.toRadians(degrees)); val y = .905 * sin(Math.toRadians(degrees))
            fun point(x: Double, y: Double) = driverPoint(hypot(x, y), Math.toDegrees(atan2(y, x)), .12)
            val o = point(x, y); val r = point(x + size, y); val d = point(x, y - size)
            return Matrix().apply { setValues(floatArrayOf(r.first - o.first, d.first - o.first, o.first, r.second - o.second, d.second - o.second, o.second, 0f, 0f, 1f)) }
        }
        private val BEFORE = place(180.0, .056)
        private val AFTER = place(0.0, .05)
        private val PAUSE = place(270.0, .052)

        private fun arrow(left: Float, right: Float) = Path().apply { // a triangle with soft corners
            moveTo(left, -.78f); quadTo(left, -.98f, left + .19f, -.88f)
            lineTo(right - .16f, -.12f); quadTo(right, 0f, right - .16f, .12f)
            lineTo(left + .19f, .88f); quadTo(left, .98f, left, .78f); close()
        }
        private val ARROW = arrow(-.62f, 1f)
        private val SKIP = arrow(-.95f, .66f).apply { addRoundRect(.76f, -.9f, 1.02f, .9f, .13f, .13f, Path.Direction.CW) }
        private val BARS = Path().apply { for (x in floatArrayOf(-.72f, .26f)) addRoundRect(x, -.88f, x + .46f, .88f, .16f, .16f, Path.Direction.CW) }
    }
}
