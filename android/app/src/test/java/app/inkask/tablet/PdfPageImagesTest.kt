package app.inkask.tablet

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfPageImagesTest {
    @Test fun previewsFavorTheScrollDirection() {
        assertEquals(listOf(13, 9, 14, 8, 15, 16, 17, 18), nearbyPreviewPages(10..12, 40, forward = true))
        assertEquals(listOf(9, 13, 8, 14, 7, 6, 5, 4), nearbyPreviewPages(10..12, 40, forward = false))
    }

    @Test fun previewsStayInsideTheDocument() {
        assertEquals(listOf(3, 2, 1), nearbyPreviewPages(4..4, 4, forward = false))
        assertEquals(listOf(2, 3), nearbyPreviewPages(1..1, 3, forward = true))
        assertEquals(emptyList<Int>(), nearbyPreviewPages(1..1, 1, forward = true))
    }
}
