package app.inkask.tablet

import androidx.compose.ui.geometry.Offset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfInkTest {
    @Test fun penCoordinatesStayOnTheOriginalPaperWhenItRotates() {
        val onPaper = Offset(.18f, .72f)
        for (rotation in listOf(0, 90, 180, 270)) {
            val restored = inkOnPaper(inkOnDisplay(onPaper, rotation), rotation)
            assertEquals(onPaper.x, restored.x, .0001f)
            assertEquals(onPaper.y, restored.y, .0001f)
        }
    }

    @Test fun eraserHitsTheLineBetweenSamplesAndRespectsPageAspectRatio() {
        val stroke = listOf(InkPoint(Offset(.2f, .5f), .5f), InkPoint(Offset(.8f, .5f), .5f))
        assertTrue(inkHits(stroke, Offset(.5f, .505f), PageSize(595, 842), 6f))
        assertFalse(inkHits(stroke, Offset(.5f, .52f), PageSize(595, 842), 6f))
    }

    @Test fun aStrokeIsSavedOnceAndErasingItPreservesOtherPages() {
        val project = JSONObject()
        val stroke = InkStroke("s1", listOf(InkPoint(Offset(.2f, .6f), .7f)))
        repeat(2) { project.applyInkEdit(PdfInkEdit.Add(1, stroke)) }
        project.applyInkEdit(PdfInkEdit.Add(2, stroke.copy(id = "s2")))
        assertEquals(listOf(stroke), JSONObject(project.toString()).optJSONObject("ink").inkPages(2)[1])
        project.applyInkEdit(PdfInkEdit.Erase(1, setOf("s1")))
        assertEquals(setOf(2), project.optJSONObject("ink").inkPages(2).keys)
        project.applyInkEdit(PdfInkEdit.Erase(2, setOf("s2")))
        assertFalse(project.has("ink"))
    }

    @Test fun oldInkKeepsDefaultBlueAndNewMarkersPersistTheirBrush() {
        val old = JSONObject("""{"1":[{"id":"legacy","points":[[0.2,0.3,0.5]]}]}""")
        val legacy = old.inkPages(1).getValue(1).single()
        assertEquals(InkBrush(), legacy.brush)
        val brush = InkBrush(InkTone.Green, InkWidth.Fine, marker = true, pressure = false)
        val marker = legacy.copy(id = "highlight", brush = brush)
        val project = JSONObject().put("ink", old)
        project.applyInkEdit(PdfInkEdit.Add(1, marker))
        assertEquals(listOf(legacy, marker), JSONObject(project.toString()).getJSONObject("ink").inkPages(1)[1])
    }

    @Test fun oneEraserGestureRestoresOrderAndRedoStopsAfterDrawingSomethingNew() {
        val journal = InkJournal()
        val project = JSONObject()
        val original = (1..4).map { InkStroke("s$it", listOf(InkPoint(Offset(.2f, .6f), .7f))) }
        for (stroke in original) project.applyInkEdit(PdfInkEdit.Add(1, stroke))
        val erase = PdfInkEdit.Erase(1, setOf("s1", "s3", "s4"))
        journal.record(erase, original)
        project.applyInkEdit(erase)
        val left = original.afterInkEdit(erase)
        assertEquals(listOf(original[1]), left)
        val undo = requireNotNull(journal.undo())
        assertEquals(original, left.afterInkEdit(undo))
        project.applyInkEdit(undo)
        assertEquals(original, project.optJSONObject("ink").inkPages(1)[1])
        assertFalse(journal.canUndo)
        assertEquals(erase, journal.redo())
        assertEquals(undo, journal.undo())
        journal.record(PdfInkEdit.Add(2, original[1]), emptyList())
        assertFalse(journal.canRedo)
        assertEquals(2, journal.undo()?.page)
    }

    @Test fun aFastEraserSweepHitsCrossedInkAndDotsButNotParallelLines() {
        val size = PageSize(600, 900)
        val line = listOf(InkPoint(Offset(.1f, .4f), .6f), InkPoint(Offset(.9f, .4f), .6f))
        val dot = listOf(InkPoint(Offset(.5f, .5f), .5f))
        assertTrue(inkHits(line, Offset(.8f, .8f), size, 3f, Offset(.2f, .2f)))
        assertTrue(inkHits(dot, Offset(.8f, .8f), size, 3f, Offset(.2f, .2f)))
        assertFalse(inkHits(line, Offset(.1f, .42f), size, 3f, Offset(.9f, .42f)))
        assertFalse(inkHits(line, Offset(.95f, .5f), size, 3f, Offset(.95f, .2f)))
    }
}
