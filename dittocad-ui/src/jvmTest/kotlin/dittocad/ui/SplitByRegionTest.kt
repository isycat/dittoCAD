package dittocad.ui

import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A sweep of a sketch's regions apart from each other goes on as one derived volume per region from its menu, and a
 * setting makes every such sweep so (owner report 255); regions that share an edge stay one volume.
 */
class SplitByRegionTest {
    /** Two squares apart, and two that share a side, as one sketch. */
    private fun sketch(): SketchDefinition {
        fun square(n: Int, x: Double, y: Double): Pair<List<SketchPoint>, List<SketchCurve>> {
            val ids = (0..3).map { SketchPointId("P${n * 4 + it}") }
            val at = listOf(x to y, x + 10 to y, x + 10 to y + 10, x to y + 10)
            return ids.zip(at) { id, (px, py) -> SketchPoint(id, px, py) } to
                (0..3).map { SketchCurve.Line(SketchCurveId("C${n * 4 + it}"), ids[it], ids[(it + 1) % 4]) }
        }
        val squares = listOf(square(1, 0.0, 0.0), square(2, 30.0, 0.0))
        // A third square sharing the second's right side: its own left side runs over the second's right side's points.
        val shared = SketchCurve.Line(SketchCurveId("C20"), SketchPointId("P9"), SketchPointId("P20")) to
            listOf(
                SketchPoint(SketchPointId("P20"), 50.0, 0.0),
                SketchPoint(SketchPointId("P21"), 50.0, 10.0),
            )
        val third = listOf(
            shared.first,
            SketchCurve.Line(SketchCurveId("C21"), SketchPointId("P20"), SketchPointId("P21")),
            SketchCurve.Line(SketchCurveId("C22"), SketchPointId("P21"), SketchPointId("P10")),
        )
        return SketchDefinition(
            points = squares.flatMap { it.first } + shared.second,
            curves = squares.flatMap { it.second } + third,
            nextId = 30,
        )
    }

    private fun session(splits: Boolean = false): Pair<Session, Workspace> {
        val session = Session(Part().adding("outline", FeatureDefinition.Sketch(sketch())).first, "regions")
        val workspace = Workspace(session)
        if (splits) workspace.modelling.splitsRegions(true, listOf(session))
        return session to workspace
    }

    /** The extrusions the part has, and the volumes derived from what each left apart, by the extrusion. */
    private fun extrusions(session: Session) = session.part.features.filter { it.definition is FeatureDefinition.Extrude }

    private fun piecesOf(session: Session, feature: FeatureId) = session.evaluation.derived.values.count { it.by == feature }

    @Test
    fun theMenuMakesASweepsSeparateRegionsDerivedVolumesThatFollowIt() {
        val (session, workspace) = session()
        session.sweepSketch(session.part.features.single().id, Sweep.EXTRUDE)
        val sweep = extrusions(session).single().id
        assertEquals(2, session.regionGroupsOf(sweep)?.size, "a square apart, and two that share a side")
        assertTrue(workspace.commands.any { it.id == SketchCommands.SPLIT_BY_REGION && it.forSelection && it.available(workspace) })
        assertTrue(workspace.runCommand(SketchCommands.SPLIT_BY_REGION))
        assertEquals(1, extrusions(session).size, "still one sweep")
        assertTrue(session.part.feature(sweep).apart)
        assertEquals(2, piecesOf(session, sweep), "one derived volume per group of regions")
        assertFalse(workspace.commands.single { it.id == SketchCommands.SPLIT_BY_REGION }.available(workspace), "apart already")
        // An edit of the sweep reaches every piece.
        session.update(sweep) { it.copy(definition = (it.definition as FeatureDefinition.Extrude).copy(distance = "25 mm")) }
        assertEquals(2, piecesOf(session, sweep))
    }

    @Test
    fun withTheSettingOnEverySweepOfSeparateRegionsGoesOnApart() {
        val (session, _) = session(splits = true)
        session.sweepSketch(session.part.features.single().id, Sweep.EXTRUDE)
        val sweep = extrusions(session).single().id
        assertTrue(session.part.feature(sweep).apart)
        assertEquals(2, piecesOf(session, sweep))
        session.undo()
        assertTrue(extrusions(session).isEmpty(), "one undo takes the whole sweep back")
    }
}
