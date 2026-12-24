package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.VoidSections
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoidSectionsTest {
    private val fit = Tolerance(linear = 0.001)

    private fun section(step: Double, planeAt: Double = 1.0): Body {
        val cone = Cone(Frame.WORLD, 2.0, 1.0)
        val plane = Plane(Frame(Vec3.Y * planeAt, Vec3.X, Vec3.Z))
        val points = listOf(0.0, step, 2 * step).map { z ->
            val r = cone.radius + z * cone.slope
            Vertex(Vec3(sqrt(r * r - 1.0), 1.0, z))
        }
        val uses = points.indices.map { i ->
            val a = points[i]
            val b = points[(i + 1) % points.size]
            val along = b.position - a.position
            Coedge(Edge(Line(a.position, along.normalized()), 0.0, along.length, a, b), true)
        }
        val loop = Loop(uses)
        val side = Face(cone, true, listOf(loop), FaceName("side"))
        val cap = Face(plane, true, listOf(loop.reversed()), FaceName("cap"))
        return Body(listOf(side, cap))
    }

    @Test
    fun twoSidesOfTheSameHyperbolaBoundNoVoid() {
        val pair = section(0.01)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(pair.faces + others)
            var seen = 0
            val sections = VoidSections(fit) { edge ->
                seen++
                group.facesOn(edge)
            }
            assertTrue(pair.faces.all(sections::collapsed))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun eachEntireEdgeMustLieOnBothSurfaces() {
        for (pair in listOf(section(0.5), section(0.01, 1.1))) {
            val sections = VoidSections(fit, pair::facesOn)
            assertTrue(pair.faces.none(sections::collapsed))
        }
    }

    @Test
    fun aPlaneAcrossTheConeBoundsARealTwoFaceVoid() {
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(0.0, 3.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val solid = Solids.revolve(profile, Frame.WORLD, axis, TWO_PI, "cone").orThrow()
        val sections = VoidSections(fit, solid::facesOn)
        assertEquals(2, solid.faces.size)
        assertNear(4.0 * PI, checkedProperties(solid).volume)
        assertTrue(solid.faces.none(sections::collapsed))
    }
}
