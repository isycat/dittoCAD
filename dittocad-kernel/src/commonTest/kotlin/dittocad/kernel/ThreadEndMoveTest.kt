package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TURNS = 3
private const val SIDE = 16.0
private const val TOP = 4.0

/** A thread's ridge in a bore of [bore], cut square to its axis at [low] and at [TOP], as a threaded hole's end face cuts it. */
private fun slab(bore: Double, low: Double): Body {
    val drill = cylinder(bore, 10.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
    val block = Booleans.subtract(box(SIDE, SIDE, TOP + 2.0, Vec3(-SIDE / 2, -SIDE / 2, 0.0)), drill).orThrow()
    val outer = Booleans.intersect(block, threadRidge(TURNS)).orThrow()
    return Booleans.intersect(outer, box(SIDE, SIDE, TOP - low, Vec3(-SIDE / 2, -SIDE / 2, low))).orThrow()
}

/**
 * A threaded hole's end face pushed in along its thread: the corners where it cuts the flanks slide round the thread,
 * half a turn for half a pitch. A shift's guess that corners go straight along kept the corner from sliding along the
 * edge between the two flank faces that stay, steps from the corner's tangent planes ran off the flanks, and the edge
 * the end face cuts in a flank, taken half round the axis, was taken for one whose corners had passed each other. Each
 * move makes the slab an end face that far in makes.
 */
class ThreadEndMoveTest {
    @Test
    fun aThreadedHolesEndFaceMovesAlongItsThread() {
        listOf(Triple(3.2, 2.1, -0.3), Triple(3.2, 2.1, -0.6), Triple(3.6, 2.3, -0.9)).forEach { (bore, low, by) ->
            val slab = slab(bore, low)
            val end = slab.faces.single { face -> (face.surface as? Plane)?.let { abs(it.frame.origin.z - low) < 1e-9 } == true }
            val moved = Shells.moveFace(slab, end.name, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved))
            val (got, made) = MassProperties.of(moved).volume to MassProperties.of(slab(bore, low - by)).volume
            assertTrue(abs(got - made) <= 1e-9 * made, "bore $bore, end at $low moved by $by: $got, an end at ${low - by} leaves $made")
        }
    }
}
