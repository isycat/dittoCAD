package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.StepBevel
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class StepBevelTest {
    private val width = 2.0
    private val height = 0.1
    private val distance = 0.5
    private val part = box(width, 1.0, height)
    private val tolerance = Tolerance.DEFAULT
    private val wall = FaceName("box.side0")
    private val rear = FaceName("box.side2")

    private fun rim(body: Body) = assertNotNull(body.faceCalled(FaceName("box.top"))).edges.single { edge ->
        body.facesOn(edge).any { it.name == wall }
    }

    private fun check(body: Body, removed: Double) {
        val result = Blends.chamfer(body, listOf(rim(body)), distance, "cut").orThrow()
        val before = checkedProperties(body).volume
        assertEquals(removed, before - checkedProperties(result).volume, tolerance.linear)
        val bevel = assertNotNull(result.faceCalled(FaceName("cut[box.side0|box.top]")))
        val plane = assertIs<Plane>(bevel.surface)
        assertEquals(0.0, plane.signedDistance(Vec3(0.0, distance, height)), tolerance.linear)
        assertEquals(0.0, plane.signedDistance(Vec3(width, distance - height, 0.0)), tolerance.linear)
        assertNull(result.faceCalled(wall))
        assertSame(assertNotNull(body.faceCalled(rear)), result.faceCalled(rear))
    }

    @Test
    fun aLongBevelReplacesTheShortWall() {
        check(part, width * height * (distance - height / 2))
    }

    @Test
    fun theEndPlaneChangesTheLengthButNotTheSetback() {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(width, 0.0), Vec2(width + 1, 1.0), Vec2(0.0, 1.0))
        val body = Solids.extrude(Profile.polygon(corners), Frame.WORLD, height, "box").orThrow()
        val low = distance - height
        // At setback y, the length is width + y.
        val extra = (distance * distance * distance - low * low * low) / 6
        check(body, width * height * (distance - height / 2) + extra)
    }

    @Test
    fun aKeptWallAndARemovedLandingNeedDifferentTrims() {
        val cut = StepBevel(part, tolerance)
        assertNull(cut.made(rim(part), height / 2, "short"))
        assertNull(cut.made(rim(part), width, "past"))
    }

    @Test
    fun onlyFacesMeetingTheRemovedPrismAreAsked() {
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(10.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.faces + others.flatMap { it.faces })
            val far = others.last().faces.last()
            var asked = 0
            val bevel = StepBevel(group, tolerance) { swept, margin ->
                group.facesMeeting(swept, margin).also { asked += it.size }
            }
            val made = assertNotNull(bevel.made(rim(part), distance, "cut"))
            assertSame(far, made.faceCalled(far.name))
            return asked
        }
        assertEquals(5, visits(10))
        assertEquals(5, visits(1000))
    }
}
