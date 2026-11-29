package app.inkask.tablet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun LibraryToolbar(
    query: String, search: (String) -> Unit, location: @Composable () -> Unit,
    navigation: @Composable RowScope.() -> Unit,
    actions: @Composable RowScope.(compact: Boolean, narrow: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(Bar)) {
        val compact = maxWidth < 760.dp
        val narrow = maxWidth < 540.dp
        Column(Modifier.fillMaxWidth().padding(start = 10.dp, top = 4.dp, end = 14.dp, bottom = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                navigation()
                Box(Modifier.weight(1f).padding(start = 4.dp, end = 12.dp)) { location() }
                if (!compact) LibrarySearch(query, search, Modifier.width(220.dp).padding(end = 12.dp))
                actions(compact, narrow)
            }
            if (compact) LibrarySearch(query, search, Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp))
        }
    }
}

@Composable
internal fun LibraryBreadcrumbs(
    trail: List<Folder>, drag: LibraryDragInteraction, dropTarget: LibraryDropSite?,
    busy: Boolean, navigate: (String?) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val path = listOf<Folder?>(null) + trail
        val availableWidth = maxWidth
        val scroll = key(trail.lastOrNull()?.id) { rememberScrollState() }
        Row(
            Modifier.horizontalScroll(scroll, reverseScrolling = true),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            path.forEachIndexed { index, folder ->
                if (index != 0) Icon(painterResource(R.drawable.inkask_ic_chevron_right), null,
                    Modifier.size(13.dp), tint = Muted)
                val current = index == path.lastIndex
                val label = folder?.name ?: "阅读空间"
                val site = LibraryDropSite(LibraryDropKind.Path, folder?.id)
                Box(Modifier.widthIn(max = minOf(availableWidth, if (current) 220.dp else 146.dp))
                    .libraryDropSite(drag, site)) {
                    TextButton(
                        onClick = { navigate(folder?.id) }, enabled = !busy, shape = ControlShape,
                        modifier = Modifier.heightIn(min = 44.dp).semantics { contentDescription = label },
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (dropTarget == site) SidebarSelected else Color.Transparent,
                            contentColor = if (current) Ink else Muted,
                        ),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(label, fontSize = if (current) 20.sp else 13.sp,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun LibraryToolbarButton(
    label: String, icon: Int, enabled: Boolean = true, active: Boolean? = null,
    accent: Boolean = false, action: () -> Unit,
) {
    IconButton(
        onClick = action, enabled = enabled,
        modifier = Modifier.size(44.dp).background(
            when {
                accent -> Green
                active == true -> SidebarSelected
                else -> Color.Transparent
            }, ControlShape,
        ).semantics { if (active != null) selected = active },
        colors = IconButtonDefaults.iconButtonColors(contentColor = if (accent) Paper else Ink),
    ) {
        Icon(painterResource(icon), label, Modifier.size(18.dp))
    }
}

@Composable
private fun LibrarySearch(query: String, search: (String) -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = query, onValueChange = search, singleLine = true,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        textStyle = LocalTextStyle.current.copy(color = Ink, fontSize = 13.sp),
        cursorBrush = SolidColor(Green), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        decorationBox = { field ->
            Surface(
                color = if (focused) Paper else Desk, shape = CircleShape,
                border = BorderStroke(1.dp, if (focused) Green.copy(alpha = .60f) else Color.Transparent),
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(start = 12.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.inkask_ic_search), null, Modifier.size(15.dp), tint = Muted)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text("搜索资料与文件夹", color = Muted, fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                    if (query.isNotEmpty()) IconButton(onClick = { search("") }, modifier = Modifier.size(30.dp)) {
                        Icon(painterResource(R.drawable.inkask_ic_close), "清除搜索", Modifier.size(15.dp), tint = Muted)
                    }
                }
            }
        },
    )
}
