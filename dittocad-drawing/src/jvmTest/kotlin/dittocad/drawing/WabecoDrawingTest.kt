package dittocad.drawing

import dittocad.kernel.math.Aabb
import dittocad.model.document.CuttingLine
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SheetPoint
import dittocad.model.document.ViewKind
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The reference Wabeco support, as a drawing sees it: 58 bodies. */
private const val BODIES = 58

/** Plates in a row across the part, as the viewport's stand-in for Wabeco lays them out. */
private const val ACROSS = 8

/**
 * The most work a drawing of Wabeco's size may cost, about one and a half times what it measures: points asked whether
 * they are hidden, faces asked whether they hide one, and pairs of pieces of lines asked whether they cross.
 */
private const val MOST_LOOKS = 14_000L
private const val MOST_TESTS = 80_000L
private const val MOST_ASKED = 330_000L

/** An edit to one plate costs at most this share of making the drawing. */
private const val MOST_SHARE = 0.1

/**
 * A drawing of a part of Wabeco's size, its standard views: what making it costs, counted, and that changing one of its
 * 58 bodies makes again only the lines of the bodies near it in each view, the same lines as making it afresh.
 */
class WabecoDrawingTest {
    /** 58 drilled plates, the first [first] thick. */
    private fun part(first: String): Part = (0 until BODIES).fold(Part().withParameter("first", first)) { part, index ->
        val (x, y) = (index % ACROSS) * 70 to (index / ACROSS) * 50
        val thick = if (index == 0) "first" else "20 mm"
        part.adding(
            "plate $index",
            ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), thick, origin = listOf("$x mm", "$y mm", "0 mm")),
        )
            .first
            .adding(
                "bore $index",
                ExtrudeFeature(
                    ProfileDefinition.Circle("12 mm"),
                    "40 mm",
                    origin = listOf("${x + 30} mm", "${y + 20} mm", "-10 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
    }

    private fun sheetOf(evaluation: Evaluation): Drawing {
        val box = evaluation.bodies.values.filterNot { it.isEmpty }.map { it.bounds }.reduce(Aabb::union)
        return StandardSheet.laidOut(Drawing(DrawingId("D1"), "Wabeco", PartId("P1")), box)
    }

    @Test
    fun aDrawingOfWabecosSizeCostsLittleToMakeAndLessToChange() {
        val evaluator = Evaluator()
        val before = evaluator.evaluate(part("20 mm"))
        assertEquals(BODIES, before.bodies.values.count { !it.isEmpty })
        val drawing = sheetOf(before)
        val drawings = DrawingEvaluator()
        drawings.evaluate(drawing, before)
        val made = drawings.work
        println("Making a drawing of Wabeco's size: $made")
        assertEquals(BODIES, made.meshed, "each body meshed once")
        assertTrue(made.looks <= MOST_LOOKS && made.tests <= MOST_TESTS && made.asked <= MOST_ASKED, "made with $made")

        val after = evaluator.evaluate(part("25 mm"))
        val changed = drawings.evaluate(drawing, after)
        val change = drawings.work - made
        println("Changing one of its bodies: $change")
        assertEquals(1, change.meshed, "only the changed body meshed again")
        assertTrue(change.redone < made.redone * MOST_SHARE, "${change.redone} of ${made.redone} bodies' lines made again")
        assertTrue(change.looks < made.looks * MOST_SHARE && change.tests < made.tests * MOST_SHARE, "changed with $change")

        val afresh = DrawingEvaluator().evaluate(drawing, after)
        changed.views.zip(afresh.views).forEach { (kept, fresh) ->
            assertEquals(fresh.lines.size, kept.lines.size, "the lines of ${fresh.view.id}")
            fresh.lines.zip(kept.lines).forEach { (a, b) ->
                assertEquals(a.kind, b.kind)
                assertTrue(a.points.zip(b.points).all { (p, q) -> abs(p.x - q.x) <= SAME && abs(p.y - q.y) <= SAME }, "$a against $b")
            }
        }
    }

    @Test
    fun aSectionCutsOnlyTheBodiesItsLineCrosses() {
        val evaluation = Evaluator().evaluate(part("20 mm"))
        val sheet = sheetOf(evaluation)
        val front = sheet.views.first().id

        // The part's middle is at x 275, between two columns of plates: 10 mm on, the cut crosses the column at x 280.
        fun cutAt(offset: String) = sheet.addingView(ViewKind.Section(front, CuttingLine.UPRIGHT, offset), SheetPoint(0.0, 0.0)).first
        val drawings = DrawingEvaluator()
        drawings.evaluate(sheet, evaluation)
        val made = drawings.work
        val first = drawings.evaluate(cutAt("10 mm"), evaluation)
        assertEquals(emptyList(), first.problems)
        val cut = drawings.work - made
        println("A section across Wabeco's size: $cut")
        assertEquals(COLUMN, cut.cut, "only the plates the line crosses are cut")
        assertEquals(COLUMN, cut.meshed, "and only they meshed again")
        val moved = drawings.work
        drawings.evaluate(cutAt("11 mm"), evaluation)
        assertEquals(COLUMN, (drawings.work - moved).cut, "the line moved, the same plates cut again")
    }

    private companion object {
        /** The plates in one column across the part, which a cut upright through it crosses. */
        const val COLUMN = 7

        /** How near the lines kept and those made afresh lie, in millimetres: placing them in the view rounds the last bits. */
        const val SAME = 1e-9
    }
}
