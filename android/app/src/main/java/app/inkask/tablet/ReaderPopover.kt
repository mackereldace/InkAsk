package app.inkask.tablet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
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
import kotlin.math.roundToInt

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
internal fun ReaderToolsContent(
    filename: String, zoom: Float, isAnswer: Boolean,
    changeZoom: (Float) -> Unit, resetZoom: () -> Unit, export: (ExportKind) -> Unit,
    settings: () -> Unit, library: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    var exportOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.inkask_ic_file_text), null, Modifier.size(16.dp), tint = Green)
        Text(filename, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Row(
        Modifier.fillMaxWidth().clip(ToolControlShape).background(PaleGreen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolZoomButton(Modifier.width(48.dp), if (isAnswer) "缩小回答" else "缩小", R.drawable.inkask_ic_minus) {
            changeZoom(-.1f)
        }
        val percentage = "${(zoom * 100).roundToInt()}%"
        ToolZoomButton(Modifier.weight(1f), "重置缩放", label = percentage, action = resetZoom)
        ToolZoomButton(Modifier.width(48.dp), if (isAnswer) "放大回答" else "放大", R.drawable.inkask_ic_plus) {
            changeZoom(.1f)
        }
    }
    Spacer(Modifier.height(6.dp))
    Column(content = content)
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
        ReaderToolTile("帮助与设置", R.drawable.inkask_ic_settings, Modifier.weight(1f), action = settings)
        ReaderToolTile("返回资料库", R.drawable.inkask_ic_folder_open, Modifier.weight(1f), action = library)
    }
}

@Composable
private fun ToolZoomButton(
    modifier: Modifier, description: String, icon: Int? = null, label: String? = null, action: () -> Unit,
) {
    Box(
        modifier.height(48.dp).clickable(role = Role.Button, onClick = action).semantics {
            contentDescription = description
            if (label != null) stateDescription = label
        },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(17.dp), tint = Green)
        else if (label != null) Text(label, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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

@Composable
internal fun ReaderInkOptions(tool: PdfInkTool, select: (PdfInkTool) -> Unit) {
    Text("手写笔", Modifier.padding(start = 7.dp, top = 7.dp, bottom = 3.dp),
        color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (option in PdfInkTool.entries) {
            val active = option == tool
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(ToolControlShape)
                    .background(if (active) PaleGreen else Bar)
                    .clickable(role = Role.Button) { select(option) }
                    .semantics { contentDescription = "手写笔${option.title}"; selected = active },
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(option.icon), null, Modifier.size(15.dp), tint = if (active) Green else Muted)
                Text(option.title, color = Ink, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}
