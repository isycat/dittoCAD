package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.FluteBevel
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FluteBevelTest {
    private val radius = 2.5
    private val height = 4.0
    private val setback = 0.5
    private val tool = 0.1
    private val teeth = 40
    private val fit = Tolerance.DEFAULT
    private val blank by lazy { knurled() }
    private val groove by lazy {
        blank.faces.first { face ->
            val carrier = face.surface as? Cylinder
            carrier != null && !face.forward && abs(carrier.radius - tool) <= fit.linear
        }
    }
    private val selected by lazy {
        groove.edges.first { edge -> blank.facesOn(edge).any { it.surface is Cone } }
    }

    private fun knurled(): Body {
        val shape = Profile.polygon(
            listOf(
                Vec2(1.0, 0.0),
                Vec2(radius - setback, 0.0),
                Vec2(radius, setback),
                Vec2(radius, height - setback),
                Vec2(radius - setback, height),
                Vec2(1.0, height),
            ),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val stock = Solids.revolve(shape, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "blank").orThrow()
        val drills = List(teeth) { index ->
            val angle = 2 * PI * index / teeth
            val place = Vec3(radius * cos(angle), radius * sin(angle), 0.0)
            cylinder(tool, height, Frame(place, Vec3.X, Vec3.Y), "cut$index")
        }
        return Booleans.subtract(stock, Body(drills.flatMap { it.faces })).orThrow()
    }

    @Test
    fun aSetbackWiderThanTheFluteCrossesTheAdjacentLands() {
        val raised = Blends.chamfer(blank, listOf(selected), setback, "bevel").orThrow()
        val made = raised.faces.single { it.surface is Ruled }
        assertEquals(14, made.edges.size)
        val land = made.edges.single { edge -> raised.facesOn(edge).any { it.name == groove.name } }
        val cone = made.edges.single { edge -> raised.facesOn(edge).any { it.surface is Cone } }
        val start = selected.midpoint
        val reach = setback * (1 + sqrt(2.0))
        val expected = radius - tool - reach + reach / sqrt(2.0)
        val contact = cone.midpoint
        assertNear(setback, start.distanceTo(land.midpoint), fit.linear)
        assertNear(expected, Frame.WORLD.offAxis(contact), fit.linear)
        val removed = MassProperties.of(blank).volume - MassProperties.of(raised).volume
        // Integrate the gap to the old cone along each ruling clipped to the stock and the flute circles.
        assertNear(0.24015852805, removed, fit.linear * radius * radius)
        assertEquals(emptyList(), BodyCheck.findings(raised))
    }

    @Test
    fun aBallCrossesTheLandsAndMeetsTheCone() {
        val ball = setback
        val rolled = Blends.filletMade(blank, listOf(selected), ball, "round").orThrow()
        val fillet = rolled.faces.single { it.surface is Pipe }
        val cone = fillet.edges.single { edge -> rolled.facesOn(edge).any { it.surface is Cone } }
        val flute = fillet.edges.single { edge -> rolled.facesOn(edge).any { it.name == groove.name } }
        val expected = radius - tool - ball + ball / sqrt(2.0)
        assertNear(expected, Frame.WORLD.offAxis(cone.midpoint), fit.linear)
        assertNear(ball * (sqrt(2.0) - 1), selected.midpoint.distanceTo(flute.midpoint), fit.linear)
        assertTrue(fillet.edges.count { edge -> rolled.facesOn(edge).any { it.surface is Cylinder } } > 1)
        assertEquals(emptyList(), BodyCheck.findings(rolled))
    }

    @Test
    fun theEndPlaneClipsTheFilletBetweenTwoConeContacts() {
        val ball = 1.5
        val rolled = Blends.filletMade(blank, listOf(selected), ball, "round").orThrow()
        val fillet = rolled.faces.single { it.surface is Pipe }
        val cross = fillet.edges.single { edge -> rolled.facesOn(edge).any { it.surface is Plane } }
        val centre = radius - tool - ball
        val gap = centre + ball * sqrt(2.0) - (radius - setback)
        assertNear(centre + sqrt(ball * ball - gap * gap), Frame.WORLD.offAxis(cross.midpoint), fit.linear)
        assertEquals(2, fillet.edges.count { edge -> rolled.facesOn(edge).any { it.surface is Cone } })
        assertEquals(emptyList(), BodyCheck.findings(rolled))
    }

    @Test
    fun theWalkOnlyFollowsTheCut() {
        fun visits(count: Int, section: Section): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius * it * 2), "extra$it").faces }
            val group = Body(blank.faces + others)
            var seen = 0
            val cut = FluteBevel(group, fit) { edge -> group.facesOn(edge).also { seen++ } }
            val moved = assertNotNull(cut.cut(selected, section, "bevel"))
            assertSame(others.last(), moved.faceCalled(others.last().name))
            return seen
        }
        listOf(Section.Flat(setback), Section.Round(setback), Section.Round(1.5)).forEach { section ->
            assertEquals(visits(10, section), visits(1000, section))
        }
    }
}
