package dittocad.ui

import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The sample model as the app holds it, edited the ways the interface edits it, and drawn off-screen. */
class SessionTest {
    private val cut = FeatureId("F3")

    @Test
    fun theSampleHoleCutsTheVisualPlateAndTheCodeBlock() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertEquals(listOf(BodyId("F1"), BodyId("F2/block")), session.evaluation.targetsOf(cut)!!.targets)
    }

    @Test
    fun aCodeVolumeOffersItsParametersAndItsValsOnlyWhenAskedAndItsRolesHaveHandles() {
        val source = "val width by param(40.mm)\nval gap = 2.mm\nvolume(\"b\", box(width, 30.mm, 20.mm).move(gap, 0.mm, 0.mm))\n"
        val (part, id) = dittocad.model.document.Part().adding("b", CodeFeature(source))
        val session = Session(part, "code")
        assertEquals(2, session.controls(id).size, "its vals too, at first")
        session.offerValues = false
        assertEquals(listOf("width"), session.controls(id).map { it.label }, "a parameter's value only, with vals off")
        session.offerValues = true
        val offered = session.controls(id)
        assertEquals(2, offered.size, "and the val's, when asked: ${offered.map { it.label }}")
        assertTrue(offered.any { it.origin == dittocad.code.ControlOrigin.VALUE && "gap" in it.label })
        val handle = session.scriptHandlesOf(id).single()
        assertEquals("width", handle.name)
        assertEquals(40.0, handle.length, 1e-9)
        session.dragTo(id, checkNotNull(handle.drag(55.0)))
        val written = (session.part.feature(id).definition as CodeFeature).source
        assertTrue("param(55" in written, "the drag writes the parameter's value: $written")
    }

    @Test
    fun aControlSetChangesTheSourceAloneNotWhatTheVolumeMakes() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val block = FeatureId("F2")
        session.update(block) {
            it.copy(
                definition = (it.definition as CodeFeature).copy(
                    operation = dittocad.model.document.Operation.Add(dittocad.model.document.TargetScope()),
                ),
            )
        }
        session.setControl(block, ControlId("size"), assertNotNull(ControlValue.parse("50 mm")))
        val code = session.part.feature(block).definition as CodeFeature
        assertTrue(code.operation is dittocad.model.document.Operation.Add, "still an add: ${code.operation}")
    }

    @Test
    fun editsThroughControlsAndExcludesKeepTheSelectionAndTheTargetsConsistent() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        selectHoleWall(session)
        val wall = (session.view.selection as Selection.Faces).faces.single().face.name
        session.setControl(FeatureId("F2"), ControlId("size"), assertNotNull(ControlValue.parse("50 mm")))
        val code = session.part.feature(FeatureId("F2")).definition as CodeFeature
        assertEquals("val size by param(50.mm)", code.source.lines().first())
        assertEquals(
            wall,
            (session.view.selection as Selection.Faces).faces.single().face.name,
            "the selected face keeps its identity through the edit",
        )
        session.setActsOn(cut, BodyId("F2/block"), on = false)
        assertEquals(listOf(BodyId("F1")), session.evaluation.targetsOf(cut)!!.targets)
        session.setActsOn(cut, BodyId("F2/block"), on = true)
        assertEquals(listOf(BodyId("F1"), BodyId("F2/block")), session.evaluation.targetsOf(cut)!!.targets)
    }

    @Test
    fun keysRunWhateverTheKeymapBindsThemTo() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        assertTrue(workspace.runKeys("Ctrl+Space"))
        assertTrue(workspace.paletteOpen)
        selectHoleWall(session)
        assertTrue(workspace.runKeys("Escape"))
        assertEquals(Selection.Empty, session.view.selection)
        assertTrue(workspace.runKeys("Escape"), "with nothing selected, Escape leaves the part")
        assertTrue(!session.view.inPart, "for the document as a whole")
        assertTrue(!workspace.runKeys("Escape"), "nothing is left to go back from")
        workspace.keymap.keymap.copy("Mine")
        workspace.keymap.bind("view.frame-all", "Ctrl+Space")
        session.view.camera = session.view.camera.orbited(1.0, 0.2)
        workspace.runKeys("Ctrl+Space")
        assertTrue(workspace.paletteOpen, "Ctrl+Space no longer toggles the palette once rebound")
        // Framed on the model, projecting and coming face-on as the view settings say.
        assertEquals(
            dittocad.viewport.Camera.framing(
                session.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) },
            ).keepingSettingsOf(session.view.camera),
            session.view.camera,
        )
    }

    @Test
    fun undoAndRedoStepThroughEditsAndANewEditDropsWhatWasUndone() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        val original = session.part
        assertTrue(!workspace.runKeys("Ctrl+Z"), "nothing to undo before an edit")
        session.setParameter("hole", "6 mm")
        val edited = session.part
        assertTrue(workspace.runKeys("Ctrl+Z"))
        assertEquals(original, session.part)
        assertTrue(workspace.runKeys("Ctrl+Y"))
        assertEquals(edited, session.part)
        session.undo()
        session.setParameter("thickness", "10 mm")
        assertTrue(!session.canRedo, "an edit after an undo drops the undone edit")
    }

    @Test
    fun tabsOpenPartsAndPagesCloseToTheirNeighbourAndNeverLeaveTheWindowEmpty() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(sample)
        assertEquals(listOf(Tab.Start, Tab.Part(sample)), workspace.tabs, "the start page's tab is pinned first")
        assertTrue(workspace.runKeys("Ctrl+T"))
        assertEquals(Tab.Start, workspace.shown, "a new tab shows the start page")
        assertEquals(2, workspace.tabs.size, "and opens no second one")
        workspace.newDocument()
        assertEquals(3, workspace.tabs.size, "a new part opens in a tab of its own")
        workspace.newDocument()
        assertEquals(listOf(SampleModel.TITLE, "Untitled", "Untitled 2"), workspace.documents.map { it.title })
        assertTrue(checkNotNull(workspace.front).scene.bodies.isEmpty(), "a new part is empty")
        workspace.show(workspace.tabs[2])
        workspace.close(workspace.shown)
        assertEquals("Untitled 2", workspace.front?.title, "the tab after the closed one comes to front")
        workspace.move(2, 1)
        assertEquals(listOf("Untitled 2", SampleModel.TITLE), workspace.documents.map { it.title })
        workspace.move(1, 0)
        workspace.move(0, 2)
        assertEquals(Tab.Start, workspace.tabs.first(), "nothing moves in front of the start page, nor it from first")
        assertTrue(workspace.runKeys("Ctrl+,"))
        assertEquals(Tab.Settings, workspace.shown)
        assertTrue(workspace.runKeys("Ctrl+,"))
        assertEquals(1, workspace.tabs.count { it == Tab.Settings }, "the settings open once")
        assertTrue(!workspace.runKeys("F"), "a part's commands wait for a part in front")
        workspace.tabs.toList().forEach(workspace::close)
        assertEquals(listOf<Tab>(Tab.Start), workspace.tabs, "closing every tab leaves the start page")
        assertEquals(Tab.Start, workspace.shown)
        assertTrue(!workspace.runKeys("Ctrl+W"), "Close tab does not run on the start page")
        assertEquals(listOf<Tab>(Tab.Start), workspace.tabs, "the start page never closes")
    }

    @Test
    fun anEditMeshesOnlyTheBodiesItChanged() {
        val (one, _) = dittocad.model.document.Part()
            .adding("first", ExtrudeFeature(dittocad.model.document.ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm"))
        val (two, second) = one.adding(
            "second",
            ExtrudeFeature(
                dittocad.model.document.ProfileDefinition.Circle("3 mm"),
                "5 mm",
                origin = listOf("40 mm", "0 mm", "0 mm"),
            ),
        )
        val session = Session(two, "two")
        val meshes = session.scene.bodies.associate { it.id to it.mesh }
        session.update(second) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "8 mm")) }
        val kept = session.scene.bodies.filter { meshes[it.id] === it.mesh }.map { it.id }
        assertEquals(listOf("F1"), kept, "the first volume keeps the mesh it had; the second, made anew, is meshed anew")
    }

    @Test
    fun aParameterIsRenamedWithEverythingThatReadsItAsOneUndoStep() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val scope = ParameterScope.OfPart(session.active)
        val before = session.document
        assertEquals("thickness is already a parameter", session.parameterRenameProblem(scope, "hole", "thickness"))
        assertEquals(null, session.renameParameter(scope, "thickness", "depth"))
        assertTrue(session.part.parameters.any { it.name == "depth" } && session.part.parameters.none { it.name == "thickness" })
        assertTrue("thickness" !in dittocad.model.document.DocumentFormat.encode(session.document), "nothing reads the old name")
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        session.undo()
        assertEquals(before, session.document, "one undo puts the name back everywhere")
    }
}
