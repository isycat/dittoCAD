package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.continuedEnds
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ContinuedEndsTest {
    private fun bracket(): Body {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(5.0, 2.0), Vec2(2.0, 2.0), Vec2(2.0, 5.0), Vec2(0.0, 5.0)),
        )
        val solid = Solids.extrude(outline, Frame.WORLD, 3.0, "bracket").orThrow()
        val outer = listOf(Vec3(8.0, 2.0, 3.0), Vec3(2.0, 2.0, 3.0), Vec3(2.0, 8.0, 3.0))
        val net = listOf(outer.map { it - Vec3(10.0, 10.0, 0.0) }, outer)
        val surface = BSplineSurface(1, 1, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 0.5, 1.0, 1.0), net)
        return Body(
            solid.faces.map { face ->
                if (face.bounds.min.z == 3.0) Face(surface, true, face.loops, face.name, face.origins) else face
            },
        )
    }

    @Test
    fun aRoundCanRunPastTheLastKnotWithoutMovingTheRestOfTheFace() {
        val original = bracket()
        val top = original.faces.single { it.surface is BSplineSurface }
        val edge = Blends.edgesBetween(original, FaceName("bracket.side2"), FaceName("bracket.side3")).single()
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(original.faces + boxes)
            assertTrue(BodyCheck.findings(body).isEmpty())
            val before = CheckWork.faces
            val grown = assertNotNull(body.continuedEnds(listOf(edge), 1.0))
            val cap = assertNotNull(grown.faceCalled(top.name))
            val spline = cap.surface as BSplineSurface
            assertSame(boxes.last(), grown.faceCalled(boxes.last().name))
            top.edges.forEach { rim ->
                assertTrue(rim in cap.edges)
                val uv = top.surface.parameters(rim.midpoint)
                assertNear(0.0, spline.point(uv).distanceTo(top.surface.point(uv)), 1e-8, "position")
            }
            val result = Blends.fillet(grown, listOf(edge), 1.0, "round").orThrow()
            val work = CheckWork.faces - before
            assertTrue(work > 0)
            val added = 3.0 * (1.0 - PI / 4)
            assertNear(48.0 + count + added, checkedProperties(result).volume, 1e-6, "volume")
            val boundary = assertNotNull(result.faceCalled(top.name)).edges
            assertEquals(top.edges.size + 1, boundary.size)
            boundary.forEach { rim ->
                val point = rim.midpoint
                assertNear(0.0, spline.point(spline.parameters(point)).distanceTo(point), 1e-8, "contact")
            }
            work
        }
        assertEquals(counts.first(), counts.last())
    }
}
