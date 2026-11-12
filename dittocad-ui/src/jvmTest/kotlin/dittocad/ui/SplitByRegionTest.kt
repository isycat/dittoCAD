package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A sweep of a sketch's regions apart from each other is split into a sweep per region from its menu, side by side in a
 * composed element, and a setting makes every such sweep so (owner reports 255, 316); regions that share an edge stay one.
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
        val session = Session(Part().adding("outline", SketchFeature(sketch())).first, "regions")
        val workspace = Workspace(session)
        if (splits) workspace.modelling.splitsRegions(true, listOf(session))
        return session to workspace
    }

    private fun extrusions(session: Session) = session.part.features.filter { it.definition is ExtrudeFeature }

    /** The regions [feature] sweeps, as it names them. */
    private fun regionsOf(session: Session, feature: FeatureId) =
        ((session.part.feature(feature).definition as ExtrudeFeature).profile as ProfileDefinition.Sketched).regions

    @Test
    fun theMenuSplitsASweepOfSeparateRegionsIntoASweepEachInAComposedElement() {
        val (session, workspace) = session()
        session.sweepSketch(session.part.features.single().id, Sweep.EXTRUDE)
        val sweep = extrusions(session).single().id
        val groups = assertNotNull(session.regionGroupsOf(sweep))
        assertEquals(2, groups.size, "a square apart, and two that share a side")
        assertTrue(workspace.commands.any { it.id == SketchCommands.SPLIT_BY_REGION && it.forSelection && it.available(workspace) })
        assertTrue(workspace.runCommand(SketchCommands.SPLIT_BY_REGION))
        val element = session.part.elements.single()
        assertEquals(Selection.Element(element.id), session.view.selection, "the composed element is picked")
        val sweeps = extrusions(session)
        assertEquals(listOf(element.id, element.id), sweeps.map { it.element }, "side by side in it, none within another")
        assertEquals(groups, sweeps.map { regionsOf(session, it.id) }, "each picking its own regions")
        assertTrue(sweeps.none { it.apart } && session.evaluation.derived.isEmpty(), "no pieces within a sweep")
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(sweeps.all { session.regionGroupsOf(it.id) == null }, "nothing left to split")
    }

    @Test
    fun withTheSettingOnEverySweepOfSeparateRegionsIsMadeASweepEach() {
        val (session, _) = session(splits = true)
        session.sweepSketch(session.part.features.single().id, Sweep.EXTRUDE)
        assertEquals(2, extrusions(session).size)
        assertEquals(1, session.part.elements.size)
        assertEquals(emptyList(), session.evaluation.problems)
        session.undo()
        assertTrue(extrusions(session).isEmpty() && session.part.elements.isEmpty(), "one undo takes the whole sweep back")
    }
}
