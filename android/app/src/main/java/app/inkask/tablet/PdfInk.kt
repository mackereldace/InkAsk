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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
    Highlighter("荧光", R.drawable.inkask_ic_highlighter),
    Eraser("橡皮", R.drawable.inkask_ic_eraser),
    Browse("浏览", R.drawable.inkask_ic_mouse_pointer),
}

internal data class InkPoint(val position: Offset, val pressure: Float)
internal enum class InkTone(val title: String, val color: Color) {
    Blue("海蓝", Color(0xFF175C91)), Graphite("石墨", Color(0xFF28342F)), Green("松绿", Color(0xFF238260)),
    Red("朱红", Color(0xFFC44938)), Violet("紫藤", Color(0xFF7753A6)), Gold("琥珀", Color(0xFFF2B725)),
}

internal enum class InkWidth(val title: String, val factor: Float) {
    Fine("细", .64f), Regular("中", 1f), Bold("粗", 1.65f),
}

internal data class InkBrush(
    val tone: InkTone = InkTone.Blue, val width: InkWidth = InkWidth.Regular,
    val marker: Boolean = false, val pressure: Boolean = true,
)

internal data class InkStroke(val id: String, val points: List<InkPoint>, val brush: InkBrush = InkBrush())

internal sealed interface PdfInkEdit {
    val page: Int
    data class Add(override val page: Int, val stroke: InkStroke) : PdfInkEdit
    data class Erase(override val page: Int, val ids: Set<String>) : PdfInkEdit
    data class Restore(override val page: Int, val items: List<IndexedValue<InkStroke>>) : PdfInkEdit
}

internal fun List<InkStroke>.afterInkEdit(edit: PdfInkEdit): List<InkStroke> = when (edit) {
    is PdfInkEdit.Add -> if (any { it.id == edit.stroke.id }) this else this + edit.stroke
    is PdfInkEdit.Erase -> filterNot { it.id in edit.ids }
    is PdfInkEdit.Restore -> toMutableList().apply {
        for ((index, stroke) in edit.items) if (none { it.id == stroke.id }) add(index.coerceAtMost(size), stroke)
    }
}

private const val InkMaxPointsPerStroke = 2_048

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
    val brush = InkBrush(
        InkTone.entries.find { it.name == stroke.optString("tone") } ?: InkTone.Blue,
        InkWidth.entries.find { it.name == stroke.optString("width") } ?: InkWidth.Regular,
        stroke.optBoolean("marker"), stroke.optBoolean("pressure", true),
    )
    return if (valid.isEmpty()) null else InkStroke(id, valid, brush)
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
    fun encode(stroke: InkStroke): JSONObject {
        fun Float.compact() = (this * 10_000).roundToInt() / 10_000.0
        val points = stroke.points.map { point ->
            JSONArray(listOf(point.position.x.compact(), point.position.y.compact(), point.pressure.compact()))
        }
        return JSONObject().put("id", stroke.id).put("points", JSONArray(points))
            .put("tone", stroke.brush.tone.name).put("width", stroke.brush.width.name)
            .put("marker", stroke.brush.marker).put("pressure", stroke.brush.pressure)
    }
    val next = strokes.objects().toMutableList()
    fun insert(index: Int, stroke: InkStroke) {
        if (next.none { it.optString("id") == stroke.id }) next.add(index.coerceAtMost(next.size), encode(stroke))
    }
    when (edit) {
        is PdfInkEdit.Add -> insert(next.size, edit.stroke)
        is PdfInkEdit.Erase -> next.removeAll { it.optString("id") in edit.ids }
        is PdfInkEdit.Restore -> edit.items.forEach { (index, stroke) -> insert(index, stroke) }
    }
    if (next.isEmpty()) data.remove(key) else data.put(key, JSONArray(next))
    if (data.length() == 0) remove("ink")
}

