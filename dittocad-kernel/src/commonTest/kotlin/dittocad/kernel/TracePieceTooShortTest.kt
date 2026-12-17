package dittocad.kernel

import dittocad.kernel.geometry.Trace
import dittocad.kernel.math.Vec3
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A traced piece shorter than its knots' coordinates resolve runs the way its tangents say: a curve where a groove's
 * flat side touches a tyre ended in such a piece, its first two control points rounded to one, and it had no direction
 * there at all, which stopped a shell of the wheel on a fault.
 */
class TracePieceTooShortTest {
    @Test
    fun aPieceOneStepOfItsCoordinatesLongRunsAlongItsTangent() {
        val start = Vec3(RADIUS, 0.0, 0.0)
        val end = Vec3(RADIUS.nextUp(), 0.0, 0.0)
        val trace = Trace(listOf(start, end), listOf(Vec3.X, Vec3.X), false, listOf(0.0))
        val piece = trace.pieceAt(0.0)
        assertEquals(Vec3.X, piece.velocity(piece.from))
        assertEquals(Vec3.X, piece.velocity(piece.to))
    }

    private companion object {
        const val RADIUS = 16.0
    }
}
