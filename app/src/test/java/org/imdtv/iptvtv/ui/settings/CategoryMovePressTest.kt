package org.imdtv.iptvtv.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryMovePressTest {
    @Test fun shortArrowsMoveOnePlace() {
        val press = CategoryMovePress()
        for (direction in listOf(-1, 1)) {
            press.start(direction)
            assertEquals(CategoryMovePress.Move(direction, false), press.release(direction, 100))
        }
    }

    @Test fun holdingJumpsOnceEvenWithRepeats() {
        val press = CategoryMovePress()
        for (direction in listOf(-1, 1)) {
            press.start(direction)
            assertEquals(CategoryMovePress.Move(direction, true), press.hold(direction))
            repeat(20) { assertNull(press.hold(direction)) }
            assertNull(press.release(direction, 2000))
        }
    }

    @Test fun releaseAfterTimeoutStillJumpsIfTimerWasDelayed() {
        val press = CategoryMovePress()
        press.start(-1)
        assertEquals(CategoryMovePress.Move(-1, true), press.release(-1, 500))
        assertNull(press.hold(-1))
    }

    @Test fun canceledOrUnrelatedPressDoesNotMove() {
        val press = CategoryMovePress()
        press.start(-1)
        assertNull(press.release(1, 100))
        assertNull(press.release(-1, 100, canceled = true))
        press.start(1)
        press.reset()
        assertNull(press.hold(1))
        assertNull(press.release(1, 1000))
    }
}
