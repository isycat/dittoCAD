package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FilledShellTest {
    private val pick = FaceName("pocket.top")

    private fun block(rows: Int): Body {
        val stock = box(2.0, 2.0, 2.0)
        val pocket = box(0.5, 0.5, 0.5, Vec3(0.75, 0.75, 0.75), "pocket")
        val parameters = List(rows) { it.toDouble() / (rows - 1) }
        val net = parameters.map { u -> listOf(0.75, 1.25).map { v -> Vec3(0.75 + u / 2, v, 1.25) } }
        val top = BSplineSurface(1, 1, listOf(0.0) + parameters + 1.0, listOf(0.0, 0.0, 1.0, 1.0), net)
        return Body(
            stock.faces + pocket.faces.map { face ->
                val sheet = if (face.name == pick) top else face.surface
                Face(sheet, !face.forward, face.loops.map(Loop::reversed), face.name)
            },
        )
    }

    @Test
    fun wallsThatAlreadyFillThePartNeedNoCuts() {
        for (rows in listOf(10, 1_000)) {
            val body = block(rows)
            val before = BooleanWork.runs
            val result = Shells.shell(body, 1.25, setOf(pick), "shell").orThrow()
            assertSame(body, result)
            assertEquals(0L, BooleanWork.runs - before)
        }
    }
}