internal class InkJournal {
    val pending = mutableStateListOf<PdfInkEdit>()
    val writes = kotlinx.coroutines.sync.Mutex()
    private data class Step(val edit: PdfInkEdit, val inverse: PdfInkEdit)
    private val past = mutableStateListOf<Step>()
    private val future = mutableStateListOf<Step>()
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun record(edit: PdfInkEdit, before: List<InkStroke>) {
        val inverse = when (edit) {
            is PdfInkEdit.Add -> PdfInkEdit.Erase(edit.page, setOf(edit.stroke.id))
            is PdfInkEdit.Erase -> PdfInkEdit.Restore(edit.page, before.withIndex().filter { it.value.id in edit.ids })
            is PdfInkEdit.Restore -> return
        }
        past.add(Step(edit, inverse))
        if (past.size > 64) past.removeAt(0)
        future.clear()
    }

    fun undo(): PdfInkEdit? = past.removeLastOrNull()?.also { future.add(it) }?.inverse
    fun redo(): PdfInkEdit? = future.removeLastOrNull()?.also { past.add(it) }?.edit
    fun clear() {
        past.clear()
        future.clear()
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

// Test the complete path between two eraser samples. A fast diagonal flick
// can cross a stroke without either sampled point being close to the stroke.
internal fun inkHits(
    points: List<InkPoint>, target: Offset, pageSize: PageSize, radius: Float, from: Offset? = null,
): Boolean {
    fun units(p: Offset) = Offset(p.x * pageSize.width, p.y * pageSize.height)
    fun cross(a: Offset, b: Offset) = a.x * b.y - a.y * b.x
    val end = units(target)
    val start = from?.let(::units) ?: end
    val sweep = end - start
    val limit = radius * radius
    fun near(p: Offset, a: Offset, segment: Offset): Boolean {
        val vector = p - a
        val length = segment.getDistanceSquared()
        val t = if (length == 0f) 0f else ((vector.x * segment.x + vector.y * segment.y) / length).coerceIn(0f, 1f)
        return (vector - segment * t).getDistanceSquared() <= limit
    }
    var a = points.firstOrNull()?.let { units(it.position) } ?: return false
    if (near(a, start, sweep)) return true
    for (i in 1 until points.size) {
        val b = units(points[i].position)
        val stroke = b - a
        if (near(end, a, stroke)) return true
        if (start != end) {
            if (near(start, a, stroke) || near(b, start, sweep)) return true
            val det = cross(sweep, stroke)
            if (det != 0f && cross(a - start, stroke) / det in 0f..1f &&
                cross(a - start, sweep) / det in 0f..1f) return true
        }
        a = b
    }
    return false
}

internal class PdfInkDraft(
    val page: Int, val tool: PdfInkTool, val brush: InkBrush, val eraserRadius: Float = 0f,
) {
    val points = mutableStateListOf<InkPoint>()
    val erased = mutableStateListOf<String>()
    var eraserAt by mutableStateOf<Offset?>(null)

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
        PdfInkEdit.Add(page, InkStroke(UUID.randomUUID().toString(), saved, brush))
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
    session: PdfInkSession, preferences: ReaderPreferences, layouts: Map<Int, PdfPageLayout>, pageNumberBounds: Map<Int, Rect>,
    viewport: () -> LayoutCoordinates?, strokes: (Int) -> List<InkStroke>,
    onBegin: suspend () -> Unit, onCommit: (PdfInkEdit) -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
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
                    val currentTool = preferences.inkTool
                    if (pointer == null && currentTool != PdfInkTool.Browse && start != null) {
                        val hitNumber = window(start.position)?.let { point -> pageNumberBounds.values.any { it.contains(point) } } == true
                        if (hitNumber) continue
                        val page = layouts.entries.firstOrNull { (_, layout) -> paper(layout, start.position) != null }?.key
                        if (page != null) {
                            val barrelEraser = raw != null && raw.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
                            val action = if (start.type == PointerType.Eraser || barrelEraser) PdfInkTool.Eraser else currentTool
                            session.draft = PdfInkDraft(page, action, preferences.brush(action),
                                eraserPixels * preferences.eraserSize.factor)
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
                                val point = paper(layout, position) ?: run {
                                    draft.eraserAt = null
                                    return
                                }
                                if (draft.tool != PdfInkTool.Eraser) {
                                    draft.sample(InkPoint(point, pressure.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: .5f))
                                } else {
                                    val radius = draft.eraserRadius * layout.size.rotated(layout.rotation).width / layout.coordinates.size.width
                                    for (stroke in currentStrokes(draft.page)) {
                                        if (stroke.id in draft.erased) continue
                                        val halfWidth = (if (stroke.brush.marker) 6.5f else 1.25f) * stroke.brush.width.factor
                                        if (inkHits(stroke.points, point, layout.size, radius + halfWidth, draft.eraserAt)) {
                                            draft.erased.add(stroke.id)
                                        }
                                    }
                                    draft.eraserAt = point
                                }
                            }
                            val devicePen = raw?.let { motion ->
                                (0 until motion.pointerCount).firstOrNull { index ->
                                    val type = motion.getToolType(index)
                                    type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER
                                }
                            }
                            for ((i, sample) in change.historical.withIndex()) {
                                val value = if (raw != null && devicePen != null && i < raw.historySize)
                                    raw.getHistoricalPressure(devicePen, i) else change.pressure
                                record(sample.position, value)
                            }
                            val pressure = if (change.pressed) change.pressure else draft.points.lastOrNull()?.pressure ?: .5f
                            record(change.position, pressure)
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

internal fun DrawScope.drawInk(points: List<InkPoint>, pageSize: PageSize, rotation: Int, brush: InkBrush) {
    val scale = size.width / pageSize.rotated(rotation).width
    val inkColor = if (brush.marker) brush.tone.color.copy(alpha = .34f) else brush.tone.color
    fun width(pressure: Float) = (if (brush.marker) 13f else
        1f + 1.9f * sqrt(if (brush.pressure) pressure else .5f)) * brush.width.factor * scale
    fun display(point: InkPoint): Offset {
        val p = inkOnDisplay(point.position, rotation)
        return Offset(p.x * size.width, p.y * size.height)
    }
    var previous = points.firstOrNull() ?: return
    if (points.size == 1) {
        drawCircle(inkColor, width(previous.pressure) / 2f, display(previous))
        return
    }
    if (brush.marker) {
        // One path avoids darker dots at every sampled point of a translucent line.
        val path = Path()
        points.forEachIndexed { index, point ->
            val p = display(point)
            if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, inkColor, style = Stroke(width(.5f), cap = StrokeCap.Round, join = StrokeJoin.Round))
        return
    }
    for (index in 1 until points.size) {
        val point = points[index]
        drawLine(inkColor, display(previous), display(point), width((previous.pressure + point.pressure) / 2f), StrokeCap.Round)
        previous = point
    }
}

@Composable
internal fun PdfInkLayer(
    modifier: Modifier, page: Int, size: PageSize, rotation: Int, strokes: List<InkStroke>, session: PdfInkSession,
) {
    // Isolate committed strokes so each new sample only redraws the live stroke.
    Canvas(modifier.graphicsLayer()) {
        val draft = session.draft?.takeIf { it.page == page }
        for (stroke in strokes) {
            if (draft == null || stroke.id !in draft.erased) drawInk(stroke.points, size, rotation, stroke.brush)
        }
    }
    Canvas(modifier) {
        val draft = session.draft?.takeIf { it.page == page } ?: return@Canvas
        if (draft.tool != PdfInkTool.Eraser) drawInk(draft.points, size, rotation, draft.brush)
        else draft.eraserAt?.let { point ->
            val normalized = inkOnDisplay(point, rotation)
            val center = Offset(normalized.x * this.size.width, normalized.y * this.size.height)
            drawCircle(Color.White.copy(alpha = .7f), draft.eraserRadius, center)
            drawCircle(Green, draft.eraserRadius, center, style = Stroke(1.dp.toPx()))
        }
    }
}
