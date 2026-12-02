package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.evaluation.addingAssembly
import dittocad.model.exchange.assemblyOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Opening a part of an assembly and looking at the whole again places the parts' solids where they are drawn and copies
 * nothing for it: no body is laid out moved, no surface or curve moved, no net copied. The part opened while the view
 * stands where the assembly is drawn is read through its placement, as every other part is.
 */
class ContextSwitchCopiesNothingTest {
    private val text = StepExport.writeAssembly(
        "switched",
        listOf("Base" to Vec3(-40.0, 0.0, 0.0), "Arm" to Vec3(25.0, 12.0, 7.0), "Pin" to Vec3(5.0, -30.0, 18.0)).map { (name, at) ->
            StepPart(
                name,
                listOf(StepSolid(name.lowercase(), Solids.box(Vec3(10.0, 4.0, 2.0), name.lowercase(), Frame.WORLD).orThrow())),
                listOf(Frame(at, Vec3(0.6, 0.8, 0.0), Vec3(-0.8, 0.6, 0.0))),
            )
        },
        "2026-12-02T00:00:00",
    )

    private val session = run {
        val (read, held) = checkNotNull(assemblyOf(StepSplit.of(text, "switched"), "switched.step")).addingAssembly("Switched")
        Session(read.copy(parts = read.parts.map { it.copy(assembly = held) }), "switched")
    }

    private fun copies() = Triple(MovedCopies.bodies, MovedCopies.moved, MovedCopies.nets)

    @Test
    fun openingAPartAndLeavingItCopiesNothing() {
        session.view.enterPart(null)
        session.view.drawing
        val before = copies()
        session.document.parts.forEach { part ->
            session.view.enterPart(part.id)
            assertTrue(session.view.drawing.scene.bodies.isNotEmpty(), "${part.name} drawn opened")
            session.view.enterPart(null)
            assertTrue(session.view.drawing.scene.bodies.isNotEmpty(), "the whole drawn again")
            session.view.shown.bodies.forEach { body -> session.view.shown.facesOf(body.id).forEach { it.plane } }
        }
        assertEquals(before, copies(), "bodies laid out, surfaces and curves moved, nets copied")
    }
}
