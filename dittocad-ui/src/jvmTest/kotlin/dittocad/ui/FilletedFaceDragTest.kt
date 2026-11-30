package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Report 166, Wabeco's "Plateau rond": a face pulled is a face moved, not an extension. A plate read from a file, one
 * edge of its top rounded, the round a row of its own: its top pulled up is the plate's own top moved, its place held by
 * the plate, and nothing is added. The round round the top's edge follows the moved top; it does not make the pull a
 * separate piece of material.
 */
class FilletedFaceDragTest {
    private val plate = run {
        val block = Solids.box(Vec3(LONG, WIDE, HIGH), "plate", Frame.WORLD).orThrow()
        val edge = block.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y) < 1e-9 && abs(edge.midpoint.z - HIGH) < 1e-9
        }
        Blends.fillet(block, listOf(edge), ROUND, "round").orThrow()
    }
    private val session = Session(
        StepDocuments.read(
            StepExport.write("plate", listOf(StepSolid("plate", plate)), "2026-11-30T00:00:00"),
            "plate.step",
        ).document,
        "plate",
    )

    private fun top() = session.scene.faces.filter { face ->
        face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
    }.maxBy { face -> face.face.edges.first().startVertex.position.z }

    private fun height() = session.scene.bodies.maxOf { shown -> shown.body.vertices.maxOf { it.position.z } }

    @Test
    fun aTopWhoseEdgeIsRoundedPulledUpIsThePlatesOwnTopMoved() {
        assertTrue(session.part.features.any { it.definition is BlendFeature }, "the file's round is a row")
        val rows = session.part.features.map { it.name }
        session.view.select(top())
        val handle = assertNotNull(handlesShown(session)).second.single()
        session.beginGesture()
        session.dragTo(handlesShown(session)?.first, checkNotNull(handle.drag(UP)))
        session.endGesture()
        assertEquals(HIGH + UP, height(), 1e-6, "pulled up")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(rows, session.part.features.map { it.name }, "the plate's own top moved: no extension or cut added")
    }

    private companion object {
        const val LONG = 40.0
        const val WIDE = 30.0
        const val HIGH = 10.0
        const val ROUND = 2.0
        const val UP = 25.0
    }
}
