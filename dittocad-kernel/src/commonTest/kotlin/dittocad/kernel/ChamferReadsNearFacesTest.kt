package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WedgeWork
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reading whether a flat face is a chamfer reads only the faces its plane passes through, never every face of the body:
 * asked of each face of a solid as a file opens, every face read for each was the square of the faces (Wabeco opened
 * at 1400 ms where it opened at 800 ms).
 */
class ChamferReadsNearFacesTest {
    /** A block notched [notches] times across its top, and the faces read to ask whether its first notch's wall is a chamfer. */
    private fun read(notches: Int): Pair<Body, Int> {
        val block = Solids.box(Vec3(4.0 * notches + 4.0, 10.0, 10.0), "block", Frame.WORLD).orThrow()
        val body = (0 until notches).fold(block) { at, i ->
            val notch = Solids.box(Vec3(2.0, 12.0, 4.0), "n$i", Frame.WORLD.copy(origin = Vec3(4.0 * i + 3.0, -1.0, 7.0))).orThrow()
            Booleans.subtract(at, notch).orThrow()
        }
        val wall = body.faces.first { face ->
            val plane = face.surface as? Plane
            plane != null && abs(abs(plane.frame.z.x) - 1.0) < 1e-9 && abs(plane.frame.origin.x - 3.0) < 1e-9
        }
        val work = WedgeWork()
        ChamferMoves.chamferOf(body, wall.name, work = work)
        return body to work.faces
    }

    @Test
    fun aFlatFaceIsReadAgainstTheFacesItsPlanePassesThroughOnly() {
        val (few, fewRead) = read(5)
        val (many, manyRead) = read(20)
        assertTrue(many.faces.size > few.faces.size * 3, "${few.faces.size} and ${many.faces.size} faces")
        assertEquals(fewRead, manyRead, "faces read for one face of ${few.faces.size} and of ${many.faces.size}")
    }
}
