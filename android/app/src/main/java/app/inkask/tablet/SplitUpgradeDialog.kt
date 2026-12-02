package app.inkask.tablet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal data class SplitUpgradePrompt(val withFollowUp: Boolean, val openSingle: (() -> Unit)?)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SplitUpgradeDialog(prompt: SplitUpgradePrompt, onDismiss: () -> Unit, onContinue: () -> Unit) {
    val title = if (prompt.withFollowUp) "边读原文，边看追问" else "同时阅读两份 PDF"
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            color = Paper, shape = RoundedCornerShape(22.dp),
            modifier = Modifier.widthIn(max = 432.dp).fillMaxWidth(.9f).padding(vertical = 12.dp)
                .semantics { paneTitle = "InkAsk Pro 分屏阅读" },
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).background(PaleGreen, ControlShape), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.inkask_ic_columns), null, Modifier.size(16.dp), tint = Green)
                    }
                    Text("InkAsk Pro", color = Green, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(title, Modifier.semantics { heading() },
                    color = Ink, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold)
                SplitUpgradePreview(prompt.withFollowUp)
                Text("支持上下或左右分屏，拖动分隔线调节大小。",
                    color = Muted, fontSize = 14.sp, lineHeight = 21.sp)
                HorizontalDivider(color = Line)
                Text("Pro 暂未开放购买", color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val openSingle = prompt.openSingle
                    if (openSingle != null) {
                        TextButton(onClick = onContinue, colors = ButtonDefaults.textButtonColors(contentColor = Muted)) {
                            Text("继续阅读")
                        }
                    }
                    Button(
                        onClick = if (openSingle == null) onContinue else {
                            { onDismiss(); openSingle() }
                        },
                        shape = ControlShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Paper),
                    ) {
                        Text(when {
                            openSingle == null -> "继续阅读"
                            prompt.withFollowUp -> "单栏打开追问"
                            else -> "单栏打开 PDF"
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitUpgradePreview(withFollowUp: Boolean) {
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { }
            .background(Desk, ReaderCardShape).padding(9.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        val card = RoundedCornerShape(8.dp)
        repeat(2) { index ->
            val followUp = index == 1 && withFollowUp
            Column(
                Modifier.weight(1f).background(Paper, card).border(1.dp, Line, card).padding(11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(if (followUp) R.drawable.inkask_ic_message_square else R.drawable.inkask_ic_file_text),
                        null, Modifier.size(12.dp), tint = Green,
                    )
                    val label = if (index == 0) "当前 PDF" else if (followUp) "追问" else "另一份 PDF"
                    Text(label, color = Ink, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                val lines = if (followUp) listOf(.68f, .91f, .54f) else listOf(.92f, .83f, .65f)
                lines.forEachIndexed { line, width ->
                    Box(Modifier.fillMaxWidth(width).height(4.dp)
                        .background(if (line == 1 && index == 0) PaleGreen else Line, ControlShape))
                }
            }
        }
    }
}
