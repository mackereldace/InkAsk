package app.inkask.tablet

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class PdfInkTool(val title: String, val icon: Int) {
    Pen("书写", R.drawable.inkask_ic_pen_line),
    Eraser("橡皮", R.drawable.inkask_ic_eraser),
    Browse("浏览", R.drawable.inkask_ic_mouse_pointer),
}

internal data class InkPoint(val position: Offset, val pressure: Float)
internal data class InkStroke(val id: String, val points: List<InkPoint>)

internal sealed interface PdfInkEdit {
    val page: Int
    data class Add(override val page: Int, val stroke: InkStroke) : PdfInkEdit
    data class Erase(override val page: Int, val ids: Set<String>) : PdfInkEdit
}

internal fun List<InkStroke>.afterInkEdit(edit: PdfInkEdit): List<InkStroke> = when (edit) {
    is PdfInkEdit.Add -> if (any { it.id == edit.stroke.id }) this else this + edit.stroke
    is PdfInkEdit.Erase -> filterNot { it.id in edit.ids }
}

private const val InkMaxPointsPerStroke = 2_048
private val InkColor = Color(0xFF175C91)

private fun JSONArray.inkStroke(index: Int): InkStroke? {
    val stroke = optJSONObject(index) ?: return null
    val id = stroke.optString("id").takeIf { it.isNotBlank() } ?: return null
    val points = stroke.optJSONArray("points") ?: return null
    val valid = (0 until minOf(points.length(), InkMaxPointsPerStroke)).mapNotNull { i ->
        val point = points.optJSONArray(i) ?: return@mapNotNull null
        val x = point.optDouble(0).toFloat()
        val y = point.optDouble(1).toFloat()
        val pressure = point.optDouble(2, .5).toFloat()
        if (x !in 0f..1f || y !in 0f..1f || !pressure.isFinite()) null
        else InkPoint(Offset(x, y), pressure.coerceIn(0f, 1f))
    }
    return if (valid.isEmpty()) null else InkStroke(id, valid)
}

internal fun JSONObject?.inkPages(count: Int): Map<Int, List<InkStroke>> {
    val data = this ?: return emptyMap()
    return data.keys().asSequence().mapNotNull { key ->
        val page = key.toIntOrNull()?.takeIf { it in 1..count } ?: return@mapNotNull null
        val strokes = data.optJSONArray(key) ?: return@mapNotNull null
        val decoded = (0 until strokes.length()).mapNotNull(strokes::inkStroke)
        if (decoded.isEmpty()) null else page to decoded
    }.toMap()
}

internal fun JSONObject.applyInkEdit(edit: PdfInkEdit) {
    val data = optJSONObject("ink") ?: JSONObject().also { put("ink", it) }
    val key = edit.page.toString()
    val strokes = data.optJSONArray(key) ?: JSONArray()
    when (edit) {
        is PdfInkEdit.Add -> {
            val stroke = edit.stroke
            if ((0 until strokes.length()).any { strokes.optJSONObject(it)?.optString("id") == stroke.id }) return
            fun Float.compact() = (this * 10_000).roundToInt() / 10_000.0
            val points = stroke.points.map { point ->
                JSONArray(listOf(point.position.x.compact(), point.position.y.compact(), point.pressure.compact()))
            }
            strokes.put(JSONObject().put("id", stroke.id).put("points", JSONArray(points)))
            data.put(key, strokes)
        }
        is PdfInkEdit.Erase -> {
            val remaining = (0 until strokes.length()).mapNotNull(strokes::optJSONObject)
                .filterNot { it.optString("id") in edit.ids }
            if (remaining.isEmpty()) data.remove(key) else data.put(key, JSONArray(remaining))
            if (data.length() == 0) remove("ink")
        }
    }
}

// Paper coordinates are normalized in the document's original orientation.
internal fun inkOnPaper(display: Offset, rotation: Int): Offset = when (rotation) {
    90 -> Offset(display.y, 1 - display.x)
    180 -> Offset(1 - display.x, 1 - display.y)
    270 -> Offset(1 - display.y, display.x)
    else -> display
}

