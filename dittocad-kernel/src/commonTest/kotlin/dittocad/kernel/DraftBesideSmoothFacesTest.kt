package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The round end of a slot drafted alone, its flat sides running smoothly into it left as they were: they stay whole,
 * and a wall square to each steps out to the drafted end. The two stretched until they cross
 * would meet at a few degrees instead, all along the sides.
 */
class DraftBesideSmoothFacesTest {
    private val slope = tan(3 * PI / 180)

    /** Half of what the drafted end's cone holds over the cylinder it replaces, over the plate's [HEIGHT]. */
    private val halfRing = (RADIUS + slope * HEIGHT).let { wide ->
        PI / 2 * HEIGHT * ((RADIUS * RADIUS + RADIUS * wide + wide * wide) / 3 - RADIUS * RADIUS)
    }

    /** A plate [height] thick with a slot in from the side y = 0, ending in half a circle about (0, -12). */
    private fun slotted(height: Double): Body {
        val path = ProfileLoop.Path(
            Vec2(-30.0, -40.0),
            listOf(
                Segment.LineTo(Vec2(30.0, -40.0)),
                Segment.LineTo(Vec2(30.0, 0.0)),
                Segment.LineTo(Vec2(RADIUS, 0.0)),
                Segment.LineTo(Vec2(RADIUS, CENTRE)),
                Segment.ArcTo(Vec2(-RADIUS, CENTRE), Vec2(0.0, CENTRE), false),
                Segment.LineTo(Vec2(-RADIUS, 0.0)),
                Segment.LineTo(Vec2(-30.0, 0.0)),
                Segment.LineTo(Vec2(-30.0, -40.0)),
            ),
        )
        return Solids.extrude(Profile(path), Frame.WORLD, height, "slot").orThrow()
    }

    private fun assertStepped(body: Body, taken: Double, relative: Double) {
        val end = body.faces.single { it.surface is Cylinder }
        val drafted = Shells.draft(body, setOf(end.name), 3 * PI / 180, Frame.WORLD).orThrow()
        assertNear(taken, checkedProperties(body).volume - checkedProperties(drafted).volume, relative, "the half ring cut away:")
        assertEquals(0, drafted.creasesSince(body).size, "no shallow crease")
        assertEquals(body.faces.size + 2, drafted.faces.size, "a wall added at each side, and no other face")
        assertIs<Cone>(drafted.faceNamed(end.name)?.surface, "the drafted end keeps its name")
        val sides = body.faces.filter { face -> face.surface is Plane && face.edges.any { it in end.edges } }
        val flat = sides.filter { (it.surface as Plane).frame.z.z == 0.0 }
        assertEquals(2, flat.size)
        for (side in flat) assertNear(side.bounds.size, checkNotNull(drafted.faceNamed(side.name)).bounds.size, what = "the side whole:")
    }

    @Test
    fun theSidesOfASlotStayWholeBesideItsDraftedEnd() {
        assertStepped(slotted(HEIGHT), halfRing, 1e-6)
    }

    /** One flat side drafted alone takes the round end along: the two still meet, and the step stands past the round. */
    @Test
    fun aSideOfASlotTakesTheRoundEndItRunsIntoAlong() {
        val body = slotted(HEIGHT)
        val end = body.faces.single { it.surface is Cylinder }
        val side = body.faces.first { face ->
            (face.surface as? Plane)?.frame?.z?.z == 0.0 && face.edges.any { it in end.edges }
        }
        val drafted = Shells.draft(body, setOf(side.name), 3 * PI / 180, Frame.WORLD).orThrow()
        val taken = halfRing - CENTRE * slope * HEIGHT * HEIGHT / 2
        assertNear(taken, checkedProperties(body).volume - checkedProperties(drafted).volume, 1e-6, "the wedge and half ring cut away:")
        assertEquals(0, drafted.creasesSince(body).size, "no shallow crease")
        assertEquals(body.faces.size + 1, drafted.faces.size, "one wall added, past the round, and no other face")
        assertIs<Cone>(drafted.faceNamed(end.name)?.surface, "the round drafted too, under its own name")
    }

    @Test
    fun underALeaningTopTheDraftedEndRunsOnToItWithNoShelf() {
        val top = { y: Double -> 4.0 - LEAN * (y - CENTRE) }
        val above = Profile.polygon(listOf(Vec2(-50.0, top(-50.0)), Vec2(10.0, top(10.0)), Vec2(10.0, 20.0), Vec2(-50.0, 20.0)))
        val over = Solids.extrude(above, Frame(Vec3(-40.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 80.0, "over").orThrow()
        val leaning = Booleans.subtract(slotted(10.0), over).orThrow()
        val steps = 400
        // Over each point out of the old end, from the cone up to the leaning top.
        val taken = (0 until steps).sumOf { i ->
            val away = -sin((i + 0.5) / steps * PI)
            val reach = { r: Double -> top(CENTRE + r * away) - (r - RADIUS) / slope }
            // The cone meets the top where that height is nothing: linear in the radius.
            val last = RADIUS + reach(RADIUS) / (reach(RADIUS) - reach(RADIUS + 1.0))
            val middle = (RADIUS + last) / 2
            (last - RADIUS) / 6 * (reach(RADIUS) * RADIUS + 4 * reach(middle) * middle) * PI / steps
        }
        assertStepped(leaning, taken, 1e-4)
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 4.0
        const val CENTRE = -12.0
        const val LEAN = 0.1
    }
}
