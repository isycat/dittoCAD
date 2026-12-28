package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 40.0
private const val DEEP = 30.0
private const val HIGH = 10.0
private const val SHOULDER = 1.5
private const val SWAY = 6.0
private const val AT_STEP = 1e-9
private const val SMOOTH = 1e-6

/** Where a round comes to the end of a spline wall its contact, its ball's path and the wall each lie within the resolution. */
private const val SMOOTH_AT_SEAM = 3e-6
private const val TOUCHING = 1e-6
private const val SAME = 1e-9
private const val MESH = 0.01
private const val PLACES = 8
private const val OVAL = 20.0
private const val BULGE = 8.0
private const val INNER = 0.85

/** A block whose far side follows a cubic that sways [sway] either way, 0 for a straight one, [deep] from its near side. */
private fun block(deep: Double, sway: Double, from: Double, name: String): Body {
    val side = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(LONG, deep, 0.0), Vec3(LONG * 0.7, deep + sway, 0.0), Vec3(LONG * 0.3, deep - sway, 0.0), Vec3(0.0, deep, 0.0)),
    )
    val outline = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(LONG, 0.0)),
            Segment.LineTo(Vec2(LONG, deep)),
            Segment.CurveTo(Vec2(0.0, deep), side),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )
    return Solids.extrude(Profile(outline), Frame(Vec3(0.0, 0.0, from), Vec3.X, Vec3.Y), HIGH, name).orThrow()
}

/** The step's convex edge, then its concave one: the two long edges at its height. */
internal fun shoulderEdges(body: Body): List<Edge> = body.edges
    .filter { edge -> listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all { abs(it.z - HIGH) < AT_STEP } }
    .filter { abs(it.startVertex.position.x - it.endVertex.position.x) > LONG / 2 }
    .sortedByDescending { it.midpoint.y }

internal fun varyingShoulder(outer: Boolean): Body {
    val sway = SWAY / 2
    val base = if (outer) block(DEEP, sway, 0.0, "base") else box(LONG, DEEP, HIGH, name = "base")
    val upper = if (outer) {
        box(LONG, DEEP - SHOULDER, HIGH, Vec3.Z * HIGH, "upper")
    } else {
        block(DEEP - SHOULDER, sway, HIGH, "upper")
    }
    return Booleans.union(base, upper).orThrow()
}

/**
 * Fillets on both edges of a step that runs along spline edges from one flat side of the part to the other, too large
 * to lie side by side on it. The rounds run into each other as along a straight step, the outer round's ball laid on
 * the inner round all along. They are worked out a little past the step's two ends, as far as the rounds' section there
 * falls short of the side it ends at; a spline edge's nearest place was sought only on the edge as drawn, so every
 * such step was refused as too short for its rounds, a straight one drawn as a spline too.
 */
class RoundsAcrossASplineStepTest {
    private fun stepped(sway: Double): Body =
        Booleans.union(block(DEEP, sway, 0.0, "base"), block(DEEP - SHOULDER, sway, HIGH, "upper")).orThrow()

    private val swaying = stepped(SWAY)
    private val straight = stepped(0.0)
    private val drawnAsLines = Booleans.union(
        box(LONG, DEEP, HIGH, name = "base"),
        box(LONG, DEEP - SHOULDER, HIGH, Vec3(0.0, 0.0, HIGH), "upper"),
    ).orThrow()