internal fun inkOnDisplay(paper: Offset, rotation: Int): Offset = inkOnPaper(paper, (360 - rotation) % 360)

internal fun inkHits(points: List<InkPoint>, target: Offset, pageSize: PageSize, radius: Float): Boolean {
    fun units(p: Offset) = Offset(p.x * pageSize.width, p.y * pageSize.height)
    val hit = units(target)
    val limit = radius * radius
    var previous: Offset? = null
    for (sample in points) {
        val point = units(sample.position)
        val start = previous ?: point
        val segment = point - start
        val vector = hit - start
        val length = segment.getDistanceSquared()
        val t = if (length == 0f) 0f else ((vector.x * segment.x + vector.y * segment.y) / length).coerceIn(0f, 1f)
        if ((vector - segment * t).getDistanceSquared() <= limit) return true
        previous = point
    }
    return false
}

internal class PdfInkDraft(val page: Int, val tool: PdfInkTool) {
    val points = mutableStateListOf<InkPoint>()
    val erased = mutableStateListOf<String>()

    fun sample(point: InkPoint) {
        val previous = points.lastOrNull()
        if (previous != null && (previous.position - point.position).getDistanceSquared() < .00000016f) return
        points.add(point)
    }

    fun finish(): PdfInkEdit? = if (tool == PdfInkTool.Eraser) {
        if (erased.isEmpty()) null else PdfInkEdit.Erase(page, erased.toSet())
    } else if (points.isEmpty()) null else {
        val saved = if (points.size <= InkMaxPointsPerStroke) points.toList() else List(InkMaxPointsPerStroke) { index ->
            points[(index.toLong() * (points.size - 1) / (InkMaxPointsPerStroke - 1)).toInt()]
        }
        PdfInkEdit.Add(page, InkStroke(UUID.randomUUID().toString(), saved))
    }
}

internal class PdfInkSession {
    var draft by mutableStateOf<PdfInkDraft?>(null)
}

private fun PointerType.isInkPointer(): Boolean = this == PointerType.Stylus || this == PointerType.Eraser

