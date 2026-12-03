package app.inkask.tablet

import androidx.compose.ui.geometry.Offset

private const val CarryPauseMillis = 68L
private const val CarryFullMillis = 80L
private const val CarryEndMillis = 260L

internal class PdfFlingCarry(
    private val previous: Offset, private val downTime: Long, private val origin: Offset,
    private val minimumSpeed: Float, private val reversalSlop: Float,
) {
    private val previousSpeed = previous.getDistance()
    private val direction = previous / previousSpeed
    private var latestTime = downTime
    private var latestPosition = origin
    private var furthest = 0f
    private var eligible = true

    fun track(time: Long, position: Offset) {
        if (!eligible || time <= latestTime || position == latestPosition) return
        val travel = (position - origin).dot(direction)
        eligible = time - latestTime < CarryPauseMillis && furthest - travel <= reversalSlop
        latestTime = time
        latestPosition = position
        furthest = maxOf(furthest, travel)
    }

    fun release(time: Long, velocity: Offset): Offset {
        val speed = velocity.getDistance()
        if (!eligible || time - latestTime >= CarryPauseMillis || speed < minimumSpeed) return velocity
        val newDirection = velocity / speed
        val residual = previous.dot(newDirection)
        if (residual < previousSpeed * .8f) return velocity
        // Fade the benefit in as the new swipe approaches the speed of the interrupted fling.
        val ratio = ((speed / residual - .5f) * 2f).coerceIn(0f, 1f)
        val strength = ratio * ratio * (3f - 2f * ratio)
        val recency = ((CarryEndMillis - (time - downTime)).toFloat() / (CarryEndMillis - CarryFullMillis))
            .coerceIn(0f, 1f)
        return velocity + newDirection * (residual * .45f * strength * recency)
    }

    private fun Offset.dot(other: Offset): Float = x * other.x + y * other.y
}

// At a boundary or on a stationary axis the decay may report unusable velocity.
internal fun pdfFlingVelocityOnMovedAxes(velocity: Offset, moved: Offset): Offset = Offset(
    velocity.x.takeIf { moved.x != 0f && it.isFinite() } ?: 0f,
    velocity.y.takeIf { moved.y != 0f && it.isFinite() } ?: 0f,
)
