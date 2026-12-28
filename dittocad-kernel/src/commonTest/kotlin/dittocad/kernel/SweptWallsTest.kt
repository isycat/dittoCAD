package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SweptWallsTest {
    private val top = FaceName("p.top")
    private val fit = Tolerance.DEFAULT
    private val thickness = 1.2

    private fun triangle(): Body {
        val outline = Profile.polygon(MatrixSweep.SHAPES.getValue("triangle"))
        val prism = Solids.extrude(outline, Frame.WORLD, MatrixSweep.HEIGHT, "p").orThrow()
        val upright = prism.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val rounded = Blends.fillet(prism, upright, 1.6, "u").orThrow()
        val edges = assertNotNull(rounded.faceNamed(top)).edges
        return Blends.chamfer(rounded, edges, 2.4, "c", corner = BlendCorner.EVEN).orThrow()
    }

    @Test
    fun anOpenTrianglesInsideStaysAtTheWallDistanceEvenWhereTheEndsOfTheOffsetFold() = checkWalls(setOf(top))

    @Test
    fun aClosedTrianglesInsideStaysAtTheWallDistanceEvenWhereTheEndsOfTheOffsetFold() = checkWalls(emptySet())

    private fun checkWalls(open: Set<FaceName>) {
        val before = triangle()
        val shell = Shells.shell(before, thickness, open, "s").orThrow()
        checkedProperties(shell)
        val corners = before.faces.filter { it.surface is BSplineSurface }
        assertEquals(3, corners.size)
        corners.forEach { outside -> checkCorner(outside, assertNotNull(shell.faceNamed(FaceName("s.${outside.name.value}")))) }
    }

    private fun checkCorner(outside: Face, inside: Face) {
        val p = outside.surface.point(Vec2(0.5, 0.5))
        val at = p - outside.normalAt(p) * thickness
        val inner = inside.surface
        assertNear(at, inner.point(inner.parameters(at)), fit.linear)
        assertEquals(Containment.INSIDE, inside.locate(at, fit))
        val rails = inside.edges.filter { it.curve is Line }
        assertEquals(2, rails.size)
        val arc = outside.edges.first { it.curve is Circle }
        val acute = arc.end - arc.start > PI / 2 + fit.angular
        val expected = if (acute) Containment.INSIDE else Containment.BOUNDARY
        rails.forEach { rail ->
            val q = rail.midpoint
            val foot = q - inside.normalAt(q) * thickness
            val outer = outside.surface
            assertNear(foot, outer.point(outer.parameters(foot)), fit.linear)
            assertEquals(expected, outside.locate(foot, fit), "point $foot on ${outside.name}")
        }
    }
}
