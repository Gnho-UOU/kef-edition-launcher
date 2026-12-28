package dev.home.kefedition

import android.animation.ValueAnimator
import android.graphics.SweepGradient
import android.graphics.RadialGradient
import android.graphics.PorterDuffXfermode
import android.graphics.PorterDuff
import android.graphics.Color
import android.graphics.BitmapFactory
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.drawable.Drawable
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.abs

// All sizes are pixels of the 1920x1080 design in mockup/home.html.

const val INK = 0xFFF5F5F7.toInt()
const val DIM = 0xFFA1A1A6.toInt()
const val COPPER = 0xFFD39A72.toInt()
const val COPPER_SOFT = 0xFFE2AD86.toInt()
const val COPPER_LIGHT = 0xFFF0C39E.toInt()
val EASE = PathInterpolator(.22f, .8f, .24f, 1f)

const val SPEAKERS = "KEF Coda W" // the ARC connection does not give a name
private const val FILTERED = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG

/** The only place that names the typefaces: Google Sans Flex for Latin and digits, SUIT for Korean. */
class Fonts(private val c: Context) {
    private val made = HashMap<Triple<Int, Int, Float>, Typeface>()

    @Synchronized
    fun face(weight: Int, size: Float, width: Float = 100f): Typeface = made.getOrPut(Triple(weight, size.toInt(), width)) {
        val optical = size.coerceIn(6f, 144f)
        fun family(id: Int, axes: String) =
            FontFamily.Builder(Font.Builder(c.resources, id).setFontVariationSettings(axes).build()).build()
        Typeface.CustomFallbackBuilder(family(R.font.google_sans_flex, "'wght' $weight, 'opsz' $optical, 'wdth' $width"))
            .addCustomFallback(family(R.font.suit, "'wght' $weight")).build()
    }
}

/** Moves a finished picture to GPU memory, so that the first draw does not have to. This one is used up. */
fun Bitmap.onGpu(): Bitmap = copy(Bitmap.Config.HARDWARE, false)?.also { recycle() } ?: this

fun textPaint(fonts: Fonts, weight: Int, size: Float, color: Int, spacing: Float = 0f) = Paint(FILTERED).apply {
    typeface = fonts.face(weight, size); textSize = size; this.color = color; letterSpacing = spacing
}

/** Dark copper at the start of a scale, light copper at its end. */
fun copper(t: Float) =
    (0xFF shl 24) or ((190 + 50 * t).toInt() shl 16) or ((128 + 67 * t).toInt() shl 8) or (90 + 68 * t).toInt()

private fun ringPaint(width: Float, w: Float, h: Float) = ringPaint(width, 0f, 0f, w, h)

fun ringPaint(width: Float, left: Float, top: Float, right: Float, bottom: Float) = Paint(FILTERED).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    shader = LinearGradient(
        left, top, right, bottom,
        intArrayOf(0xFFFFE3CB.toInt(), 0xFFC98A5E.toInt(), 0xFF8F5735.toInt(), COPPER_LIGHT),
        floatArrayOf(0f, .38f, .62f, 1f), Shader.TileMode.CLAMP
    )
}

/** A view whose look moves between resting (0) and focused (1). */
abstract class FocusView(c: Context) : View(c) {
    protected var focus = 0f
    private var animator: ValueAnimator? = null

    init {
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
    }

    override fun onFocusChanged(gain: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gain, direction, previous)
        z = if (gain) 1f else 0f
        animator?.cancel()
        animator = ValueAnimator.ofFloat(focus, if (gain) 1f else 0f).apply {
            duration = 190
            interpolator = EASE
            addUpdateListener { focus = it.animatedValue as Float; invalidate() }
            start()
        }
    }
}

