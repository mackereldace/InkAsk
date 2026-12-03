package app.inkask.tablet

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPanReleaseTest {
    @Test fun slowingBeforeLiftDoesNotReverseThePage() {
        val tracker = DragReleaseVelocity(0L, Offset.Zero)
        tracker.sample(16L, Offset(0f, -160f))
        tracker.sample(32L, Offset(0f, -267f))
        tracker.sample(49L, Offset(0f, -269f))

        val velocity = tracker.panRelease(67L)
        assertEquals(0f, velocity.x, .001f)
        assertTrue(velocity.y in -63f..0f)
    }

    @Test fun aFastDiagonalSwipeKeepsItsVelocityOnBothAxes() {
        val tracker = DragReleaseVelocity(100L, Offset(120f, 250f))
        tracker.sample(108L, Offset(144f, 210f))
        tracker.sample(125L, Offset(195f, 125f))
        tracker.sample(132L, Offset(216f, 90f))

        assertEquals(Offset(3000f, -5000f), tracker.panRelease(132L))
        assertEquals(Offset(0f, 0f), tracker.panRelease(165L))
    }

    @Test fun liftingAfterARealDirectionChangeUsesThatDirection() {
        val tracker = DragReleaseVelocity(0L, Offset.Zero)
        tracker.sample(20L, Offset(-60f, 0f))
        tracker.sample(40L, Offset(20f, 0f))
        tracker.sample(52L, Offset(68f, 0f))

        assertEquals(Offset(4000f, 0f), tracker.panRelease(52L))
    }
}
