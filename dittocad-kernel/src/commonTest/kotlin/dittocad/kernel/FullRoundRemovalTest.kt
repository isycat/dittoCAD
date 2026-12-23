package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FlatRoundEnd
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Wedges
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A full round, one round from wall to wall whose walls would meet further past it than they lie apart across it,
 * comes off as a flat end at the round's far point, square to the line halfway between its walls, each wall carried
 * on along its own surface to it: a slot's round end becomes a square end, a rib's round top a flat top, its walls'
 * lean kept.
 */
class FullRoundRemovalTest {
    /** [body] with its one round taken off: every other face named as it was, no round left. */
    private fun removed(body: Body): Body {
        val round = body.faces.single { it.surface is Cylinder }
        val made = Rounds.remove(body, setOf(round.name)).orThrow()
        assertTrue(made.faces.none { it.surface is Cylinder }, "no round left: ${made.faces.map { it.name.value }}")
        val names = made.faces.map { it.name }
        assertTrue(body.faces.filter { it !== round }.all { it.name in names }, "every other face as it was named: $names")
        return made
    }

    /** The one flat face of [body] whose normal is [normal] and that lies at [at] along it. */
    private fun assertEnd(body: Body, normal: Vec3, at: Double) {
        val ends = body.faces.filter { face ->
            val plane = face.surface as? Plane ?: return@filter false
            val n = if (face.forward) plane.frame.z else -plane.frame.z
            (n dot normal) > 1.0 - 1e-9 && abs((plane.frame.origin dot normal) - at) < 1e-9
        }
        assertEquals(1, ends.size, "one flat end at $at: ${body.faces.map { it.name.value }}")
    }

