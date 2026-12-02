package dittocad.kernel.construct

import dittocad.kernel.Alone
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids.box
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What a face's reading as a fillet keeps, to know it still stands on a body a move made, is the edges it asked of and
 * the faces beside each, which the body holds already: a map and a set of them per face took 17 MB of the RC buggy's
 * at rest. Counted in the bytes held after a collection, never timed.
 */
@Alone
class RoundReadHeldJvmTest {
    /** The heap in use once collected. */
    private fun used(): Long {
        val memory = ManagementFactory.getMemoryMXBean()
        memory.gc()
        return memory.heapMemoryUsage.used
    }

    /** A plate with its top's four edges rounded. */
    private fun rounded(at: Int): Body {
        val plate = box(Vec3(60.0 + at, 40.0, 10.0), "plate$at").orThrow()
        val top = plate.faces.first { it.surface is Plane && it.bounds.min.z > 9.0 }.name
        val sides = plate.faces.filter { it.surface is Plane && it.bounds.max.z - it.bounds.min.z > 9.0 }.map { it.name }
        val edges = sides.flatMap { Blends.edgesBetween(plate, it, top) }
        return Blends.fillet(plate, edges, 2.0, "edge").orThrow()
    }

    @Test
    fun aFacesReadingAsAFilletHoldsLittleOfItsOwn() {
        val bodies = List(BODIES, ::rounded)
        bodies.forEach { body -> body.faces.forEach { face -> Rounds.roundOf(body, face.name) } }
        val faces = bodies.sumOf { it.faces.size }
        val read = used()
        bodies.forEach { body -> body.faces.forEach { it.roundRead = null } }
        val each = (read - used()) / faces
        println("a face's reading as a fillet holds $each bytes, over $faces faces")
        assertTrue(each in 1..MOST, "a face's reading as a fillet holds $each bytes")
    }

    private companion object {
        const val BODIES = 200

        /** What a face's reading may hold: the reading, its round where it is one, and two arrays of the edges asked. */
        const val MOST = 400
    }
}