/** One app card. The view is larger than the card, to leave room for the glow and the name. */
class TileView(
    c: Context, private val cardW: Int, private val cardH: Int,
    fonts: Fonts, private val nameAlways: Boolean,
) : FocusView(c) {
    var art: Bitmap? = null
        set(v) {
            field = v
            colorPaint.shader = v?.let {
                BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply { setScale(cardW / it.width.toFloat(), cardH / it.height.toFloat()) })
                }
            }
            dimPaint.shader = colorPaint.shader
            invalidate()
        }
    var logo: Bitmap? = null
    var glyph: Drawable? = null
    var name = ""
        set(v) { field = v; contentDescription = v; invalidate() }
    var pinned = false
        set(v) { field = v; invalidate() }

    private val card = RectF(0f, 0f, cardW.toFloat(), cardH.toFloat())
    private val ringRect = RectF(-2f, -2f, cardW + 2f, cardH + 2f)
    private val fill = Paint(FILTERED)
    private val hair = Paint(FILTERED).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val ring = ringPaint(4f, cardW.toFloat(), cardH.toFloat())
    private val colorPaint = Paint(FILTERED)
    private val logoPaint = Paint(FILTERED)
    private val dimPaint = Paint(FILTERED).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
            setSaturation(.25f)
            postConcat(ColorMatrix().apply { setScale(.48f, .43f, .39f, 1f) })
        })
    }
    private val namePaint = textPaint(fonts, 500, if (nameAlways) 21f else 23f, COPPER_LIGHT)
        .apply { textAlign = Paint.Align.CENTER }
    private val glow = glowFor(cardW, cardH)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(cardW + 2 * PAD, cardH + PAD + BOTTOM)

    override fun onDraw(c: Canvas) {
        val on = focus
        val off = 1f - on
        c.translate(PAD.toFloat(), PAD.toFloat())
        if (on > 0f) {
            fill.alpha = (on * 255).toInt()
            c.drawBitmap(glow, (cardW - glow.width) / 2f, (cardH - glow.height) / 2f + GLOW_SHIFT, fill)
        }
        c.save()
        val s = 1f + (GROW - 1f) * on
        c.scale(s, s, cardW / 2f, cardH / 2f)

        fill.color = 0x0FFFFFFF
        c.drawRoundRect(card, R, R, fill)
        hair.color = COPPER_LIGHT; hair.alpha = (33 * off).toInt()
        c.drawRoundRect(card, R, R, hair)

        val g = glyph
        if (g != null) {
            fill.color = 0xFF2A2523.toInt(); fill.alpha = (on * 255).toInt()
            c.drawRoundRect(card, R, R, fill)
            val x = (cardW - g.intrinsicWidth) / 2; val y = (cardH - g.intrinsicHeight) / 2
            g.setBounds(x, y, x + g.intrinsicWidth, y + g.intrinsicHeight)
            g.draw(c)
        } else if (art != null) {
            val l = logo
            if (l != null) {
                logoPaint.alpha = (off * 255).toInt()
                c.drawBitmap(l, null, card, logoPaint)
            } else {
                c.drawRoundRect(card, R, R, dimPaint)
            }
            colorPaint.alpha = (on * 255).toInt()
            if (on > 0f) c.drawRoundRect(card, R, R, colorPaint)
        }
        if (on > 0f) {
            ring.alpha = (on * 255).toInt()
            c.drawRoundRect(ringRect, R + 2, R + 2, ring)
        }
        c.restore()

        if (nameAlways || on > 0f) {
            namePaint.color = if (on > .5f) COPPER_LIGHT else DIM
            namePaint.alpha = if (nameAlways) 255 else (on * 255).toInt()
            val y = cardH + if (nameAlways) 46f else 77f
            val text = android.text.TextUtils.ellipsize(
                name, android.text.TextPaint(namePaint), cardW + 60f, android.text.TextUtils.TruncateAt.END
            )
            c.drawText(text, 0, text.length, cardW / 2f, y, namePaint)
            if (pinned) {
                fill.color = COPPER
                c.drawCircle(cardW / 2f - namePaint.measureText(text, 0, text.length) / 2 - 15, y - 7, 4f, fill)
            }
        }
    }

    companion object {
        const val PAD = 60
        const val BOTTOM = 90
        const val GROW = 1.14f
        private const val R = 18f
        private const val GLOW_SHIFT = 12
        private val glows = HashMap<Int, Bitmap>()

        /** The slow parts of a dock card. Call it off the main thread before the first card is made. */
        fun prepare(fonts: Fonts, w: Int, h: Int) { glowFor(w, h); fonts.face(500, 23f); fonts.face(500, 21f) }

        // The blur is computed once per card size, never while animating.
        @Synchronized
        private fun glowFor(w: Int, h: Int) = glows.getOrPut(w * 10000 + h) {
            val gw = w + 2 * PAD; val gh = h + 2 * PAD
            Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b)
                val dx = w * (GROW - 1) / 2; val dy = h * (GROW - 1) / 2
                val rect = RectF(PAD - dx, PAD - dy, PAD + w + dx, PAD + h + dy)
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.color = 0xA0000000.toInt(); p.maskFilter = BlurMaskFilter(30f, BlurMaskFilter.Blur.NORMAL)
                c.drawRoundRect(RectF(rect).apply { offset(0f, 8f) }, R, R, p)
                p.color = COPPER; p.alpha = 105; p.maskFilter = BlurMaskFilter(34f, BlurMaskFilter.Blur.NORMAL)
                c.drawRoundRect(RectF(rect).apply { offset(0f, -GLOW_SHIFT.toFloat()) }, R, R, p)
            }.onGpu()
        }
    }
}

