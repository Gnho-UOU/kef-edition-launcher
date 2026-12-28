package dev.home.kefedition

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// Pure logic only: no Android imports, so the JVM tests can run it.

class Slot(val from: Int, val lines: List<String>)

class Greetings(
    val name: String,
    private val slots: List<Slot>,
    private val weekendHours: IntRange,
    private val weekend: List<String>,
) {
    fun slotStart(hour: Int) = slots.last { it.from <= hour }.from

    fun pick(hour: Int, isWeekend: Boolean, previous: String?, random: Random = Random): String {
        val lines = slots.last { it.from <= hour }.lines +
            if (isWeekend && hour in weekendHours) weekend else emptyList()
        return lines.filter { it != previous }.ifEmpty { lines }.random(random)
    }
}

enum class Light { MORNING, DAY, EVENING, NIGHT }

fun lightFor(hour: Int) = when (hour) {
    in 6..10 -> Light.MORNING
    in 11..17 -> Light.DAY
    in 18..20 -> Light.EVENING
    else -> Light.NIGHT
}

enum class Sky(val text: String) {
    CLEAR("맑음"), PARTLY("구름 조금"), CLOUDY("흐림"), FOG("안개"),
    DRIZZLE("이슬비"), RAIN("비"), SNOW("눈"), THUNDER("천둥번개")
}

/** WMO weather codes, as Open-Meteo returns them. */
fun skyOf(code: Int) = when (code) {
    0, 1 -> Sky.CLEAR
    2 -> Sky.PARTLY
    45, 48 -> Sky.FOG
    in 51..57 -> Sky.DRIZZLE
    in 61..67, in 80..82 -> Sky.RAIN
    in 71..77, 85, 86 -> Sky.SNOW
    in 95..99 -> Sky.THUNDER
    else -> Sky.CLOUDY
}

/**
 * Where a point on the front of the driver appears on the 1920x1080 screen, seen by the camera of mockup/driver.html.
 * The driver's own edge is at radius 1.035, the thin line around it at 1.21. Degrees run counter-clockwise from the right.
 */
fun driverPoint(radius: Double, degrees: Double, height: Double = .08): Pair<Float, Float> {
    val n = sqrt(.6 * .6 + .16 * .16 + 1)
    val dx = .6 / n; val dy = .16 / n; val dz = 1 / n // from the driver to the camera
    val flat = sqrt(dx * dx + dz * dz)
    val x = radius * cos(degrees * PI / 180) - 7 * dx
    val y = radius * sin(degrees * PI / 180) - 7 * dy
    val z = height - 7 * dz
    val scale = 7 / 2.78 * 1080 / -(x * dx + y * dy + z * dz)
    val right = (x * dz - z * dx) / flat
    val up = (y * flat * flat - dy * (x * dx + z * dz)) / flat
    return (1920 * .65 + right * scale).toFloat() to (1080 * .388 - up * scale).toFloat()
}

