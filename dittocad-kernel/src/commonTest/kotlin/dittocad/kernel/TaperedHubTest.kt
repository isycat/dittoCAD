package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedHub
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TaperedHubTest {
    private fun blade(): Body {
        val hub = Profile.polygon(listOf(Vec2(0.0, -3.0), Vec2(4.7, -3.0), Vec2(5.0, 0.0), Vec2(4.7, 3.0), Vec2(0.0, 3.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val turned = Solids.revolve(hub, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2.0 * PI, "hub").orThrow()
        val outline = Profile.polygon(
            listOf(Vec2(3.9, 0.0), Vec2(3.5, -1.0), Vec2(5.0, -2.0), Vec2(8.0, -2.0), Vec2(8.0, 2.0), Vec2(3.9, 2.0)),
        )
        val bar = Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 3.0, "bar").orThrow()
        return Booleans.union(turned, bar).orThrow()
    }

    @Test
    fun theMovedCapKeepsTheNameAndTheHubKeepsItsTapers() {
        val model = blade()
        val face = assertNotNull(model.faceNamed(FaceName("bar.top")))
        val moved = TaperedHub(model, face, Tolerance.DEFAULT)
        assertNull(moved.moved(0.01))
        val after = assertNotNull(moved.moved(0.5))
        val top = after.facesAnswering(face.name).single()
        val remnant = assertNotNull(after.faceCalled(FaceName("bar.top~base0")))
        assertEquals(3, remnant.edges.size)
        assertTrue(remnant.edges.all { kotlin.math.abs(it.midpoint.x - 3.0) <= Tolerance.DEFAULT.linear })
        assertTrue(top.edges.all { kotlin.math.abs(it.midpoint.x - 3.5) <= Tolerance.DEFAULT.linear })
        val tapers = model.faces.mapNotNull { it.surface as? Cone }.toSet()
        assertTrue(tapers.isNotEmpty())
        assertEquals(tapers, after.faces.mapNotNull { it.surface as? Cone }.toSet())
        assertTrue(checkedProperties(after).volume > checkedProperties(model).volume)
    }

    @Test
    fun onlyWallsOfTheSelectedOutlineAreRead() {
        val model = blade()
        val face = assertNotNull(model.faceNamed(FaceName("bar.top")))
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val body = Body(model.faces + far)
            var reads = 0
            val moved = TaperedHub(body, face, Tolerance.DEFAULT) { edge ->
                reads++
                body.facesOn(edge)
            }
            val profile = assertNotNull(moved.outline(0.5))
            assertEquals(face.edges.size - 2, profile.coedges.size)
            reads
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
