package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.coneSolid
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block that keeps a segment of a countersink, its cone cut off flat at the bottom: the block's side cuts the cone in
 * a hyperbola, and the flat takes the hyperbola's crest away, so the edge the cone is drafted about is in two pieces.
 */
class DraftAboutAPartedEdgeTest {
    private val block = box(LENGTH, WIDTH, TOP, Vec3(SIDE, -WIDTH / 2, 0.0))

    // At height z the countersink is z wide, from the flat at [FLOOR] up.
    private val countersink = Booleans.subtract(
        checkNotNull(coneSolid(Cone(Frame.WORLD, 0.0, 1.0), block.bounds, WIDTH, "cone", Tolerance.DEFAULT)),
        box(4 * WIDTH, 4 * WIDTH, 4 * WIDTH, Vec3(-2 * WIDTH, -2 * WIDTH, FLOOR - 4 * WIDTH), "below"),
    ).orThrow()
    private val body = Booleans.subtract(block, countersink).orThrow()

    /** Of the countersink's segment at height [z], what the block's side leaves. */
    private fun segment(z: Double) = acos(SIDE / z) * z * z - SIDE * sqrt(z * z - SIDE * SIDE)

    /** The area over the hyperbola laid [out] into the open, between the flat and the top. */
    private fun over(out: Double): Double {
        val laid = (0..STEPS).map { i ->
            val y = WIDTH / 2 * i / STEPS
            val z = sqrt(SIDE * SIDE + y * y)
            val long = sqrt(z * z + y * y)
            (y - out * y / long) to (z + out * z / long)
        }
        return 2 * laid.zipWithNext { (y0, z0), (y1, z1) ->
            (z1.coerceIn(FLOOR, TOP) - z0.coerceIn(FLOOR, TOP)) * (y0 + y1) / 2
        }.sum()
    }

    private fun summed(from: Double, to: Double, of: (Double) -> Double): Double =
        (0 until SLICES).sumOf { of(from + (to - from) * (it + 0.5) / SLICES) } * (to - from) / SLICES

    /** Drafted about both pieces, the face runs on through the block between its top and the flat, and leaves no wall. */
    @Test
    fun aConeDraftedAboutBothPiecesOfItsEdgeRunsOnThroughTheBlock() {
        val cone = body.faces.single { it.surface is Cone }
        val drafted = Shells.draft(body, setOf(cone.name), ANGLE, Frame(Vec3(SIDE, 0.0, 0.0), Vec3.Y, -Vec3.Z)).orThrow()
        val taken = summed(0.0, LENGTH) { over(it * tan(ANGLE)) } - summed(FLOOR, TOP, ::segment)
        val volume = checkedProperties(body).volume
        assertNear(taken, volume - checkedProperties(drafted).volume, 1e-3, "all over the drafted face cut away:")
        assertEquals(body.faces.size + 1, drafted.faces.size, "the faces the block had, its top now in two")
        assertTrue(drafted.faces.none { it.surface is Cone }, "nothing of the cone left")
    }

    private companion object {
        const val SIDE = 8.9
        const val LENGTH = 3.0
        const val WIDTH = 16.0
        const val FLOOR = 9.0
        const val TOP = 10.0
        const val ANGLE = PI / 60
        const val STEPS = 20_000
        const val SLICES = 200
    }
}
