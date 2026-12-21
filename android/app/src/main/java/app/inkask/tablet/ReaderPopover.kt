package app.inkask.tablet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ToolPanelShape = RoundedCornerShape(18.dp)
private val ToolControlShape = RoundedCornerShape(10.dp)

@Composable
internal fun ReaderPopover(
    anchor: Rect?, beside: Boolean, title: String, dismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = dismiss)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null, onClick = dismiss)
            .semantics { contentDescription = "关闭${title}" })
        ReaderAnchoredPanel(anchor, beside) {
            Surface(
                Modifier.width(284.dp).heightIn(max = 470.dp).semantics { paneTitle = title },
                color = Paper, shape = ToolPanelShape, border = BorderStroke(1.dp, Line), shadowElevation = 10.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp), content = content)
            }
        }
    }
}

@Composable
internal fun ReaderToolsMore(export: (ExportKind) -> Unit, settings: () -> Unit, library: () -> Unit) {
    var exportOpen by remember { mutableStateOf(false) }
    HorizontalDivider(Modifier.padding(horizontal = 5.dp, vertical = 4.dp), color = Line)
    ReaderToolAction("导出", R.drawable.inkask_ic_arrow_down_to_line, expanded = exportOpen) { exportOpen = !exportOpen }
    if (exportOpen) Column(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 4.dp).clip(ToolControlShape).background(Bar),
    ) {
        ExportKind.entries.forEach { kind ->
            ReaderToolAction(kind.label, R.drawable.inkask_ic_file_text, description = "导出${kind.label}") { export(kind) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ReaderToolTile("设置", R.drawable.inkask_ic_settings, Modifier.weight(1f), action = settings)
        ReaderToolTile("返回资料库", R.drawable.inkask_ic_folder_open, Modifier.weight(1f), action = library)
    }
}

@Composable
internal fun ReaderToolAction(
    label: String, icon: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
    description: String? = null, expanded: Boolean? = null, action: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ToolControlShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = action).semantics {
                if (description != null) contentDescription = description
                if (expanded != null) stateDescription = if (expanded) "已展开" else "已收起"
            }.padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = if (enabled) Green else Muted.copy(alpha = .42f))
        Text(label, Modifier.weight(1f), color = if (enabled) Ink else Muted.copy(alpha = .55f),
            fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (expanded != null) Icon(
            painterResource(R.drawable.inkask_ic_chevron_right), null,
            Modifier.size(15.dp).rotate(if (expanded) 90f else 0f), tint = Muted,
        )
    }
}

@Composable
internal fun ReaderToolTile(
    label: String, icon: Int, modifier: Modifier = Modifier, description: String? = null, action: () -> Unit,
) {
    ReaderToolAction(label, icon, modifier.clip(ToolControlShape).background(Bar), description = description, action = action)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun InkSamplePad(brush: InkBrush) {
    val example = remember {
        (0..100).map { i ->
            val t = i / 100f
            InkPoint(Offset(.1f + t * .8f, .55f + .20f * kotlin.math.sin(t * 11f)), 1f - kotlin.math.abs(2f * t - 1f))
        }
    }
    val sample = remember { mutableStateListOf<InkPoint>() }
    Box(Modifier.fillMaxWidth().height(112.dp).clip(ReaderCardShape).background(Bar)) {
        Text("用笔试写", Modifier.padding(start = 12.dp, top = 7.dp), color = Muted, fontSize = 12.sp)
        Canvas(Modifier.matchParentSize().semantics { contentDescription = "试写区，不保存笔迹" }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                if (down.type != PointerType.Stylus) return@awaitEachGesture
                val contact = PenContact.begin(currentEvent.motionEvent, down) ?: return@awaitEachGesture
                fun add(at: Offset, pressure: Float) {
                    val p = Offset(at.x / size.width, at.y / size.height)
                    if (p.x !in 0f..1f || p.y !in 0f..1f || sample.size >= 2048) return
                    sample.add(InkPoint(p, if (pressure.isFinite()) pressure.coerceIn(0f, 1f) else .5f))
                }
                sample.clear()
                down.consume()
                add(down.position, down.pressure)
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                    val raw = event.motionEvent
                    val pen = contact.change(raw, event.changes)
                    if (pen == null || raw == null || contact.index(raw, pen) < 0) {
                        sample.clear()
                        break
                    }
                    if (!pen.pressed) break
                    add(pen.position, pen.pressure)
                }
            }
        }) {
            drawInk(sample.ifEmpty { example }, PageSize(380, 76), 0, brush)
        }
    }
}

@Composable
internal fun ReaderInkOptions(preferences: ReaderPreferences, preview: Boolean = false) {
    val tool = preferences.inkTool
    val brush = preferences.brush()
    Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (option in PdfInkTool.entries) {
            val active = option == tool
            Column(
                Modifier.weight(1f).heightIn(min = 56.dp).clip(ToolControlShape)
                    .background(if (active) PaleGreen else Bar)
                    .clickable(role = Role.Button) { preferences.chooseTool(option) }
                    .semantics { contentDescription = "手写笔${option.title}"; selected = active },
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(option.icon), null, Modifier.size(15.dp), tint = if (active) Green else Muted)
                Text(option.title, color = Ink, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
    if (tool == PdfInkTool.Browse) {
        Text("用手写笔翻页或选文。", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        return
    }
    if (tool == PdfInkTool.Eraser) {
        Text("碰到笔迹即可整笔擦除。", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (option in InkWidth.entries) {
                val active = preferences.eraserSize == option
                Box(Modifier.weight(1f).height(52.dp).clip(ToolControlShape)
                    .background(if (active) PaleGreen else Bar).clickable(role = Role.RadioButton) {
                        preferences.changeEraserSize(option)
                    }.semantics { contentDescription = "橡皮大小" + option.title; selected = active },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(26.dp * option.factor).background(Paper, CircleShape)
                        .border(1.dp, if (active) Green else Muted, CircleShape))
                }
            }
        }
        return
    }
    if (preview) InkSamplePad(brush)
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        InkTone.entries.forEach { tone ->
            val active = tone == brush.tone
            Box(Modifier.weight(1f).height(46.dp).clip(ToolControlShape)
                .clickable(role = Role.RadioButton) { preferences.changeBrush(brush.copy(tone = tone)) }
                .semantics { contentDescription = tone.title; selected = active }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(32.dp).then(if (active) Modifier.border(1.5.dp, tone.color, CircleShape) else Modifier)
                    .padding(4.dp).background(tone.color, CircleShape), contentAlignment = Alignment.Center) {
                    if (active) Icon(painterResource(R.drawable.inkask_ic_check), null, Modifier.size(14.dp), tint = Color.White)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        InkWidth.entries.forEach { width ->
            val active = brush.width == width
            Row(Modifier.weight(1f).heightIn(min = 44.dp).clip(ToolControlShape)
                .background(if (active) PaleGreen else Bar).clickable(role = Role.RadioButton) {
                    preferences.changeBrush(brush.copy(width = width))
                }.semantics { contentDescription = "笔宽" + width.title; selected = active },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Box(Modifier.width(22.dp).height((if (brush.marker) 6.dp else 2.5.dp) * width.factor)
                    .background(brush.tone.color, CircleShape))
                Text(width.title, fontSize = 12.sp, color = Ink, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}
