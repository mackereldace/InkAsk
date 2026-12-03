package app.inkask.tablet

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfFlingCarryTest {
    private fun carry() = PdfFlingCarry(Offset(0f, -2000f), 0L, Offset.Zero, 350f, 6f)

    private fun quickSwipe() = carry().apply {
        track(16L, Offset(0f, -32f))
        track(32L, Offset(0f, -64f))
        track(48L, Offset(0f, -96f))
    }

    @Test fun aQuickSwipeContinuesSameDirectionMomentum() {
        assertEquals(Offset(0f, -2900f), quickSwipe().release(55L, Offset(0f, -2000f)))
    }

    @Test fun aSlowSwipeKeepsItsOwnSpeedAndModerateSpeedsBlendInGradually() {
        val slow = quickSwipe().release(55L, Offset(0f, -400f))
        val moderate = quickSwipe().release(55L, Offset(0f, -1200f))
        assertEquals(Offset(0f, -400f), slow)
        assertTrue(moderate.y in -1310f..-1201f)
    }

    @Test fun reversingOrTurningAcrossTheOldDirectionDoesNotBoost() {
        assertEquals(Offset(0f, 2300f), quickSwipe().release(55L, Offset(0f, 2300f)))
        assertEquals(Offset(2400f, 0f), quickSwipe().release(55L, Offset(2400f, 0f)))

        val changesDirection = quickSwipe().apply {
            track(58L, Offset(0f, -77f))
            track(68L, Offset(0f, -112f))
        }
        assertEquals(Offset(0f, -2400f), changesDirection.release(74L, Offset(0f, -2400f)))
    }

    @Test fun aPauseClearsOldMomentumEvenIfTheDragThenSpeedsUp() {
        assertEquals(Offset.Zero, quickSwipe().release(150L, Offset.Zero))
        val afterHold = carry().apply {
            track(85L, Offset(0f, -30f))
            track(105L, Offset(0f, -85f))
        }
        assertEquals(Offset(0f, -2200f), afterHold.release(110L, Offset(0f, -2200f)))
    }

    @Test fun theCarryDecaysAndDoesNotPullTheDragOffItsNewDirection() {
        val later = quickSwipe().apply {
            for (time in 64L..176L step 16) track(time, Offset(0f, -2f * time))
        }
        val reduced = later.release(180L, Offset(0f, -2000f))
        assertTrue(reduced.y in -2500f..-2001f)

        val newDirection = Offset(900f, -2000f)
        val diagonal = quickSwipe().release(55L, newDirection)
        assertTrue(diagonal.getDistance() > newDirection.getDistance())
        assertEquals(newDirection.x / newDirection.y, diagonal.x / diagonal.y, .001f)
    }

    @Test fun aStationaryOrBlockedAxisCannotInvalidateTheMovingAxis() {
        assertEquals(Offset(0f, -1900f),
            pdfFlingVelocityOnMovedAxes(Offset(Float.NaN, -1900f), Offset(0f, -24f)))
        assertEquals(Offset(1650f, 0f),
            pdfFlingVelocityOnMovedAxes(Offset(1650f, 2000f), Offset(25f, 0f)))
    }
}