/** Round button or pill of the status row. */
class PillView(c: Context, private val fonts: Fonts, private val icon: Drawable?) : FocusView(c) {
    var text = ""
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    var level = 0
        set(v) { if (field != v) { field = v; invalidate() } }

    private val label = textPaint(fonts, 500, 21f, 0xFFD2D2D7.toInt())
    private val fill = Paint(FILTERED)
    private val hair = Paint(FILTERED).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x1AFFFFFF }
    private val arc = Paint(FILTERED).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.7f; strokeCap = Paint.Cap.ROUND
    }
    private var ring = ringPaint(3f, SIZE, SIZE)

    override fun onMeasure(w: Int, h: Int) {
        val inner = if (icon != null) SIZE else 20 + 28 + 13 + label.measureText(text) + 24
        setMeasuredDimension(inner.toInt() + 2 * M, SIZE.toInt() + 2 * M)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { ring = ringPaint(3f, w.toFloat(), h.toFloat()) }

    override fun onDraw(c: Canvas) {
        val s = 1f + .06f * focus
        c.scale(s, s, width / 2f, height / 2f)
        c.translate(M.toFloat(), M.toFloat())
        val w = width - 2f * M
        fill.color = 0x9E1C1C1F.toInt()
        c.drawRoundRect(0f, 0f, w, SIZE, 26f, 26f, fill)
        c.drawRoundRect(.5f, .5f, w - .5f, SIZE - .5f, 26f, 26f, hair)
        if (focus > 0f) {
            ring.alpha = (focus * 255).toInt()
            c.drawRoundRect(-.5f, -.5f, w + .5f, SIZE + .5f, 26.5f, 26.5f, ring)
        }
        if (icon != null) {
            icon.setBounds(11, 11, 41, 41)
            icon.draw(c)
            return
        }
        // Wi-Fi: a dot and three arcs, one per signal step.
        c.save(); c.translate(20f, 15f)
        fill.color = if (level >= 1) INK else OFF
        c.drawCircle(14f, 18.6f, 2.3f, fill)
        for ((n, radius) in floatArrayOf(6.4f, 12.1f, 17.7f).withIndex()) {
            arc.color = if (level >= n + 2) INK else OFF
            c.drawArc(14 - radius, 18.4f - radius, 14 + radius, 18.4f + radius, 226f, 88f, false, arc)
        }
        c.restore()
        c.drawText(text, 61f, 33.5f, label)
    }

    companion object {
        const val M = 10
        private const val SIZE = 52f
        private const val OFF = 0x3DFFFFFF
    }
}

