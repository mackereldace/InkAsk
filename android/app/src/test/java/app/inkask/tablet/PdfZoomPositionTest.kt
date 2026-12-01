package app.inkask.tablet

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfZoomPositionTest {
    private val horizontalPadding = PdfScrollPadding(40, 40)

    @Test fun firstPageCanMoveRightOfTheNormalLeadingPadding() {
        val position = pdfZoomPosition(660.4f, 2560, horizontalPadding, 0f, null)

        assertEquals(660, position.padding.leading)
        assertEquals(0, position.offset)
    }

    @Test fun preservesTheOriginAtTheEndOfTheDocument() {
        val position = pdfZoomPosition(388f, 2560, horizontalPadding, null, 1420f)

        assertEquals(752, position.padding.trailing)
        assertEquals(388, position.padding.leading - position.offset)
    }

    @Test fun keepsNormalPaddingWhenTheAnchorIsInsideTheDocument() {
        val position = pdfZoomPosition(460f, 2560, horizontalPadding, 900f, 2500f)

        assertEquals(horizontalPadding, position.padding)
        assertEquals(460, position.padding.leading - position.offset)
    }

    @Test fun smallPaperCanMoveOffCenterButKeepsAnEdgeVisible() {
        assertEquals(530f, pdfCrossPanLimit(1_000, 120f, 72f), .001f)
        val limit = pdfCrossPanLimit(1_000, 300f, 72f)
        assertEquals(578f, limit, .001f)
        assertEquals(72f, 1_000f - ((1_000f - 300f) / 2f + limit), .001f)
    }

    @Test fun oversizedPaperAndViewportBothHaveAVisibleOverlapAtTheLimit() {
        assertEquals(902f, pdfCrossPanLimit(400, 1_548f, 72f), .001f)
        assertEquals(250f, pdfCrossPanLimit(80, 460f, 72f), .001f)
        assertEquals(0f, pdfCrossPanLimit(0, 350f, 72f), .001f)
    }
}
