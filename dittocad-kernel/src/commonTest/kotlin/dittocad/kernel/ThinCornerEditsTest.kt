package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.removeAlone
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Edits of the thin corner a rim's fillets leave over a smaller rounded upright, which rolls on up between them to a
 * point: each gives the solid that building it so from the start gives, on a block and in a pocket.
 */
class ThinCornerEditsTest {
    /** A block or a pocket with its uprights rounded, the one at [corner] by a radius of its own, and then its rim. */
    private class Part(val sharp: Body, val corner: Vec3, val rimAt: Double) {
        private fun uprights(): List<Edge> = sharp.edges.filter { edge ->
            val (from, to) = edge.startVertex.position to edge.endVertex.position
            abs(from.z - to.z) > 1.0 && from.copy(z = to.z).distanceTo(to) < NEAR && inside(edge)
        }

        private fun inside(edge: Edge) = edge.midpoint.let { it.x in X && it.y in Y }

        /** The edges round the rim, but for the straight one at y = [without] and the arcs beside it that run into its line. */
        private fun rim(body: Body, without: Double?) = body.edges.filter { edge ->
            listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - rimAt) < NEAR } && inside(edge) &&
                (without == null || abs(edge.midpoint.y - without) > SMALL)
        }

        fun withUprights(own: Double = SMALL, others: Double = SMALL): Body {
            val radii = uprights().associateWith { if (it.midpoint.copy(z = corner.z).distanceTo(corner) < NEAR) own else others }
            return Blends.filletEach(sharp, radii, UPRIGHT).orThrow()
        }

        fun built(own: Double = SMALL, others: Double = SMALL, large: Double = LARGE, without: Double? = null): Body {
            val rounded = withUprights(own, others)
            return Blends.fillet(rounded, rim(rounded, without), large, RIM).orThrow()
        }

        fun upright(body: Body): FaceName = body.faces.filter { it.name.value.startsWith("$UPRIGHT[") }
            .minBy { face -> face.edges.minOf { it.distanceTo(corner) } }.name

        fun rimAlong(body: Body, y: Double): FaceName =
            body.faces.single { it.name.value.startsWith("$RIM[box.") && it.edges.any { edge -> abs(edge.midpoint.y - y) < NEAR } }.name
    }

    private val block = Part(box(LONG, WIDE, HIGH), Vec3.ZERO, HIGH)

    private val pocket = Part(
        Booleans.subtract(box(LONG + 20.0, WIDE + 20.0, HIGH, Vec3(-10.0, -10.0, -10.0), "stock"), box(LONG, WIDE, HIGH)).orThrow(),
        Vec3.ZERO,
        0.0,
    )

    private fun same(built: Body, made: Outcome<Body>, what: String) {
        val body = made.orThrow()
        assertEquals(emptyList(), BodyCheck.findings(body), "$what: a sound solid")
        assertEquals(built.properties.volume, body.properties.volume, CLOSE, what)
        assertEquals(built.faces.size, body.faces.size, "$what: its faces")
    }

    @Test
    fun oneUprightChangesSizeWithItsCorner() = listOf("block" to block, "pocket" to pocket).forEach { (name, part) ->
        val body = part.built()
        listOf(0.5, 2.0, 3.0).forEach { size ->
            same(part.built(own = size), Rounds.resize(body, setOf(part.upright(body)), size, alone = true), "$name, one upright of $size")
        }
    }

    /** No ball larger than the rim's fillets rolls on over where they meet: they run round the upright instead. */
    @Test
    fun anUprightGrownPastTheRimHasTheRimRunRoundIt() = listOf("block" to block, "pocket" to pocket).forEach { (name, part) ->
        val body = part.built()
        val made = Rounds.resize(body, setOf(part.upright(body)), 4.0, alone = true)
        same(part.built(own = 4.0), made, "$name, one upright of 4")
        val all = body.faces.map { it.name }.filterTo(LinkedHashSet()) { it.value.startsWith("$UPRIGHT[") }
        same(part.built(own = 4.0, others = 4.0), Rounds.resize(body, all, 4.0, alone = true), "$name, every upright of 4")
    }

    @Test
    fun oneRimFilletComesOffAlone() {
        val body = block.built()
        same(block.built(without = 0.0), Rounds.removeAlone(body, setOf(block.rimAlong(body, 0.0))), "without the rim's front")
    }

    @Test
    fun removingTheChainFollowsTheRoundedCornersAroundTheRim() {
        val body = block.built()
        same(block.withUprights(), Rounds.remove(body, setOf(block.rimAlong(body, 0.0))), "without the whole rim")
    }

    @Test
    fun theWholePartIsOffset() = listOf(2.5, -0.5).forEach { by ->
        val grown = Part(box(LONG + 2 * by, WIDE + 2 * by, HIGH + 2 * by, Vec3(-by, -by, -by)), Vec3(-by, -by, -by), HIGH + by)
        val built = grown.built(own = SMALL + by, others = SMALL + by, large = LARGE + by)
        same(built, Shells.offset(block.built(), by), "offset by $by")
    }

    private companion object {
        const val UPRIGHT = "upright"
        const val RIM = "rim"
        const val SMALL = 1.0
        const val LARGE = 3.0
        const val LONG = 40.0
        const val WIDE = 30.0
        const val HIGH = 20.0
        const val NEAR = 1e-6
        const val CLOSE = 1e-6
        val X = -NEAR - 5.0..LONG + 5.0
        val Y = -NEAR - 5.0..WIDE + 5.0
    }
}
