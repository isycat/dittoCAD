package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.solidsRead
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
        assertEquals(products, session.bodiesMeshedAhead, "all side by side as it opened, none part by part")
        assertEquals(2 * products, session.view.drawing.scene.bodies.count { !colliding(it.id) }, "every use drawn")
    }

    /** What meshing read of each product's solid is let go as it is meshed, never held till the document rests; the open part's stays. */
    @Test
    fun eachProductsSolidIsLetGoOfAsItIsMeshedButTheOpenParts() {
        val session = opened()
        val open = session.evaluator.solidsRead(session.part)
        assertEquals(1, open.size, "the open part holds one product")
        assertEquals(products - 1, session.solidsLetGoAhead, "every other product's, as it opened")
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

    /** What [edit] costs [session]: parts evaluated anew, bodies meshed, files read. */
    private fun cost(session: Session, edit: () -> Unit): Triple<Int, Int, Int> {
        session.view.drawing
        val before = Triple(session.partsEvaluated, session.bodiesMeshed, session.filesRead)
        edit()
        session.view.drawing
        return Triple(session.partsEvaluated - before.first, session.bodiesMeshed - before.second, session.filesRead - before.third)
    }

    @Test
    fun renamingRegroupingAndRemovingPartsEvaluateNoOtherPart() {
        val session = opened()
        val none = Triple(0, 0, 0)
        assertEquals(none, cost(session) { session.change(session.part.copy(name = "Renamed")) }, "a rename")
        val (grouped, assembly) = session.document.addingAssembly("Group")
        val third = session.document.parts[2].id
        assertEquals(
            none,
            cost(session) {
                session.changeDocument(grouped.updatingPart(third) { it.copy(assembly = assembly) })
            },
            "a part moved into an assembly",
        )
        val second = session.document.parts[1].id
        assertEquals(
            none,
            cost(session) { session.changeDocument(session.document.removingPart(second)) },
            "a part removed: those after it only take the colours of their new places",
        )
        val last = session.document.parts.last()
        val colour = session.resultOf(last.id).painting.partColour
        val fresh = Session(session.document, "support").resultOf(last.id).painting.partColour
        assertEquals(fresh, colour, "coloured for where it now stands, as the document opened afresh colours it")
    }

    @Test
    fun aDragStepMovesTheMeshesOfThePartItMovesAlone() {
        val session = opened()
        session.view.enterPart(null)
        session.view.drawing
        val moving = session.document.parts.last().id
        repeat(3) { step ->
            val before = Triple(session.partsEvaluated, session.bodiesMeshed, session.view.meshesMoved)
            val at = Transform.translation(Vec3(step + 1.0, 0.0, 0.0)) after Joining.placementOf(session.document, moving)
            session.changeDocument(
                session.document.copy(
                    places =
                    session.document.places.filterNot { it.part == moving } + Joining.placeOf(moving, at),
                ),
            )
            session.view.drawing
            assertEquals(
                Triple(0, 0, 1),
                Triple(
                    session.partsEvaluated - before.first,
                    session.bodiesMeshed - before.second,
                    session.view.meshesMoved - before.third,
                ),
                "step ${step + 1}: nothing made, and the one moved part's mesh alone moved",
            )
        }
    }
}
