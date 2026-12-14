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

    @Test fun guideLoadsOnlyVisibleBlocksAndIgnoresStaleLayoutAfterJump() {
        assertEquals(4..15, com.nuvio.tv.livetv.ui.guideRowWindow(26975, 2, 1 to 3))
        assertEquals(24..35, com.nuvio.tv.livetv.ui.guideRowWindow(26975, 6, 1 to 3))
        assertEquals(0..2, com.nuvio.tv.livetv.ui.guideRowWindow(3, 99, 18 to 22))
        assertEquals(16..17, com.nuvio.tv.livetv.ui.guideRowWindow(18, 4, null))
        assertTrue(com.nuvio.tv.livetv.ui.guideRowWindow(0, 0, null).isEmpty())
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
    @Test fun longHoldClampsAtEdgeAndReversesWithoutIntermediateCommits() {
        repeat(120) { assertTrue(press(it + 1)) }
        assertTrue(view.handle(KeyEvent(0,0,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,1),
            -1,2,20,false,true,{true},{landings.add(it)}))
        assertTrue(landings.isEmpty())
        press(0,true)
        assertEquals(listOf(18),landings)
    }

    @Test fun disabledCursorCancelsPendingFocus() {
        press(1)
        assertFalse(view.handle(KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_RIGHT),
            1,2,20,false,false,{true},{landings.add(it)}))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertTrue(landings.isEmpty())
    }

    @Test fun constrainedTierExtendsQuietWindowAndRepeatRestartsIt() {
        val main = shadowOf(Looper.getMainLooper())
        val key = KeyEvent(0,0,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN,1)
        try {
            CanvasMotion.configure(true)
            CanvasMotion.observe(key)
            main.idleFor(Duration.ofMillis(220))
            assertTrue(CanvasMotion.rapid.value)
            CanvasMotion.observe(key)
            main.idleFor(Duration.ofMillis(150))
            assertTrue(CanvasMotion.rapid.value)
            main.idleFor(Duration.ofMillis(151))
            assertFalse(CanvasMotion.rapid.value)
            CanvasMotion.configure(false)
            CanvasMotion.observe(key)
            main.idleFor(Duration.ofMillis(201))
            assertFalse(CanvasMotion.rapid.value)
        } finally {
            CanvasMotion.configure(false)
            main.idleFor(Duration.ofMillis(500))
        }
    }

    @Test fun narrowSportsViewportIncludesCurrentSelectionAndOnlyVisibleLabels() {
        val seen = mutableListOf<Int>()
        view.games(android.graphics.Canvas(), 160f, 90f, 45, 50, 220f,
            { seen.add(it); "Game" }, { "Today" })
        assertEquals(listOf(45), seen)
    }

    private val opened = mutableListOf<Int>()

    private fun tap(time: Long, step: Int, start: Int = 3, enabled: Boolean = true): Boolean {
        val code = when (step) {
            1 -> KeyEvent.KEYCODE_DPAD_RIGHT
            -1 -> KeyEvent.KEYCODE_DPAD_LEFT
            else -> KeyEvent.KEYCODE_DPAD_CENTER
        }
        fun send(action: Int) = view.navigate(KeyEvent(time, time, action, code, 0),
            step, start, 20, false, enabled, { true }, { opened.add(it) }, { landings.add(it) })
        val handled = send(KeyEvent.ACTION_DOWN)
        assertEquals(handled, send(KeyEvent.ACTION_UP))
        return handled
    }

    @Test fun landingPreparationIsBoundedByScreenMemoryAndListEnd() {
        assertEquals(7..10, landingRange(7, 50, 960, 240, false))
        assertEquals(7..8, landingRange(7, 50, 960, 240, true))
        assertEquals(7..7, landingRange(7, 8, 960, 240, false))
        assertTrue(landingRange(8, 8, 960, 240, false).isEmpty())
        assertTrue(landingRange(0, 8, 960, 0, false).isEmpty())
    }

    @Test fun immediateRowDrawsFirstPressAndCommitsOnlyFinalSelection() {
        val row = CanvasViewport(immediate = true)
        fun move(time: Long, step: Int): Boolean {
            val code = if (step > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            return row.navigate(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0),
                step, 0, 20, false, true, { true }, { opened.add(it) }, { landings.add(it) })
        }
        assertFalse(move(10, -1))
        assertTrue(move(200, 1))
        assertTrue(move(295, 1))
        assertTrue(move(390, -1))
        assertTrue(landings.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(151))
        assertEquals(listOf(1), landings)
    }

    @Test fun immediateRowSelectsFirstDestinationBeforeFocusMoves() {
        val row = CanvasViewport(immediate = true)
        fun key(code: Int, action: Int, step: Int) = row.navigate(
            KeyEvent(100, 100, action, code, 0), step, 4, 20, false, true,
            { true }, { opened.add(it) }, { landings.add(it) })
        for (action in 0..1) assertTrue(key(KeyEvent.KEYCODE_DPAD_LEFT, action, -1))
        for (action in 0..1) assertTrue(key(KeyEvent.KEYCODE_DPAD_CENTER, action, 0))
        assertEquals(listOf(3), opened)
        assertEquals(opened, landings)
    }

    @Test fun isolatedTapsStayNativeAndBurstsCommitOnlyOnce() {
        assertFalse(tap(100, 1))
        assertFalse(tap(400, 1))
        assertTrue(tap(490, 1))
        assertTrue(tap(580, 1))
        assertTrue(tap(675, -1))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(149))
        assertTrue(landings.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2))
        assertEquals(listOf(4), landings)
        assertFalse(tap(990, 1))
    }

    @Test fun okDuringBurstOpensVisibleTargetOnce() {
        tap(100, 1)
        tap(180, 1)
        tap(260, 1)
        assertTrue(tap(300, 0))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(listOf(5), opened)
        assertEquals(opened, landings)
    }

    @Test fun disabledOrDisposedListDoesNotLandOrActivateLater() {
        tap(10, 1)
        tap(70, 1)
        assertFalse(tap(120, 0, enabled = false))
        assertFalse(tap(150, 1))
        tap(190, 1)
        view.cancel()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertTrue(landings.isEmpty())
        assertTrue(opened.isEmpty())
    }

    @Test fun tapsAtBoundaryCanLeaveTheList() {
        assertFalse(tap(10, -1, 0))
        assertFalse(tap(80, -1, 0))
        assertTrue(landings.isEmpty())
    }

    @Test fun disposalCancelsDelayedLanding() {
        press(1)
        view.cancel()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        assertTrue(landings.isEmpty())
    }
}
