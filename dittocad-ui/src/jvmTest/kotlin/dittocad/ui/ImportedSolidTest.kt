package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.evaluation.pressingOrPulling
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A solid read from a file is a solid like any other (owner, 2026-11-12): the elements panel calls it a solid, never an
 * import, and its faces drag as any face does.
 */
class ImportedSolidTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val session = Session(
        StepDocuments.read(StepExport.write("block", listOf(StepSolid("block", block)), "2026-11-12T00:00:00"), "block.step").document,
        "block",
    )
    private val feature = session.part.features.single()

    @Test
    fun itIsCalledASolid() {
        assertEquals("solid", kindOf(feature))
    }

    private fun top(): FaceKey = session.scene.faces.first { face ->
        face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
    }

    /** Its top dragged up 3: where the top drags as any face does. */
    private fun dragTopUp() {
        session.view.select(top())
        val (key, handles) = assertNotNull(handlesShown(session), "its top has a handle")
        val handle = handles.single()
        session.dragTo(key, checkNotNull(handle.drag(handle.length + 3.0)))
    }

    /**
     * A flat face of a solid read from a file pulled out, where no size of the solid moves it, moves the solid's own
     * face: its location, an attribute of the solid (Model: attributes), nothing added to the elements.
     */
    @Test
    fun itsTopDraggedMovesTheSolidsOwnTop() {
        dragTopUp()
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        assertEquals(listOf(feature.id), session.part.features.map { it.id }, "no element added")
        assertEquals(1, session.part.features.single().faceLocations.size, "the top's location, held by the solid")
        assertEquals(10.0 * 4.0 * 5.0, MassProperties.of(session.evaluation.solids.values.single()).volume, 1e-9, "the top 3 up")
    }

    /** A face of a solid moved where nothing is added lists no row of an extension: the solid alone stands. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aPulledFaceOfASolidAddsNoRow() = uiTest {
        dragTopUp()
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onAllNodesWithText("extension").assertCountEquals(0)
    }

    /**
     * Delete on a hole's wall of a solid read from a file fills the hole: the solid stays, the faces round the hole are
     * whole again, and the edit is the solid's own, listed with it (not the solid deleted).
     */
    @Test
    fun deletingAHolesWallFillsItAndKeepsTheSolid() {
        val drilled = Booleans.subtract(
            block,
            Solids.cylinder(1.0, 10.0, "hole", Frame.WORLD.copy(origin = Vec3(5.0, 2.0, -4.0))).orThrow(),
        ).orThrow()
        val opened = Session(
            StepDocuments.read(
                StepExport.write("drilled", listOf(StepSolid("drilled", drilled)), "2026-11-13T00:00:00"),
                "drilled.step",
            ).document,
            "drilled",
        )
        val solid = opened.part.features.single()
        val (id, body) = opened.evaluation.solids.entries.single()
        val wall = body.faces.single { it.surface is Cylinder }
        opened.view.select(Selection.Faces(listOf(FaceKey(id.value, wall))))
        assertTrue(Workspace(opened).runCommand(Commands.DELETE))
        assertEquals(listOf(solid.id), opened.part.features.filter { it.definition is ImportedFeature }.map { it.id }, "the solid stays")
        opened.part.features.single { it.definition is FaceDeleteFeature }
        assertEquals(emptyList(), opened.evaluation.problems.map { it.said.toString() })
        val healed = opened.evaluation.solids.values.single()
        assertEquals(10.0 * 4.0 * 2.0, MassProperties.of(healed).volume, 1e-9, "the block whole")
    }

    /**
     * Delete on a solid deletes the solid, as on any feature: its extension, a row of its own (regression case 659), is
     * deleted when it is picked too, and one undo brings back what went.
     */
    @Test
    fun deletingASolidAndItsExtensionPickedTakesBoth() {
        session.change(session.part.pressingOrPulling(top().face.name, "3 mm").first)
        val edit = session.part.features.single { it.definition is FaceMoveFeature }
        session.view.select(rowsOf(listOf(Selection.Feature(feature.id), Selection.Feature(edit.id))))
        assertTrue(Workspace(session).runCommand(Commands.DELETE))
        assertEquals(emptyList(), session.part.features.map { it.name }, "the solid and its extension both go")
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        session.undo()
        assertEquals(listOf(feature.id, edit.id), session.part.features.map { it.id }, "one step brings both back")
    }

    /**
     * Delete on a face whose gap cannot be healed changes nothing (owner, 2026-11-16): no edit stands in the elements,
     * why is said, the face is still picked, and there is nothing to undo.
     */
    @Test
    fun aDeleteThatCannotBeHealedIsNotKeptAndSaysWhy() {
        val (id, body) = session.evaluation.solids.entries.single()
        val top = body.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val picked = Selection.Faces(listOf(FaceKey(id.value, top)))
        session.view.select(picked)
        assertTrue(Workspace(session).runCommand(Commands.DELETE))
        assertEquals(listOf(feature), session.part.features, "the solid alone, no edit beside it")
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        val refused = session.failures().single()
        assertEquals("That was not done", refused.what)
        assertTrue(assertNotNull(refused.why).contains("cannot be deleted"), refused.why)
        assertEquals(picked, session.view.selection, "what was picked is picked again")
        assertTrue(!session.canUndo, "nothing was done to undo")
    }

    /**
     * Delete on one wall of a pocket, which cannot go alone, takes the pocket it is part of (regression case 425): one edit of
     * the solid deleting its five faces, said in the heads-up, and undone in one step.
     */
    @Test
    fun aFaceThatCannotGoAloneGoesWithThePocketItIsPartOf() {
        val plate = Solids.box(Vec3(60.0, 40.0, 10.0), "plate", Frame.WORLD).orThrow()
        val pocket = Solids.box(Vec3(20.0, 10.0, 10.0), "pocket", Frame.WORLD.copy(origin = Vec3(20.0, 15.0, 5.0))).orThrow()
        val file = StepExport.write("plate", listOf(StepSolid("plate", Booleans.subtract(plate, pocket).orThrow())), "2026-11-16T00:00:00")
        val session = Session(StepDocuments.read(file, "plate.step").document, "plate")
        val (id, body) = session.evaluation.solids.entries.single()
        assertEquals(23000.0, MassProperties.of(body).volume, 1e-6)
        // A wall of the pocket reaches the top of the plate and not its bottom, and is no side of the plate.
        val wall = body.faces.first { it.surface is Plane && it.bounds.minZ > 1.0 && it.bounds.maxZ > 9.0 && it.bounds.maxY < 39.0 }
        session.view.select(Selection.Faces(listOf(FaceKey(id.value, wall))))
        assertTrue(Workspace(session).runCommand(Commands.DELETE))
        val deleted = session.part.features.mapNotNull { it.definition as? FaceDeleteFeature }.single()
        assertEquals(5, deleted.faces.size, "the pocket's four walls and its floor")
        assertEquals(emptyList(), session.failures().map { it.why })
        assertEquals(24000.0, MassProperties.of(session.evaluation.solids.values.single()).volume, 1e-6)
        assertEquals("Delete 5 faces together", session.view.announced?.name)
        session.undo()
        assertEquals(1, session.part.features.size, "one step undoes it")
        assertTrue(!session.canUndo, "and nothing else was done")
    }
}