internal fun androidx.compose.ui.input.pointer.PointerEvent.inkClaimed(): Boolean =
    changes.any { it.type.isInkPointer() && it.isConsumed }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.pdfInkInput(
    session: PdfInkSession, tool: PdfInkTool, layouts: Map<Int, PdfPageLayout>, pageNumberBounds: Map<Int, Rect>,
    viewport: () -> LayoutCoordinates?, strokes: (Int) -> List<InkStroke>,
    onBegin: suspend () -> Unit, onCommit: (PdfInkEdit) -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
    val currentTool by rememberUpdatedState(tool)
    val currentViewport by rememberUpdatedState(viewport)
    val currentStrokes by rememberUpdatedState(strokes)
    val begin by rememberUpdatedState(onBegin)
    val commit by rememberUpdatedState(onCommit)
    return pointerInput(session, layouts) {
        val eraserPixels = 13.dp.toPx()
        fun window(point: Offset): Offset? = currentViewport()?.takeIf { it.isAttached }?.localToWindow(point)
        fun paper(layout: PdfPageLayout, point: Offset): Offset? {
            val coordinates = layout.coordinates
            if (!layout.ready || !coordinates.isAttached || coordinates.size.width == 0 || coordinates.size.height == 0) {
                return null
            }
            val screen = window(point) ?: return null
            val local = coordinates.windowToLocal(screen)
            val normalized = Offset(local.x / coordinates.size.width, local.y / coordinates.size.height)
            return if (normalized.x in 0f..1f && normalized.y in 0f..1f) inkOnPaper(normalized, layout.rotation) else null
        }
        awaitPointerEventScope {
            var pointer: PointerId? = null
            var consumeUntilUp = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val raw = event.motionEvent
                    val start = event.changes.firstOrNull { it.type.isInkPointer() && it.changedToDownIgnoreConsumed() && !it.isConsumed }
                    if (pointer == null && currentTool != PdfInkTool.Browse && start != null) {
                        val hitNumber = window(start.position)?.let { point -> pageNumberBounds.values.any { it.contains(point) } } == true
                        if (hitNumber) continue
                        val page = layouts.entries.firstOrNull { (_, layout) -> paper(layout, start.position) != null }?.key
                        if (page != null) {
                            val barrelEraser = raw != null && raw.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
                            val action = if (start.type == PointerType.Eraser || barrelEraser) PdfInkTool.Eraser else currentTool
                            session.draft = PdfInkDraft(page, action)
                            consumeUntilUp = true
                            pointer = start.id
                            scope.launch { begin() }
                        }
                    }
                    if (!consumeUntilUp) continue
                    event.changes.forEach { it.consume() }
                    val change = event.changes.firstOrNull { it.id == pointer }
                    val draft = session.draft
                    if (draft != null && change != null) {
                        val canceled = raw?.let { it.actionMasked == MotionEvent.ACTION_CANCEL ||
                            (change.changedToUpIgnoreConsumed() && it.flags and MotionEvent.FLAG_CANCELED != 0) } ?: false
                        val layout = layouts[draft.page]
                        if (!canceled && layout != null) {
                            fun record(position: Offset, pressure: Float) {
                                val point = paper(layout, position) ?: return
                                if (draft.tool == PdfInkTool.Pen) {
                                    draft.sample(InkPoint(point, pressure.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: .5f))
                                } else {
                                    val radius = eraserPixels * layout.size.rotated(layout.rotation).width / layout.coordinates.size.width
                                    for (stroke in currentStrokes(draft.page)) {
                                        if (stroke.id !in draft.erased && inkHits(stroke.points, point, layout.size, radius)) {
                                            draft.erased.add(stroke.id)
                                        }
                                    }
                                }
                            }
                            for (sample in change.historical) record(sample.position, change.pressure)
                            if (change.pressed || draft.points.isEmpty()) record(change.position, change.pressure)
                        }
                        if (canceled || change.changedToUpIgnoreConsumed()) {
                            val released = raw?.actionMasked in setOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP)
                            if (!canceled && released) draft.finish()?.let(commit)
                            session.draft = null
                            pointer = null
                        }
                    }
                    if (event.changes.none { it.pressed }) {
                        session.draft = null
                        pointer = null
                        consumeUntilUp = false
                    }
                }
            } finally {
                session.draft = null
            }
        }
    }
}

private fun DrawScope.drawInk(points: List<InkPoint>, pageSize: PageSize, rotation: Int) {
    val scale = size.width / pageSize.rotated(rotation).width
    fun width(pressure: Float) = (1f + 1.9f * sqrt(pressure)) * scale
    fun display(point: InkPoint): Offset {
        val p = inkOnDisplay(point.position, rotation)
        return Offset(p.x * size.width, p.y * size.height)
    }
    var previous = points.firstOrNull() ?: return
    if (points.size == 1) drawCircle(InkColor, width(previous.pressure) / 2f, display(previous))
    for (index in 1 until points.size) {
        val point = points[index]
        drawLine(InkColor, display(previous), display(point), width((previous.pressure + point.pressure) / 2f), StrokeCap.Round)
        previous = point
    }
}

@Composable
internal fun PdfInkLayer(
    modifier: Modifier, page: Int, size: PageSize, rotation: Int, strokes: List<InkStroke>, session: PdfInkSession,
) {
    Canvas(modifier) {
        val draft = session.draft?.takeIf { it.page == page }
        for (stroke in strokes) {
            if (draft == null || stroke.id !in draft.erased) drawInk(stroke.points, size, rotation)
        }
        if (draft?.tool == PdfInkTool.Pen) drawInk(draft.points, size, rotation)
    }
}
