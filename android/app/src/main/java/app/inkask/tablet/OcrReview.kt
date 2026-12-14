package app.inkask.tablet

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class OcrRow(val original: String, val boxes: List<JSONObject>)

private fun String.compactOcr() = filterNot(Char::isWhitespace)

// Old projects have word boxes but no line numbers. Match them in text order.
// Never assign a crop to a line if the positions cannot be verified.
internal fun JSONObject.ocrRows(): List<OcrRow> {
    val source = optJSONObject("ocrOriginal") ?: this
    val lines = source.optString("text").lines()
    val words = source.optJSONArray("words").objects()
    val groups = words.groupBy { it.optInt("line", -1) }
    if (-1 !in groups) return lines.mapIndexed { i, line -> OcrRow(line, groups[i].orEmpty()) }
    var cursor = 0
    return lines.map { line ->
        val compact = line.compactOcr()
        val begin = cursor
        var offset = 0
        while (cursor < words.size && offset < compact.length) {
            val next = words[cursor].optString("text").compactOcr()
            if (!compact.startsWith(next, offset)) break
            offset += next.length
            cursor++
        }
        if (offset != compact.length) return emptyList()
        OcrRow(line, words.subList(begin, cursor))
    }.takeIf { cursor == words.size }.orEmpty()
}

private fun OcrRow.updatedWords(index: Int, replacement: String): List<JSONObject> {
    if (original == replacement || boxes.isEmpty()) return boxes
    fun word(text: String, rect: JSONArray) = JSONObject().put("text", text).put("line", index).put("rect", rect)
    val before = boxes.map { it.optString("text").compactOcr() }
    val after = replacement.compactOcr()
    val joined = before.joinToString("")
    // The common case of a misread glyph keeps all original hit targets.
    if (joined.length == after.length && after.none { it.isSurrogate() }) {
        var at = 0
        return boxes.mapIndexed { i, box ->
            val end = at + before[i].length
            word(after.substring(at, end), box.getJSONArray("rect")).also { at = end }
        }
    }
    // Insertions and deletions lack trustworthy per-glyph coordinates. Keep
    // untouched words selectable and use the union of just the changed boxes.
    var left = 0
    var right = boxes.size
    var start = 0
    var end = after.length
    while (left < right && after.startsWith(before[left], start)) start += before[left++].length
    while (right > left && end - before[right - 1].length >= start &&
        after.startsWith(before[right - 1], end - before[right - 1].length)) end -= before[--right].length
    if (left == right && end > start) {
        if (left > 0) start -= before[--left].length else end += before[right++].length
    }
    return buildList {
        addAll(boxes.take(left))
        if (end > start) {
            val bounds = boxes.subList(left, right).map { it.getJSONArray("rect") }
            val rect = JSONArray(listOf(bounds.minOf { it.getDouble(0) }, bounds.minOf { it.getDouble(1) },
                bounds.maxOf { it.getDouble(2) }, bounds.maxOf { it.getDouble(3) }))
            add(word(if (start == 0 && end == after.length) replacement else after.substring(start, end), rect))
        }
        addAll(boxes.drop(right))
    }
}

internal fun JSONObject.saveOcrReview(snapshot: JSONObject, lines: List<String>) {
    val page = pageRecord(snapshot.getInt("page"))
    require(page != null && page.optString("source") == "ocr" && page.optString("text") == snapshot.optString("text") &&
        page.optJSONObject("analysis")?.toString() == snapshot.optJSONObject("analysis")?.toString()) {
        "本页文字或解析已更新，请重新打开校对。"
    }
    val rows = page.ocrRows()
    require(rows.isNotEmpty() && rows.size == lines.size) { "原稿行数已变更，请重新打开校对。" }
    val changes = rows.indices.filter { rows[it].original != lines[it] }
    if (changes.isEmpty()) {
        val original = page.optJSONObject("ocrOriginal") ?: return
        for (key in listOf("text", "words", "analysis")) page.put(key, original.opt(key))
        page.remove("ocrOriginal")
        return
    }
    require(changes.all { lines[it].isNotBlank() && !lines[it].contains('\n') && !lines[it].contains('\r') }) {
        "校对内容需为非空的一行。"
    }
    if (!page.has("ocrOriginal")) page.put("ocrOriginal", JSONObject(page, arrayOf("text", "words", "analysis")))
    val boxes = rows.flatMapIndexed { i, row -> row.updatedWords(i, lines[i]) }
    page.put("text", lines.joinToString("\n")).put("words", JSONArray(boxes))
    page.remove("analysis")
}

