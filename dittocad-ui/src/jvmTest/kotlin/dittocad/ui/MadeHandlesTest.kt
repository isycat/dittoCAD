package dittocad.ui

import dittocad.model.document.Axis
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SweepFeature
import dittocad.model.document.sphere
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * What a revolve, a pattern, a sphere, a shell or a sweep made drags the number that made it, one way for every kind (owner
 * report 275): each kind listed here with the handle it shows when selected, how far it is dragged, and what that writes.
 * Every size of a pattern, along, round or on a path, and a sphere's radius drag (owner, 2026-11-16).
 */
class MadeHandlesTest {
    // A block, F1, and a sketch of a 10 by 20 mm rectangle from the origin, F2, for a revolve to turn about its y axis;
    // a circle of radius 2 round (-30, 0) on the XY plane, F3, and a line up 40 mm from there on the XZ plane, F4, for a
    // sweep to carry it along.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        .adding("profile", SketchFeature(rectangle())).first
        .adding("disc", SketchFeature(disc())).first
        .adding("rise", SketchFeature(rise().first)).first

    private fun disc(): SketchDefinition {
        val (drawn, centre) = SketchDefinition().addingPoint(-30.0, 0.0)
        return drawn.addingCurve { SketchCurve.Circle(it, centre, 2.0) }.first
    }

    /** The line up 40 mm from (-30, 0, 0) on the XZ plane, and its id. */
    private fun rise(): Pair<SketchDefinition, SketchCurveId> {
        var drawn = SketchDefinition(plane = SketchPlane.XZ)
        val (foot, top) = listOf(-30.0 to 0.0, -30.0 to 40.0).map { (x, y) -> drawn.addingPoint(x, y).also { drawn = it.first }.second }
        return drawn.addingCurve { SketchCurve.Line(it, foot, top) }
    }

    private fun rectangle(): SketchDefinition {
        var drawn = SketchDefinition()
        val corners = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 20.0, 0.0 to 20.0).map { (x, y) ->
            drawn.addingPoint(x, y).also { drawn = it.first }.second
        }
        corners.indices.forEach { i -> drawn = drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.first }
        return drawn
    }

    /** A kind: the feature added after the block, its handle's name, how far it is dragged out, and what it then reads. */
    private class Kind(
        val definition: FeatureDefinition,
        val handle: String,
        val by: Double,
        val reads: (FeatureDefinition) -> String,
        val wanted: String,
    )

    private val kinds = mapOf(
        "a revolve's angle, on its end" to Kind(
            RevolveFeature(ProfileDefinition.Sketched(FeatureId("F2")), angle = "90 deg"),
            HandleName.ANGLE,
            // A quarter turn more at the end's middle, 5 mm from the axis.
            5.0 * kotlin.math.PI / 2,
            { (it as RevolveFeature).angle },
            "180 deg",
        ),
        "a pattern's spacing along its axis" to Kind(
            PatternFeature(FeatureId("F1"), Placement.Along(Axis.X, "30 mm"), "3"),
            HandleName.SPACING,
            5.0,
            { ((it as PatternFeature).placement as Placement.Along).spacing },
            "35 mm",
        ),
        "a pattern's count along its axis" to Kind(
            PatternFeature(FeatureId("F1"), Placement.Along(Axis.X, "30 mm"), "3"),
            HandleName.COUNT,
            30.0,
            { (it as PatternFeature).count },
            "4",
        ),
        "a pattern's angle round its axis" to Kind(
            PatternFeature(FeatureId("F1"), Placement.Around(Axis.Z, listOf("-50 mm", "10 mm", "0 mm"), "90 deg"), "3"),
            HandleName.ANGLE,
            // An eighth of a turn more at the last copy's middle, 60 mm from the axis.
            60.0 * kotlin.math.PI / 4,
            { ((it as PatternFeature).placement as Placement.Around).angle },
            "135 deg",
        ),
        "a pattern's count round its axis" to Kind(
            PatternFeature(FeatureId("F1"), Placement.Around(Axis.Z, listOf("-50 mm", "10 mm", "0 mm"), "90 deg"), "3"),
            HandleName.COUNT,
            // One step more: a quarter turn shared by two steps, at 60 mm from the axis.
            60.0 * kotlin.math.PI / 4,
            { (it as PatternFeature).count },
            "4",
        ),
        "a pattern's distance along a path, on its last copy" to Kind(
            PatternFeature(FeatureId("F1"), Placement.Path(FeatureId("F4"), listOf(rise().second), distance = "20 mm"), "3"),
            HandleName.DISTANCE,
            10.0,
            { ((it as PatternFeature).placement as Placement.Path).distance.orEmpty() },
            "30 mm",
        ),
        "a pattern's count along a path" to Kind(
            PatternFeature(FeatureId("F1"), Placement.Path(FeatureId("F4"), listOf(rise().second), distance = "20 mm"), "3"),
            HandleName.COUNT,
            // A copy every 10 mm: one more.
            10.0,
            { (it as PatternFeature).count },
            "4",
        ),
        "a sphere's radius, across the view" to Kind(
            sphere("10 mm", listOf("-60 mm", "0 mm", "0 mm")),
            HandleName.RADIUS,
            5.0,
            { it.sphere?.radius.orEmpty() },
            "15 mm",
        ),
        "a shell's thickness, on a wall" to Kind(
            ShellFeature("2 mm", listOf(FaceReference("F1.top"))),
            HandleName.THICKNESS,
            1.0,
            { (it as ShellFeature).thickness },
            "3 mm",
        ),
        "a sweep's portion, on its end" to Kind(
            SweepFeature(
                ProfileDefinition.Sketched(FeatureId("F3")),
                PathReference.Curves(FeatureId("F4"), listOf(rise().second)),
                portion = "0.5",
            ),
            HandleName.PORTION,
            // Half of the rest of the 40 mm path: from 20 mm along it to 30 mm.
            10.0,
            { (it as SweepFeature).portion },
            "0.75",
        ),
    )

    @Test
    fun eachKindDragsTheNumberThatMadeIt() {
        val wrong = kinds.mapNotNull { (kind, wanted) ->
            val (part, id) = block.adding(kind, wanted.definition)
            val session = Session(part, kind)
            session.view.select(Selection.Feature(id))
            val handles = assertNotNull(handlesShown(session), "$kind: handles").second
            val handle = handles.firstOrNull { it.name == wanted.handle }
                ?: return@mapNotNull "$kind: none named ${wanted.handle} in ${handles.map { it.name }}"
            session.dragTo(id, checkNotNull(handle.drag(handle.length + wanted.by)))
            val read = wanted.reads(session.part.feature(id).definition)
            "$kind: reads $read, not ${wanted.wanted}".takeIf { read != wanted.wanted }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun theListNamesEveryKind() {
        assertEquals(
            KINDS,
            kinds.size,
            "a revolve's angle, a pattern's spacing, count, angle and distance, a sphere's radius, a shell's thickness, a sweep's portion",
        )
    }

    private companion object {
        const val KINDS = 10
    }
}
