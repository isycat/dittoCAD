package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A blend chosen on part of a tangent chain, the rest left sharp (regression case 638: "a fillet ending where its edge runs
 * on smoothly into an edge not filleted is not built yet", and on her shelled part a single arc's fillet that came out
 * invalid). The blend runs out along the edge it runs on into, its size easing to nothing with no turn and no step, and
 * leaves that edge sharp from there on: a fillet's run-out is tangent to the fillet, to both faces and, at its point, to
 * the edge; a chamfer's to the chamfer.
 */
class FadedEndTest {
    /** A block 40 by 30 by 20, its two uprights at x = 40 rounded by 8: its top's rim runs line, arc, line, arc, line. */
    private val block = box(40.0, 30.0, 20.0).let { sharp ->
        Blends.fillet(sharp, uprights(sharp).filter { it.midpoint.x > 20.0 }, ROUNDING, "u").orThrow()
    }
    private val top = level(block, 20.0)
    private val arc = top.first { it.curve is Circle }

    private fun level(body: Body, z: Double): List<Edge> =
        body.edges.filter { edge -> listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - z) < 1e-6 } }

    private fun uprights(body: Body): List<Edge> = body.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }

    @Test
    fun anArcsFilletRunsOutAlongTheLinesItRunsOnInto() = SIZES.forEach {
        assertRunsOut(Blends.fillet(block, listOf(arc), it, "f").orThrow(), true)
    }

    @Test
    fun anArcsChamferRunsOutAlongTheLinesItRunsOnInto() = SIZES.forEach {
        assertRunsOut(Blends.chamfer(block, listOf(arc), it, "f").orThrow(), false)
    }

    @Test
    fun aLargerBlendTakesMore() = listOf(arc).forEach { edge ->
        val volumes = SIZES.map { checkedProperties(Blends.fillet(block, listOf(edge), it, "f").orThrow()).volume }
        assertTrue(volumes.zipWithNext().all { (smaller, larger) -> larger < smaller }, "$volumes")
    }

    /**
     * The shelled block, open at the top, its walls 2 thick: an arc of its rim alone, up to nearly as wide as the wall. The
     * outer arc's walls fall away from the ball past its ends, and it eases out; the inner arc's close in on it, and
     * rolling on it runs out on them, its one face narrowing to nothing.
     */
    @Test
    fun anArcOfAShellsRimRunsOutUnderTheWallsThickness() {
        val shelled = Shells.shell(block, WALL, setOf(FaceName("box.top")), "s").orThrow()
        val (inner, outer) = level(shelled, 20.0).filter { it.curve is Circle }.partition { (it.curve as Circle).radius < ROUNDING }
        assertEquals(listOf(2, 2), listOf(inner.size, outer.size))
        listOf(0.5, 1.0, 1.5, 1.9).forEach { size ->
            outer.forEach { rim -> assertRunsOut(Blends.fillet(shelled, listOf(rim), size, "f").orThrow(), true) }
            inner.forEach { rim ->
                val made = Blends.fillet(shelled, listOf(rim), size, "f").orThrow()
                checkedProperties(made)
                assertEquals(shelled.faces.size + 1, made.faces.size, "a fillet of $size's one face")
            }
        }
    }

    /**
     * The shelled block's inner wall at x = 38 runs on at both ends into the inner rounds, which turn away from a blend of
     * its top edge and cut nothing off: the blend runs out round each of them.
     */
    @Test
    fun aShellsInnerRimLineRunsOutRoundTheRoundsItRunsOnInto() {
        val shelled = Shells.shell(block, WALL, setOf(FaceName("box.top")), "s").orThrow()
        val inner = level(shelled, 20.0).single { it.curve is Line && abs(it.midpoint.x - (40.0 - WALL)) < 1e-6 }
        listOf(0.5, 1.0, 1.9).forEach { size ->
            assertRunsOut(Blends.fillet(shelled, listOf(inner), size, "f").orThrow(), true)
            assertRunsOut(Blends.chamfer(shelled, listOf(inner), size, "f").orThrow(), false)
        }
    }

    /** [body] is valid, its blend runs out at both ends, and each run-out meets what it touches without a turn. */
    private fun assertRunsOut(body: Body, round: Boolean) {
        checkedProperties(body)
        val outs = body.faces.filter { face -> (face.surface as? Pipe)?.spine is EasedSpine || face.surface is Ruled }
        assertEquals(2, outs.size, "run-outs")
        outs.forEach { face ->
            val smooth = face.edges.filter { edge -> round || body.faces.count { edge in it.edges && it.name.value.startsWith("f") } == 2 }
            assertEquals(if (round) 3 else 1, smooth.size, "${face.name}'s smooth edges")
            smooth.forEach { edge ->
                val other = body.faces.single { it !== face && edge in it.edges }
                listOf(0.1, 0.5, 0.9).map { edge.curve.point(edge.start + (edge.end - edge.start) * it) }.forEach { p ->
                    assertNear(outward(face, p), outward(other, p), 1e-6, "${face.name} against ${other.name} at $p:")
                }
            }
        }
    }

    private fun outward(face: Face, p: Vec3): Vec3 = face.surface.normal(face.surface.parameters(p)) * (if (face.forward) 1.0 else -1.0)

    private companion object {
        const val ROUNDING = 8.0
        const val WALL = 2.0
        val SIZES = listOf(0.5, 1.0, 2.0, 3.0)
    }
}
