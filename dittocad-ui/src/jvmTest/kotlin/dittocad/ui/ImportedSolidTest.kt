package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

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
}