    @Test
    fun aStepNarrowBetweenItsEndAndMiddleJoinsTheRoundsOnlyThere() {
        for (outer in listOf(false, true)) {
            val part = varyingShoulder(outer)
            val edges = shoulderEdges(part)
            val spline = edges.single { it.curve is BSplineCurve }.curve
            val radius = 0.5
            // The cubic rises and falls as t(1 - t)(1 - 2t).
            val t = (3.0 + (if (outer) 1 else -1) * sqrt(3.0)) / 6.0
            val x = spline.point(t).x
            assertEquals(emptyList(), Blends.passingAcross(part, edges.associateWith { 0.3 }))
            val made = Blends.filletMade(part, edges, radius, "fillet").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made))
            val flats = made.faces.filter { it.name.value == "base.top" }
            assertEquals(2, flats.size)
            assertTrue(flats.any { it.bounds.maxX < x } && flats.any { it.bounds.minX > x })
            val seam = made.edges.single { edge ->
                x in edge.bounds.minX..edge.bounds.maxX && made.facesOn(edge).all { it.name.value.startsWith("fillet") }
            }
            val (a, b) = made.facesOn(seam)
            assertEquals(1.0, a.normalAt(seam.midpoint) dot b.normalAt(seam.midpoint), SMOOTH)
        }
    }

    @Test
    fun onlyTheSelectedStepIsMeasuredForTheRounds() {
        fun work(count: Int): Long {
            val part = varyingShoulder(false)
            val edges = shoulderEdges(part)
            val spline = edges.map { it.curve }.filterIsInstance<BSplineCurve>().single()
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (-2.0 * (i + 1)), "other$i") }
            val stock = Body(part.faces + others.flatMap { it.faces })
            val before = spline.evaluations
            assertEquals(listOf(edges.first() to edges.last()), Blends.passingAcross(stock, edges.associateWith { 0.5 }))
            return spline.evaluations - before
        }
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1000))
    }

    private fun meshVolume(body: Body): Double = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** [made] has the two rounds of [round] and [fill] in place of the step's face, smooth all along, the outer one's ball on the inner round. */
    private fun assertRunTogether(made: Body, round: Double, fill: Double) {
        val said = "$round and $fill"
        assertEquals(emptyList(), BodyCheck.findings(made), "$said: a sound solid")
        assertTrue(made.faces.none { it.name.value == "base.top" }, "$said: nothing of the step's face is left")
        val rounds = made.faces.filter { it.name.value.startsWith("fillet") }
        assertEquals(listOf("Pipe", "Pipe"), rounds.map { it.surface::class.simpleName }, "$said: the two rounds, each one face")
        val ends = setOf("base.side1", "base.side3")
        made.edges.filter { edge ->
            made.facesOn(edge).let { on -> on.any { it in rounds } && on.none { it.name.value in ends } }
        }.forEach { edge ->
            val (a, b) = made.facesOn(edge)
            (1 until PLACES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / PLACES) }.forEach { at ->
                assertTrue((a.normalAt(at) cross b.normalAt(at)).length < SMOOTH, "$said: smooth from ${a.name} to ${b.name}")
            }
        }
        assertTrue(abs(meshVolume(made) / made.properties.volume - 1) < MESH, "$said: its mesh faces outward all over")
        val wall = made.faces.single { it.name.value == "base.side2" }.surface
        val outer = made.faces.single { it.name.value == "fillet[base.side2|base.top]" }
        val (laid, inner) = (outer.surface as Pipe) to
            (made.faces.single { it.name.value == "fillet[base.top|upper.side2]" }.surface as Pipe)
        outer.edges.flatMap { edge ->
            (0..PLACES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / PLACES) }
        }.forEach { p ->
            val centre = laid.spine.point(laid.spine.parameter(p))
            assertEquals(round, abs(wall.signedDistance(centre)), TOUCHING, "$said: the ball touches the base's side")
            assertEquals(
                round + fill,
                centre.distanceTo(inner.spine.point(inner.spine.parameter(centre))),
                TOUCHING,
                "$said: the ball touches the inner round",
            )
        }
    }

    @Test
    fun roundsOfOneSizeRunIntoEachOtherAlongASwayingStep() {
        // Of 2 and more the inner round rests on the outer edge all along.
        listOf(0.8, 1.4, 2.0, 3.0, 4.0).forEach { radius ->
            assertRunTogether(Blends.filletMade(swaying, shoulderEdges(swaying), radius, "fillet").orThrow(), radius, radius)
        }
    }

    @Test
    fun roundsOfTwoSizesRunIntoEachOtherAlongASwayingStep() {
        val (outer, inner) = shoulderEdges(swaying)
        listOf(2.0 to 0.6, 0.6 to 2.0, 3.0 to 0.2).forEach { (round, fill) ->
            assertRunTogether(Blends.filletEach(swaying, mapOf(outer to round, inner to fill), "fillet").orThrow(), round, fill)
        }
    }

    /** An oval of two cubics that meet smoothly, [scale] of the widest about its middle and moved [by], [HIGH] tall from [from]. */
    private fun oval(scale: Double, by: Vec2, from: Double, name: String): Body {
        val at = { x: Double, y: Double -> Vec2(OVAL / 2 + by.x + (x - OVAL / 2) * scale, by.y + y * scale) }
        val cubic = { points: List<Vec2> ->
            BSplineCurve(3, listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0), points.map { Vec3(it.x, it.y, 0.0) })
        }
        val near = cubic(listOf(at(0.0, 0.0), at(0.0, -BULGE), at(OVAL, -BULGE), at(OVAL, 0.0)))
        val far = cubic(listOf(at(OVAL, 0.0), at(OVAL, BULGE), at(0.0, BULGE), at(0.0, 0.0)))
        val outline = ProfileLoop.Path(at(0.0, 0.0), listOf(Segment.CurveTo(at(OVAL, 0.0), near), Segment.CurveTo(at(0.0, 0.0), far)))
        return Solids.extrude(Profile(outline), Frame(Vec3(0.0, 0.0, from), Vec3.X, Vec3.Y), HIGH, name).orThrow()
    }

    /** Every edge of [made]'s rounds is smooth, and its mesh encloses its volume. */
    private fun assertSmoothAndMeshed(made: Body, said: String, smooth: Double = SMOOTH) {
        val rounds = made.faces.filter { it.name.value.startsWith("fillet") }
        made.edges.filter { edge -> made.facesOn(edge).any { it in rounds } }.forEach { edge ->
            val (a, b) = made.facesOn(edge)
            (1 until PLACES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / PLACES) }.forEach { at ->
                assertTrue((a.normalAt(at) cross b.normalAt(at)).length < smooth, "$said: smooth from ${a.name} to ${b.name}")
            }
        }
        assertTrue(abs(meshVolume(made) / made.properties.volume - 1) < MESH, "$said: its mesh faces outward all over")
    }

    @Test
    fun roundsRunIntoEachOtherAllRoundAnOvalShoulder() {
        // The shoulder is 0.9 to 1.5 wide with the upper part in the middle, and wider on one side with it off the middle.
        // Each wall is one spline face that turns half way round. Whether the outer round's ball had reached the end of
        // such a wall was measured across that end alone, and by the ball's contact, whose nearest place on a spline
        // face is never past the face's border: so the walk round the ring ended a wall where the ball was still beside
        // it, or left face after face without end and laid stretches until memory ran out.
        listOf(Vec2(0.0, 0.0), Vec2(0.05, 0.15), Vec2(0.3, 0.0), Vec2(0.3, 0.2)).forEach { by ->
            val body = Booleans.union(oval(1.0, Vec2(0.0, 0.0), 0.0, "base"), oval(INNER, by, HIGH, "upper")).orThrow()
            val edges = body.edges.filter { edge -> listOf(edge.startVertex.position, edge.midpoint).all { abs(it.z - HIGH) < AT_STEP } }
            listOf(0.8, 1.0, 1.4).forEach { radius ->
                val said = "upper part off the middle by $by, $radius"
                val made = Blends.filletMade(body, edges, radius, "fillet").orThrow()
                assertEquals(emptyList(), BodyCheck.findings(made), "$said: a sound solid")
                assertSmoothAndMeshed(made, said)
                if (radius > 1.0) assertTrue(made.faces.none { it.name.value == "base.top" }, "$said: nothing of the step's face is left")
            }
        }
    }

    /** The inner round's balls in [made], of [fill], pass through the [rim] the shoulder had. */
    private fun assertHeldByRim(made: Body, rim: List<Edge>, fill: Double, said: String) {
        made.faces.filter { it.name.value.startsWith("fillet") && "upper" in it.name.value }.forEach { face ->
            val spine = (face.surface as Pipe).spine
            face.edges.map { spine.point(spine.parameter(it.midpoint)) }.forEach { centre ->
                assertEquals(fill, rim.minOf { it.distanceTo(centre) }, TOUCHING, "$said: the ball passes through the rim")
            }
        }
    }

    @Test
    fun roundsLargerThanAnOvalShoulderAreHeldByItsRim() {
        // The inner round is larger than the shoulder is wide all round: its ball touches the upper part and passes
        // through the shoulder's rim, one spline edge of it after the other. Off the middle, those edges and the upper
        // part's do not end across from each other, and the inner round is in short parts there.
        listOf(Vec2(0.0, 0.0), Vec2(0.3, 0.2), Vec2(0.0, 0.3), Vec2(-0.2, -0.25)).forEach { by ->
            val body = Booleans.union(oval(1.0, Vec2(0.0, 0.0), 0.0, "base"), oval(INNER, by, HIGH, "upper")).orThrow()
            val (inner, outer) = body.edges
                .filter { edge -> listOf(edge.startVertex.position, edge.midpoint).all { abs(it.z - HIGH) < AT_STEP } }
                .partition { edge -> body.facesOn(edge).any { it.name.value.startsWith("upper") } }
            listOf(1.9 to 1.9, 2.5 to 2.5, 0.5 to 2.5).forEach { (round, fill) ->
                val said = "upper part off the middle by $by, $round and $fill"
                val made = Blends.filletEach(body, outer.associateWith { round } + inner.associateWith { fill }, "fillet").orThrow()
                assertEquals(emptyList(), BodyCheck.findings(made), "$said: a sound solid")
                assertTrue(made.faces.none { it.name.value == "base.top" }, "$said: nothing of the step's face is left")
                assertSmoothAndMeshed(made, said, SMOOTH_AT_SEAM)
                assertHeldByRim(made, outer, fill, said)
            }
        }
    }

    @Test
    fun aStraightStepDrawnAsSplinesIsRoundedAsOneDrawnAsLines() {
        listOf(0.8, 1.4, 2.0, 4.0).forEach { radius ->
            val (asSplines, asLines) = listOf(straight, drawnAsLines).map {
                Blends.filletMade(it, shoulderEdges(it), radius, "fillet").orThrow()
            }
            assertEquals(emptyList(), BodyCheck.findings(asSplines), "$radius: a sound solid")
            assertEquals(asLines.properties.volume, asSplines.properties.volume, SAME, "$radius: the same solid either way")
        }
    }
}
