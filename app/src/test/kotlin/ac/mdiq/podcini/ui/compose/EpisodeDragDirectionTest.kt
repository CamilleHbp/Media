package ac.mdiq.podcini.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeDragDirectionTest {
    @Test fun verticalAndDiagonalMotionPreferScrolling() {
        for (x in listOf(-30f, -12f, 0f, 12f, 30f)) {
            for (y in listOf(-20f, -10f, 10f, 20f)) {
                assertEquals(EpisodeDragDirection.Vertical, episodeDragDirection(x, y, 10f))
            }
        }
    }
    @Test fun minorHorizontalDriftDoesNotCaptureGesture() {
        assertEquals(EpisodeDragDirection.Pending, episodeDragDirection(15f, 4f, 10f))
        assertEquals(EpisodeDragDirection.Pending, episodeDragDirection(-15f, -4f, 10f))
    }
    @Test fun deliberateSwipesWorkInBothDirections() {
        assertEquals(EpisodeDragDirection.Horizontal, episodeDragDirection(24f, 3f, 10f))
        assertEquals(EpisodeDragDirection.Horizontal, episodeDragDirection(-24f, -3f, 10f))
    }
}
