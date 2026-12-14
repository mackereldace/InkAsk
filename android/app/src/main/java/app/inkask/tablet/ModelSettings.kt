package app.inkask.tablet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

internal enum class SettingsSection(val title: String, val icon: Int) {
    Reading("阅读", R.drawable.inkask_ic_book_open),
    Ink("手写笔", R.drawable.inkask_ic_pen_line),
    Model("模型服务", R.drawable.inkask_ic_sparkles),
    Templates("提示词", R.drawable.inkask_ic_message_square),
}

@Composable
internal fun SettingToggle(label: String, detail: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(ControlShape).toggleable(value, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = Ink, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            Text(detail, color = Muted, fontSize = 13.sp, lineHeight = 20.sp)
        }
        Switch(value, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedTrackColor = Green, checkedThumbColor = Paper,
            uncheckedTrackColor = Desk, uncheckedThumbColor = Muted, uncheckedBorderColor = Line,
        ))
    }
}

@Composable
private fun StorageSummary(storage: LocalStorage?) {
    if (storage == null) return
    val size = android.text.format.Formatter.formatFileSize(LocalContext.current, storage.bytes)
    Text("本机存储  ·  $size", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    Text("${storage.documents} 份资料  ·  ${storage.notes} 条便签", color = Muted, fontSize = 12.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelSettings(
    model: ReadingModel, active: ModelProfile?, templates: List<JSONObject>,
    preferences: ReaderPreferences, initialSection: SettingsSection, readingOptions: @Composable () -> Unit,
    saveTemplate: (String, String, String, String?) -> Unit,
    storage: LocalStorage?, onChange: () -> Unit, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val first = active?.provider ?: model.providers.first().getString("id")
    var form by remember { mutableStateOf((active ?: model.defaults(first)).copy(key = "")) }
    var protocol by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    val configured = model.profile(form.provider)
    val provider = model.providers.first { it.getString("id") == form.provider }
    var templateId by remember { mutableStateOf(templates.firstOrNull()?.getString("id")) }
    val template = templates.firstOrNull { it.getString("id") == templateId } ?: templates.firstOrNull()
    var title by remember(template?.optString("id")) { mutableStateOf(template?.optString("name").orEmpty()) }
    var body by remember(template?.optString("id")) { mutableStateOf(template?.optString("body").orEmpty()) }

    var providerMenu by remember { mutableStateOf(false) }

    SettingsFrame(initialSection, storage, close) { section, compact ->
        when (section) {
            SettingsSection.Reading -> {
                readingOptions()
                HorizontalDivider(color = Line)
                SettingToggle("页内页码", "按 PDF 文件顺序标记每一页，可在页内拖动。",
                    preferences.pageNumbers, preferences::displayNumbers)
                HorizontalDivider(color = Line)
                SettingToggle("按需 OCR", "停留、选字或追问时，在本机识别缺字的页面。保留手动恢复的原文字层。",
                    preferences.autoOcr, preferences::recognizeScans)
                if (compact) {
                    HorizontalDivider(color = Line)
                    Column { StorageSummary(storage) }
                }
            }
            SettingsSection.Ink -> {
                ReaderInkOptions(preferences, preview = true)
                HorizontalDivider(color = Line)
                val pen = preferences.brush(PdfInkTool.Pen)
                SettingToggle("钢笔压感", "根据落笔力度改变线条粗细。手指仍可翻页和缩放。",
                    pen.pressure) { preferences.changeBrush(pen.copy(pressure = it)) }
            }
            SettingsSection.Model -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(shape = ControlShape, enabled = !checking, onClick = { providerMenu = true }) {
                            Text(provider.getString("name") + "  ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false },
                            containerColor = Paper, shape = ReaderCardShape) {
                            model.providers.forEach { item ->
                                val id = item.getString("id")
                                DropdownMenuItem(text = { Text(item.getString("name")) }, onClick = {
                                    providerMenu = false
                                    if (id != form.provider) {
                                        form = (model.profile(id) ?: model.defaults(id)).copy(key = "")
                                        status = ""
                                        advanced = id == "custom"
                                    }
                                }, trailingIcon = {
                                    if (id == active?.provider) Text("使用中", color = Green, fontSize = 12.sp)
                                })
                            }
                        }
                    }
                    provider.optString("docsURL").takeIf(String::isNotBlank)?.let { link ->
                        TextButton(onClick = { uriHandler.openUri(link) }) { Text("服务商文档") }
                    }
                }
                provider.optString("hint").takeIf(String::isNotBlank)?.let {
                    Text(it, color = Muted, fontSize = 13.sp, lineHeight = 20.sp)
                }
                OutlinedTextField(form.key, { form = form.copy(key = it) }, label = { Text("API Key") },
                    placeholder = { Text(if (configured?.key.isNullOrBlank()) "输入服务商 API Key" else "已保存，留空沿用") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth(),
                    colors = settingsFieldColors())
                OutlinedTextField(form.model, { form = form.copy(model = it) }, label = { Text("模型名称") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                val names = provider.getJSONArray("models")
                if (names.length() > 0) androidx.compose.foundation.lazy.LazyRow {
                    items(names.length()) { index ->
                        val name = names.getString(index)
                        Control(name, active = form.model == name) { form = form.copy(model = name) }
                    }
                }
                if (advanced || form.provider == "custom") OutlinedTextField(form.url, { form = form.copy(url = it) },
                    label = { Text("服务地址") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                else Column(Modifier.fillMaxWidth().background(PaleGreen, ControlShape).padding(12.dp)) {
                    Text("接口地址", color = Muted, fontSize = 12.sp)
                    Text(form.url, color = Green, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val endpoints = provider.optJSONArray("alternateURLs").objects()
                if (endpoints.isNotEmpty()) {
                    val default = provider.getString("baseURL")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Control("默认地址", active = form.url == default) { form = form.copy(url = default) }
                        endpoints.forEach { endpoint ->
                            val url = endpoint.getString("url")
                            Control(endpoint.getString("name"), active = form.url == url) { form = form.copy(url = url) }
                        }
                    }
                }
                Control(if (advanced) "高级设置 ▴" else "高级设置 ▾", "高级设置") { advanced = !advanced }
                if (advanced) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        Control(form.protocol + " ▾", "API 协议") { protocol = true }
                        DropdownMenu(expanded = protocol, onDismissRequest = { protocol = false }, shape = ControlShape,
                            containerColor = Paper, tonalElevation = 0.dp) {
                            listOf("responses", "chat-completions", "anthropic").forEach {
                                DropdownMenuItem(text = { Text(it) }, onClick = { form = form.copy(protocol = it); protocol = false })
                            }
                        }
                    }
                }
                SettingToggle("图片输入", "允许把附图和解析页图提交给这个模型。", form.images) { form = form.copy(images = it) }
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(shape = ControlShape, enabled = !checking, onClick = {
                        val requested = form
                        checking = true
                        status = "正在测试连接…"
                        scope.launch {
                            try {
                                model.stream(model.validated(requested), "请只回答 OK。", emptyList(), emptyList(), true).collect()
                                status = "测试通过。"
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (error: Exception) { status = error.localizedMessage ?: "连接测试失败。" }
                            finally { checking = false }
                        }
                    }) { Text("测试连接") }
                    Button(shape = ControlShape, enabled = !checking, onClick = {
                        val requested = form
                        checking = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { model.save(requested) }
                                onChange()
                                form = (model.active() ?: requested).copy(key = "")
                                status = "已保存并使用。"
                            } catch (error: Exception) { status = error.localizedMessage ?: "无法保存模型配置。" }
                            finally { checking = false }
                        }
                    }) { Text("保存并使用") }
                    if (configured != null) Control("移除配置", enabled = !checking) {
                        val id = form.provider
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { model.remove(id) } }.onSuccess {
                                onChange()
                                form = model.defaults(id)
                                status = "已移除配置。"
                            }.onFailure { status = "无法移除配置。" }
                        }
                    }
                }
                if (status.isNotBlank()) Text(status, color = Muted, fontSize = 13.sp)
            }
            SettingsSection.Templates -> {
                if (template == null) Text("在阅读器中打开设置，即可编辑这份 PDF 的提问模板。", color = Muted)
                else {
                    androidx.compose.foundation.lazy.LazyRow { items(templates.size) { index ->
                        val item = templates[index]
                        Control(item.getString("name"), active = item.getString("id") == templateId) { templateId = item.getString("id") }
                    } }
                    OutlinedTextField(title, { title = it }, label = { Text("模板名称") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                    OutlinedTextField(body, { body = it }, label = { Text("模板内容") }, minLines = 7, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val id = template.getString("id")
                        Button(enabled = title.isNotBlank() && body.isNotBlank(),
                            onClick = { saveTemplate(id, title, body, null) }, shape = ControlShape) { Text("保存模板") }
                        Control("另存为模板", enabled = title.isNotBlank() && body.isNotBlank()) {
                            val copy = UUID.randomUUID().toString()
                            saveTemplate(id, "$title · 副本", body, copy)
                            templateId = copy
                        }
                        Control("恢复默认内容") {
                            body = model.defaultTemplate(template.getString("task")).getString("body")
                            saveTemplate(id, title, body, null)
                        }
                    }
                    Text("支持 {{task}}、{{selected_text}}、{{question}}、{{context_with_source_ids}} 等变量。",
                        color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun SettingsFrame(
    initialSection: SettingsSection, storage: LocalStorage?, close: () -> Unit,
    content: @Composable ColumnScope.(SettingsSection, Boolean) -> Unit,
) {
    var section by remember { mutableStateOf(initialSection) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = Paper, shape = RoundedCornerShape(22.dp),
            modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth(.94f)
                .heightIn(max = 620.dp).fillMaxHeight(.90f).imePadding().semantics { paneTitle = "设置" }) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxWidth < 640.dp
                val padding = if (compact) 16.dp else 28.dp
                Row(Modifier.fillMaxSize()) {
                    if (!compact) {
                        Column(Modifier.width(190.dp).fillMaxHeight().background(Bar).padding(14.dp)
                            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("设置", Modifier.padding(start = 12.dp, top = 10.dp, bottom = 18.dp),
                                fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                            SettingsSection.entries.forEach { item ->
                                SettingsTab(item, section == item, compact = false, Modifier.fillMaxWidth()) { section = item }
                            }
                            Spacer(Modifier.weight(1f))
                            Column(Modifier.padding(start = 11.dp, bottom = 10.dp, top = 18.dp)) { StorageSummary(storage) }
                        }
                        VerticalDivider(color = Line)
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Row(Modifier.fillMaxWidth().padding(start = padding, end = 14.dp, top = 13.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(if (compact) "设置" else section.title,
                                Modifier.weight(1f).semantics { heading() }, color = Ink, fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold)
                            Control("×", "关闭设置", action = close)
                        }
                        if (compact) Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
                            SettingsSection.entries.forEach { item ->
                                SettingsTab(item, section == item, true, Modifier.weight(1f)) { section = item }
                            }
                        }
                        HorizontalDivider(color = Line)
                        key(section) {
                            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                                .padding(horizontal = padding, vertical = 17.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                content(section, compact)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    item: SettingsSection, active: Boolean, compact: Boolean, modifier: Modifier, select: () -> Unit,
) {
    Row(modifier.heightIn(min = 46.dp).clip(ControlShape).background(if (active) PaleGreen else
        androidx.compose.ui.graphics.Color.Transparent).clickable(role = Role.Tab, onClick = select)
        .semantics { selected = active }.padding(horizontal = if (compact) 2.dp else 12.dp),
        horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (!compact) Icon(painterResource(item.icon), null, Modifier.size(18.dp), tint = if (active) Green else Muted)
        Text(item.title, color = if (active) Green else Muted, fontSize = if (compact) 13.sp else 14.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

@Composable
internal fun settingsFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Green, unfocusedBorderColor = Line,
    focusedContainerColor = Bar, unfocusedContainerColor = Bar,
)
