package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Side
import dittocad.model.evaluation.pieceId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The cut tool (owner, 2026-11-16; report 433): with volumes picked it waits for a plane, a flat face or a profile to cut
 * with; picked with one of those it opens set up with it; either way the cut shows as it will be and is made by Enter or
 * Apply, one undo step, or taken back whole by Escape. An existing plane cuts as it is: no plane is made.
 */
class CutToolTest {
    private val block = FeatureId("F1")
    private val other = FeatureId("F2")
    private val plane = FeatureId("F3")

    private fun box(x: String) = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm", origin = listOf(x, "0 mm", "0 mm"))

    /** Two blocks side by side along y, and the plane x = 10 across both. */
    private fun session(vararg more: Pair<String, FeatureDefinition>): Session {
        val second = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm", origin = listOf("0 mm", "20 mm", "0 mm"))
        val across = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("10 mm", "0 mm", "0 mm")))
        val features = listOf("block" to box("0 mm"), "other" to second, "plane" to across) + more
        return Session(features.fold(Part()) { part, (name, definition) -> part.adding(name, definition).first }, "cut")
    }

    private fun Session.cutting(id: FeatureId) = (part.feature(id).definition as ConstructionFeature).cutting

    private fun Session.volume(body: BodyId) = MassProperties.of(evaluation.solids.getValue(body)).volume

    private fun pieces(by: FeatureId, of: FeatureId) = Side.entries.map { pieceId(by, BodyId(of.value), it, 1) }.toSet()

    @Test
    fun aVolumePickedOffersCutWhichWaitsForAPlaneAndCutsWithItAsItIsOnEnter() {
        val session = session()
        val workspace = Workspace(session)
        assertFalse(workspace.runsOnPicks(Commands.CUT), "nothing picked, nothing to cut")
        session.view.select(Selection.Feature(plane))
        assertFalse(workspace.runsOnPicks(Commands.CUT), "a plane alone is not cut")
        session.view.select(Selection.Feature(block))
        assertTrue(workspace.runsOnPicks(Commands.CUT))
        val before = session.document
        assertTrue(workspace.runCommand(Commands.CUT))
        val tool = assertNotNull(session.view.cut)
        assertNull(tool.cutter, "it waits for what to cut with")
        assertEquals(before, session.document, "nothing changed yet")
        assertFalse(workspace.runsOnPicks(Commands.CUT), "one tool at a time")
        assertFalse(workspace.runsOnPicks(MoveCommands.MOVE), "nor the move tool over it")
        // Enter with nothing to cut with yet leaves it waiting.
        assertTrue(workspace.runCommand(MoveCommands.TOOL_APPLY))
        assertNotNull(session.view.cut)
        assertTrue(session.cutWithPick(Pick.OnDatum(plane)))
        assertEquals(3, session.part.features.size, "the plane cuts as it is: no plane made")
        assertEquals(Cutting(targets = TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1")))), session.cutting(plane))
        val split = pieces(plane, block)
        assertTrue(session.evaluation.bodies.keys.containsAll(split), "shown cut as it will be")
        assertTrue(BodyId("F2") in session.evaluation.bodies, "the volume not picked is left whole")
        assertNotNull(session.view.cut, "and still waiting for Enter")
        assertTrue(workspace.runCommand(MoveCommands.TOOL_APPLY))
        assertNull(session.view.cut)
        assertEquals(Selection.Feature(plane), session.view.selection, "what cuts selected, so it shows red")
        assertEquals(emptyList(), session.evaluation.problems)
        // One undo step takes the whole cut back.
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertNull(session.cutting(plane))
        assertEquals(setOf(BodyId("F1"), BodyId("F2")), session.evaluation.bodies.keys)
    }

    @Test
    fun aVolumeAndAPlanePickedTogetherOpenSetUpAndEscapeTakesItBackWhole() {
        val session = session()
        val workspace = Workspace(session)
        session.view.select(Selection.Rows(listOf(Selection.Feature(block), Selection.Feature(plane))))
        val before = session.document
        val undoable = session.canUndo
        assertTrue(workspace.runCommand(Commands.CUT))
        assertEquals(Cutter.OnPlane(plane), session.view.cut?.cutter, "set up with the plane picked")
        assertEquals("Cut with plane", session.view.announced?.name, "and says so")
        assertEquals(listOf(BodyId("F1")), session.view.cut?.targets)
        assertTrue(session.evaluation.bodies.keys.containsAll(pieces(plane, block)), "the cut shown at once")
        assertNotNull(session.view.cut, "but not made before Enter or a click on Apply")
        assertTrue(workspace.runCommand(MoveCommands.TOOL_CANCEL))
        assertNull(session.view.cut)
        assertEquals(before, session.document, "Escape takes it all back")
        assertEquals(undoable, session.canUndo, "and leaves no step to undo")
    }

    @Test
    fun aVolumeAndAPlanePickedOnTheModelOpenSetUpToo() {
        val session = session()
        val face = session.view.shown.faces.first { it.body == "F1" }
        session.view.select(Selection.Mixed(listOf(face), emptyList(), emptyList(), listOf(plane)))
        session.openCut()
        assertEquals(Cutter.OnPlane(plane), session.view.cut?.cutter)
        assertEquals(listOf(BodyId("F1")), session.view.cut?.targets)
    }

    @Test
    fun aPlaneCuttingAlreadyTakesInTheVolumePickedAndKeepsWhatItCut() {
        val session = session()
        val second = Cutting(targets = TargetScope(TargetMode.LISTED, listOf(BodyId("F2"))))
        session.change(session.part.updating(plane) { it.copy(definition = (it.definition as ConstructionFeature).copy(cutting = second)) })
        session.view.select(Selection.Rows(listOf(Selection.Feature(block), Selection.Feature(plane))))
        session.openCut()
        session.applyCut()
        assertEquals(listOf(BodyId("F2"), BodyId("F1")), session.cutting(plane)?.targets?.include)
        assertTrue(session.evaluation.bodies.keys.containsAll(pieces(plane, block) + pieces(plane, other)))
    }

    @Test
    fun aFlatFaceGetsACuttingPlaneOnItThatCutsTheVolumesPickedAlone() {
        // A tall post standing beside the blocks: cut where the first block's top lies.
        val post = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "30 mm", origin = listOf("30 mm", "0 mm", "0 mm"))
        val session = session("post" to post)
        session.view.select(Selection.Feature(FeatureId("F4")))
        session.openCut()
        val top = session.view.shown.faces.single { it.body == "F1" && it.face.name.value == "F1.top" }
        assertTrue(session.cutWithPick(Pick.OnFace(top)))
        val made = assertNotNull(session.view.cut?.cut)
        assertEquals(5, session.part.features.size, "a plane made on the face")
        assertIs<Datum.Plane>((session.part.feature(made).definition as ConstructionFeature).datum)
        assertTrue(session.document.snapLinks.any { it.handle.of == HandleOwner.Feature(made) && it.to is Anchor.OnFace })
        session.applyCut()
        val (low, high) = Side.entries.map { pieceId(made, BodyId("F4"), it, 1) }
        assertTrue(abs(session.volume(low) - 5.0 * 5.0 * 10.0) < 1e-6, "the post up to the block's top")
        assertTrue(abs(session.volume(high) - 5.0 * 5.0 * 20.0) < 1e-6, "and above it")
        assertTrue(BodyId("F1") in session.evaluation.bodies, "the block, whose face it is, not picked, is left whole")
    }

    @Test
    fun aProfileCutsThroughTheVolumesPickedAlone() {
        val hole = SketchFeature(lines(listOf(8.0 to 3.0, 12.0 to 3.0, 12.0 to 7.0, 8.0 to 7.0), closed = true))
        val session = session("hole" to hole)
        session.view.select(Selection.Rows(listOf(Selection.Feature(block), Selection.Feature(FeatureId("F4")))))
        session.openCut()
        assertEquals(Cutter.OnProfile(FeatureId("F4")), session.view.cut?.cutter)
        session.applyCut()
        val cut = assertIs<ExtrudeFeature>(session.part.features.last().definition)
        assertEquals(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1"))), cut.operation.targets)
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(abs(session.volume(BodyId("F1")) - (2000.0 - 4.0 * 4.0 * 10.0)) < 1e-6, "a 4 mm square hole right through")
        assertTrue(abs(session.volume(BodyId("F2")) - 2000.0) < 1e-6, "the other block untouched")
    }

    @Test
    fun aPlaneThatMissesTheVolumePickedLeavesItWholeAndSaysWhy() {
        val session = session()
        val far = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = listOf("40 mm", "0 mm", "0 mm"))
        session.change(session.part.adding("far", far).first)
        session.view.select(Selection.Rows(listOf(Selection.Feature(FeatureId("F4")), Selection.Feature(plane))))
        session.openCut()
        session.applyCut()
        assertTrue(BodyId("F4") in session.evaluation.bodies, "left whole")
        val problem = session.evaluation.problems.single()
        assertEquals("\"plane\" does not cross \"far\", which it is set to cut: it is left whole", problem.said.written(Units.shown))
        assertEquals(plane, problem.feature)
    }
}
