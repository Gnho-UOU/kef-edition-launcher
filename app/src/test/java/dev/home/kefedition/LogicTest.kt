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

    /** Changes as the TV logged them: ms, who (p = Spotify, s = speakers, l = launcher), volume. Returns the requests found. */
    private fun requests(from: Int, buttons: Boolean, log: String): List<Int> {
        val r = Requests(from)
        var goal: Int? = if (buttons) from else null
        return log.trim().split(Regex("\\s*,\\s*")).mapNotNull {
            val (at, who, level) = it.split(" ")
            if (who == "l") r.sending(level.toInt(), at.toLong() - 5)
            level.toInt().takeIf { v -> r.asked(v, at.toLong(), goal, buttons) }?.also { v -> goal = v }
        }
    }

    @Test fun phoneIsHeard() {
        // The user's own phone, 2026-12-29: twice Spotify took a request back at once (40 after 34, 42 after 37).
        assertEquals(listOf(44, 50, 44, 41, 37, 34, 31), requests(38, false, """8522 p 44, 8773 p 50, 9120 s 42, 16107 p 44, 16336 p 41,
            16639 s 42, 18241 p 37, 18545 s 40, 19088 p 34, 19099 p 40, 19403 s 38, 19551 s 40, 19897 p 31, 20201 s 38"""))
        assertEquals(listOf(41, 44, 47, 41, 37, 34), requests(38, false, """9625 p 41, 9929 s 40, 10308 p 44, 10615 s 42, 10705 p 47,
            11009 s 44, 12503 p 41, 12807 s 42, 13067 p 37, 13098 p 42, 13403 s 40, 13517 s 42, 13594 p 34, 13897 s 40"""))
    }

    @Test fun oldVolumesAreNoRequests() { // logged while only the buttons were used
        assertEquals(emptyList<Int>(), requests(36, true, """3647 l 38, 4057 l 40, 4617 l 42, 5066 p 40, 5117 l 42, 5459 s 40, 5517 l 42,
            6027 l 40, 6335 s 44, 6412 l 42, 6781 l 40, 7380 s 38, 7451 l 40"""))
        assertEquals(emptyList<Int>(), requests(36, true, "14591 l 38, 15243 p 36, 15254 p 38, 15559 s 36, 15654 l 38, 15975 s 40"))
    }

    @Test fun phoneMayGoBack() {
        // up to 47 and one press down again, when the speakers have just passed 44; a finger that turns round at 60
        assertEquals(listOf(44, 47, 44), requests(38, false, "1000 p 44, 1304 s 40, 1400 p 47, 1704 s 42, 1750 l 44, 2100 l 46, 2900 p 44"))
        assertEquals(listOf(60, 57, 42), requests(38, false, "1000 p 60, 1304 s 40, 1350 l 42, 1700 l 44, 1950 p 57, 2200 p 42"))
        assertEquals(listOf(60), requests(38, false, "1000 p 60, 1304 s 40, 1350 l 42, 1700 l 44, 2050 l 46, 2100 p 42")) // Spotify's old one
    }

    @Test fun lateVolumeRightAfterARequestIsOld() {
        assertEquals(listOf(46, 37), requests(38, false, "1000 p 46, 1304 s 40, 1350 l 42, 1700 l 44, 1900 p 37, 1950 p 42, 2254 s 44"))
    }

    @Test fun lateAnswerIsNoWindowForARequest() { // the TV, 2026-12-29: 24 was taken for the speakers' answer
        assertEquals(listOf(29, 30, 24), requests(26, false, "1000 p 29, 1600 s 28, 1840 s 30, 2290 p 24, 2594 s 28"))
    }

    @Test fun phoneIsHeardWhileTheLauncherLeads() {
        // 61 falls into the step for 46, so the speakers answer one look (0.3 s) later, as they did at 9120 above
        assertEquals(listOf(50, 61, 33), requests(38, false, """1000 p 50, 1304 s 40, 1350 l 42, 1700 l 44, 1800 p 42, 2050 l 46, 2100 p 61,
            2654 s 48, 2700 l 50, 2850 p 33, 3154 s 48"""))
    }

    @Test fun volumeNumberCountsAtOnce() {
        assertEquals(listOf(39, 39, 40, 40), listOf(38f, 38.9f, 39f, 40f).map { counted(it, 40) })
        assertEquals(listOf(37, 37, 36, 36), listOf(38f, 37.1f, 37f, 36f).map { counted(it, 36) })
        assertEquals(0, counted(0f, 0))
    }
}
