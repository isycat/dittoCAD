package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ClosingStrip
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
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

class ClosingStripTest {
    private fun strip(frame: Frame): Body {
        val start = Vec2(6.0, 0.0)
        val path = listOf(
            Segment.LineTo(Vec2(6.0, 6.0)),
            Segment.LineTo(Vec2(3.0, 4.0)),
            Segment.ArcTo(Vec2(-3.0, 4.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(-6.0, 6.0)),
            Segment.LineTo(Vec2(-6.0, 0.0)),
            Segment.LineTo(start),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, path)), frame, 2.0, "strip").orThrow()
    }

    @Test
    fun theCylinderEndsWhereTheTwoPlanesMeet() {
        val body = strip(Frame(Vec3(4.0, 5.0, 6.0), Vec3.Y, Vec3.Z))
        val face = body.faces.single { it.surface is Cylinder }
        val close = ClosingStrip(body, Tolerance.DEFAULT)
        assertNull(close.moved(face.name, -2.0))
        assertNull(close.moved(face.name, 1.0))
        val moved = Shells.moveFace(body, face.name, -4.0).orThrow()
        assertTrue(BodyCheck.findings(moved).isEmpty())
        assertNull(moved.faceCalled(face.name))
        assertEquals(body.faces.size - 1, moved.faces.size)
        assertEquals(96.0, moved.properties.volume, Tolerance.DEFAULT.linear)
    }

    @Test
    fun onlyFourIncidentWallsAreRead() {
        val strip = strip(Frame.WORLD)
        val face = strip.faces.single { it.surface is Cylinder }
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(strip.faces + boxes)
            var checked = 0
            val closing = ClosingStrip(body, Tolerance.DEFAULT) {
                checked++
                body.facesOn(it)
            }
            val made = assertNotNull(closing.moved(face.name, -4.0))
            assertEquals(4, checked)
            assertSame(boxes.last(), made.faceCalled(boxes.last().name))
            assertEquals(96.0 + count, made.properties.volume, Tolerance.DEFAULT.linear)
        }
    }
}
