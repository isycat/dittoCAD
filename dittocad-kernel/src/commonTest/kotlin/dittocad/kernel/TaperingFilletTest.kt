package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.taperingFillet
import dittocad.kernel.check.area
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TaperingFilletTest {
    private val left = FaceName("p.side0")
    private val right = FaceName("p.side1")
    private val fit = Tolerance.DEFAULT
    private val radius = 0.5

    // Both walls have y = 4s z(1-z) |x|(1-|x|), leaving all the original edges in place.
    private fun walls(s: Double): Body {
        val outline = listOf(Vec2(-1.0, 0.0), Vec2(0.0, 0.0), Vec2(1.0, 0.0), Vec2(1.0, 1.0), Vec2(-1.0, 1.0))
        val stock = Solids.extrude(Profile.polygon(outline), Frame.WORLD, 1.0, "p").orThrow()
        val knots = List(3) { 0.0 } + List(3) { 1.0 }
        fun wall(face: Face, side: Double): Face {
            val net = List(3) { i ->
                List(3) { j -> Vec3(side * j / 2.0, if (i == 1 && j == 1) s else 0.0, i / 2.0) }
            }
            return Face(BSplineSurface(2, 2, knots, knots, net), side < 0.0, face.loops, face.name)
        }
        return Body(
            stock.faces.map { face ->
                when (face.name) {
                    left -> wall(face, -1.0)
                    right -> wall(face, 1.0)
                    else -> face
                }
            },
        )
    }

    private fun seam(body: Body) = Blends.edgesBetween(body, left, right).single()

    @Test
    fun aCornerCanDisappearAtBothEndsOfAnEdge() {
        for (s in listOf(0.005, -0.005, 0.05, -0.05)) {
            val part = walls(s)
            val before = checkedProperties(part).volume
            assertNear(2 - 2 * s / 9, before, what = "the two quadratic walls")
            val edge = seam(part)
            val made = Blends.fillet(part, listOf(edge), radius, "round").orThrow()
            val after = checkedProperties(made).volume
            if (kotlin.math.abs(s) == 0.05) assertTrue((before - after) * s > 0.0)
            assertEquals(part.faces.size + 1, made.faces.size)
            val patch = made.faces.single { it.surface is Pipe }
            val pipe = assertIs<Pipe>(patch.surface)
            assertEquals(radius, pipe.radius)
            assertEquals(2, patch.edges.size)
            assertTrue(patch.area() > 0.0)
            patch.edges.forEach { rail ->
                assertSame(edge.startVertex, rail.startVertex)
                assertSame(edge.endVertex, rail.endVertex)
                val wall = made.facesOn(rail).single { it !== patch }
                for (u in listOf(0.25, 0.5, 0.75)) {
                    val point = rail.curve.point(u)
                    assertTrue(wall.normalAt(point).distanceTo(patch.normalAt(point)) * radius <= fit.linear)
                    assertEquals(radius, point.distanceTo(pipe.spine.point(u)), fit.linear)
                }
            }
        }
    }

    @Test
    fun aSmoothJoinLeavesNoRoomForARound() {
        val flat = walls(0.0)
        assertNull(taperingFillet(flat, seam(flat), radius, "round", fit))
    }

    @Test
    fun onlyTheWallsAndEndsReachTheFillet() {
        val part = walls(0.005)
        val edge = seam(part)
        for (count in listOf(10, 1000)) {
            val distant = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val body = Body(part.faces + distant)
            var seen = 0
            val result = taperingFillet(body, edge, radius, "round", fit) { bounds ->
                body.facesMeeting(bounds, fit.linear).also { seen += it.size }
            }
            assertNotNull(result)
            assertEquals(4, seen)
            assertEquals(body.faces.size + 1, result.faces.size)
        }
    }
}
