package app.inkask.tablet

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class ReaderPreferences(private val store: SharedPreferences) {
    var pageNumbers by mutableStateOf(store.getBoolean("show-page-numbers", false))
        private set
    var autoOcr by mutableStateOf(store.getBoolean("auto-ocr", true))
        private set
    var inkTool by mutableStateOf(PdfInkTool.entries.find { it.name == store.getString("ink-tool", null) } ?: PdfInkTool.Pen)
        private set
    var eraserSize by mutableStateOf(InkWidth.entries.find { it.name == store.getString("eraser-size", null) } ?: InkWidth.Regular)
        private set
    private var pen by mutableStateOf(loadBrush("pen", InkBrush()))
    private var marker by mutableStateOf(loadBrush("marker", InkBrush(InkTone.Gold, marker = true)))

    fun displayNumbers(show: Boolean) {
        pageNumbers = show
        store.edit().putBoolean("show-page-numbers", show).apply()
    }

    fun recognizeScans(enabled: Boolean) {
        autoOcr = enabled
        store.edit().putBoolean("auto-ocr", enabled).apply()
    }

    fun changeEraserSize(value: InkWidth) {
        eraserSize = value
        store.edit().putString("eraser-size", value.name).apply()
    }

    fun chooseTool(tool: PdfInkTool) {
        inkTool = tool
        store.edit().putString("ink-tool", tool.name).apply()
    }

    private fun loadBrush(key: String, preset: InkBrush): InkBrush = preset.copy(
        tone = InkTone.entries.find { it.name == store.getString("$key-tone", null) } ?: preset.tone,
        width = InkWidth.entries.find { it.name == store.getString("$key-width", null) } ?: preset.width,
        pressure = store.getBoolean("$key-pressure", true),
    )

    fun brush(tool: PdfInkTool = inkTool) = if (tool == PdfInkTool.Highlighter) marker else pen

    fun changeBrush(brush: InkBrush) {
        val key = if (brush.marker) "marker" else "pen"
        if (brush.marker) marker = brush else pen = brush
        store.edit().putString("$key-tone", brush.tone.name).putString("$key-width", brush.width.name)
            .putBoolean("$key-pressure", brush.pressure).apply()
    }
}
