package com.example.securelogin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class UnlockTest {
    /** 50 Hz samples: resting, then `airMs` weightless, then the catch spike, then resting. */
    private fun toss(airMs: Long): Boolean {
        val d = TossDetector()
        var t = 0L
        fun feed(g: Float, ms: Long): Boolean { var done = false; repeat((ms / 20).toInt()) { t += 20; done = d.onSample(g, t) || done }; return done }
        return feed(9.8f, 500) or feed(0.3f, airMs) or feed(15f, 40) or feed(9.8f, 500)
    }

    @Test fun zeroGravity() {
        assertTrue(toss(300))
        assertFalse("a quick jolt is not a toss", toss(60))
        assertFalse("never thrown", toss(0))
    }

    @Test fun upsideDownCode() {
        assertTrue(Unlock.codeOk("105", battery = 80, minute = 25))
        assertTrue("previous minute still counts", Unlock.codeOk("104", 80, 25))
        assertTrue("previous minute across the hour", Unlock.codeOk("139", 80, 0))
        assertFalse("two minutes old", Unlock.codeOk("103", 80, 25))
        assertFalse("from the future", Unlock.codeOk("106", 80, 25))
        assertFalse(Unlock.codeOk("", 80, 25))
    }

    @Test fun dog() {
        assertTrue(Unlock.isDog(listOf("Grass" to 0.9f, "Dog" to 0.8f)))
        assertFalse(Unlock.isDog(listOf("Cat" to 0.95f, "Dog" to 0.3f)))
    }

    /** Flashes SOS: each pulse = one bright reading, then back to room level. [pauseMs] = pause between S and O. */
    private fun flashSos(d: LightMorse, room: Float, bright: Float, start: Long, pauseMs: Long = 0): Boolean {
        var t = start
        var ok = false
        fun pulse(len: Long) { ok = d.onLux(bright, t) || ok; t += len; ok = d.onLux(room, t) || ok; t += 400 }
        repeat(3) { pulse(300) }
        t += pauseMs
        repeat(3) { pulse(1000) }
        repeat(3) { pulse(300) }
        return ok
    }

    @Test fun lightMorse() {
        assertTrue("dark room", LightMorse().let { it.onLux(20f, 0); flashSos(it, 20f, 400f, 100) })
        assertTrue("bright room, flash only 2× the room", LightMorse().let { it.onLux(600f, 0); flashSos(it, 600f, 1200f, 100) })
        assertTrue("a long pause between letters doesn't erase", LightMorse().let { it.onLux(300f, 0); flashSos(it, 300f, 900f, 100, pauseMs = 8000) })
        assertFalse("flash too weak for the room", LightMorse().let { it.onLux(600f, 0); flashSos(it, 600f, 700f, 100) })

        LightMorse().let {
            it.onLux(100f, 0); it.onLux(800f, 100); it.onLux(800f, 5000)   // someone turned the lights on
            assertTrue("adapts to the new room level", flashSos(it, 800f, 2000f, 6000))
        }
        LightMorse().let {
            it.onLux(100f, 0); it.onLux(500f, 100); it.onLux(100f, 140)     // 40 ms blip
            assertTrue("noise blips are ignored", it.pulses.isEmpty())
        }
        LightMorse().let { d ->
            d.onLux(100f, 0)
            var t = 100L
            fun p(len: Long): Boolean { d.onLux(500f, t); t += len; return d.onLux(100f, t).also { t += 400 } }
            repeat(3) { p(300) }
            p(1000)                                     // oops, one dash too early
            d.deleteLast()
            assertEquals("• • •", d.signal())
            var ok = false
            repeat(3) { ok = p(1000) || ok }
            repeat(3) { ok = p(300) || ok }
            assertTrue("backspace fixes a mistake", ok)
        }
    }

    @Test fun sos() {
        assertTrue(Unlock.isSos(listOf(300, 300, 300, 1000, 1000, 1000, 300, 300, 300)))
        assertFalse(Unlock.isSos(listOf(300, 300, 300, 300, 300, 300, 300, 300, 300)))
    }

    @Test fun pitch() {
        for (hz in listOf(220.0, 440.0)) {
            val s = ShortArray(4096) { (8000 * sin(2 * PI * hz * it / 44100)).toInt().toShort() }
            val got = Unlock.pitchHz(s, s.size, 44100)
            assertEquals(hz.toFloat(), got, hz.toFloat() * 0.02f)
            assertTrue(Unlock.isA(got))
        }
        assertEquals(0f, Unlock.pitchHz(ShortArray(4096), 4096, 44100))
        assertTrue(Unlock.isA(460f))
        assertFalse(Unlock.isA(500f))
        assertEquals("one wobble only costs one frame", 4, Unlock.humProgress(Unlock.humProgress(5, 600f), 600f) + 1)
    }

    @Test fun wink() {
        assertTrue(Unlock.isWink(0.05f, 0.95f))
        assertFalse(Unlock.isWink(0.05f, 0.05f)) // blink

        fun feed(d: WinkDetector, l: Float, r: Float, n: Int, yaw: Float = 0f) = (1..n).map { d.onFace(l, r, yaw) }.last()

        assertFalse("a wink right away (no open eyes first) must not pass", feed(WinkDetector(), 0.05f, 0.95f, 20))
        assertFalse("head turned away", WinkDetector().let { feed(it, 0.9f, 0.9f, 5, 30f); feed(it, 0.05f, 0.95f, 10, 30f) })
        WinkDetector().let {
            feed(it, 0.9f, 0.9f, 5)
            assertFalse("a 1-frame flicker is not a wink", feed(it, 0.05f, 0.95f, 1))
            assertTrue(feed(it, 0.05f, 0.95f, 3))
        }
    }
}
