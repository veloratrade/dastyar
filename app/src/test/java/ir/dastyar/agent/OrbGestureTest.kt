package ir.dastyar.agent

import ir.dastyar.agent.OrbGesture.Action
import ir.dastyar.agent.OrbGesture.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbGestureTest {
    @Test fun toggle() {
        assertEquals(Size.MINI, OrbGesture.toggle(Size.BIG))
        assertEquals(Size.BIG, OrbGesture.toggle(Size.MINI))
        assertEquals(Size.BIG, OrbGesture.toggle(OrbGesture.toggle(Size.BIG)))
    }

    @Test fun slop() {
        assertFalse(OrbGesture.beyondSlop(3f, 4f, 8f))
        assertFalse(OrbGesture.beyondSlop(8f, 0f, 8f))
        assertTrue(OrbGesture.beyondSlop(6f, 6f, 8f))
    }

    @Test fun tapVsDrag() {
        assertEquals(Action.TAP, OrbGesture.decide(moved = false, longPressed = false, mini = true))
        assertEquals(Action.TAP, OrbGesture.decide(moved = false, longPressed = false, mini = false))
        assertEquals("no tap after drag", Action.DRAG, OrbGesture.decide(moved = true, longPressed = false, mini = true))
        assertEquals("big orb is not draggable", Action.NONE, OrbGesture.decide(moved = true, longPressed = false, mini = false))
        assertEquals("no tap after long press", Action.LONG_PRESS, OrbGesture.decide(moved = false, longPressed = true, mini = true))
    }

    @Test fun edgeSnap() {
        assertTrue(OrbGesture.snapLeft(300f, 0f, 1080))
        assertFalse(OrbGesture.snapLeft(700f, 0f, 1080))
        assertFalse("fling right wins", OrbGesture.snapLeft(400f, 3000f, 1080))
        assertTrue("fling left wins", OrbGesture.snapLeft(700f, -3000f, 1080))
        assertEquals(10 + 16, OrbGesture.edgeX(true, 1080, 160, 10, 20, 16))
        assertEquals(1080 - 20 - 16 - 160, OrbGesture.edgeX(false, 1080, 160, 10, 20, 16))
    }

    @Test fun safeInsetsY() {
        assertEquals(80 + 16, OrbGesture.clampY(-500, 160, 2400, 80, 120, 16))
        assertEquals(2400 - 120 - 16 - 160, OrbGesture.clampY(5000, 160, 2400, 80, 120, 16))
        assertEquals(1000, OrbGesture.clampY(1000, 160, 2400, 80, 120, 16))
        assertEquals(1000 + 240, OrbGesture.flingY(1000, 2000f, 160, 2400, 80, 120, 16))
        assertEquals(2400 - 120 - 16 - 160, OrbGesture.flingY(2000, 99999f, 160, 2400, 80, 120, 16))
    }
}
