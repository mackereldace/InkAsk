package app.inkask.tablet

import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed

// The screen and the pen can be separate input devices. On a combined
// digitizer, device capabilities alone never identify the current pointer.
internal fun penCapable(registeredSources: Int?, eventSource: Int): Boolean {
    val sources = registeredSources ?: eventSource
    return sources and InputDevice.SOURCE_STYLUS == InputDevice.SOURCE_STYLUS ||
        sources and InputDevice.SOURCE_BLUETOOTH_STYLUS == InputDevice.SOURCE_BLUETOOTH_STYLUS
}

internal fun matchesPenTool(type: PointerType, nativeTool: Int): Boolean = when (type) {
    PointerType.Stylus -> nativeTool == MotionEvent.TOOL_TYPE_STYLUS
    PointerType.Eraser -> nativeTool == MotionEvent.TOOL_TYPE_ERASER
    else -> false
}

// Android can cancel only the lifting palm while the pen is still down.
internal fun validPenSample(action: Int, targetsPen: Boolean, pressed: Boolean, canceled: Boolean): Boolean =
    when (action) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> pressed
        MotionEvent.ACTION_UP -> targetsPen && !pressed && !canceled
        MotionEvent.ACTION_POINTER_UP -> if (targetsPen) !pressed && !canceled else pressed
        else -> false
    }

// Android view dispatch can clear FLAG_CANCELED on the final ACTION_UP.
// Keep the incoming cancellation and native event only during this dispatch.
internal class PenDispatch {
    var current: MotionEvent? = null
        private set
    private var canceledId = MotionEvent.INVALID_POINTER_ID

    fun canceled(id: Int): Boolean = canceledId == id

    inline fun forward(event: MotionEvent, send: (MotionEvent) -> Boolean): Boolean {
        val previous = current
        val previousId = canceledId
        current = event
        canceledId = if ((event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_POINTER_UP) &&
            event.flags and MotionEvent.FLAG_CANCELED != 0) event.getPointerId(event.actionIndex)
        else MotionEvent.INVALID_POINTER_ID
        return try {
            send(event)
        } finally {
            current = previous
            canceledId = previousId
        }
    }
}

// PointerId is assigned by Compose. Android's pointer ID lives in a
// separate namespace and its array index can change as other fingers lift.
internal class PenContact private constructor(
    private var id: PointerId,
    private val device: Int,
    private val nativeId: Int,
    private val type: PointerType,
    private val downTime: Long,
) {
    companion object {
        fun begin(raw: MotionEvent?, change: PointerInputChange): PenContact? {
            if (raw == null || change.isConsumed || !change.changedToDownIgnoreConsumed()) return null
            if (raw.actionMasked != MotionEvent.ACTION_DOWN && raw.actionMasked != MotionEvent.ACTION_POINTER_DOWN) return null
            val index = raw.actionIndex
            if (index !in 0 until raw.pointerCount || !matchesPenTool(change.type, raw.getToolType(index))) return null
            val hardware = raw.device?.takeUnless { it.isVirtual }
            if (!penCapable(hardware?.sources, raw.source)) return null
            return PenContact(change.id, raw.deviceId, raw.getPointerId(index), change.type, raw.downTime)
        }
    }

    private var reindexing = false

    private fun nativeIndex(raw: MotionEvent): Int {
        if (raw.deviceId != device || raw.downTime != downTime) return -1
        val index = raw.findPointerIndex(nativeId)
        return if (index >= 0 && matchesPenTool(type, raw.getToolType(index))) index else -1
    }

    // When pointer zero (a palm) lifts, Compose can cancel its old pointer
    // stream and assign a new ID to the same pen. Only follow that handoff
    // if Android is still dispatching the original physical pen's event.
    fun isHandoff(incoming: MotionEvent?): Boolean =
        reindexing && incoming != null && (incoming.actionMasked == MotionEvent.ACTION_MOVE ||
            incoming.actionMasked == MotionEvent.ACTION_UP || incoming.actionMasked == MotionEvent.ACTION_POINTER_UP) &&
            nativeIndex(incoming) >= 0

    fun change(raw: MotionEvent?, changes: List<PointerInputChange>): PointerInputChange? {
        changes.firstOrNull { it.id == id }?.let { return it }
        if (!isHandoff(raw)) return null
        return changes.singleOrNull { it.type == type }?.also { id = it.id }
    }

    // -1 invalidates the entire draft, including any eraser hits.
    fun index(raw: MotionEvent, change: PointerInputChange, dispatch: PenDispatch? = null): Int {
        if (change.id != id || change.type != type) return -1
        val index = nativeIndex(raw)
        if (index < 0) return -1
        val canceled = raw.flags and MotionEvent.FLAG_CANCELED != 0 || dispatch?.canceled(nativeId) == true
        if (!validPenSample(raw.actionMasked, raw.actionIndex == index, change.pressed, canceled)) return -1
        reindexing = raw.actionMasked == MotionEvent.ACTION_POINTER_UP && raw.actionIndex == 0 && index != 0
        return index
    }
}
