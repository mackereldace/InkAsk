package app.inkask.tablet

import androidx.compose.ui.geometry.Offset

internal class DragReleaseVelocity(downTime: Long, downPosition: Offset) {
    private data class Sample(val time: Long, val position: Offset)
    private val samples = ArrayDeque<Sample>().apply { add(Sample(downTime, downPosition)) }

    fun sample(time: Long, position: Offset) {
        val latest = samples.last()
        if (time <= latest.time || position == latest.position) return
        while (samples.size > 1 && time - samples[1].time > 52L) samples.removeFirst()
        samples.addLast(Sample(time, position))
    }

    fun panRelease(time: Long): Offset {
        val last = samples.last()
        val startTime = maxOf(samples.first().time, time - 32L)
        val elapsed = time - startTime
        if (elapsed < 5L || last.time <= startTime) return Offset.Zero
        val firstAfter = samples.indexOfFirst { it.time > startTime }
        val before = samples[firstAfter - 1]
        val after = samples[firstAfter]
        val fraction = (startTime - before.time).toFloat() / (after.time - before.time)
        val start = before.position + (after.position - before.position) * fraction
        // Average measured motion near lift-off, including time spent slowing to a stop.
        return (last.position - start) * (1_000f / elapsed)
    }

    fun release(time: Long, position: Offset): Offset {
        if (time - samples.last().time > 48L) return Offset.Zero
        sample(time, position)
        val first = samples.first()
        val last = samples.last()
        val duration = last.time - first.time
        if (duration !in 5L..86L) return Offset.Zero
        return (last.position - first.position) * (1000f / duration)
    }
}
