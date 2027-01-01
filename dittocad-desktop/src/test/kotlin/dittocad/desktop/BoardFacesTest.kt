package dittocad.desktop

import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSplit
import dittocad.kernel.geometry.Cylinder
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.step.Bore
import dittotrace.step.Paint
import dittotrace.step.PaintedSlab
import dittotrace.step.Rim
import dittotrace.step.Slab
import dittotrace.step.StepAssembly
import dittotrace.step.StepHead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BoardFacesTest {
    @Test
    fun aHoleBeforeAnotherLeavesItsNameAndBothSkinsAlone() {
        val original = faces(3.0)
        val changed = faces(-3.0, 3.0)
        val replaced = faces(-3.0)
        assertTrue(original.size >= 4)
        assertEquals(original, changed.filterKeys { it in original })
        assertEquals(original.filterValues { it != 3.0 }, replaced.filterKeys { it in original })
        assertNotEquals(original, replaced)
    }

    @Test
    fun aPadKeepsItsBoreWhenItMovesAndAReplacementGetsAnotherName() {
        fun bore(x: Int, id: String) = faces(x.toDouble(), drills = mapOf(Point(x * 1_000_000, 0) to id))
            .filterValues { it == x.toDouble() }.keys.single()
        assertEquals(bore(3, "one"), bore(-2, "one"))
        assertNotEquals(bore(3, "one"), bore(3, "two"))
    }

    private fun faces(vararg centres: Double, drills: Map<Point, String> = emptyMap()): Map<String, Double?> {
        val bores = centres.map { Bore(RealPoint(it, 0.0), 1.0, 1.6, 0.0) }
        val slab = Slab(Rim.Circle(RealPoint(0.0, 0.0), 10.0), 0.0, 1.6, bores = bores)
        val board = StepAssembly("Board")
        val body = PaintedSlab(slab, "Board", Paint(0.0, 1.0, 0.0))
        board.place(board.part("Board", listOf(body)), "Board")
        val file = board.file(StepHead("Board.step", "", "test", "Board"))
        val text = namedBoardFaces(StepSplit.of(file.decodeToString(), "Board").single().step, drills)
        assertEquals(text, namedBoardFaces(text))
        val solid = StepImport.read(text).single()
        assertTrue(solid.findings.isEmpty(), solid.findings.toString())
        return solid.body.faces.associate { face ->
            val x = (face.surface as? Cylinder)?.frame?.origin?.x
            face.name.value to x
        }
    }
}