@Composable
private fun OcrCrop(pdf: NativePdf, page: Int, row: OcrRow) {
    var failed by remember(row) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, row) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val rects = JSONArray(row.boxes.map { it.getJSONArray("rect") })
                val anchor = JSONObject().put("page", page).put("rects", rects)
                val size = pdf.size(page)
                val range = anchor.pdfRange(size)
                val area = range.bounds()
                val pad = (area.height() * .18f).coerceIn(1.5f, 6f)
                area.inset(-pad, -pad)
                area.intersect(0f, 0f, size.width.toFloat(), size.height.toFloat())
                val bytes = pdf.crop(PdfRange(page, "", listOf(area)), 0)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
            }.getOrNull()
        }
        failed = value == null
    }
    Box(Modifier.fillMaxWidth().height(74.dp).clip(ControlShape).background(Bar).padding(12.dp),
        contentAlignment = Alignment.Center) {
        image?.let { Image(it, "原文行截图", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            ?: Text(if (row.boxes.isEmpty() || failed) "此行没有可预览的位置" else "读取原文…", color = Muted, fontSize = 13.sp)
    }
}

@Composable
internal fun OcrReviewDialog(
    doc: Opened, workspace: Workspace, snapshot: JSONObject,
    onChange: (JSONObject) -> Unit, close: () -> Unit,
) {
    val page = snapshot.getInt("page")
    val rows = remember(snapshot) { snapshot.ocrRows() }
    val initial = remember(snapshot) { snapshot.getString("text").lines() }
    val lines = remember(snapshot) { initial.toMutableStateList() }
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    var current by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    if (rows.isEmpty() || rows.size != lines.size) {
        AlertDialog(onDismissRequest = close, title = { Text("无法对齐原稿") },
            text = { Text("旧版识别结果缺少行位置。请先用圆盘重新识别本页。") },
            confirmButton = { TextButton(onClick = close) { Text("知道了") } })
        return
    }
    val modified = lines.indices.count { rows[it].original != lines[it] }
    val valid = lines.indices.all { lines[it].isNotBlank() || lines[it] == rows[it].original }
    fun save() {
        val edits = lines.toList()
        busy = true
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    workspace.update(doc.item.id) { it.saveOcrReview(snapshot, edits) }
                }
                onChange(saved)
                close()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "校对未能保存。" }
            finally { busy = false }
        }
    }

    Dialog({ if (!busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 736.dp).fillMaxWidth(.94f).heightIn(max = 628.dp).fillMaxHeight(.92f)
            .imePadding().semantics { paneTitle = "校对本页 OCR" }, shape = RoundedCornerShape(22.dp), color = Paper) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("校对第 " + page + " 页", Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text("已修改 " + modified + " 行", color = Muted, fontSize = 13.sp)
                }
                key(current) {
                    OcrCrop(doc.pdf, page, rows[current])
                    OutlinedTextField(lines[current], {
                        lines[current] = it.replace('\n', ' ').replace('\r', ' ')
                        error = ""
                    }, Modifier.fillMaxWidth(), label = { Text("第 " + (current + 1) + " 行") },
                        enabled = !busy, isError = lines[current].isBlank() && rows[current].original.isNotBlank(),
                        maxLines = 3, shape = ControlShape, colors = settingsFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = {
                            if (current < lines.lastIndex) {
                                current++
                                scope.launch { scroll.animateScrollToItem(current) }
                            }
                        }))
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(rows.size) { i ->
                        val active = i == current
                        Row(Modifier.fillMaxWidth().clip(ControlShape).background(if (active) PaleGreen else Paper)
                            .clickable(enabled = !busy) { current = i }.semantics { selected = active }
                            .padding(horizontal = 12.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text((i + 1).toString(), Modifier.width(34.dp), color = Muted, fontSize = 12.sp)
                            Text(lines[i], Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontSize = 14.sp, color = if (active) Green else Ink)
                            if (lines[i] != rows[i].original) Text("已改", color = Green, fontSize = 12.sp)
                        }
                    }
                }
                val status = when {
                    error.isNotEmpty() -> error
                    !valid -> "校对的行不能为空。"
                    snapshot.currentPdfAnalysis() != null -> "修改文字后，本页需要重新进行 AI 解析。"
                    else -> "用于选字和后续提问。原 PDF 与已有便签保持不变。"
                }
                Text(status, color = if (!valid || error.isNotEmpty()) MaterialTheme.colorScheme.error else Muted, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = modified > 0 && !busy, onClick = {
                        rows.forEachIndexed { i, row -> lines[i] = row.original }
                    }) { Text("恢复原稿") }
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = close) { Text("取消") }
                    Button(enabled = !busy && lines.toList() != initial && valid, shape = ControlShape, onClick = ::save) { Text("保存") }
                }
            }
        }
    }
}
