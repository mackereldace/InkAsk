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
}
