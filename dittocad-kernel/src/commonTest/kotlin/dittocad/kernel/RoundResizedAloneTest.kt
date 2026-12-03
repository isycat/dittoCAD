package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block's upright edge rounded, then the top edges that meet it rounded at the same radius after, as a file's solid
 * holds where one row rounded the upright edge and a later row the top's: one chain of fillets. Resizing the first
 * row's fillet alone leaves the later row's at its own radius, the later fillets ending on the resized one; resizing
 * the chain takes them all. The fillet resized keeps its own name, though the top's beside it lie on its two faces too.
 */
class RoundResizedAloneTest {
    @Test
    fun aRowsOwnFilletIsResizedAloneAndTheRestOfItsChainKeepsItsRadius() {
        val rounded = rounded()
        val upright = uprightOf(rounded)
        val made = Rounds.resize(rounded, upright, LARGER, alone = true).orThrow()
        checkedProperties(made)
        val standing = uprightOf(made)
        assertEquals(upright, standing, "the upright fillet keeps its name, not one of the top's beside it")
        val radii = Rounds.of(made).groupBy({ it.face in standing }, { it.radius })
        assertTrue(radii.getValue(true).all { abs(it - LARGER) <= NEAR }, "the upright fillet resized: ${radii[true]}")
        assertTrue(radii.getValue(false).all { abs(it - RADIUS) <= NEAR }, "the top's fillets at their own radius: ${radii[false]}")
    }

    @Test
    fun resizingTheChainTakesEveryFilletOfIt() {
        val rounded = rounded()
        val upright = uprightOf(rounded)
        val made = Rounds.resize(rounded, upright, LARGER).orThrow()
        assertEquals(emptyList(), Rounds.of(made).map { it.radius }.filter { abs(it - LARGER) > NEAR }, "every fillet of the chain resized")
    }

    /** The block with its upright edge at the corner rounded, then the top's two edges meeting it. */
    private fun rounded(): Body {
        val block = box(LENGTH, DEPTH, HEIGHT)
        val first = Blends.fillet(block, listOf(block.edges.single(::isUpright)), RADIUS, UPRIGHT).orThrow()
        val top = first.edges.filter(::meetsCornerOnTop)
        return Blends.fillet(first, top, RADIUS, TOP).orThrow()
    }

    /** The fillet faces of [body] round the upright edge: cylinders whose axis stands along z. */
    private fun uprightOf(body: Body): Set<FaceName> = body.faces
        .filter { face -> (face.surface as? Cylinder)?.let { abs(abs(it.frame.z.z) - 1) <= NEAR } == true }
        .mapTo(HashSet()) { it.name }

    private fun isUpright(edge: Edge): Boolean = edge.midpoint.let { abs(it.x) <= NEAR && abs(it.y) <= NEAR }

    /** A straight top edge along x = 0 or y = 0, which meet the rounded upright edge. */
    private fun meetsCornerOnTop(edge: Edge): Boolean {
        val (a, b) = edge.startVertex.position to edge.endVertex.position
        val onTop = abs(a.z - HEIGHT) <= NEAR && abs(b.z - HEIGHT) <= NEAR
        return onTop && ((abs(a.x) <= NEAR && abs(b.x) <= NEAR) || (abs(a.y) <= NEAR && abs(b.y) <= NEAR))
    }

    private companion object {
        const val LENGTH = 40.0
        const val DEPTH = 20.0
        const val HEIGHT = 10.0
        const val RADIUS = 1.0
        const val LARGER = 1.5
        const val UPRIGHT = "upright"
        const val TOP = "top"
        const val NEAR = 1e-6
    }
}
