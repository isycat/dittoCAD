package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundOpening
import dittocad.kernel.construct.RoundSector
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.commonContact
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoundOpeningTest {
    private val fit = Tolerance.DEFAULT
    private val centre = Vec3(-4.0, 3.0, 1.0)
    private val frame = Frame(centre, Vec3.Y, Vec3.Z)
    private val ring = Torus(frame, 5.0, 1.0)
    private val shaft = Cylinder(frame.copy(origin = centre + Vec3.X), 4.0)
    private val cove = Cylinder(Frame(centre + Vec3(2.0, 3.0, 4.0), Vec3.Z, Vec3.Y), 1.0)

    @Test
    fun theTangenciesMeetOnTheCentrePlaneEvenWithReversedAxes() {
        val corner = assertNotNull(ring.commonContact(shaft, cove, fit))
        val expected = centre + Vec3(0.0, 2.4, 3.2)
        assertEquals(0.0, corner.distanceTo(expected), fit.linear)
        assertEquals(0.0, shaft.signedDistance(corner), fit.linear)
        assertEquals(0.0, ring.signedDistance(corner), fit.linear)
        assertEquals(0.0, cove.signedDistance(corner), fit.linear)
    }

    @Test
    fun contactRequiresAllThreeSurfacesToTouch() {
        assertNull(ring.commonContact(shaft, Cylinder(cove.frame, 0.9), fit))
        assertNull(ring.commonContact(Cylinder(shaft.frame, 4.1), cove, fit))
        val off = cove.frame.copy(origin = cove.frame.origin + Vec3.Y)
        assertNull(ring.commonContact(shaft, Cylinder(off, 1.0), fit))
    }

    private val radius = 4.0
    private val wall = 0.5
    private val length = 3.0
    private val angle = PI * 1.25
    private val body = run {
        val inner = radius - wall
        val profile = Profile.polygon(listOf(Vec2(inner, 0.0), Vec2(radius, 0.0), Vec2(radius, length), Vec2(inner, length)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        Solids.revolve(profile, frame, axis, angle, "lip").orThrow()
    }
    private val floor = body.faces.single { it.forward && it.surface is Cylinder }

    @Test
    fun aLongArcOpensAcrossItsFullAngle() {
        val opening = assertNotNull(RoundSector(wall, fit).way(floor, "hole"))
        assertTrue(BodyCheck.findings(opening, fit).isEmpty())
        val volume = wall * (radius + wall / 2) * angle * length
        assertEquals(volume, MassProperties.of(opening).volume, fit.linear)
        val inner = opening.faces.single { !it.forward && it.surface is Cylinder }
        floor.edges.forEach { edge ->
            assertEquals(0.0, inner.edges.minOf { it.distanceTo(edge.midpoint) }, fit.linear)
        }
    }

    @Test
    fun aReverseWallDoesNotOpenOutward() {
        val inside = body.faces.single { !it.forward && it.surface is Cylinder }
        assertNull(RoundSector(wall, fit).way(inside, "wrong"))
    }

    private fun shoulder(): Body {
        val r = radius + wall
        val edge = wall / 2
        val start = Vec2(radius - wall, -wall)
        val outline = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(r - edge, -wall)),
                Segment.ArcTo(Vec2(r, -edge), Vec2(r - edge, -edge), true),
                Segment.LineTo(Vec2(r, length)),
                Segment.ArcTo(Vec2(r + edge, length + edge), Vec2(r + edge, length), false),
                Segment.LineTo(Vec2(r + wall, length + edge)),
                Segment.LineTo(Vec2(r + wall, length + wall)),
                Segment.LineTo(Vec2(radius - wall, length + wall)),
                Segment.LineTo(start),
            ),
        )
        return Solids.revolve(Profile(outline), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), angle, "shoulder").orThrow()
    }

    @Test
    fun aFoldedEndOpensFromTheOffsetCapToTheOppositeCove() {
        val part = shoulder()
        val picked = part.faces.single { (it.surface as? Cylinder)?.radius == radius + wall }
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val stock = Body(part.faces + others)
            var seen = 0
            val round = RoundOpening(stock, wall, fit) { stock.facesBeside(it).also { seen++ } }
            val way = assertNotNull(round.betweenEnds(picked, "hollow") { body }).tool
            assertEquals(1, seen)
            assertNear(wall * (radius + wall / 2) * angle * length, checkedProperties(way).volume)
            val outer = way.faces.single { it.forward && it.surface is Cylinder }
            floor.edges.forEach { edge ->
                val end = edge.midpoint + floor.normalAt(edge.midpoint) * wall
                assertEquals(0.0, outer.edges.minOf { it.distanceTo(end) }, fit.linear)
            }
        }
    }

    @Test
    fun aFlankWhoseRoundSurvivesDoesNotOpenFromTheCap() {
        val part = shoulder()
        val picked = part.faces.single { (it.surface as? Cylinder)?.radius == radius + wall }
        val round = RoundOpening(part, wall / 2, fit)
        assertNull(round.betweenEnds(picked, "hollow") { error("the round still meets its side") })
        assertNull(RoundOpening(part, wall, fit).betweenEnds(picked, "hollow") { part })
    }

    private fun visits(count: Int): Int {
        val others = List(count) { i ->
            val at = Frame.WORLD.copy(origin = Vec3(20.0 + 2.0 * i, 0.0, 0.0))
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", at).orThrow()
        }
        val stock = Body(body.faces + others.flatMap { it.faces })
        var reads = 0
        val attempt = RoundOpening(stock, wall, fit) {
            reads++
            stock.facesBeside(it)
        }
        assertNull(attempt.opened(setOf(floor.name), "unrounded"))
        assertEquals(1, reads)
        return reads
    }

    @Test
    fun onlyTheRimIsAskedWhetherTheRoundsClose() {
        assertEquals(visits(10), visits(1000))
    }
}
