package app.inkask.tablet

import androidx.compose.ui.geometry.Offset
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReaderPageToolsTest {
    @Test fun repeatedScanKeepsTheOriginalTextAndCanRestoreIt() {
        val original = JSONObject().put("page", 1).put("text", "native")
            .put("source", "native").put("status", "ready")
        val project = JSONObject().put("pages", JSONArray().put(original))
        fun scan(text: String, status: String) = JSONObject().put("page", 1).put("text", text)
            .put("source", "ocr").put("status", status)
        fun active() = project.getJSONArray("pages").getJSONObject(0)

        project.useScannedPage(scan("first OCR", "ready"), null)
        project.useScannedPage(scan("second OCR", "ready"), null)
        project.useScannedPage(scan("", "empty"), null)
        assertEquals("second OCR", active().getString("text"))
        assertEquals("native", active().getJSONObject("nativeTextLayer").getString("text"))
        project.restoreNativePageText(1)
        assertEquals("native", active().getString("text"))
        assertFalse(active().has("nativeTextLayer"))
    }

    @Test fun pageNumberPlacementRoundTripsAndRemainsIndependentPerPage() {
        val project = JSONObject()
        val pinned = Offset(.29f, .62f)
        project.savePageNumberPosition(3, pinned)
        val reopened = JSONObject(project.toString())
        assertEquals(pinned, reopened.pageNumberPosition(3))
        assertEquals(DefaultPdfPageNumberPosition, reopened.pageNumberPosition(2))
    }
}
