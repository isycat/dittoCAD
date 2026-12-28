package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class PointedWallsTest {
    private val level = FaceName("post.end")
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5

    private fun chamfered(down: Double, inset: Double = 3.0): Body {
        val base = LoftSection.Planar(Profile.rectangle(90.0, 60.0, Vec2(0.0, 0.0)), Frame.WORLD)
        val top = LoftSection.Planar(Profile.rectangle(78.0, 60.0 - 2 * inset, Vec2(6.0, inset)), Frame.WORLD.copy(origin = Vec3.Z * 24.0))
        val post = Solids.loft(listOf(base, top), "post").orThrow()
        val rails = post.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        val rounded = Blends.fillet(post, rails, 1.0, "upright").orThrow()
        val edges = assertNotNull(rounded.faceNamed(level)).edges
        return Blends.chamfer(rounded, edges, 3.0, "rim", second = down, along = setOf(level)).orThrow()
    }

    @Test
    fun openingATaperedPostKeepsTheWallDistance() = checkWalls(3.0)

    @Test
    fun openingATaperedPostWithTwoSetbacksKeepsTheWallDistance() = checkWalls(2.0)

    @Test
    fun aFoldAtTheTipKeepsItsVolumeWhenReflected() {
        for (inset in listOf(0.0, 3.0)) {
            val post = chamfered(3.0, inset)
            for (wall in listOf(0.25, 0.5, 0.75)) {
                val closed = Shells.shell(post, wall, emptySet(), "s").orThrow()
                checkedProperties(closed)
                assertEquals(2, closed.shells.size)
            }
        }
    }

    private fun checkWalls(down: Double) {
        val post = chamfered(down)
        val shell = Shells.shell(post, thickness, setOf(level), "s").orThrow()
        checkedProperties(shell)
        val outside = post.faces.filter { it.surface is BSplineSurface }
        assertEquals(4, outside.size)
        outside.forEach { face ->
            val inside = assertNotNull(shell.faceNamed(FaceName("s.${face.name}")))
            checkCorner(face, inside)
        }
    }

    private fun checkCorner(outside: Face, inside: Face) {
        val p = outside.surface.point(Vec2(0.5, 0.5))
        val wall = p - outside.normalAt(p) * thickness
        assertNear(wall, inside.surface.point(inside.surface.parameters(wall)), fit.linear)
        assertEquals(Containment.INSIDE, inside.locate(wall, fit))
        val rays = inside.edges.filter { it.curve is Line }
        assertEquals(2, rays.size)
        rays.forEach { ray ->
            val q = ray.midpoint
            val foot = q - inside.normalAt(q) * thickness
            assertNear(foot, outside.surface.point(outside.surface.parameters(foot)), fit.linear)
            assertEquals(Containment.BOUNDARY, outside.locate(foot, fit))
        }
    }
}