    /** A 40 by 60 by 4 plate with a 20 mm slot cut into it from y 0, its end a half circle about y 43. */
    private val slotted: Body = run {
        val plate = box(40.0, 60.0, 4.0, Vec3(-20.0, 0.0, 0.0), "plate")
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(-10.0, -1.0),
                listOf(
                    Segment.LineTo(Vec2(10.0, -1.0)),
                    Segment.LineTo(Vec2(10.0, 43.0)),
                    Segment.ArcTo(Vec2(-10.0, 43.0), Vec2(0.0, 43.0), true),
                    Segment.LineTo(Vec2(-10.0, -1.0)),
                ),
            ),
        )
        val slot = Solids.extrude(outline, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), 6.0, "slot").orThrow()
        Booleans.subtract(plate, slot).orThrow()
    }

    @Test
    fun aSlotsRoundEndComesOffSquareAtItsFarPoint() {
        val made = removed(slotted)
        assertEnd(made, Vec3(0.0, -1.0, 0.0), -53.0)
        assertNear(40.0 * 60.0 * 4.0 - 20.0 * 53.0 * 4.0, checkedProperties(made).volume, what = "the volume:")
    }

    /** Each wall's lean from upright, the round's radius, where its middle stands and how long the rib runs. */
    private val lean = 7.0 * PI / 180.0
    private val radius = 2.5
    private val middle = 20.0
    private val length = 30.0

    /** A rib along -y whose walls lean in by [lean] up to one round across its top of [radius] about z [middle]. */
    private val rib: Body = run {
        val touch = Vec2(radius * cos(lean), middle + radius * sin(lean))
        val foot = touch.x + touch.y * tan(lean)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(-foot, 0.0),
                listOf(
                    Segment.LineTo(Vec2(foot, 0.0)),
                    Segment.LineTo(touch),
                    Segment.ArcTo(Vec2(-touch.x, touch.y), Vec2(0.0, middle), true),
                    Segment.LineTo(Vec2(-foot, 0.0)),
                ),
            ),
        )
        Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), length, "rib").orThrow()
    }

    @Test
    fun aLeaningRibsFullRoundComesOffFlatAtItsFarPointItsWallsLeaningOn() {
        val made = removed(rib)
        val top = middle + radius
        assertEnd(made, Vec3.Z, top)
        val touch = Vec2(radius * cos(lean), middle + radius * sin(lean))
        val foot = touch.x + touch.y * tan(lean)
        val atTop = touch.x - (top - touch.y) * tan(lean)
        assertNear(top * (foot + atTop) * length, checkedProperties(made).volume, what = "the volume:")
    }

    /**
     * The leaning rib's round top comes off flat with a hole drilled into the rib's end under it, inside the round, left
     * as it was: only what lies past the round is filled.
     */
    @Test
    fun aFullRoundComesOffFlatOverAHoleDrilledUnderIt() {
        val hole = cylinder(1.0, 10.0, Frame(Vec3(0.0, 0.0, middle), Vec3.X, Vec3.Z), "hole")
        val drilled = Booleans.subtract(rib, hole).orThrow()
        val round = drilled.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < 1e-9 } == true }
        val made = Rounds.remove(drilled, setOf(round.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(drilled), Tolerance.DEFAULT.over(drilled)), "sound")
        val top = middle + radius
        assertEnd(made, Vec3.Z, top)
        val touch = Vec2(radius * cos(lean), middle + radius * sin(lean))
        val foot = touch.x + touch.y * tan(lean)
        val atTop = touch.x - (top - touch.y) * tan(lean)
        assertNear(top * (foot + atTop) * length - PI * 10.0, checkedProperties(made).volume, what = "the volume, less the hole:")
    }

    /** The leaning rib, its top flat at the round's far point, as it would have been with no round. */
    private fun flatRib(): Body {
        val top = middle + radius
        val touch = Vec2(radius * cos(lean), middle + radius * sin(lean))
        val foot = touch.x + touch.y * tan(lean)
        val atTop = touch.x - (top - touch.y) * tan(lean)
        val profile = Profile.polygon(listOf(Vec2(-foot, 0.0), Vec2(foot, 0.0), Vec2(atTop, top), Vec2(-atTop, top)))
        return Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), length, "rib").orThrow()
    }

    private fun finishedEnds(body: Body): Body {
        val front = checkNotNull(body.faceNamed(FaceName("rib.bottom")))
        val rolled = Blends.fillet(body, front.edges, 0.5, "front").orThrow()
        val back = checkNotNull(rolled.faceNamed(FaceName("rib.top")))
        return Blends.chamfer(rolled, back.edges, 0.5, "back").orThrow()
    }

    private fun upright(body: Body) = body.faces.single { (it.surface as? Cylinder)?.radius == radius }

    @Test
    fun aFullRoundCarriesTheRoundAndBevelAcrossItsFlatEnd() {
        val body = finishedEnds(rib)
        val pick = upright(body)
        val wanted = checkedProperties(finishedEnds(flatRib()))
        val made = Rounds.remove(body, setOf(pick.name)).orThrow()
        assertEnd(made, Vec3.Z, middle + radius)
        assertTrue(made.faceNamed(Wedges.endNameOf(pick.name))?.surface is Plane)
        assertEquals(body.faces.size, made.faces.size)
        assertTrue(body.faces.filterNot { it === pick }.all { made.faceNamed(it.name) != null })
        assertEquals(2, made.edges.count { it.curve is Ellipse && it !in body.edges })
        assertSolid(made, wanted.volume, wanted.area)
    }

    @Test
    fun theEndReadsTheSameEdgesAmongUnrelatedSolids() {
        val made = finishedEnds(rib)
        val picked = upright(made)
        fun reads(count: Int): Int {
            val balls = List(count) { index ->
                val centre = Vec3.X * (length + index * 3.0)
                Face(Sphere(Frame.fromZ(centre, Vec3.Z), 1.0), true, emptyList(), FaceName("ball $index"))
            }
            val body = Body(made.faces + balls)
            var seen = 0
            val end = FlatRoundEnd(body, Tolerance.DEFAULT) { edge ->
                seen++
                body.facesOn(edge)
            }
            val bare = checkNotNull(end.removed(picked))
            assertTrue(balls.all { bare.faceNamed(it.name) === it })
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(reads(10), reads(1_000))
    }

    /** A bore drafted 3 degrees, 1.5 across its narrow end, down into the rib's top from above it halfway along. */
    private fun draftedBore(): Body {
        val narrow = 1.5
        val deep = 15.0
        val wide = narrow + deep * tan(3.0 * PI / 180.0)
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(narrow, 0.0), Vec2(wide, deep), Vec2(0.0, deep)))
        return Solids.revolve(
            outline,
            Frame(Vec3(0.0, -length / 2, middle + radius - deep + 3.0), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "bore",
        )
            .orThrow()
    }

    /** The leaning rib's round top comes off flat with a drafted bore through it, cut through the flat top again. */
    @Test
    fun aFullRoundComesOffFlatWithADraftedBoreThroughIt() {
        val bored = Booleans.subtract(rib, draftedBore()).orThrow()
        val round = bored.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < 1e-9 } == true }
        val made = Rounds.remove(bored, setOf(round.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(bored), Tolerance.DEFAULT.over(bored)), "sound")
        assertEnd(made, Vec3.Z, middle + radius)
        val expected = checkedProperties(Booleans.subtract(flatRib(), draftedBore()).orThrow()).volume
        assertNear(expected, checkedProperties(made).volume, what = "the volume, less the bore:")
    }

    /** A block rising past the rib's top from its foot on one side, its face across the round at x [face], along its first 6 mm. */
    private fun ledge(face: Double = 0.5): Body = box(6.0 + face, 6.0, middle + radius * 2, Vec3(-6.0, -6.0, 0.0), "ledge")

    /** A wall across the rib's end, its face leaning back 10 degrees, through the rib's end at the round's far point. */
    private fun wall(): Body {
        val top = middle + radius
        val lean = tan(10.0 * PI / 180.0)
        val outline = listOf(Vec2(-top * lean, 0.0), Vec2(10.0, 0.0), Vec2(10.0, top + 5.0), Vec2(5.0 * lean, top + 5.0))
        return Solids.extrude(Profile.polygon(outline), Frame(Vec3(-10.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 20.0, "wall").orThrow()
    }

    /** The corner of the rib's end and the block cut off slantwise from where the block's face meets the rib's end. */
    private fun slant(): Body = Solids.extrude(
        Profile.polygon(listOf(Vec2(0.5, 0.0), Vec2(-6.5, -4.0), Vec2(-6.5, 1.0), Vec2(0.5, 1.0))),
        Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y),
        middle + radius * 4,
        "slant",
    ).orThrow()

    /**
     * The leaning rib's round top comes off flat where a block beside it rises past it at its end, the round left only
     * between the block's face and the far wall there, and the end cut off slantwise: what was under the round is
     * filled only where the round was, nothing past the block's face, so nothing stands out past the slant.
     */
    @Test
    fun aFullRoundCutAlongItsLengthByABlockComesOffFlat() {
        val notched = Booleans.subtract(Booleans.union(rib, ledge()).orThrow(), slant()).orThrow()
        val round = notched.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < 1e-9 } == true }
        val made = Rounds.remove(notched, setOf(round.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(notched), Tolerance.DEFAULT.over(notched)), "sound")
        val expected = Booleans.subtract(Booleans.union(flatRib(), ledge()).orThrow(), slant()).orThrow()
        assertNear(checkedProperties(expected).volume, checkedProperties(made).volume, what = "the volume, as built flat:")
    }

    /**
     * The same where the rib's end runs into a wall leaning back from it: the round left between the block and the far
     * wall meets the wall below the round's far point, and its flat end runs on to the wall there.
     */
    @Test
    fun aFullRoundCutAlongItsLengthIntoALeaningWallComesOffFlat() {
        val notched = Booleans.union(Booleans.union(rib, ledge(1.5)).orThrow(), wall()).orThrow()
        val round = notched.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < 1e-9 } == true }
        val made = Rounds.remove(notched, setOf(round.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(notched), Tolerance.DEFAULT.over(notched)), "sound")
        val expected = Booleans.union(Booleans.union(flatRib(), ledge(1.5)).orThrow(), wall()).orThrow()
        assertNear(checkedProperties(expected).volume, checkedProperties(made).volume, what = "the volume, as built flat:")
    }

    /**
     * A 4 mm rib standing 20 mm off a plate along a wall, [top] its top: its feet on the plate rounded at 1 mm first,
     * then where it meets the wall rounded at 1 mm, that round run up one side of the rib, over its top and down the
     * other onto the rounds of its feet.
     */
    private fun ribbed(top: (Profile) -> Profile = { it }): Body {
        val plate = box(40.0, 30.0, 5.0, Vec3(0.0, -15.0, -5.0), "plate")
        val wall = box(5.0, 30.0, 35.0, Vec3(0.0, -15.0, -5.0), "wall")
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(-2.0, -1.0),
                listOf(
                    Segment.LineTo(Vec2(2.0, -1.0)),
                    Segment.LineTo(Vec2(2.0, 18.0)),
                    Segment.ArcTo(Vec2(-2.0, 18.0), Vec2(0.0, 18.0), true),
                    Segment.LineTo(Vec2(-2.0, -1.0)),
                ),
            ),
        )
        val rib = Solids.extrude(top(outline), Frame(Vec3(4.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 31.0, "rib").orThrow()
        val whole = Booleans.union(Booleans.union(plate, wall).orThrow(), rib).orThrow()
        val feet = whole.edges.filter { it.onPlane(Vec3.Z, 0.0) && it.midpoint.x > 5.5 && abs(it.midpoint.y) <= 2.0 + 1e-9 }
        val footed = Blends.fillet(whole, feet, 1.0, "feet").orThrow()
        val against = footed.edges.filter { it.onPlane(Vec3.X, 5.0) && abs(it.midpoint.y) <= 2.0 + 1e-9 && it.midpoint.z > 0.5 }
        return Blends.fillet(footed, against, 1.0, "against").orThrow()
    }

    private fun Edge.onPlane(normal: Vec3, at: Double) =
        listOf(startVertex.position, endVertex.position, midpoint).all { abs((it dot normal) - at) < 1e-9 }

    /** The rib's round top comes off from under the round where it meets the wall, which goes back on its flat top. */
    @Test
    fun aRibsFullRoundComesOffFromUnderTheRoundLaidOverItsEnd() {
        val body = ribbed()
        val round = body.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - 2.0) < 1e-9 } == true }
        val made = Rounds.remove(body, setOf(round.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertEnd(made, Vec3.Z, 20.0)
        val flat = ribbed { Profile.polygon(listOf(Vec2(-2.0, -1.0), Vec2(2.0, -1.0), Vec2(2.0, 20.0), Vec2(-2.0, 20.0))) }
        assertNear(checkedProperties(flat).volume, checkedProperties(made).volume, 1e-9, "the volume, as the rib built flat:")
    }

    /**
     * A 20 mm tongue 10 thick, [end] its end, its bottom rim rounded at 0.7 along its sides and round its end, and a
     * round boss joined on across its root after: the boss crosses the rim's round.
     */
    private fun tongue(end: (Profile) -> Profile = { it }): Body {
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(-5.0, -10.0),
                listOf(
                    Segment.LineTo(Vec2(30.0, -10.0)),
                    Segment.ArcTo(Vec2(30.0, 10.0), Vec2(30.0, 0.0), true),
                    Segment.LineTo(Vec2(-5.0, 10.0)),
                    Segment.LineTo(Vec2(-5.0, -10.0)),
                ),
            ),
        )
        val plain = Solids.extrude(end(outline), Frame.WORLD, 10.0, "tongue").orThrow()
        val rim = plain.edges.filter { it.onPlane(Vec3.Z, 0.0) && it.midpoint.x > 0.0 }
        val rimmed = Blends.fillet(plain, rim, 0.7, "rim").orThrow()
        return Booleans.union(rimmed, cylinder(12.0, 10.0, Frame(Vec3(-8.0, 0.0, 0.0), Vec3.X, Vec3.Y), "boss")).orThrow()
    }

    /** The tongue's round end comes off square, the rim's round laid back along the bottom of its flat end. */
    @Test
    fun aTonguesRoundEndComesOffSquareItsRimRoundedAlongTheEnd() {
        val body = tongue()
        val round = body.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - 10.0) < 1e-9 } == true }
        val made = Rounds.remove(body, setOf(round.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertEnd(made, Vec3.X, 40.0)
        val square = tongue { Profile.polygon(listOf(Vec2(-5.0, -10.0), Vec2(40.0, -10.0), Vec2(40.0, 10.0), Vec2(-5.0, 10.0))) }
        assertNear(checkedProperties(square).volume, checkedProperties(made).volume, 1e-9, "the volume, as the tongue built square:")
    }
}
