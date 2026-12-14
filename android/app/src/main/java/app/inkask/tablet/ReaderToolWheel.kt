package app.inkask.tablet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class ReaderWheelAction(
    val label: String, val icon: Int, val description: String = label,
    val active: Boolean = false, val enabled: Boolean = true, val action: () -> Unit,
)

private enum class ReaderToolSection(val title: String) { Pen("手写笔"), More("更多阅读工具") }

@Composable
internal fun ReaderToolWheel(
    anchor: Rect?, vertical: Boolean, zoom: Float, isAnswer: Boolean,
    changeZoom: (Float) -> Unit, resetZoom: () -> Unit, dismiss: () -> Unit,
    actions: List<ReaderWheelAction>, preferences: ReaderPreferences,
    journal: InkJournal, replay: (PdfInkEdit) -> Unit,
    more: @Composable ColumnScope.() -> Unit,
) {
    var section by remember { mutableStateOf<ReaderToolSection?>(null) }
    val current = section
    if (current != null) {
        ReaderPopover(anchor, vertical, current.title, dismiss = dismiss) {
            ReaderToolAction("返回圆盘", R.drawable.inkask_ic_chevron_left) { section = null }
            if (current == ReaderToolSection.Pen) {
                ReaderInkOptions(preferences)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ReaderToolAction("撤销", R.drawable.inkask_ic_undo, Modifier.weight(1f), enabled = journal.canUndo) {
                        journal.undo()?.let(replay)
                    }
                    ReaderToolAction("重做", R.drawable.inkask_ic_redo, Modifier.weight(1f), enabled = journal.canRedo) {
                        journal.redo()?.let(replay)
                    }
                }
            } else more()
        }
        return
    }
    val zoomOut = ReaderWheelAction("缩小", R.drawable.inkask_ic_minus, if (isAnswer) "缩小回答" else "缩小") {
        changeZoom(-.1f)
    }
    val zoomIn = ReaderWheelAction("放大", R.drawable.inkask_ic_plus, if (isAnswer) "放大回答" else "放大") {
        changeZoom(.1f)
    }
    val items = listOf(zoomOut) + actions.take(1) + zoomIn + actions.drop(1) + buildList {
        if (!isAnswer) add(ReaderWheelAction("手写", R.drawable.inkask_ic_pen_line) { section = ReaderToolSection.Pen })
        add(ReaderWheelAction("更多", R.drawable.inkask_ic_ellipsis, "更多阅读工具") { section = ReaderToolSection.More })
    }
    BackHandler(onBack = dismiss)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().background(Ink.copy(alpha = .10f))
            .clickable(interactionSource = null, indication = null, onClick = dismiss)
            .semantics { contentDescription = "关闭阅读工具菜单" })
        ReaderAnchoredPanel(anchor, vertical) {
            BoxWithConstraints(Modifier.size(288.dp), contentAlignment = Alignment.Center) {
                val diameter = minOf(maxWidth, maxHeight)
                val buttonSize = minOf(60.dp, diameter * .218f)
                val radius = diameter * .344f
                Surface(
                    Modifier.size(diameter).semantics { paneTitle = "阅读工具圆盘" },
                    shape = CircleShape, color = Paper, border = BorderStroke(1.dp, Line), shadowElevation = 10.dp,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(diameter * .28f).clip(CircleShape).background(PaleGreen)
                                .border(1.dp, Line, CircleShape).clickable(role = Role.Button, onClick = resetZoom)
                                .semantics { contentDescription = "重置缩放" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${(zoom * 100).roundToInt()}%", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        items.forEachIndexed { index, action ->
                            val angle = -PI / 2 + (index - 1) * 2 * PI / items.size
                            Column(
                                Modifier.offset(radius * cos(angle).toFloat(), radius * sin(angle).toFloat())
                                    .size(buttonSize).clip(CircleShape).background(if (action.active) PaleGreen else Bar)
                                    .clickable(enabled = action.enabled, role = Role.Button, onClick = action.action)
                                    .semantics {
                                        contentDescription = action.description
                                        if (action.active) stateDescription = "已开启"
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                            ) {
                                val tint = if (action.enabled) Green else Muted.copy(alpha = .45f)
                                Icon(painterResource(action.icon), null, Modifier.size(minOf(18.dp, buttonSize * .32f)), tint = tint)
                                Text(action.label, Modifier.padding(horizontal = 3.dp), color = tint, fontSize = 10.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
