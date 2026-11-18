package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TURNS = 3
private const val PITCH = 1.25
private const val BORE = 3.4
private const val SIDE = 16.0
private const val HEIGHT = 1.0 + TURNS * PITCH + 1.0
private const val BY = 0.08

/** A thread's ridge in a bore, as a file's threaded hole gives it: the slab of it between two planes square to its axis. */
private fun slab(bore: Double): Body {
    val drill = cylinder(bore, HEIGHT + 2.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
    val block = Booleans.subtract(box(SIDE, SIDE, HEIGHT, Vec3(-SIDE / 2, -SIDE / 2, 0.0)), drill).orThrow()
    val outer = Booleans.intersect(block, threadRidge(TURNS)).orThrow()
    return Booleans.intersect(outer, box(SIDE, SIDE, 1.3 * PITCH, Vec3(-SIDE / 2, -SIDE / 2, 1.0 + 0.6 * PITCH))).orThrow()
}

/**
 * A thread's crest, cut by its bore, moved: the edge where the bore meets a flank runs more than a turn round, back
 * against its own middle's way from end to end, and was taken for one whose corners had passed each other. The move was
 * refused as closing faces up; it makes the slab a bore of the moved radius makes.
 */
class ThreadCrestMoveTest {
    @Test
    fun aThreadsCrestMovesAlongItsBore() {
        val slab = slab(BORE)
        val crest = slab.faces.single { (it.surface as? Cylinder)?.radius == BORE }
        listOf(BY, -BY).forEach { by ->
            val moved = Shells.moveFace(slab, crest.name, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved))
            val (got, made) = MassProperties.of(moved).volume to MassProperties.of(slab(BORE - by)).volume
            assertTrue(abs(got - made) <= 1e-6 * made, "moved by $by the slab holds $got, a bore of ${BORE - by} leaves $made")
        }
    }
}
