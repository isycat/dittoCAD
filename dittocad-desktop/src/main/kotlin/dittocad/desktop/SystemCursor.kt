package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import java.awt.Point
import java.awt.event.MouseEvent
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import kotlin.math.abs

/**
 * Where the system's own cursor is, to the screen's pixel: Windows gives the window whole points, which on a screen
 * scaled to 150% are a pixel and a half apiece, so a slow drag moved the view in steps of a point. Read through
 * user32's GetCursorPos, which gives the cursor in the screen's own pixels, once for a move handed on, into memory
 * kept for it: nothing is made per read. Elsewhere than Windows, and where the cursor is not where the event says, as
 * for an event posted inside the app, nothing is added.
 */
internal class SystemCursor {
    private val getCursorPos: MethodHandle? = if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) {
        null
    } else {
        runCatching {
            val user32 = SymbolLookup.libraryLookup("user32", Arena.global())
            Linker.nativeLinker().downcallHandle(
                user32.find("GetCursorPos").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
            )
        }.getOrNull()
    }
    private val point: MemorySegment? = getCursorPos?.let { Arena.global().allocate(POINT_BYTES) }

    /**
     * The part of a point, in the window's pixels, that [event]'s place rounded away, as the cursor stands now: none
     * where the cursor cannot be read or is more than a point and a half from where the event says it is.
     */
    fun fractionOf(event: MouseEvent): Offset {
        val read = getCursorPos ?: return Offset.Zero
        val at = point ?: return Offset.Zero
        val got = runCatching { read.invoke(at) as Int }.getOrNull() ?: return Offset.Zero
        if (got == 0) return Offset.Zero
        val configuration = event.component?.graphicsConfiguration ?: return Offset.Zero
        val scale = configuration.defaultTransform
        val bounds = configuration.bounds
        val cursor = Point(at.get(ValueLayout.JAVA_INT, 0L), at.get(ValueLayout.JAVA_INT, Int.SIZE_BYTES.toLong()))
        return fractionAt(cursor, bounds.location, scale.scaleX to scale.scaleY, event.locationOnScreen)
    }

    internal companion object {
        private const val POINT_BYTES = 8L

        // Further than this from where the event says, in points, the cursor is not where the event came from.
        private const val MOST_POINTS = 1.5

        /**
         * The part of a point, in the window's pixels, between where the [cursor] in the screen's pixels is and the place
         * [on] in points that its event gives, on a screen whose origin is at [origin] and which is scaled by [scale]
         * across and down. Java places a screen's origin at its own pixel, and its points out from there, a pixel being
         * 1/scale of a point.
         */
        fun fractionAt(cursor: Point, origin: Point, scale: Pair<Double, Double>, on: Point): Offset {
            val dx = pointsOff(cursor.x, origin.x, scale.first, on.x)
            val dy = pointsOff(cursor.y, origin.y, scale.second, on.y)
            if (abs(dx) > MOST_POINTS || abs(dy) > MOST_POINTS) return Offset.Zero
            return Offset((dx * scale.first).toFloat(), (dy * scale.second).toFloat())
        }

        /** How many points along one axis the cursor at [pixel] is from [on], on a screen from [origin] scaled by [scale]. */
        private fun pointsOff(pixel: Int, origin: Int, scale: Double, on: Int): Double = origin + (pixel - origin) / scale - on
    }
}