private val GUESTS = Regex("""\s*[(\[](with|feat\.?|ft\.?)\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

/** Without "(with ...)" and "(feat. ...)": the artist line already names them. */
fun shortTitle(s: String) = s.replace(GUESTS, "").trim().ifEmpty { s }

fun minutes(ms: Long) = (ms / 1000).let { s ->
    if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
}

/** The way of the cone: 1 is all the way out. A beat throws it out and it swings back past its rest, loud music or quiet. */
class Pulse {
    private var low = 0f
    private var high = 0f
    private var goal = 0f
    private var speed = 0f
    private var at = 0f

    /** Thirty times a second. */
    fun hear(level: Float) {
        low += (level - low) * if (level < low) .3f else .012f
        high += (level - high) * if (level > high) .4f else .012f
        val now = ((level - low) / (high - low).coerceAtLeast(.02f)).coerceIn(0f, 1f)
        goal = maxOf(now * now, goal * .45f)
    }

    /** Sixty times a second. */
    fun move(): Float {
        speed += (goal - at) * .16f - speed * .28f
        at += speed
        return at
    }
}

private fun step(a: Float, b: Float, v: Float): Float {
    val x = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return x * x * (3 - 2 * x)
}

/**
 * Finds the logo in an app banner and returns it as a copper picture on a transparent ground,
 * or null when the banner has no clean logo shape (a photo, for example).
 */
fun copperLogo(src: IntArray, w: Int, h: Int): IntArray? {
    fun a(i: Int) = src[i] ushr 24
    fun r(i: Int) = src[i] shr 16 and 255
    fun g(i: Int) = src[i] shr 8 and 255
    fun b(i: Int) = src[i] and 255

    val m = max(2, h * 6 / 100)
    val edge = ArrayList<Int>()
    for (x in m until w - m step 3) { edge += m * w + x; edge += (h - 1 - m) * w + x }
    for (y in m until h - m step 3) { edge += y * w + m; edge += y * w + w - 1 - m }
    fun median(f: (Int) -> Int) = edge.map(f).sorted()[edge.size / 2]
    val br = median(::r); val bg = median(::g); val bb = median(::b)
    fun dist(i: Int) = max(abs(r(i) - br), max(abs(g(i) - bg), abs(b(i) - bb)))

    val inside = { i: Int -> i % w in m until w - m && i / w in m until h - m }
    val clearEdge = edge.count { a(it) < 32 } > edge.size * 9 / 10
    val flatEdge = edge.count { dist(it) < 20 } > edge.size * 9 / 10
    val alpha: (Int) -> Float = when {
        clearEdge -> { i -> a(i) / 255f }
        flatEdge -> {
            var top = 0
            for (i in src.indices) if (inside(i)) top = max(top, dist(i))
            if (top < 40) return null
            { i -> step(.15f, .62f, dist(i) / top.toFloat()) }
        }
        // Coloured gradient: guess the ground at each point from the left and right ends of its row.
        else -> {
            val rel = IntArray(src.size) { i ->
                val row = i / w * w; val x = i % w
                fun off(c: (Int) -> Int) = abs(c(i) - (c(row + m) * (w - 1 - x) + c(row + w - 1 - m) * x) / (w - 1))
                if (inside(i)) max(off(::r), max(off(::g), off(::b))) else 0
            }
            val top = rel.max()
            if (top < 60 || rel.count { it < top * .2f } < src.size / 2) return null // a photo has no clean ground
            { i -> max(step(.62f, .92f, min(r(i), min(g(i), b(i))) / 255f), step(.32f, .66f, rel[i] / top.toFloat())) }
        }
    }

    var covered = 0f
    val out = IntArray(src.size) { i ->
        val v = if (inside(i)) alpha(i) else 0f
        covered += v
        val t = ((i % w) / w.toFloat() + (i / w) / h.toFloat()) / 2
        ((v * 232).toInt() shl 24) or ((246 - 62 * t).toInt() shl 16) or
            ((207 - 86 * t).toInt() shl 8) or (174 - 92 * t).toInt()
    }
    return out.takeIf { covered / src.size in .01f..0.5f }
}

class ConeLight(val at: FloatArray, val alpha: FloatArray)

/** The KEF speakers move by this much for each step the TV asks for. */
const val VOLUME_STEP = 2

/** From one step to the next: the TV waits 0.3 s for the speakers' answer. */
const val PACE = 350L

/** The next volume on the way from [level] to [goal], null once as near as steps can come. Only silence is worth a last short step. */
fun stepTo(level: Int, goal: Int): Int? {
    val way = goal - level
    return if (way == 0 || abs(way) < VOLUME_STEP && goal != 0) null else level + way.coerceIn(-VOLUME_STEP, VOLUME_STEP)
}

/**
 * Tells what the phone asks for from everything else that changes the volume. Android does not say who did it, but:
 * the speakers answer when the TV's step is over, at a time that can be reckoned, and are then a step or two from where they
 * were; and Spotify now and then writes back a volume it saw up to 1.4 s before, often right after a real request.
 */
class Requests(level: Int) {
    /** Where the speakers are, as far as known: not where an app has just wished them to be. */
    var real = level
        private set
    /** The volume last heard of. */
    var last = level
        private set
    /** Until then the TV is busy with a step. Another change would make it send one too many. */
    var busy = 0L
        private set
    private var lastAt = -NEVER
    private var before = level
    private var own = -1
    private var ownAt = -NEVER
    private val seen = HashMap<Int, Long>() // when: volumes which Spotify may write back
    private val wanted = HashMap<Int, Long>() // when: volumes the phone asked for
    private var wantedAt = -NEVER

    // The TV's step, as in Android's VolumeControlAction: it looks every 0.3 s, and ends when the last change is that long ago.
    private var up = false
    private var changedAt = -NEVER
    private var looksAt = -NEVER
    private fun over(): Long { var t = looksAt; while (t - changedAt < LOOK) t += LOOK; return t }
    private fun step(level: Int, at: Long) {
        val same = level > last == up
        if (at >= over() || !same) looksAt = at + LOOK else while (looksAt <= at) looksAt += LOOK
        up = level > last
        changedAt = at
        busy = over() + 50
    }

    /** Just before the launcher itself sets a volume. */
    fun sending(level: Int, at: Long) { own = level; ownAt = at; busy = at + PACE }

    /** Nothing moves any more. */
    fun settled(level: Int) { real = level; last = level }

    /** For each change of the volume: whether it is a new request. The [goal] is where the speakers are being led, by the [buttons] or for the phone. */
    fun asked(level: Int, at: Long, goal: Int?, buttons: Boolean): Boolean {
        if (level == last) return false
        val undone = level == before && at - lastAt < 100
        val sent = level == own && at - ownAt < 500
        val way = abs(level - real)
        val late = at - over()
        val far = goal != null && abs(goal - real) > VOLUME_STEP
        val answer = way % VOLUME_STEP == 0 && when {
            late in -25..40 -> way <= 4 * VOLUME_STEP
            buttons -> way <= 2 * VOLUME_STEP
            else -> way <= VOLUME_STEP && late in 0..(if (far) 1000 else 350) // some steps are made twice, or late
        }
        if (sent || !answer) step(level, at)
        before = last; last = level; lastAt = at
        if (sent || answer) {
            if (sent) own = -1 else busy = at
            real = level
            seen[level] = at
            return false
        }
        val old = at - (seen[level] ?: -NEVER) < 1500
        if (undone || old && at - wantedAt < 100) return false // no finger is that quick
        // A finger still moving, or back at a volume it chose before, means it, though the speakers have just passed there.
        val sure = !buttons && (at - wantedAt < 600 || at - (wanted[level] ?: -NEVER) < 5000)
        if (old && !sure) return false
        wanted[level] = at
        wantedAt = at
        return true
    }

    private companion object { const val NEVER = 1_000_000L; const val LOOK = 300L }
}

/** The number to show while the needle is at [shown] on its way to [goal]: one by one, the first already as the needle leaves. */
fun counted(shown: Float, goal: Int): Int =
    if (goal > shown) (floor(shown).toInt() + 1).coerceAtMost(goal) else (ceil(shown).toInt() - 1).coerceAtLeast(goal)

/** The light on the volume driver for a volume of 0 to 1, as stops around the circle, with a soft edge at both ends. */
fun coneLight(volume: Float): ConeLight {
    val soft = .055f
    val end = volume * (1 + soft) // so that the soft edge has passed the bottom at full volume
    val start = minOf(.035f, end / 2)
    val seam = ((end - 1) / soft).coerceIn(0f, 1f)
    val full = (end - soft).coerceIn(start, 1f)
    return ConeLight(floatArrayOf(0f, start, full, maxOf(full, minOf(end, 1f)), 1f), floatArrayOf(seam, 1f, 1f, seam, seam))
}
