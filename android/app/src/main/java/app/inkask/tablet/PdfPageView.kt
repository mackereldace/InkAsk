package app.inkask.tablet

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.roundToInt

internal data class PageNote(val number: Int, val note: JSONObject, val anchor: JSONObject)

@Composable
internal fun PdfPageView(pdf: NativePdf, images: PdfPageImages, page: Int, width: Dp, rotation: Int,
                         notes: List<PageNote>, located: PdfRange?,
                         layouts: MutableMap<Int, PdfPageLayout>, handles: List<PdfHandle>,
                         horizontal: Boolean, across: Float, crossSize: Int, visiblePaper: Float,
                         strokes: List<InkStroke>, ink: PdfInkSession,
                         pageNumber: Offset?, onPageNumberBounds: (Rect?) -> Unit,
                         onMovePageNumber: (Offset) -> Unit, onNote: (String) -> Unit) {
    val frame = images.frame(page, rotation)
    val ready = frame.size != null
    val pageInfo by produceState<PdfPageInfo?>(null, pdf, page, ready) {
        if (ready) value = withContext(Dispatchers.IO) { runCatching { pdf.pageInfo(page) }.getOrNull() }
    }
    val pageSize = pageInfo?.size ?: frame.size ?: PageSize(595, 842)
    val links = pageInfo?.links.orEmpty()
    val rotated = pageSize.rotated(rotation)
    val height = width * (rotated.height.toFloat() / rotated.width)
    var layout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    SideEffect {
        val coordinates = layout
        if (coordinates != null && (pageInfo != null || ready)) layouts[page] = PdfPageLayout(coordinates, pageSize, rotation, links, ready)
    }
    DisposableEffect(layouts, page) {
        onDispose {
            if (layouts[page]?.coordinates === layout) layouts.remove(page)
        }
    }

    Box(Modifier.offset {
        val extent = (if (horizontal) height else width).roundToPx().toFloat()
        val limit = pdfCrossPanLimit(crossSize, extent, visiblePaper)
        val offset = across.coerceIn(-limit, limit).roundToInt()
        if (horizontal) IntOffset(0, offset) else IntOffset(offset, 0)
    }.requiredSize(width, height).background(if (frame.bitmap == null) Bar else Color.White)
        .onGloballyPositioned {
            layout = it
            layouts[page] = PdfPageLayout(it, pageSize, rotation, links, ready)
        }.semantics { contentDescription = "PDF 第 $page 页" }) {
        val bitmap = frame.bitmap
        if (bitmap != null) {
            Image(remember(bitmap) { bitmap.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        } else {
            Text(
                if (frame.failed) "第 $page 页无法渲染" else "第 $page 页 · 正在加载",
                Modifier.align(Alignment.Center), color = Muted, fontSize = 12.sp,
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val matrix = rotationMatrix(pageSize, rotation)
            matrix.postScale(size.width / rotated.width, size.height / rotated.height)
            fun mark(box: RectF, color: Color) {
                val mapped = RectF(box)
                matrix.mapRect(mapped)
                drawRect(color, Offset(mapped.left, mapped.top), Size(mapped.width(), mapped.height()))
            }
            notes.forEach { item -> runCatching { item.anchor.pdfRange(pageSize) }.getOrNull()?.boxes
                ?.forEach { mark(it, Color(0x4497BF46)) } }
            located?.takeIf { it.page == page }?.boxes?.forEach { mark(it, Color(0x70A3C85E)) }
            handles.filter { it.page == page }.forEach { handle ->
                val mapped = floatArrayOf(handle.point.x, handle.point.y)
                matrix.mapPoints(mapped)
                val point = Offset(mapped[0], mapped[1])
                drawCircle(Color.White, 8.dp.toPx(), point)
                drawCircle(Green, 6.dp.toPx(), point)
            }
        }
        PdfInkLayer(Modifier.fillMaxSize(), page, pageSize, rotation, strokes, ink)
        notes.forEach { item ->
            val box = runCatching { item.anchor.pdfRange(pageSize).boxes.firstOrNull() }.getOrNull()
            if (box != null) {
                val rotatedBox = RectF(box)
                rotationMatrix(pageSize, rotation).mapRect(rotatedBox)
                Box(Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = height * (rotatedBox.top / rotated.height).coerceIn(0f, .95f))) {
                    androidx.compose.material3.Button(onClick = { onNote(item.note.getString("id")) },
                        shape = RoundedCornerShape(5.dp), contentPadding = PaddingValues(0.dp), modifier = Modifier.size(31.dp)) {
                        Text(item.number.toString(), fontSize = 12.sp)
                    }
                }
            }
        }
        if (pageNumber != null) PdfPageNumberBadge(page, width, height, pageNumber, onPageNumberBounds, onMovePageNumber)
    }
}