/** Date, clock, weather and greeting. */
class LeadView(c: Context, fonts: Fonts) : View(c) {
    var date = ""
    var time = ""
    var name = ""
    var greeting = ""
    var weather: Weather? = null
    var weatherIcon: Drawable? = null
    /** 0 to 1: the greeting leaves and the clock steps back, to give a song its place. */
    var song = 0f
        set(v) { field = v; invalidate() }

    private val info = textPaint(fonts, 400, 26f, INK)
    private val limit = textPaint(fonts, 400, 24f, DIM)
    private val clock = textPaint(fonts, 200, 236f, INK, -.03f).apply {
        typeface = fonts.face(200, 236f, 87.5f) // a little narrower than normal: taller digits in the same place
        // Lit by the driver: brighter towards it.
        shader = LinearGradient(96f, 0f, 568f, 0f, intArrayOf(0xFFA9714C.toInt(), 0xFFDCAB86.toInt(), 0xFFFFF4EA.toInt()),
            floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP)
    }
    private val hello = textPaint(fonts, 350, 42f, INK, -.02f)
    private val who = textPaint(fonts, 350, 42f, COPPER_SOFT, -.02f)
    private val tick = Paint(FILTERED).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val box = Rect()

    fun refresh() {
        contentDescription = listOfNotNull(date, weather?.run { "$temp°, ${sky.text}, 최저 $low°, 최고 $high°" }, time, "$name, $greeting").joinToString(". ")
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        c.translate(0f, -TOP.toFloat())
        c.drawText(date, 97f, 296f, info)
        weather?.let { drawWeather(c, it, 97f + info.measureText(date) + 46) }

        val (hh, mm) = time.split(":").takeIf { it.size == 2 } ?: return
        c.save()
        c.translate(0f, -80f * song)
        (1f - .45f * song).let { c.scale(it, it, 97f, 518f) }
        clock.getTextBounds(hh, 0, hh.length, box)
        var x = 97f - box.left // the visible edge of the first digit, not its side space, lines up with the text
        c.drawText(hh, x, 518f, clock); x += clock.measureText(hh) + 3
        c.drawText(":", x, 500f, clock); x += clock.measureText(":") + 9
        c.drawText(mm, x, 518f, clock)
        c.restore()

        if (song >= .5f) return
        hello.alpha = (255 * (1f - 2 * song)).toInt(); who.alpha = hello.alpha
        c.drawText(name, 95f, 645f, who)
        c.drawText(", $greeting", 95f + who.measureText(name), 645f, hello)
    }

    /** Icon, temperature and sky, then a scale from today's low to its high with a needle at the temperature now. */
    private fun drawWeather(c: Canvas, w: Weather, left: Float) {
        weatherIcon?.apply { setBounds(left.toInt() - 6, 268, left.toInt() + 32, 306); draw(c) }
        val now = "${degrees(w.temp)}  ${w.sky.text}"
        c.drawText(now, left + 40, 296f, info)
        val low = left + 40 + info.measureText(now) + 40
        c.drawText(degrees(w.low), low, 296f, limit)
        val from = low + limit.measureText(degrees(w.low)) + 14
        c.drawText(degrees(w.high), from + SCALE + 14, 296f, limit)

        val part = ((w.temp - w.low) / (w.high - w.low).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        tick.strokeWidth = 2f
        for (i in 0..TICKS) {
            val at = i / TICKS.toFloat()
            if (abs(at - part) * SCALE < 4) continue // the needle is here
            tick.color = if (at < part) copper(at) else 0x38FFFFFF
            c.drawLine(from + SCALE * at, 283f, from + SCALE * at, 293f, tick)
        }
        tick.strokeWidth = 3f
        tick.color = 0xFFFFE3CB.toInt()
        c.drawLine(from + SCALE * part, 278f, from + SCALE * part, 298f, tick)
    }

    private fun degrees(t: Int) = "$t°".replace('-', '\u2212')

    companion object {
        const val TOP = 250 // where the view starts on the screen
        private const val SCALE = 108f
        private const val TICKS = 12
    }
}

/** The light travelling over the driver: pictures of neighbouring light positions, blended without a stop. */
class SweepView(c: Context) : View(c) {
    private val frames = arrayOfNulls<Bitmap>(COUNT)
    private val over = Paint()
    private var ready = 0 // pictures read so far, without a hole
    var startedAt = 0L
        private set

