package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.CrossBore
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
import dittocad.kernel.topology.facesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class CrossBoreTest {
    private val radius = 1.5
    private val by = -0.5
    private val start = Vec2(-6.0, 0.0)
    private val end = 1.975
    private val trace = listOf(
        Segment.LineTo(Vec2(end - 4.0, 0.0)),
        Segment.ArcTo(Vec2(end, 4.0), Vec2(end, 0.0), false),
        Segment.LineTo(Vec2(5.0, 4.0)),
        Segment.LineTo(Vec2(5.0, 9.0)),
        Segment.LineTo(Vec2(-6.0, 9.0)),
        Segment.LineTo(start),
    )
    private val stock = Solids.extrude(Profile(ProfileLoop.Path(start, trace)), Frame.WORLD, 10.0, "stock").orThrow()
    private val axis = Frame.fromZ(Vec3.Z * 5.0, Vec3.Y)
    private val tool = Solids.cylinder(radius, 10.0, "hole", axis).orThrow()
    private val part = Booleans.subtract(stock, tool).orThrow()
    private val bore = part.faces.single { (it.surface as? Cylinder)?.radius == radius }

    @Test
    fun aBoreOpensAcrossTheStraightRimOfTheChannel() {
        val made = Shells.moveFace(part, bore.name, by).orThrow()
        val face = assertNotNull(made.faceCalled(bore.name))
        assertNear(radius - by, (face.surface as Cylinder).radius)
        assertEquals(3, face.edges.size)
        // The chord at x cuts to depth 9 - sqrt(16 - min(x - end, 0)^2).
        assertNear(32.35339528546387, checkedProperties(part).volume - checkedProperties(made).volume)
    }

    @Test
    fun onlyTheHoleAndItsThreeSupportsMeetTheEdit() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val body = Body(part.faces + far)
            var seen = 0
            val change = CrossBore(body, bore, Tolerance.DEFAULT) { box, margin ->
                body.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.widened(by))
            assertSame(far.last(), made.faceCalled(far.last().name))
            return seen
        }
        assertEquals(4, visits(10))
        assertEquals(4, visits(1000))
    }
}
