package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.ChamferSector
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
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ShaftBevelTest {
    private val height = 5.0
    private val cut = -0.6
    private val fit = Tolerance.DEFAULT
    private val shaft = 9.0
    private val x = shaft * (4 + 3 * sqrt(99.0)) / 50
    private val y = shaft * (4 * sqrt(99.0) - 3) / 50
    private val start = Vec2(8.0, -6.0)
    private val origin = Vec2(0.0, 0.0)
    private val sides = listOf(
        Segment.ArcTo(Vec2(8.0, 6.0), origin, true),
        Segment.ArcTo(Vec2(x, y), Vec2(4.0, -3.0), true),
        Segment.ArcTo(Vec2(-x, y), origin, true),
        Segment.ArcTo(Vec2(-8.0, 6.0), Vec2(-4.0, -3.0), true),
        Segment.ArcTo(Vec2(-8.0, -6.0), origin, true),
        Segment.ArcTo(Vec2(-x, -y), Vec2(-4.0, 3.0), true),
        Segment.ArcTo(Vec2(x, -y), origin, true),
        Segment.ArcTo(start, Vec2(4.0, 3.0), true),
    )
    private val path = Profile(ProfileLoop.Path(start, sides))
    private val stock = Solids.extrude(path, Frame.WORLD, height, "wheel").orThrow()
    private val tip = FaceName("wheel.side0")
    private val body = stock.faces.filter { it.surface is Plane }.fold(stock) { old, cap ->
        val edges = Blends.edgesBetween(old, tip, cap.name)
        Blends.chamfer(old, edges, 0.5, "bevel.${cap.name.value}").orThrow()
    }
    private val bevels = body.faces.filter { it.surface is Cone }

    @Test
    fun aBevelThatPassesTheFlanksEndsAtTheShaft() {
        assertEquals(2, bevels.size)
        val far = assertNotNull(body.faceCalled(FaceName("wheel.side4")))
        for (face in bevels) {
            val result = Shells.moveFace(body, face.name, cut).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(result))
            assertEquals(body.faces.size - 1, result.faces.size)
            assertSame(far, result.faceCalled(far.name))
            val lowered = assertNotNull(result.faceCalled(face.name))
            val radii = lowered.edges.mapNotNull { (it.curve as? Circle)?.radius }
            assertEquals(shaft, radii.min(), fit.linear)
            assertEquals(10.0, radii.max(), fit.linear)
            val a = assertNotNull(result.faceNamed(FaceName("wheel.side2")))
            assertSame(a, result.faceNamed(FaceName("wheel.side6")))
            val opposite = bevels.single { it !== face }
            assertSame(opposite, result.faceCalled(opposite.name))
            // Integrate each exposed sector between the old and new cone heights from radius nine to ten.
            val lost = MassProperties.of(body).volume - MassProperties.of(result).volume
            assertEquals(9.991489392954, lost, fit.linear * height)
        }
    }

    @Test
    fun aMoveThatKeepsTheFlatOrPassesTheOtherBevelNeedsAnotherTrim() {
        val scope = ChamferSector(body, fit)
        val picked = bevels.first()
        assertNull(scope.closed(picked, -0.1))
        assertNull(scope.closed(picked, -height))
    }

    @Test
    fun theSelectionReadsOnlyTheFlankAndShaftContacts() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(body.faces + far)
            var seen = 0
            val selected = ChamferSector(group, fit) { edge ->
                assertTrue(edge in body.edges)
                seen++
                group.facesOn(edge)
            }
            val result = assertNotNull(selected.closed(bevels.first(), cut))
            assertSame(far.last(), result.faceCalled(far.last().name))
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
