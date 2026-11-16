package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.assemblyOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A STEP assembly opened as parts costs what it cost as one part (owner, on the Wabeco file, 29 products each used
 * twice: parts per product were switched off because it drew slowly, a speed to fix, not a reason to keep composites).
 * Counted, not timed: files read, bodies meshed. Each product is read and meshed once however often it is used, and an
 * edit of one part makes that part alone again.
 */
class AssemblyCostTest {
    private val products = 29

    private fun box(i: Int) = Solids.box(Vec3(10.0 + i, 4.0, 2.0), "box$i", Frame.WORLD).orThrow()

    /** Wabeco's shape: [products] products, each used twice, the second moved and turned. */
    private val text = StepExport.writeAssembly(
        "support",
        (0 until products).map { i ->
            StepPart(
                "Product $i",
                listOf(StepSolid("box$i", box(i))),
                listOf(Frame(Vec3(0.0, 20.0 * i, 0.0), Vec3.X, Vec3.Y), Frame(Vec3(100.0, 20.0 * i, 0.0), Vec3.Y, -Vec3.X)),
            )
        },
        "2026-11-16T00:00:00",
    )

    private fun opened() = Session(checkNotNull(assemblyOf(StepSplit.of(text, "support"), "support.step")), "support")

    @Test
    fun eachProductIsReadAndMeshedOnceHoweverOftenItIsUsed() {
        val session = opened()
        assertEquals(2 * products, session.document.parts.size, "a part per use, the second an instance")
        assertEquals(products, session.filesRead, "each product read once")
        assertEquals(products, session.bodiesMeshed, "and meshed once")
        assertEquals(2 * products, session.view.drawing.scene.bodies.count { !clashing(it.id) }, "every use drawn")
    }

    @Test
    fun anEditOfOnePartMakesThatPartAloneAgainAndDrawingTwiceMakesNothing() {
        val session = opened()
        session.view.drawing
        val before = session.filesRead to session.bodiesMeshed
        session.view.drawing
        assertEquals(before, session.filesRead to session.bodiesMeshed, "drawing again makes nothing")
        session.change(session.part.copy(name = "Renamed"))
        assertEquals(before, session.filesRead to session.bodiesMeshed, "a rename reads and meshes nothing")
    }
}
