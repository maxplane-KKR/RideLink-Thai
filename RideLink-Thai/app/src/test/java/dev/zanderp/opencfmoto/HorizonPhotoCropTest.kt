package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Test

class HorizonPhotoCropTest {
    @Test
    fun fillAndDragUseTheHorizonCanvas() {
        val initial = TftPhotoCrop()
        val centered = initial.frame(400, 400, true, 800f, 368f)
        assertEquals(TftPhotoCrop.Frame(0f, -216f, 800f, 800f), centered)
        val moved = initial.drag(0f, -216f, 400, 400, 800f, 368f)
        assertEquals(1f, moved.y, 0f)
        assertEquals(-432f, moved.frame(400, 400, true, 800f, 368f).top, 0f)
    }

    @Test
    fun fitKeepsTheEntireSquareImageVisible() {
        val frame = TftPhotoCrop().frame(400, 400, false, 800f, 368f)
        assertEquals(216f, frame.left, .001f)
        assertEquals(0f, frame.top, .001f)
        assertEquals(368f, frame.width, .001f)
        assertEquals(368f, frame.height, .001f)
    }
}
