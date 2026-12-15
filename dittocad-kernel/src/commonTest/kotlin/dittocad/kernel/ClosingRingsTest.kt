package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ClosingRings
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ClosingRingsTest {
    private fun turned(top: Vec2): Body {
        val rim = listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(3.0, 1.0), Vec2(3.0, 2.0))
        val profile = Profile.polygon(rim + listOf(top, Vec2(0.0, top.y)).distinct())
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.Y, Vec3.X), axis, 2 * PI, "hub").orThrow()
    }

    @Test
    fun theConeMeetsTheCapBeforeTheCylinderCanPassIt() {
        val body = turned(Vec2(0.0, 2.0))
        val face = body.faces.single { it.surface is Cylinder }
        assertNull(ClosingRings(body, Tolerance.DEFAULT).moved(face.name, 0.5))
        assertNull(ClosingRings(body, Tolerance.DEFAULT).moved(face.name, -1.5))
        val moved = Shells.moveFace(body, face.name, 1.5).orThrow()
        assertTrue(BodyCheck.findings(moved).isEmpty())
        assertNull(moved.faceCalled(face.name))
        assertEquals(56.0 * PI / 3.0, moved.properties.volume, Tolerance.DEFAULT.linear)
        assertEquals(3, moved.faces.size)
    }

    @Test
    fun theConesShareOneCircleWhereTheCylinderEnds() {
        val body = turned(Vec2(2.0, 3.0))
        val face = body.faces.single { it.surface is Cylinder }
        val moved = Shells.moveFace(body, face.name, 1.0).orThrow()
        assertTrue(BodyCheck.findings(moved).isEmpty())
        val shared = moved.edges.single { edge -> moved.facesOn(edge).all { it.surface is Cone } }
        assertEquals(2, moved.facesOn(shared).size)
        assertEquals(3.5, (shared.curve as Circle).radius, Tolerance.DEFAULT.linear)
        assertEquals(23.25 * PI, moved.properties.volume, Tolerance.DEFAULT.linear)
    }

    @Test
    fun onlyTheNeighboursOfTheTwoEndsAreRead() {
        val hub = turned(Vec2(2.0, 3.0))
        val face = hub.faces.single { it.surface is Cylinder }
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(hub.faces + boxes)
            var checked = 0
            val closing = ClosingRings(body, Tolerance.DEFAULT) {
                checked++
                body.facesOn(it)
            }
            val moved = assertNotNull(closing.moved(face.name, 1.0))
            assertEquals(2, checked)
            assertSame(boxes.last(), moved.faceCalled(boxes.last().name))
            assertEquals(23.25 * PI + count, moved.properties.volume, Tolerance.DEFAULT.linear)
        }
    }
}
