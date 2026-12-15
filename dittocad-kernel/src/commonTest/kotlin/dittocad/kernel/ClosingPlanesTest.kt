package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ClosingPlanes
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ClosingPlanesTest {
    private fun notched(length: Double): Body {
        val box = Solids.box(Vec3(10.0, 8.0, 5.0), "block").orThrow()
        val profile = Profile.polygon(listOf(Vec2(-1.0, 3.0), Vec2(2.0, 6.0), Vec2(-1.0, 6.0)))
        val tool = Solids.extrude(profile, Frame(Vec3(2.0, 0.0, 0.0), Vec3.Y, Vec3.Z), length, "cut").orThrow()
        return Booleans.subtract(box, tool).orThrow()
    }

    private fun bottom(body: Body) = body.faces.single { face ->
        val normal = face.normalAt(face.edges.first().midpoint)
        normal.y < 0.0 && normal.z > 0.0
    }

    @Test
    fun theEndTrianglesDisappearOnlyWhenTheTwoWallsMeet() {
        val body = notched(4.0)
        val seed = bottom(body)
        val closing = ClosingPlanes(body, Tolerance.DEFAULT)
        assertNull(closing.moved(seed.name, -1.0))
        assertNull(closing.moved(seed.name, 0.5))
        val moved = Shells.moveFace(body, seed.name, 1.0).orThrow()
        assertTrue(BodyCheck.findings(moved).isEmpty())
        assertNull(moved.faceCalled(seed.name))
        assertEquals(6, moved.faces.size)
        assertEquals(400.0, moved.properties.volume, Tolerance.DEFAULT.linear)
    }

    @Test
    fun theSameEdgesLeadToTheTwoPlanesInALargerBody() {
        val block = notched(2.0)
        val seed = bottom(block)
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(block.faces + boxes)
            var checked = 0
            val closing = ClosingPlanes(body, Tolerance.DEFAULT) {
                checked++
                body.facesOn(it)
            }
            val made = assertNotNull(closing.moved(seed.name, 1.0))
            assertEquals(12, checked)
            assertSame(boxes.last(), made.faceCalled(boxes.last().name))
            assertEquals(400.0 + count, made.properties.volume, Tolerance.DEFAULT.linear)
        }
    }
}
