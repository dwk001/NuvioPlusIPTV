package com.nuvio.tv

import org.junit.Assert.*
import org.junit.Test
import android.view.KeyEvent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE, sdk=[28])
class CanvasMotionTest {
    @Test fun repeatedOrClosePressesAreBurstsButChangingAxisIsNot() {
        val keys=BurstDetector()
        assertFalse(keys.press(true,1,0))
        assertTrue(keys.press(true,100,0))
        assertFalse(keys.press(false,130,0))
        assertTrue(keys.press(false,700,1))
        assertFalse(keys.press(false,900,0))
    }

    @Test fun cursorBoundsAndWrap() {
        assertEquals(-1,advanceCursor(0,1,0,false))
        assertEquals(0,advanceCursor(0,-1,20,false))
        assertEquals(19,advanceCursor(0,-1,20,true))
        assertEquals(0,advanceCursor(19,1,20,true))
        assertEquals(26974,advanceCursor(26974,1,26975,false))
    }

    private val landings = mutableListOf<Int>()
    private val view = CanvasViewport()
    private fun press(repeat:Int,up:Boolean=false) = view.handle(
        KeyEvent(0,0,if(up) KeyEvent.ACTION_UP else KeyEvent.ACTION_DOWN,
            KeyEvent.KEYCODE_DPAD_RIGHT,repeat),
        1,2,20,false,true,{true},{landings.add(it)}
    )

    @Test fun tapsPassThroughAndReleaseCommitsOnce() {
        assertFalse(press(0))
        assertTrue(press(1))
        assertTrue(press(2))
        assertTrue(landings.isEmpty())
        assertTrue(press(0,true))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(listOf(4),landings)
    }
    @Test fun lostReleaseCommitsAfterTimeout() {
        press(1)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        assertEquals(listOf(3),landings)
    }
    @Test fun disposalCancelsDelayedLanding() {
        press(1)
        view.cancel()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        assertTrue(landings.isEmpty())
    }
}
