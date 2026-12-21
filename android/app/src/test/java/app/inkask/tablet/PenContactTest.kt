package app.inkask.tablet

import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.input.pointer.PointerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PenContactTest {
    private val screen = InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_TOUCHSCREEN
    private val pen = screen or InputDevice.SOURCE_STYLUS

    @Test fun touchOnlyDeviceCannotStartInkEvenIfEventClaimsStylus() {
        assertFalse(penCapable(screen, InputDevice.SOURCE_TOUCHSCREEN))
        assertFalse(penCapable(screen, InputDevice.SOURCE_STYLUS))
        assertFalse(penCapable(InputDevice.SOURCE_TOUCHPAD, InputDevice.SOURCE_MOUSE))
    }

    @Test fun registeredAndVirtualPensCanDraw() {
        assertTrue(penCapable(pen, InputDevice.SOURCE_TOUCHSCREEN))
        assertTrue(penCapable(pen or InputDevice.SOURCE_JOYSTICK, pen))
        assertTrue(penCapable(InputDevice.SOURCE_BLUETOOTH_STYLUS, screen))
        assertTrue(penCapable(null, InputDevice.SOURCE_STYLUS))
        assertFalse(penCapable(null, InputDevice.SOURCE_TOUCHSCREEN))
    }

    @Test fun fingerOnCombinedDigitizerNeverCountsAsThePen() {
        assertTrue(penCapable(pen, pen))
        assertFalse(matchesPenTool(PointerType.Touch, MotionEvent.TOOL_TYPE_FINGER))
        assertFalse(matchesPenTool(PointerType.Touch, MotionEvent.TOOL_TYPE_STYLUS))
        assertFalse(matchesPenTool(PointerType.Stylus, MotionEvent.TOOL_TYPE_FINGER))
        assertFalse(matchesPenTool(PointerType.Eraser, MotionEvent.TOOL_TYPE_STYLUS))
        assertTrue(matchesPenTool(PointerType.Eraser, MotionEvent.TOOL_TYPE_ERASER))
        assertTrue(matchesPenTool(PointerType.Stylus, MotionEvent.TOOL_TYPE_STYLUS))
    }

    @Test fun canceledActionsAndUnmatchedUpsDoNotSaveInk() {
        assertFalse(validPenSample(MotionEvent.ACTION_CANCEL, true, false, false))
        assertFalse(validPenSample(MotionEvent.ACTION_UP, true, false, true))
        assertFalse(validPenSample(MotionEvent.ACTION_POINTER_UP, true, false, true))
        assertFalse(validPenSample(MotionEvent.ACTION_UP, false, false, false))
        assertFalse(validPenSample(MotionEvent.ACTION_MOVE, true, false, false))
        assertFalse(validPenSample(MotionEvent.ACTION_HOVER_MOVE, true, true, false))
    }

    @Test fun liftingOrRejectingAPalmDoesNotFinishThePen() {
        for (canceled in listOf(true, false)) {
            assertTrue(validPenSample(MotionEvent.ACTION_POINTER_UP, false, true, canceled))
            assertFalse(validPenSample(MotionEvent.ACTION_POINTER_UP, false, false, canceled))
        }
        assertTrue(validPenSample(MotionEvent.ACTION_MOVE, true, true, false))
        assertTrue(validPenSample(MotionEvent.ACTION_POINTER_UP, true, false, false))
    }

    @Test fun singleLightPenTapIsStillADot() {
        assertTrue(validPenSample(MotionEvent.ACTION_DOWN, true, true, false))
        assertTrue(validPenSample(MotionEvent.ACTION_UP, true, false, false))
        val draft = PdfInkDraft(1, PdfInkTool.Pen, InkBrush())
        draft.sample(InkPoint(androidx.compose.ui.geometry.Offset(.5f, .5f), .001f))
        val edit = draft.finish() as PdfInkEdit.Add
        assertEquals(1, edit.stroke.points.size)
        assertEquals(.001f, edit.stroke.points.single().pressure, 0f)
    }
}
