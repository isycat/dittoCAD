package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A STEP assembly opens as a part for each product and is drawn whole at once, each part's bodies as made: Wabeco, 29
 * products each used twice, made and meshed but was never drawn while every redraw moved every other part's bodies.
 */
class AssemblyViewTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()

    /** A stand: a base, and a block used twice, the second turned a quarter about z and moved 50 along x. */
    private val text = StepExport.writeAssembly(
        "stand",
        listOf(
            StepPart("Base", listOf(StepSolid("base", base))),
            StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.Y, -Vec3.X))),
        ),
        "2026-11-16T00:00:00",
    )

    @Test
    fun anAssemblyIsDrawnWholeEachPartsBodiesAsMade() {
        val document = StepDocuments.read(text, "stand.step").document
        assertEquals(listOf("Base", "Block"), document.parts.map { it.name })
        val session = Session(document, "stand")
        document.parts.forEach { assertEquals(Transform.IDENTITY, session.seenFromActive(it.id), "${it.name} stands where it is made") }
        val drawn = session.view.drawing.scene.bodies.map { it.body }
        assertEquals(3, drawn.size, "the base, the block and its instance")
        val made = document.parts.flatMap { part -> session.resultOf(part.id).scene.bodies.map { it.body } }
        assertTrue(made.all { body -> drawn.any { it === body } }, "each drawn as made, none moved")
    }
}
