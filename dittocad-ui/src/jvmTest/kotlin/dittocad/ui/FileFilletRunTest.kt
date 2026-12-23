package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A file's two rounds of one size are one Fillet element. One picked on the model and sized there, dragged or typed, is
 * sized alone; the element's own size sizes both.
 */
class FileFilletRunTest {
    private val plate: Body = run {
        val block = Solids.box(Vec3(40.0, 30.0, 10.0), "plate", Frame.WORLD).orThrow()
        val edges = block.edges.filter { edge -> abs(edge.midpoint.z - 10.0) < 1e-9 && abs(edge.midpoint.x - 20.0) < 1e-9 }
        Blends.fillet(block, edges, 2.0, "round").orThrow()
    }
    private val session: Session = Session(inOne(), "plate")

    /** The plate read from a file, its two rounds one element, as a document saved when a file's rounds of one size were has them. */
    private fun inOne(): Document {
        val step = StepExport.write("plate", listOf(StepSolid("plate", plate)), "2026-12-01T00:00:00")
        val read = StepDocuments.read(step, "plate.step").document
        return read.copy(
            parts = read.parts.map { part ->
                val rounds = part.features.filter { it.definition is BlendFeature }
                val edges = rounds.flatMap { (it.definition as BlendFeature).edges }
                val one = rounds.first().copy(definition = (rounds.first().definition as BlendFeature).copy(edges = edges))
                part.copy(features = part.features.filter { it !in rounds.drop(1) }.map { if (it.id == one.id) one else it })
            },
        )
    }

    private val rounds: List<FaceKey> get() = session.scene.faces.filter { it.face.surface is Cylinder }

    private fun radii(): List<Double> = rounds.map { (it.face.surface as Cylinder).radius }.sorted()

    private fun sizes(): List<String> = session.part.features.mapNotNull { (it.definition as? BlendFeature)?.size }

    @Test
    fun aRoundDraggedIsSizedAlone() {
        val opened = session.part
        val round = rounds.first()
        session.view.select(round)
        val (maker, handles) = faceMoveHandles(session, round)
        val handle = handles.single()
        session.beginGesture()
        // Each step of the drag sets the same element's size, from the first on.
        listOf(0.2, 0.4).forEach { by -> session.dragTo(maker, assertNotNull(handle.drag(handle.length + by))) }
        session.endGesture()
        assertEquals(2, sizes().size, "the round dragged is an element of its own, the other's as it was")
        assertEquals(1, radii().count { abs(it - 2.0) < 1e-9 }, "one round keeps its size: ${radii()}")
        session.undo()
        assertEquals(listOf(2.0, 2.0), radii(), "one step back undoes the drag")
        assertEquals(opened, session.part, "the one element it opened with is back")
    }

    @Test
    fun aRoundTypedOnTheModelIsSizedAlone() {
        val opened = session.part
        val round = rounds.first()
        session.view.select(round)
        val seen = sizesFound(session).at(SizeView(session.view.camera))
        seen.set(seen.driven.single(), "3 mm")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(listOf(2.0, 3.0), radii())
        session.undo()
        assertEquals(opened, session.part, "the one element it opened with is back")
    }

    @Test
    fun theElementsOwnSizeSizesBoth() {
        val fillet = session.part.features.single { it.definition is BlendFeature }
        session.update(fillet.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "3 mm")) }
        assertEquals(listOf(3.0, 3.0), radii())
    }
}
