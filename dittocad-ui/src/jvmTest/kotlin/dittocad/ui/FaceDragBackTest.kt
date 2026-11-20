package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Report 576, Wabeco's "Plateau rond": a face dragged up drags back down. A round
 * table read from a file, four slots cut down into its top: its top pulled up, then pushed back down past where it
 * started, as far as the slots let it. The table's own top moves: its place, held by the table, nothing added.
 */
class FaceDragBackTest {
    private val table = run {
        val disc = Solids.cylinder(RADIUS, HIGH, "plateau", Frame.WORLD).orThrow()
        listOf(0.0, 90.0, 180.0, 270.0).fold(disc) { body, degrees ->
            val turn = Math.toRadians(degrees)
            val along = Vec3(kotlin.math.cos(turn), kotlin.math.sin(turn), 0.0)
            val across = Vec3(-along.y, along.x, 0.0)
            val corner = along * (RADIUS / 2) - across * (SLOT / 2) + Vec3(0.0, 0.0, HIGH - DEEP)
            val slot = Solids.box(Vec3(RADIUS, SLOT, DEEP * 2), "slot", Frame(corner, along, across)).orThrow()
            Booleans.subtract(body, slot).orThrow()
        }
    }
    private val session = Session(
        StepDocuments.read(
            StepExport.write("plateau", listOf(StepSolid("plateau", table)), "2026-11-18T00:00:00"),
            "plateau.step",
        ).document,
        "plateau",
    )

    private fun top() = session.scene.faces.filter { face ->
        face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
    }.maxBy { face -> face.face.edges.first().startVertex.position.z }

    private fun height() = session.scene.bodies.maxOf { shown -> shown.body.vertices.maxOf { it.position.z } }

    private fun dragTop(to: Double) {
        session.view.select(top())
        val handle = assertNotNull(handlesShown(session)).second.single()
        val reach = handle.reach
        assertTrue(reach == null || to in reach, "$to within the top's reach $reach")
        session.beginGesture()
        session.dragTo(handlesShown(session)?.first, checkNotNull(handle.drag(to)))
        session.endGesture()
    }

    @Test
    fun aTopPulledUpPushesBackDownPastWhereItStarted() {
        dragTop(UP)
        assertEquals(HIGH + UP, height(), 1e-6, "pulled up")
        dragTop(DOWN)
        assertEquals(HIGH + DOWN, height(), 1e-6, "and pushed back down past where it started")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(1, session.part.features.size, "the table's own top moved, no extension or cut added (report 470)")
    }

    private companion object {
        const val RADIUS = 40.0
        const val HIGH = 20.0
        const val SLOT = 6.0
        const val DEEP = 5.0
        const val UP = 5.0
        const val DOWN = -2.0
    }
}