    fun add(i: Int, b: Bitmap) {
        frames[i] = b
        while (ready < COUNT && frames[ready] != null) ready++
        if (startedAt == 0L && ready >= 3) { startedAt = SystemClock.uptimeMillis(); invalidate() }
    }

    // Runs on the clock, not on an Animator: this TV plays every Animator at double speed.
    override fun onDraw(c: Canvas) {
        if (startedAt == 0L) return
        val passed = (drawingTime - startedAt).coerceIn(0, MS)
        val at = (PACE.getInterpolation(passed / MS.toFloat()) * (COUNT - 1)).coerceAtMost(ready - 1f)
        val i = at.toInt()
        for (old in 0 until i) drop(old) // give the memory back while playing
        over.alpha = ((passed / 260f).coerceAtMost(1f) * 255).toInt() // out of the dark
        c.drawBitmap(frames[i] ?: return, 0f, 0f, over)
        over.alpha = ((at - i) * over.alpha).toInt()
        if (over.alpha > 0) frames.getOrNull(i + 1)?.let { c.drawBitmap(it, 0f, 0f, over) }
        if (passed < MS) postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); for (i in 0 until COUNT) drop(i) }

    // Left to the garbage collector, all of them would go at once: in the first frames of the next light.
    private fun drop(i: Int) { frames[i]?.recycle(); frames[i] = null }

    companion object {
        const val LEFT = 420; const val W = 1500; const val H = 960 // all that is not black in the backgrounds
        const val COUNT = 12
        const val MS = 1500L
        private val PACE = PathInterpolator(.35f, .2f, .5f, 1f)
    }
}

/** The film after power-on. A video, so the TV's video chip does the work while the rest of the TV is still starting. */
class FilmView(c: Context, private val onEnd: (whole: Boolean) -> Unit) : TextureView(c), TextureView.SurfaceTextureListener {
    private val player = MediaPlayer()
    private var started = false
    private var ended = false
    private val late = Runnable { Log.w(TAG, "the film did not start or did not end in time"); finish() }

    init { surfaceTextureListener = this }

    /** Ended early, the picture is not the one that the sweep starts from: out of its way. */
    fun skip() {
        if (!ended && started) player.pause()
        animate().alpha(0f).setDuration(250)
        finish()
    }

    private fun finish(whole: Boolean = false) {
        if (ended) return
        ended = true
        removeCallbacks(late)
        onEnd(whole)
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
        postDelayed(late, START_LIMIT)
        try {
            resources.openRawResourceFd(R.raw.film).use { player.setDataSource(it) }
            player.setSurface(Surface(s))
            player.setOnErrorListener { _, what, extra -> Log.w(TAG, "film: error $what $extra"); finish(); true }
            player.setOnCompletionListener { finish(true) }
            player.setOnPreparedListener { if (!ended) { it.start(); started = true; removeCallbacks(late); postDelayed(late, it.duration + 2000L) } }
            player.prepareAsync()
        } catch (e: Exception) { // no film is no reason to have no home screen
            Log.w(TAG, "film", e)
            finish()
        }
    }

    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { ended = true; removeCallbacks(late); player.release(); return true }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = Unit
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit

    private companion object { const val TAG = "KefFilm"; const val START_LIMIT = 3000L }
}

