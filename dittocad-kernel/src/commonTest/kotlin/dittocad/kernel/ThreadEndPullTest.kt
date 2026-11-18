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

private const val SIDE = 16.0
private const val LOW = 2.1

/** A thread's ridge of [turns] in a bore of [bore], cut square to its axis at [LOW] and at [top], as a threaded hole's end faces cut it. */
private fun slab(turns: Int, bore: Double, top: Double): Body {
    val drill = cylinder(bore, 10.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
    val block = Booleans.subtract(box(SIDE, SIDE, 7.0, Vec3(-SIDE / 2, -SIDE / 2, 0.0)), drill).orThrow()
    val outer = Booleans.intersect(block, threadRidge(turns)).orThrow()
    return Booleans.intersect(outer, box(SIDE, SIDE, top - LOW, Vec3(-SIDE / 2, -SIDE / 2, LOW))).orThrow()
}

/**
 * A threaded hole's end face pulled out past where its flanks' surfaces end: a file ends a thread's B-spline flanks a
 * little past the face that cuts them, and the corners where the face cuts them slide on round the thread. The flanks
 * ran on straight from their ends, and the corners were sought by steps from their tangent planes, which ran off them.
 * The flanks now run on round their helix, as their nets repeat, and the corners are followed along where they meet:
 * the slab is the one a longer thread leaves cut that much higher.
 */
class ThreadEndPullTest {
    @Test
    fun aThreadedHolesEndFacePullsOutAlongItsThread() {
        listOf(Triple(3.2, 4.5, 0.5), Triple(3.6, 4.5, 0.8), Triple(3.2, 4.3, 0.8)).forEach { (bore, top, by) ->
            val slab = slab(3, bore, top)
            val end = slab.faces.single { face -> (face.surface as? Plane)?.let { abs(it.frame.origin.z - top) < 1e-9 } == true }
            val pulled = Shells.moveFace(slab, end.name, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(pulled))
            val (got, made) = MassProperties.of(pulled).volume to MassProperties.of(slab(4, bore, top + by)).volume
            val said = "bore $bore, end at $top pulled $by: $got, a longer thread cut at ${top + by} leaves $made"
            assertTrue(abs(got - made) <= 1e-9 * made, said)
        }
    }
}
