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

    @Test fun repeatedRecognitionOfAnImageDoesNotManufactureANativeLayer() {
        val project = JSONObject().put("pages", JSONArray())
        fun scan(text: String) = JSONObject().put("page", 3).put("source", "ocr").put("status", "ready").put("text", text)
        val first = scan("扫描文字")
        project.useScannedPage(first, null)
        project.useScannedPage(scan("改进后的结果"), first)
        assertFalse(requireNotNull(project.pageRecord(3)).has("nativeTextLayer"))
        project.restoreNativePageText(3)
        assertEquals("改进后的结果", project.pageRecord(3)?.getString("text"))
    }

    @Test fun autoOcrAvoidsRecognizedPagesRestoredTextAndLowQualityReplacements() {
        fun page(text: String, source: String = "native") = JSONObject().put("page", 1)
            .put("source", source).put("status", "ready").put("text", text)
        val healthy = page("设 X 为完备的赋范空间")
        val number = page("150")
        val corrupted = page("试验\uFFFD\uFFFD\uE003")
        val recognized = page("定理 2.4.15 设 X 为赋范空间。", "ocr")
        assertFalse(healthy.needsLocalOcr())
        assertFalse(recognized.needsLocalOcr())
        assertFalse(healthy.acceptsAutomaticScan(recognized))
        assertFalse(number.acceptsAutomaticScan(page("100024", "ocr")))
        assertEquals(true, corrupted.acceptsAutomaticScan(recognized))
        assertEquals(true, number.acceptsAutomaticScan(recognized))
        val project = JSONObject().put("pages", JSONArray().put(number))
        project.useScannedPage(recognized, number)
        project.restoreNativePageText(1)
        assertFalse(project.pageRecord(1).needsLocalOcr())
        project.mergeNativePdfIndex(listOf(page("150").put("words", JSONArray().put(JSONObject().put("text","150")))))
        assertFalse(project.pageRecord(1).needsLocalOcr())
    }

    @Test fun selectedTextPreservesLinesAndChineseCharactersWithoutExtraSpaces() {
        fun token(text: String, index: Int) = JSONObject().put("text", text).put("line", index)
        assertEquals("定理2.4.15\nCauchy sequence", ocrSelectionText(listOf(token("定", 0), token("理", 0),
            token("2.4.15", 0), token("Cauchy", 1), token("sequence", 1))))
    }
}
