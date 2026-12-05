package app.inkask.tablet

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import org.json.JSONObject
import kotlin.math.roundToInt

internal val DefaultPdfPageNumberPosition = Offset(.035f, .025f)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PdfPageNumberBadge(
    page: Int, pageWidth: Dp, pageHeight: Dp, position: Offset,
    onBounds: (Rect?) -> Unit, onMove: (Offset) -> Unit,
) {
    val density = LocalDensity.current
    val shape = RoundedCornerShape(50)
    var badgeSize by remember { mutableStateOf(IntSize.Zero) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var draft by remember { mutableStateOf<Offset?>(null) }
    val currentPosition by rememberUpdatedState(position)
    val commit by rememberUpdatedState(onMove)
    val travel = with(density) {
        Offset((pageWidth.toPx() - badgeSize.width).coerceAtLeast(0f), (pageHeight.toPx() - badgeSize.height).coerceAtLeast(0f))
    }
    val range by rememberUpdatedState(travel)
    val updateBounds by rememberUpdatedState(onBounds)
    DisposableEffect(page) { onDispose { updateBounds(null) } }
    Box(
        Modifier.absoluteOffset {
            val at = draft ?: currentPosition
            IntOffset((at.x * travel.x).roundToInt(), (at.y * travel.y).roundToInt())
        }.sizeIn(minWidth = minOf(44.dp, pageWidth), minHeight = minOf(36.dp, pageHeight), maxWidth = pageWidth, maxHeight = pageHeight)
            .background(Paper.copy(alpha = .96f), shape).border(1.dp, Line, shape)
            .onSizeChanged { badgeSize = it }
            .onGloballyPositioned {
                coordinates = it
                val rect = it.boundsInWindow()
                updateBounds(rect.takeUnless { bounds -> bounds.isEmpty })
            }
            .semantics { contentDescription = "页码标记：第 $page 页" }
            .pointerInput(page) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val origin = coordinates?.takeIf { it.isAttached }?.localToWindow(down.position)
                        ?: return@awaitEachGesture
                    val start = currentPosition
                    down.consume()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val canceled = event.motionEvent?.let {
                                it.actionMasked == MotionEvent.ACTION_CANCEL || it.flags and MotionEvent.FLAG_CANCELED != 0
                            } == true
                            if (canceled || change.isConsumed || event.pointerCount() > 1) break
                            val point = coordinates?.takeIf { it.isAttached }?.localToWindow(change.position) ?: break
                            val delta = point - origin
                            change.consume()
                            if (draft != null || delta.getDistance() >= viewConfiguration.touchSlop) {
                                val size = range
                                draft = Offset(
                                    if (size.x > 0f) (start.x + delta.x / size.x).coerceIn(0f, 1f) else start.x,
                                    if (size.y > 0f) (start.y + delta.y / size.y).coerceIn(0f, 1f) else start.y,
                                )
                            }
                            if (!change.pressed) {
                                draft?.let(commit)
                                break
                            }
                        }
                    } finally {
                        draft = null
                    }
                }
            }.padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(page.toString(), color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}


internal fun JSONObject.pageNumberPosition(page: Int): Offset {
    val saved = optJSONObject("pageNumberPositions")?.optJSONObject(page.toString()) ?: return DefaultPdfPageNumberPosition
    return Offset(saved.optDouble("x").finiteFraction(DefaultPdfPageNumberPosition.x),
        saved.optDouble("y").finiteFraction(DefaultPdfPageNumberPosition.y))
}

internal fun JSONObject.savePageNumberPosition(page: Int, at: Offset) {
    val positions = optJSONObject("pageNumberPositions") ?: JSONObject().also { put("pageNumberPositions", it) }
    positions.put(page.toString(), JSONObject().put("x", at.x.toDouble()).put("y", at.y.toDouble()))
}

private fun Double.finiteFraction(default: Float): Float = if (isFinite()) coerceIn(0.0, 1.0).toFloat() else default
