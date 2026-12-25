package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The arcs of a hexagon's rim over its uprights of 2.4 filleted alone by 1.2, running out along the rim either side. A point's place on
 * one of the eased canals was the least of the balls' power along the spine, found by golden sections alone, to the
 * square root of the precision it is told to: a ten-millionth off. A ray's crossing of the canal was then dropped as
 * lying off the surface, a point under the corner read as outside the body.
 */
class EasedCanalPlaceTest {
    private val rimmed = Solids.extrude(Profile.polygon(MatrixSweep.SHAPES.getValue("hexagon")), Frame.WORLD, 20.0, "p").orThrow()
        .let { prism ->
            val uprights = prism.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
            Blends.fillet(prism, uprights, 2.4, "u").orThrow()
        }.let { column ->
            val arcs = column.faceNamed(FaceName("p.top"))!!.edges.filter { it.curve !is Line }
            Blends.fillet(column, arcs, 1.2, "r").orThrow()
        }

    @Test
    fun aPointOnAnEasedCanalIsPlacedOnIt() {
        val canals = rimmed.faces.filter { (it.surface as? Pipe)?.varies == true }
        assertTrue(canals.isNotEmpty(), "eased canals: ${rimmed.faces.map { it.surface::class.simpleName }}")
        for (canal in canals) {
            val pipe = canal.surface as Pipe
            for (point in canal.interiorPoints().take(POINTS)) {
                val back = pipe.point(pipe.parameters(point))
                assertTrue(back.distanceTo(point) <= 1e-10, "${canal.name}: $point placed at $back")
            }
        }
    }

    @Test
    fun aPointUnderACornerIsInsideTheBody() {
        // On the upright's axis, a wall's thickness under the top, where the shell's hollow has a corner.
        val under = Vec3(8.6143593539449, -14.92050807568877, 18.56)
        assertEquals(Containment.INSIDE, rimmed.locate(under, Tolerance.DEFAULT))
    }

    private companion object {
        const val POINTS = 8
    }
}
