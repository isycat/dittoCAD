package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.grownInPlace
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A fillet between a floor and a wall whose end stands over faces that lean in under the floor's edge, a narrow one and
 * a wide one beside it: made larger, its end passes the narrow one whole and comes to the middle of the wide one's edge.
 * Where the faces beside the end go on smoothly from it, a narrow bend and a flat, they run on to the larger fillet.
 */
class FilletGrownInPlaceTest {
    @Test
    fun aFilletMadeLargerRunsItsEndPastANarrowFace() {
        val body = undercut()
        val round = body.faces.single { it.surface is Cylinder }
        val made = assertNotNull(Rounds.grownInPlace(body, setOf(round.name), LARGE))
        assertEquals(body.faces.size, made.faces.size)
        assertEquals(LARGE, (made.facesCalled(round.name).single().surface as Cylinder).radius)
        val gained = (LARGE * LARGE - SMALL * SMALL) * (1 - PI / 4) * LONG
        assertNear(gained, checkedProperties(made).volume - checkedProperties(body).volume, 1e-7, "what the larger fillet adds:")
    }

    @Test
    fun aSmallerSizeIsNotMadeThisWay() {
        val body = undercut()
        assertNull(Rounds.grownInPlace(body, setOf(body.faces.single { it.surface is Cylinder }.name), SMALL / 2))
    }

    @Test
    fun facesThatGoOnSmoothlyFromTheEndRunOnWithIt() {
        val body = bent()
        val round = body.faces.single { (it.surface as? Cylinder)?.radius == SMALL }
        val made = assertNotNull(Rounds.grownInPlace(body, setOf(round.name), LARGE))
        assertEquals(body.faces.size, made.faces.size)
        val fresh = made.facesCalled(round.name).single()
        val beside = fresh.edges.flatMapTo(HashSet()) { made.facesOn(it) }
        val bend = made.faces.single { (it.surface as? Cylinder)?.radius == BEND }
        val beyond = made.faces.single { face -> (face.surface as? Plane)?.let { abs(abs(it.frame.z.z) - cos(TURN)) < NEAR } == true }
        assertTrue(bend in beside && beyond in beside, "the bend and the flat past it end on the larger fillet")
        val whole = (LARGE * LARGE - SMALL * SMALL) * (1 - PI / 4) * LONG
        val gained = whole - cutOffTheFillet()
        assertNear(gained, checkedProperties(made).volume - checkedProperties(body).volume, 1e-7, "what the larger fillet adds:")
    }

    /** The volume the bent end takes off the larger fillet: its height over the floor times the end's depth, along the floor. */
    private fun cutOffTheFillet(): Double {
        val step = (LARGE - SMALL) / STRIPS
        return (0 until STRIPS).sumOf { i ->
            val x = (i + 0.5) * step
            val past = x - BEND * sin(TURN)
            val depth = if (past < 0.0) BEND - sqrt(BEND * BEND - x * x) else BEND * (1 - cos(TURN)) + past * tan(TURN)
            val short = LARGE - SMALL - x
            (LARGE - sqrt(LARGE * LARGE - short * short)) * depth * step
        }
    }

    /** The corner with its fillet, its end square as far as the fillet goes, then turned back through a narrow bend. */
    private fun bent(): Body {
        val turned = Vec2(BEND * (1 - cos(TURN)), SMALL + BEND * sin(TURN))
        val far = 2 * WIDE
        val start = Vec2(0.0, SMALL)
        val outline = listOf(
            Segment.ArcTo(turned, Vec2(BEND, SMALL), counterclockwise = false),
            Segment.LineTo(turned + Vec2(sin(TURN), cos(TURN)) * far),
            Segment.LineTo(Vec2(-far, far)),
            Segment.LineTo(Vec2(-far, SMALL)),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, outline))
        val off = Solids.extrude(profile, Frame(Vec3(0.0, -2 * WALL, 0.0), Vec3.Z, Vec3.X), 2 * far, "e").orThrow()
        return Booleans.subtract(filleted(), off).orThrow()
    }

    /** The corner with its fillet, the end under the floor cut back at two slants from the floor's own edge. */
    private fun undercut(): Body {
        val narrow = Booleans.subtract(filleted(), wedge(SMALL, SMALL + NARROW, LEAN)).orThrow()
        return Booleans.subtract(narrow, wedge(SMALL + NARROW, WIDE + 1.0, 2 * LEAN)).orThrow()
    }

    private fun filleted(): Body {
        val floor = Solids.box(Vec3(WIDE, WALL, LONG), "f", Frame(Vec3(0.0, -WALL, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val wall = Solids.box(Vec3(WALL, 2 * WIDE, LONG), "w", Frame(Vec3(-WALL, -WALL, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val corner = Booleans.union(floor, wall).orThrow()
        val edge = corner.edges.single { edge -> abs(edge.midpoint.x) < NEAR && abs(edge.midpoint.y) < NEAR }
        return Blends.fillet(corner, listOf(edge), SMALL, "r").orThrow()
    }

    /** What lies under the floor from [from] to [to] along its end, out from a slant of [lean] through the floor's edge. */
    private fun wedge(from: Double, to: Double, lean: Double): Body {
        val start = Vec2(0.0, 0.0)
        val deep = 2 * WALL
        val outline = listOf(Vec2(-deep, lean * deep), Vec2(-deep, 0.0), start).map(Segment::LineTo)
        val profile = Profile(ProfileLoop.Path(start, outline))
        return Solids.extrude(profile, Frame(Vec3(from, 0.0, 0.0), Vec3.Y, Vec3.Z), to - from, "u$from").orThrow()
    }

    private companion object {
        const val SMALL = 2.0
        const val LARGE = 3.0
        const val WIDE = 10.0
        const val WALL = 5.0
        const val LONG = 20.0
        const val NARROW = 0.2
        const val LEAN = 0.25
        const val BEND = 0.5
        const val TURN = 0.5
        const val STRIPS = 20_000
        const val NEAR = 1e-6
    }
}
