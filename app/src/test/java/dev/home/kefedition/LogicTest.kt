package dev.home.kefedition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LogicTest {
    private val g = Greetings("근호님", listOf(Slot(0, listOf("a", "b")), Slot(7, listOf("c")), Slot(21, listOf("d", "e"))), 9 until 21, listOf("w"))

    @Test fun greetingFollowsTheHour() {
        assertEquals(0, g.slotStart(6)); assertEquals(7, g.slotStart(20)); assertEquals(21, g.slotStart(23))
        repeat(20) { assertTrue(g.pick(23, true, null, Random(it)) in listOf("d", "e")) }
    }

    @Test fun greetingDoesNotRepeat() {
        repeat(20) { assertEquals("e", g.pick(22, false, "d", Random(it))) }
        assertEquals("c", g.pick(8, false, "c")) // the only line may repeat
    }

    @Test fun weekendLinesOnlyInWeekendHours() {
        val seen = (0 until 50).map { g.pick(10, true, null, Random(it)) }.toSet()
        assertEquals(setOf("c", "w"), seen)
        assertEquals("c", g.pick(10, false, null))
    }

    @Test fun songTitlesLoseTheirGuests() {
        assertEquals("Rewrite The Stars", shortTitle("Rewrite The Stars (with James Arthur & Anne-Marie)"))
        assertEquals("밤편지 - Remix", shortTitle("밤편지 [feat. 누구] - Remix"))
        assertEquals("Song (Without You)", shortTitle("Song (Without You)"))
        assertEquals("(with you)", shortTitle("(with you)")) // the whole title stays
    }

    @Test fun songTime() = assertEquals(listOf("0:00", "3:07", "1:02:03"), listOf(999L, 187_000L, 3_723_000L).map(::minutes))

    @Test fun coneFollowsTheBeatLoudOrQuiet() {
        for (loud in listOf(1f, .1f)) {
            val p = Pulse()
            fun after(level: Float): Float { p.hear(level); p.move(); return p.move() }
            val way = List(300) { after(if (it % 15 < 2) loud else loud * .3f) }.drop(150) // a beat twice a second
            assertTrue(way.maxOrNull()!! in .6f..1.4f); assertTrue(way.minOrNull()!! in -.4f..0f)
            assertEquals(0f, List(60) { after(0f) }.last(), .01f) // still when the sound stops
        }
    }

    @Test fun lightCoversTheDay() {
        assertEquals(listOf(Light.NIGHT, Light.MORNING, Light.DAY, Light.EVENING, Light.NIGHT), listOf(5, 6, 11, 18, 21).map(::lightFor))
    }

    @Test fun weatherCodes() {
        assertEquals(listOf(Sky.CLEAR, Sky.PARTLY, Sky.CLOUDY, Sky.RAIN, Sky.SNOW, Sky.THUNDER), listOf(0, 2, 3, 63, 75, 95).map(::skyOf))
    }

    @Test fun dialFollowsTheDriverPicture() { // measured in bg_night.png
        assertEquals(1678f, driverPoint(1.21, 0.0).first, 3f)
        assertEquals(1610f, driverPoint(1.035, 0.0).first, 4f)
        val top = driverPoint(1.185, 38.0); val bottom = driverPoint(1.185, -38.0)
        assertTrue(top.second > 130); assertTrue(bottom.second < 760)
    }

    private val w = 100
    private val h = 56
    private fun banner(ground: (Int, Int) -> Int, logo: Int) =
        IntArray(w * h) { val x = it % w; val y = it / w; if (x in 30..69 && y in 20..35) logo else ground(x, y) }
    private fun IntArray.alphaAt(x: Int, y: Int) = this[y * w + x] ushr 24

    @Test fun logoOnFlatGround() {
        for ((ground, logo) in listOf(-1 to 0xFFE50914.toInt(), 0xFFFF143C.toInt() to 0xFF000000.toInt())) {
            val out = copperLogo(banner({ _, _ -> ground }, logo), w, h)!!
            assertTrue(out.alphaAt(50, 28) > 200); assertEquals(0, out.alphaAt(15, 28))
        }
    }

    @Test fun whiteLogoOnGradient() {
        val out = copperLogo(banner({ x, y -> (0xFF shl 24) or ((y * 4) shl 8) or (x * 2) }, -1), w, h)!!
        assertTrue(out.alphaAt(50, 28) > 200); assertEquals(0, out.alphaAt(15, 28))
    }

    @Test fun colouredLogoOnGradient() {
        val out = copperLogo(banner({ x, _ -> (0xFF shl 24) or (60 + x) }, 0xFFF0A020.toInt()), w, h)!!
        assertTrue(out.alphaAt(50, 28) > 200); assertEquals(0, out.alphaAt(15, 28))
    }

    @Test fun logoOnTransparentGround() {
        assertNotNull(copperLogo(banner({ _, _ -> 0 }, 0xFF336699.toInt()), w, h))
    }

    @Test fun noLogoShapeGivesNull() {
        assertNull(copperLogo(IntArray(w * h) { 0xFF112233.toInt() }, w, h))
        val r = Random(1)
        assertNull(copperLogo(IntArray(w * h) { (0xFF shl 24) or (r.nextInt(0x80) shl 16) or r.nextInt(0x10000) }, w, h))
    }

    @Test fun coneLightGrowsAndClosesAtFullVolume() {
        for (n in 1..100) coneLight(n / 100f).run {
            assertTrue("stops in order at $n", (1..4).all { at[it] >= at[it - 1] } && at[4] == 1f)
            assertTrue("reaches $n", at[3] >= n / 100f - .001f)
        }
        assertTrue(coneLight(1f).alpha.all { it > .99f })
        assertEquals(0f, coneLight(.5f).alpha[0], 0f)
    }

    @Test fun volumeGoesToTheGoalStepByStep() {
        assertEquals(40, stepTo(38, 44)); assertEquals(36, stepTo(38, 30)); assertNull(stepTo(38, 38))
        assertEquals(0, stepTo(1, 0)); assertNull(stepTo(37, 38)) // an odd rest would swing to and fro
    }

    @Test fun volumeNumberCountsAtOnce() {
        assertEquals(listOf(39, 39, 40, 40), listOf(38f, 38.9f, 39f, 40f).map { counted(it, 40) })
        assertEquals(listOf(37, 37, 36, 36), listOf(38f, 37.1f, 37f, 36f).map { counted(it, 36) })
        assertEquals(0, counted(0f, 0))
    }
}
