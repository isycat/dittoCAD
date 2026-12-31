package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The outer side of a letter's bend, a free-form strip, offset further than the letter's stroke is wide. */
class StrokePassedTest {
    private val tolerance = Tolerance.DEFAULT

    private val minorRadius = 0.8
    private val quarterRing = PI * minorRadius * (1.0 - 0.5 * 0.5) * 0.4 / 4

    /** The bend of an L between two parabolas or two quarter ellipses, the inner half the size of the outer. */
    private fun letter(above: Double, minor: Double? = null): Body {
        val height = minor ?: 1.0
        val weights = minor?.let { listOf(1.0, sqrt(0.5), 1.0) }
        fun bend(size: Double, shift: Double, back: Boolean): Segment {
            val from = Vec3(shift, (shift + size) * height, 0.0)
            val to = Vec3(shift + size, shift * height, 0.0)
            val points = listOf(from, Vec3(shift, shift * height, 0.0), to).let { if (back) it.reversed() else it }
            val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points, weights)
            return Segment.CurveTo(Vec2(points.last().x, points.last().y), curve)
        }
        val sides = listOf(
            Segment.LineTo(Vec2(0.0, height)),
            bend(1.0, 0.0, back = false),
            Segment.LineTo(Vec2(3.0, 0.0)),
            Segment.LineTo(Vec2(3.0, 0.5 * height)),
            Segment.LineTo(Vec2(1.0, 0.5 * height)),
            bend(0.5, 0.5, back = true),
            Segment.LineTo(Vec2(0.5, 3.0)),
            Segment.LineTo(Vec2(0.0, 3.0)),
        )
        val frame = Frame.WORLD.copy(origin = Vec3(0.0, 0.0, above))
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 3.0), sides)), frame, 0.4, "letter", tolerance).orFail()
    }

    private fun plate(): Body = Solids.extrude(Profile.rectangle(8.0, 8.0, Vec2(-2.0, -2.0)), Frame.WORLD, 2.0, "plate", tolerance).orFail()

    private fun Body.outer(): Face = faces.filter { it.surface is BSplineSurface }.maxBy { abs(it.measure.area) }

    /** The bend's outer side offset by [distance], alone and as the app drags it: how much [body] grows, every face checked. */
    private fun grownBy(body: Body, distance: Double): Double {
        val outer = body.outer()
        val made = FaceOffsets.offset(body, outer.name, distance, tolerance).orFail()
        val dragged = Shells.moveFace(body, outer.name, distance, tolerance).orFail()
        for (one in listOf(made, dragged)) {
            assertTrue(BodyCheck.findings(one, tolerance).isEmpty())
            assertEquals(0, one.faces.count { it.surface is BSplineSurface }, "both sides of the bend are gone")
        }
        assertEquals(made.properties.volume, dragged.properties.volume, 1e-9)
        return made.properties.volume - body.properties.volume
    }

    // Between the two parabolas and the walls x = 1 and y = 1 lie 5/6 of a 1 mm square less 5/6 of a 0.5 mm one: 0.625 mm².
    private val bend = 0.625 * 0.4

    private fun mixedRims(raised: Body, high: Boolean): Body {
        val rims = raised.outer().edges.filter { it.curve is BSplineCurve }
        val rim = if (high) rims.maxBy { it.midpoint.z } else rims.minBy { it.midpoint.z }
        val center = Vec3(1.0, minorRadius, rim.midpoint.z)
        val u = rim.startVertex.position - center
        val v = rim.endVertex.position - center
        val axes = Frame(center, u.normalized(), v.normalized())
        val arc = Edge(Ellipse(axes, u.length, v.length), 0.0, PI / 2, rim.startVertex, rim.endVertex)
        return Body(
            raised.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { if (it.edge === rim) it.copy(edge = arc) else it })
                    },
                )
            },
        )
    }

    @Test
    fun aBendWithOneEllipticRimAndOneSplineRimLosesTheSameQuarterRingEitherWay() {
        val raised = Booleans.union(plate(), letter(above = 2.0, minor = minorRadius), tolerance).orFail()
        listOf(true, false).forEach { high ->
            val part = mixedRims(raised, high)
            assertTrue(BodyCheck.findings(part).isEmpty())
            assertEquals(-quarterRing, grownBy(part, -1.2), tolerance.linear)
        }
    }

    @Test
    fun movingAMixedRimChecksOnlyTheChangedFaces() {
        val raised = Booleans.union(plate(), letter(above = 2.0, minor = minorRadius), tolerance).orFail()
        assertLocalChecks(mixedRims(raised, high = true), -1.2, -quarterRing)
    }

    private fun assertLocalChecks(part: Body, distance: Double, gained: Double) {
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * it), "far$it").faces }
            val stock = Body(part.faces + boxes)
            val name = part.outer().name
            forgetLately()
            val before = CheckWork.faces
            val made = Shells.moveFace(stock, name, distance).orFail()
            val checks = CheckWork.faces - before
            assertTrue(checks > 0)
            assertEquals(gained, MassProperties.taken(made, stock, part.bounds), tolerance.linear)
            checks
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aRaisedStrokePassedLosesAllBetweenTheWallsAtItsEnds() {
        val raised = Booleans.union(plate(), letter(above = 2.0), tolerance).orFail()
        assertEquals(-bend, grownBy(raised, -0.8), 1e-6)
    }

    @Test
    fun aSunkStrokePassedIsFilledBetweenTheWallsAtItsEnds() {
        val sunk = Booleans.subtract(plate(), letter(above = 1.6), tolerance).orFail()
        assertEquals(bend, grownBy(sunk, 0.8), 1e-6)
    }

    private fun sunkChannel(): Body {
        fun bend(from: Vec3, control: Vec3, to: Vec3): Segment {
            val curve = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(from, control, to))
            return Segment.CurveTo(Vec2(to.x, to.y), curve)
        }
        val right = Vec3(1.0, 0.25, 0.0)
        val left = Vec3(-1.0, 0.25, 0.0)
        val start = Vec2(-2.0, -0.25)
        val sides = listOf(
            Segment.LineTo(Vec2(2.0, -0.25)),
            Segment.LineTo(Vec2(2.0, 1.25)),
            bend(Vec3(2.0, 1.25, 0.0), Vec3(1.5, 0.5, 0.0), right),
            bend(right, Vec3(0.0, -0.25, 0.0), left),
            bend(left, Vec3(-1.5, 0.5, 0.0), Vec3(-2.0, 1.25, 0.0)),
            Segment.LineTo(start),
        )
        val frame = Frame.WORLD.copy(origin = Vec3(1.0, 1.0, 1.6))
        val cut = Solids.extrude(Profile(ProfileLoop.Path(start, sides)), frame, 0.4, "channel", tolerance).orFail()
        return Booleans.subtract(plate(), cut, tolerance).orFail()
    }

    @Test
    fun aStripAcrossAGapLeavesItsTangentNeighboursInPlace() {
        val part = sunkChannel()
        val pick = part.outer()
        val made = Shells.moveFace(part, pick.name, 0.75).orFail()
        assertTrue(BodyCheck.findings(made).isEmpty())
        // The area below y = x²/4 down to y = -1/4 is 2/3 inside [-1, 1], plus 1/8 between the two end normals.
        val gained = (2.0 / 3.0 + 1.0 / 8.0) * 0.4
        assertEquals(gained, made.properties.volume - part.properties.volume, tolerance.linear)
        assertEquals(2, made.faces.count { it.surface is BSplineSurface })
        assertLocalChecks(part, 0.75, gained)
    }

    @Test
    fun theEndWallsOfAPassedStripAreEachAddressedByTheirOwnUpperEdge() {
        val part = sunkChannel()
        val pick = part.outer()
        val cap = part.faces.filter { it.surface is Plane && part.facesBeside(pick).contains(it) }.maxBy { it.bounds.center.z }
        assertEquals(1, Blends.edgesBetween(part, pick.name, cap.name).size)
        val made = Shells.moveFace(part, pick.name, 0.75).orFail()
        // The strip's own edge is gone: no edge between the picked name and the cap is left to blend again.
        assertEquals(0, Blends.edgesBetween(made, pick.name, cap.name).size)
        val walls = made.faces.filter { it.name.value.startsWith(pick.name.value + "~through") }
        assertEquals(2, walls.size)
        assertTrue(walls.all { it.surface is Plane })
        // Each end wall meets the cap along one edge that can be picked alone: the walls hold only their own origins.
        walls.forEach { wall -> assertEquals(1, Blends.edgesBetween(made, wall.name, cap.name).size) }
        assertTrue(walls.none { pick.name in it.origins })
    }

    @Test
    fun theEndWallsOfTwoMovesInARowAnswerToNoNameInCommon() {
        val part = sunkChannel()
        val first = Shells.moveFace(part, part.outer().name, 0.75).orFail()
        val second = Shells.moveFace(first, first.outer().name, 0.25).orFail()
        val walls = second.faces.filter { Regex("~through\\.side\\d$").containsMatchIn(it.name.value) }
        assertTrue(walls.size >= 2)
        // Two walls that come of different moves are never taken for the pieces of one face.
        assertEquals(walls.size, walls.map { it.origins.first() }.distinct().size)
        assertEquals(walls.size, walls.map { it.name }.distinct().size)
    }

    @Test
    fun wallsThatCrossBeforeTheStripLandsEndWhereTheyCross() {
        val raised = Booleans.union(plate(), letter(above = 2.0), tolerance).orFail()
        assertEquals(-bend, grownBy(raised, -1.2), 1e-6)
    }

    @Test
    fun aSideThatFoldsWhereItLandsIsRefused() {
        val ground = Frame.WORLD.copy(origin = Vec3(0.0, 0.0, 2.0))
        val post = Solids.extrude(Profile.rectangle(0.2, 0.2, Vec2(0.75, 0.75)), ground, 0.4, "post", tolerance)
        val raised = Booleans.union(plate(), letter(above = 2.0), tolerance).orFail()
        val body = Booleans.union(raised, post.orFail(), tolerance).orFail()
        val refused = Shells.moveFace(body, body.outer().name, -0.8, tolerance)
        assertTrue("folds it over itself" in assertIs<Outcome.Failed>(refused).failure.message)
    }
}
