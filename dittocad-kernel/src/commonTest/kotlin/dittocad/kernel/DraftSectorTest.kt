package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DraftSector
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftSectorTest {
    private val height = 5.0
    private val angle = PI / 60
    private val fit = Tolerance.DEFAULT
    private val first = Vec2(8.0, -6.0)
    private val upper = Vec2(8.0, 6.0)
    private val opposite = Vec2(4.0 - sqrt(88.0), 0.0)
    private val sides = listOf(
        Segment.ArcTo(upper, Vec2(0.0, 0.0), true),
        Segment.ArcTo(opposite, Vec2(4.0, -3.0), true),
        Segment.ArcTo(first, Vec2(4.0, 3.0), true),
    )
    private val tip = FaceName("tooth.side0")
    private val path = Profile(ProfileLoop.Path(first, sides))
    private val stock = Solids.extrude(path, Frame.WORLD, height, "tooth").orThrow()
    private val body = stock.faces.filter { it.surface is Plane }.fold(stock) { old, cap ->
        val edges = Blends.edgesBetween(old, tip, cap.name)
        Blends.chamfer(old, edges, 0.5, "bevel.${cap.name.value}").orThrow()
    }
    private val bevels = body.faces.filter { it.surface is Cone }
    private val neutral = Frame.WORLD.copy(origin = Vec3.Z * height)
    private val top = assertNotNull(body.faceCalled(FaceName("tooth.top")))
    private val front = bevels.single { it in body.facesBeside(top) }

    @Test
    fun theConeMeetsTheOppositeBevelAcrossBothCylindricalWalls() {
        val next = Shells.draft(body, setOf(front.name), angle, neutral).orThrow()
        assertTrue(BodyCheck.findings(next).isEmpty())
        val changed = assertNotNull(next.faceCalled(front.name))
        assertEquals(-tan(angle), assertIs<Cone>(changed.surface).slope, fit.angular)
        assertSame(top, next.faceCalled(top.name))
        assertNull(next.faceCalled(tip))
        val join = changed.edges.single { edge -> next.facesOn(edge).all { it.surface is Cone } }
        val circle = assertIs<Circle>(join.curve)
        val level = height * tan(angle) / (1 + tan(angle))
        assertEquals(9.5 + level, circle.radius, fit.linear)
        assertEquals(level, circle.frame.origin.z, fit.linear)
        val difference = MassProperties.of(body).volume - MassProperties.of(next).volume
        assertEquals(21.663993679765, difference, fit.linear * height)
    }

    @Test
    fun theTipStaysWhenTheConesCannotMeetInsideIt() {
        val draft = DraftSector(body, fit)
        assertNull(draft.drafted(front, PI / 4, neutral))
        assertNull(draft.drafted(front, angle, Frame.WORLD))
    }

    @Test
    fun onlyTheFlankAndBevelContactsAreRead() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val model = Body(body.faces + far)
            var seen = 0
            val draft = DraftSector(model, fit) { edge ->
                assertTrue(edge in body.edges)
                seen++
                model.facesOn(edge)
            }
            val result = assertNotNull(draft.drafted(front, angle, neutral))
            assertSame(far.last(), result.faceCalled(far.last().name))
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