/** The volume: a dial engraved around the right side of the driver, with the number beside it. */
class VolumeView(c: Context, fonts: Fonts) : View(c) {
    private var level = -1
    private var top = 100
    private var muted = false
    private var label = ""
    private var shown = 0f // follows the level, so that the needle glides and the number counts
    private var animator: ValueAnimator? = null
    private val box = Rect()

    private val number = textPaint(fonts, 200, 92f, INK, -.02f)
    private val small = textPaint(fonts, 500, 20f, COPPER)
    private val tick = Paint(FILTERED).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val ticks = List(TICKS + 1) { line(it / TICKS.toFloat(), 1.095, 1.15) }

    private fun line(part: Float, from: Double, to: Double): FloatArray {
        val a = driverPoint(from, -SPAN + 2 * SPAN * part); val b = driverPoint(to, -SPAN + 2 * SPAN * part)
        return floatArrayOf(a.first, a.second, b.first, b.second)
    }

    fun show(v: Volume) = show(v.level, v.top, v.muted, v.name)

    private fun show(level: Int, top: Int, muted: Boolean, label: String) {
        if (level == this.level && top == this.top && muted == this.muted && label == this.label) return
        val first = this.level < 0
        this.level = level; this.top = top; this.muted = muted; this.label = label
        contentDescription = if (muted) "$label, 음소거" else "$label, 음량 $level"
        animator?.cancel()
        animator = ValueAnimator.ofFloat(if (first) level.toFloat() else shown, level.toFloat()).apply {
            duration = 240
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        if (level < 0) return
        c.translate(-LEFT.toFloat(), -TOP.toFloat())
        val part = (shown / top).coerceIn(0f, 1f)
        tick.strokeWidth = 2.2f
        ticks.forEachIndexed { i, l ->
            val at = i / TICKS.toFloat()
            if (abs(at - part) * TICKS < .6f) return@forEachIndexed // the needle is here
            tick.color = if (at < part && !muted) copper(at) else 0x33FFFFFF
            c.drawLines(l, tick)
        }
        tick.strokeWidth = 3.5f
        tick.color = if (muted) DIM else 0xFFFFE3CB.toInt()
        c.drawLines(line(part, 1.075, 1.185), tick)

        number.color = if (muted) DIM else INK
        centered(c, "${counted(shown, level)}", 434f, number)
        centered(c, if (muted) "음소거" else label, 472f, small)
    }

    /** Centres the visible shape: digits have uneven space at their sides, which would look off at this size. */
    private fun centered(c: Canvas, s: String, y: Float, p: Paint) {
        p.getTextBounds(s, 0, s.length, box)
        c.drawText(s, 1768f - box.exactCenterX(), y, p)
    }

    companion object {
        const val LEFT = 1520; const val TOP = 130; const val W = 340; const val H = 630 // its place on the screen
        private const val TICKS = 50
        private const val SPAN = 38.0 // degrees up and down from the middle: clear of the status row and the dock
    }
}

/** The volume over other apps: the driver's cone, lit clockwise from the bottom as far as the volume goes. */
class UnitView(c: Context, fonts: Fonts) : View(c) {
    private var now: Volume? = null
    private var shown = 0f
    private var animator: ValueAnimator? = null
    private val box = Rect()
    private val on = BitmapFactory.decodeResource(c.resources, R.drawable.unit_on, UNSCALED)
    private val off = BitmapFactory.decodeResource(c.resources, R.drawable.unit_off, UNSCALED)
    private val mute = c.getDrawable(R.drawable.ic_mute)!!

