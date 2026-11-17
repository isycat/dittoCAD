package dittocad.model

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.onOneSide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A sketch extruded whole runs no Boolean where its regions share whole walls, and makes the faces, under the names, that
 * a union of its regions one after another makes (sketch thread, 2026-11-17: 35 unions for a grid of 36).
 */
class AbuttedRegionsTest {
    private fun done(outcome: Outcome<Body>): Body = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> error(outcome.failure.toString())
    }

    private fun told(body: Body) = body.faces.map { face ->
        Triple(face.name.value, face.loops.map { it.coedges.size }, face.origins.size)
    }.sortedBy { it.first }

    @Test
    fun aGridSketchedAndExtrudedWholeRunsNoBoolean() {
        val across =
            (0..3).flatMap { listOf(0.0 to it * 10.0, 30.0 to it * 10.0) } + (0..3).flatMap { listOf(it * 10.0 to 0.0, it * 10.0 to 30.0) }
        val points = across.mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("P${i + 1}"), x, y) }
        val curves = points.chunked(2).mapIndexed { i, (from, to) ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), from.id, to.id)
        }
        val (drawn, sketch) = Part().adding(
            "grid",
            SketchFeature(
                SketchDefinition(
                    points = points,
                    curves = curves,
                    nextId =
                    3 * points.size,
                ),
            ),
        )
        val part = drawn.adding("plate", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm")).first
        val runs = Booleans.runs
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(runs, Booleans.runs, "Booleans run")
        val solved = assertNotNull(evaluation.sketches[sketch])
        val regions = (solved.regions as Outcome.Done).value.filter { it.filled }
        assertEquals(9, regions.size)
        val united = regions.mapIndexed { index, region ->
            (Solids.extrude(region.profile, solved.frame, 5.0, "F2.r$index") as Outcome.Done).value
        }
            .reduce { sum, next -> done(Booleans.union(sum, next)) }
        assertEquals(told(united), told(evaluation.bodies.values.single()))
    }

    @Test
    fun regionsEitherSideOfAnAxisAreNotJoinedWhenTurnedAboutIt() {
        // Turned about the y axis, a square to its right and one to its left sweep the same ring: a union must find it.
        val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val (right, left) = Profile.rectangle(10.0, 10.0, Vec2(10.0, 0.0)) to Profile.rectangle(10.0, 10.0, Vec2(-20.0, 0.0))
        assertTrue(onOneSide(listOf(right, Profile.rectangle(10.0, 10.0, Vec2(0.0, 10.0))), upright), "at the axis and right of it")
        assertFalse(onOneSide(listOf(right, left), upright))
    }
}
