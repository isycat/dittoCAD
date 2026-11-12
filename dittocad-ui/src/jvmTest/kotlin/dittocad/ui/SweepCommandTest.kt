package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Sweep in the window (report from the Kernel thread's K5): a sketch's profiles carried along another sketch's curves,
 * offered where there is a path, along the one that starts on the profile's plane; a path that cannot carry it is told
 * by name.
 */
class SweepCommandTest {
    private val square = SketchDefinition(
        SketchPlane.XZ,
        points = listOf(-2.0 to -2.0, 2.0 to -2.0, 2.0 to 2.0, -2.0 to 2.0).mapIndexed { i, (x, y) ->
            SketchPoint(SketchPointId("P${i + 1}"), x, y)
        },
        curves = (1..4).map { SketchCurve.Line(SketchCurveId("C${it + 4}"), SketchPointId("P$it"), SketchPointId("P${it % 4 + 1}")) },
        nextId = 9,
    )

    /** A line on the XY plane from (0, [y]) 30 mm along y: starting on the square's plane where [y] is 0, off it else. */
    private fun path(y: Double) = SketchDefinition(
        points = listOf(SketchPoint(SketchPointId("P1"), 0.0, y), SketchPoint(SketchPointId("P2"), 0.0, y + 30.0)),
        curves = listOf(SketchCurve.Line(SketchCurveId("C3"), SketchPointId("P1"), SketchPointId("P2"))),
        nextId = 4,
    )

    private fun session(vararg paths: Double): Pair<Session, FeatureId> {
        val (withProfile, profile) = Part().adding("profile", SketchFeature(square))
        val part = paths.foldIndexed(withProfile) { i, next, y -> next.adding("path ${i + 1}", SketchFeature(path(y))).first }
        return Session(part, "sweep") to profile
    }

    @Test
    fun noOtherSketchNoSweep() {
        val (session, profile) = session()
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(profile))
        assertFalse(workspace.commands.single { it.id == SketchCommands.SWEEP }.available(workspace))
    }

    @Test
    fun aSketchPickedSweepsAlongTheSketchWhosePathStartsOnItsPlane() {
        // The first path starts 50 mm off the profile's plane; the second starts on it, at its middle.
        val (session, profile) = session(50.0, 0.0)
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(profile))
        assertTrue(SketchCommands.SWEEP in workspace.commands.filter { it.forSelection && it.available(workspace) }.map { it.id })
        assertTrue(workspace.runCommand(SketchCommands.SWEEP))
        val made = session.part.features.last()
        val sweep = assertIs<SweepFeature>(made.definition)
        assertEquals("path 2", session.nameOf(sweep.path.sketch))
        assertEquals(profile, (sweep.profile as ProfileDefinition.Sketched).sketch)
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[made.id])
        assertEquals(4.0 * 4 * 30, MassProperties.of(session.evaluation.bodies.getValue(BodyId(made.id.value))).volume, 1e-6)
    }

    @Test
    fun aPathThatMissesTheProfilesPlaneIsToldByName() {
        val (session, profile) = session(50.0)
        val features = session.part.features.size
        session.sweepSketch(profile, Sweep.SWEEP)
        // Failing as it is made, it is not kept, and the heads-up says why (report 308).
        assertEquals(features, session.part.features.size, "no sweep left behind")
        val refused = assertNotNull(session.view.refused)
        assertTrue("does not meet the plane" in refused.message, refused.message)
    }
}
