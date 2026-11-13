package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A solid read from a file is a solid like any other: the elements panel calls it a solid, never an import, and its faces drag as any face does.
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

    @Test
    fun itsTopDragsAsAnyFaceDoes() {
        val top = session.scene.faces.first { face ->
            face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
        }
        session.view.select(top)
        val (key, handles) = assertNotNull(handlesShown(session), "its top has a handle")
        val handle = handles.single()
        session.dragTo(key, checkNotNull(handle.drag(handle.length + 3.0)))
        val moved = session.part.features.mapNotNull { it.definition as? FaceMoveFeature }
        assertEquals(listOf("3 mm"), moved.map { it.distance }, "a press-pull of its face")
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
    }

    /**
     * A face pulled is the solid changed in place, not an extension beside it (report 384): the elements list the solid
     * alone, and its inspector lists the edit, to change or take back.
     */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aPulledFaceChangesTheSolidAndAddsNoRowBesideIt() = uiTest {
        itsTopDragsAsAnyFaceDoes()
        val edit = session.part.features.single { it.definition is FaceMoveFeature }
        assertEquals(feature.id, editedBy(edit), "an edit of the solid's own face")
        assertEquals(listOf(edit), session.part.faceEditsOf(feature.id))
        val workspace = Workspace(session)
        setContent { App(workspace) }
        waitForIdle()
        onAllNodesWithText("extension").assertCountEquals(0)
        session.view.select(Selection.Feature(feature.id))
        waitForIdle()
        onNodeWithText("Face edits").assertExists()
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
        val (id, body) = opened.evaluation.bodies.entries.single()
        val wall = body.faces.single { it.surface is Cylinder }
        opened.view.select(Selection.Faces(listOf(FaceKey(id.value, wall))))
        assertTrue(Workspace(opened).runCommand(Commands.DELETE))
        assertEquals(listOf(solid.id), opened.part.features.filter { it.definition is ImportedFeature }.map { it.id }, "the solid stays")
        val edit = opened.part.features.single { it.definition is FaceDeleteFeature }
        assertEquals(solid.id, editedBy(edit), "an edit of the solid's own faces")
        assertEquals(emptyList(), opened.evaluation.problems.map { it.said.toString() })
        val healed = opened.evaluation.bodies.values.single()
        assertEquals(10.0 * 4.0 * 2.0, MassProperties.of(healed).volume, 1e-9, "the block whole")
    }
}
