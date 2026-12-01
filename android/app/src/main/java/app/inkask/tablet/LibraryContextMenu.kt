package app.inkask.tablet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class LibraryContextTarget(val item: LibraryItem?, val position: Offset)

@Composable
internal fun LibraryContextMenu(
    position: Offset, title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = close)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize()
            .clickable(interactionSource = null, indication = null, onClick = close)
            .semantics { contentDescription = "关闭文件操作" })
        ReaderAnchoredPanel(Rect(position.x, position.y, position.x, position.y), vertical = false) {
            Surface(
                Modifier.width(220.dp).semantics { paneTitle = title },
                color = Paper, shape = ReaderCardShape, border = BorderStroke(1.dp, Line), shadowElevation = 10.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(7.dp)) {
                    Text(
                        title, Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp),
                        color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    HorizontalDivider(color = Line, modifier = Modifier.padding(bottom = 3.dp))
                    content()
                }
            }
        }
    }
}
