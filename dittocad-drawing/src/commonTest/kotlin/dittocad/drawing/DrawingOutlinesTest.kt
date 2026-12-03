package dittocad.drawing

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.ViewDirection
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Curved faces of every kind outlined where they turn away, on the exact surface; and hiding found however short. */
class DrawingOutlinesTest {
    private val exact = 1e-9

    /** The lines of [bodies] seen from [direction], about the origin, hidden ones too; and the projection that made them. */
    private fun projected(bodies: List<Body>, direction: ViewDirection): Pair<List<ViewLine>, Projection> {
        val tessellator = Tessellator(CHORD)
        val meshed = bodies.map { SeenSolid(it, null) to tessellator.mesh(it).orThrow() }
        val projection = Projection(meshed, ViewFrame.of(direction), Tolerance.DEFAULT, true)
        return projection.project().lines.values.flatten() to projection
    }

    private fun bodiesOf(part: Part) = Evaluator().evaluate(part).bodies.values.filterNot { it.isEmpty }.map { it.laidOut() }

    /** A ring of radius 15 about the y axis, its tube of radius 5 round a circle at y 10. */
    private val ring = run {
        val (withCentre, centre) = SketchDefinition().addingPoint(15.0, 10.0)
        val circle = withCentre.addingCurve { SketchCurve.Circle(it, centre, 5.0) }.first
        val (sketched, drawn) = Part().adding("profile", SketchFeature(circle))
        bodiesOf(sketched.adding("ring", RevolveFeature(ProfileDefinition.Sketched(drawn))).first)
    }

    @Test
    fun aRingSeenSideOnIsOutlinedOnItsExactSurface() {
        val (shown, projection) = projected(ring, ViewDirection.TOP)
        // Seen across its axis: the tube's two ends, circles of 5 about x ±15, joined by its top and bottom, y 10 ± 5.
        // Where its two halves meet smoothly is drawn thin, and is not outline.
        val points = shown.filter { it.kind != LineKind.SMOOTH }.flatMap { it.points }
        assertTrue(points.isNotEmpty(), "no outline")
        points.forEach { at ->
            val onEnd = listOf(15.0, -15.0).any { abs(at.distanceTo(Vec2(it, 10.0)) - 5.0) <= exact }
            val onSide = abs(abs(at.y - 10.0) - 5.0) <= exact && abs(at.x) <= 15.0 + exact
            assertTrue(onEnd || onSide, "off the outline at $at")
        }
        assertEquals(0, projection.unsettled)
    }

    @Test
    fun aRingSeenAlongItsAxisIsOutlinedByItsTwoCircles() {
        val (shown, projection) = projected(ring, ViewDirection.FRONT)
        val points = shown.filter { it.kind != LineKind.SMOOTH }.flatMap { it.points }
        assertTrue(points.isNotEmpty(), "no outline")
        points.forEach { at -> assertTrue(listOf(10.0, 20.0).any { abs(at.length - it) <= exact }, "off the outline at $at") }
        assertEquals(0, projection.unsettled)
    }

    @Test
    fun aBSplineWallIsOutlinedWhereItTurnsAway() {
        // A quarter disc of radius 10 whose arc is a rational B-spline, 7 high; seen from the corner it turns away at 45°.
        val arc = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(10.0, 0.0, 0.0), Vec3(10.0, 10.0, 0.0), Vec3(0.0, 10.0, 0.0)),
            listOf(1.0, sqrt(2.0) / 2, 1.0),
        )
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(Segment.LineTo(Vec2(10.0, 0.0)), Segment.CurveTo(Vec2(0.0, 10.0), arc), Segment.LineTo(Vec2(0.0, 0.0))),
            ),
        )
        val body = Solids.extrude(profile, Frame.WORLD, 7.0, "quarter").orThrow()
        assertTrue(body.faces.any { it.surface is BSplineSurface }, "the wall is a B-spline")
        val (shown, projection) = projected(listOf(body), ViewDirection.ISOMETRIC)
        val across = ViewFrame.of(ViewDirection.ISOMETRIC).seen(Vec3(10 / sqrt(2.0), 10 / sqrt(2.0), 0.0), Vec3.ZERO).x
        val outline = shown.filter { line -> line.points.all { abs(it.x - across) <= exact } }
        assertTrue(outline.isNotEmpty(), "no outline at $across")
        assertEquals(0, projection.unsettled)
    }

    @Test
    fun aThinRibHidesAsMuchOfAnEdgeAsItIsWide() {
        // A wall at the back, and before it a separate rib 0.2 mm wide standing taller than it.
        val part = Part()
            .adding(
                "wall",
                ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "5 mm"), "30 mm", origin = listOf("0 mm", "35 mm", "0 mm")),
            ).first
            .adding(
                "rib",
                ExtrudeFeature(ProfileDefinition.Rectangle("0.2 mm", "5 mm"), "40 mm", origin = listOf("30 mm", "0 mm", "-5 mm")),
            ).first
        val (shown, _) = projected(bodiesOf(part), ViewDirection.FRONT)
        val hidden = shown.filter {
            it.kind == LineKind.HIDDEN &&
                it.points.all { at -> abs(at.y) <= exact || abs(at.y - 30.0) <= exact }
        }
        // The wall's front and back edges at its top and at its bottom line up in the view: four, each hidden by the rib.
        assertEquals(4, hidden.size, "hidden: $hidden")
        hidden.forEach { line ->
            assertTrue(
                abs(
                    line.points.minOf {
                        it.x
                    } - 30.0,
                ) <= exact && abs(line.points.maxOf { it.x } - 30.2) <= exact,
                "hidden ${line.points}",
            )
        }
    }

    private companion object {
        const val CHORD = 0.01
    }
}