    // Opaque: TCL's own box appears behind it when the speakers report a mute.
    private val body = Paint(FILTERED).apply { color = 0xFF0B0A0A.toInt(); setShadowLayer(40f, 0f, 11f, 0x8C000000.toInt()) }
    private val ring = Paint(FILTERED).apply {
        shader = LinearGradient(0f, CY - RIM, 0f, CY + RIM, intArrayOf(0xFF221E1B.toInt(), 0xFF110F0E.toInt(), 0xFF0B0A0A.toInt()), null, Shader.TileMode.CLAMP)
    }
    private val cone = Paint(FILTERED)
    private val mask = Paint(FILTERED).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val hub = Paint(FILTERED).apply {
        shader = RadialGradient(CX, CY - HUB * .3f, HUB * 1.3f, 0xFF1A1716.toInt(), 0xFF080707.toInt(), Shader.TileMode.CLAMP)
    }
    private val hair = Paint(FILTERED).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f }
    private val number = textPaint(fonts, 250, 48f, INK, -.03f)
    private val label = textPaint(fonts, 500, 17.5f, COPPER_SOFT, .06f).apply { textAlign = Paint.Align.CENTER }
    private val under = Path().apply { // along the bottom of the ring, from left to right
        val base = (CONE + RIM) / 2 + 6.2f // half a capital below the middle of the ring
        addArc(CX - base, CY - base, CX + base, CY + base, 180f, -180f)
    }

    fun show(v: Volume) {
        val first = now == null
        now = v
        contentDescription = if (v.muted) "${v.name}, 음소거" else "${v.name}, 음량 ${v.level}"
        animator?.cancel()
        animator = ValueAnimator.ofFloat(if (first) v.level.toFloat() else shown, v.level.toFloat()).apply {
            duration = 240
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val v = now ?: return
        c.drawCircle(CX, CY, RIM, body)
        c.drawCircle(CX, CY, RIM, ring)
        cone.shader = BitmapShader(off, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also(::place)
        c.drawCircle(CX, CY, CONE, cone)
        val part = (shown / v.top).coerceIn(0f, 1f)
        if (!v.muted && part > 0f) {
            c.saveLayer(CX - CONE, CY - CONE, CX + CONE, CY + CONE, null)
            cone.shader = BitmapShader(on, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also(::place)
            c.drawCircle(CX, CY, CONE, cone)
            val light = coneLight(part)
            mask.shader = SweepGradient(CX, CY, IntArray(5) { Color.argb(light.alpha[it], 0f, 0f, 0f) }, light.at)
            c.rotate(90f, CX, CY) // the gradient begins at three o'clock, the light at six
            c.drawRect(CX - CONE - 1, CY - CONE - 1, CX + CONE + 1, CY + CONE + 1, mask)
            c.restore()
        }
        c.drawCircle(CX, CY, HUB, hub)
        c.drawCircle(CX, CY, HUB, hair.apply { color = if (v.muted) 0x2EF0C39E else 0x80FFD6B4.toInt() })
        c.drawCircle(CX, CY, RIM - .6f, hair.apply { color = 0x38F0C39E })
        if (v.muted) {
            mute.setBounds((CX - 24).toInt(), (CY - 24).toInt(), (CX + 24).toInt(), (CY + 24).toInt()); mute.draw(c)
        } else {
            val s = "${counted(shown, v.level)}"
            number.getTextBounds(s, 0, s.length, box)
            c.drawText(s, CX - box.exactCenterX(), CY - box.exactCenterY(), number)
        }
        c.drawTextOnPath(v.name, under, 0f, 0f, label)
    }

    private fun place(s: Shader) = s.setLocalMatrix(Matrix().apply { setScale(2 * CONE / on.width, 2 * CONE / on.width); postTranslate(CX - CONE, CY - CONE) })

    companion object {
        const val W = 366; const val H = 400 // the driver with room for its shadow, at the right edge of the screen
        private const val CX = 190f // on screen (1744, 540): the driver hides TCL's box (x 1706 to 1838, y 494 to 586)
        private const val CY = 200f
        private const val CONE = 103f // leaves a ring for the speakers' name
        private const val RIM = 129.6f
        private const val HUB = 52.8f
        private val UNSCALED = BitmapFactory.Options().apply { inScaled = false }
    }
}
