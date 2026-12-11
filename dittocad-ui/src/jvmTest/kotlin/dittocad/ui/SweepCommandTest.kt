package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Line
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Sweep in the window (report from the Kernel thread's K5): a sketch's profiles carried along another sketch's curves,
 * along the one that starts on the profile's plane, or with none the path picked next; a path that cannot carry it is told
 * by name.
 */
@OptIn(ExperimentalTestApi::class)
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

    /** A profile with no other sketch to run along offers Sweep as a face does, and waits for its path (owner, 2026-11-20). */
    @Test
    fun aSketchWithNoPathYetSweepsAndWaitsForItsPath() {
        val (session, profile) = session()
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(profile))
        assertTrue(workspace.commands.single { it.id == SketchCommands.SWEEP }.onPicks(workspace), "offered with no path yet")
        assertTrue(workspace.runCommand(SketchCommands.SWEEP))
        val made = assertNotNull(session.view.pickingCurves, "it waits for its path").feature
        assertIs<ProfileDefinition.Sketched>(assertIs<SweepFeature>(session.part.feature(made).definition).profile)
        assertEquals(Selection.Feature(made), session.view.selection)
    }

    @Test
    fun aSketchPickedSweepsAlongTheSketchWhosePathStartsOnItsPlane() {
        // The first path starts 50 mm off the profile's plane; the second starts on it, at its middle.
        val (session, profile) = session(50.0, 0.0)
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(profile))
        assertTrue(SketchCommands.SWEEP in workspace.commands.filter { it.forSelection && it.onPicks(workspace) }.map { it.id })
        assertTrue(workspace.runCommand(SketchCommands.SWEEP))
        val made = session.part.features.last()
        val sweep = assertIs<SweepFeature>(made.definition)
        assertEquals("path 2", session.nameOf((sweep.path as PathReference.Curves).sketch))
        assertEquals(profile, (sweep.profile as ProfileDefinition.Sketched).sketch)
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[made.id])
        assertEquals(4.0 * 4 * 30, MassProperties.of(session.evaluation.solids.getValue(BodyId(made.id.value))).volume, 1e-6)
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

    /** A box 40 x 30 x 20, its top face and an upright edge as drawn: what a face's sweep picks. */
    private fun box(): Triple<Session, dittocad.viewport.FaceKey, dittocad.viewport.EdgeKey> {
        val part = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val session = Session(part, "box")
        val edges = Pickables(session.view.shown).edges
        val top = edges.flatMap { it.faces }.first { it.face.name.value.endsWith(".top") }
        val upright = edges.first { drawn ->
            drawn.key.edge.curve is Line && abs(drawn.key.edge.startVertex.position.z - drawn.key.edge.endVertex.position.z) > 1.0
        }.key
        return Triple(session, top, upright)
    }

    @Test
    fun aFlatFacePickedWithAnEdgeSweepsAlongTheEdgeLinkedToTheFace() {
        val (session, top, upright) = box()
        val workspace = Workspace(session)
        session.view.select(picked(faces = listOf(top), edges = listOf(upright)))
        assertTrue(workspace.runCommand(SketchCommands.SWEEP), "a flat face and an edge picked: Sweep")
        val made = session.part.features.last()
        val sweep = assertIs<SweepFeature>(made.definition)
        assertIs<ProfileDefinition.Face>(sweep.profile, "the face itself, linked, as an extrusion of a face is")
        assertEquals(PathReference.Edges(listOfNotNull(edgeReferenceOf(upright))), sweep.path)
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[made.id])
        assertEquals(40.0 * 30 * 20, MassProperties.of(session.evaluation.solids.getValue(BodyId(made.id.value))).volume, 1e-6)
    }

    @Test
    fun aFlatFacePickedAloneWaitsForTheEdgeItRunsAlong() {
        val (session, top, upright) = box()
        val workspace = Workspace(session)
        session.view.select(Selection.Faces(listOf(top)))
        assertTrue(workspace.runCommand(SketchCommands.SWEEP), "a flat face alone: Sweep, its path to pick")
        val made = assertNotNull(session.view.pickingCurves, "it waits for its path").feature
        assertIs<ProfileDefinition.Face>(assertIs<SweepFeature>(session.part.feature(made).definition).profile)
        session.pickEdge(made, assertNotNull(edgeReferenceOf(upright)), adding = false)
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[made])
        assertEquals(40.0 * 30 * 20, MassProperties.of(session.evaluation.solids.getValue(BodyId(made.value))).volume, 1e-6)
    }

    /**
     * With the engine on its own thread, as in the app: Sweep on a profile with a path opens as a tool, and one Escape
     * takes it back, nothing of it left.
     */
    @Test
    fun escapeTakesBackASweepJustMadeWhileTheEngineWorksAside() = uiTest {
        val (withProfile, profile) = Part().adding("profile", SketchFeature(square))
        EngineThread().use { engine ->
            val session = Session(withProfile.adding("path", SketchFeature(path(0.0))).first, "sweep", evaluations = engine)
            val workspace = Workspace(session)
            setContent { DittoScreen(workspace) }
            settleUntil("the sketches made") { !session.evaluating }
            session.view.select(Selection.Feature(profile))
            assertTrue(workspace.runCommand(SketchCommands.SWEEP), "Sweep runs")
            settleUntil("the sweep made") { !session.evaluating }
            val swept = assertNotNull(session.part.features.lastOrNull { it.definition is SweepFeature }).id
            assertEquals(swept, session.view.operation, "open as a tool")
            settleUntil("its value taking the keyboard") { workspace.keysOwned }
            onRoot().performKeyInput { pressKey(Key.Escape) }
            settleUntil("the sweep taken back") { !session.evaluating }
            assertTrue(swept !in session.part.featurePlaces, "Escape takes it back")
        }
    }

    /** Its value opened in the inspector, where the model does not show it, one Escape there takes the sweep back too. */
    @Test
    fun escapeInTheInspectorTakesBackASweepJustMade() = uiTest {
        val (withProfile, profile) = Part().adding("profile", SketchFeature(square))
        val session = Session(withProfile.adding("path", SketchFeature(path(0.0))).first, "sweep")
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Feature(profile))
        assertTrue(workspace.runCommand(SketchCommands.SWEEP), "Sweep runs")
        val swept = assertNotNull(session.part.features.lastOrNull { it.definition is SweepFeature }).id
        session.view.opening = Opening(swept, SizeField.PORTION, onModel = false)
        settleUntil("its value taking the keyboard in the inspector") { workspace.keysOwned }
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(swept !in session.part.featurePlaces, "Escape takes it back")
    }

    /** In a new document of a workspace whose engine works aside, as the app's: one Escape takes back a sweep just made. */
    @Test
    fun escapeTakesBackASweepInANewDocumentWhileTheEngineWorksAside() = uiTest {
        EngineThread().use { engine ->
            val workspace = Workspace(evaluations = engine)
            setContent { DittoScreen(workspace) }
            workspace.newDocument()
            val session = assertNotNull(workspace.front)
            val (withProfile, profile) = session.part.adding("profile", SketchFeature(square))
            session.change(withProfile.adding("path", SketchFeature(path(0.0))).first)
            settleUntil("the sketches made") { !session.evaluating }
            session.view.select(Selection.Feature(profile))
            assertTrue(workspace.runCommand(SketchCommands.SWEEP), "Sweep runs")
            settleUntil("the sweep made") { !session.evaluating }
            val swept = assertNotNull(session.part.features.lastOrNull { it.definition is SweepFeature }).id
            settleUntil("its value taking the keyboard") { workspace.keysOwned }
            onRoot().performKeyInput { pressKey(Key.Escape) }
            settleUntil("the sweep taken back") { !session.evaluating }
            assertTrue(swept !in session.part.featurePlaces, "Escape takes it back")
        }
    }
}
