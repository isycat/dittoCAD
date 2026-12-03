package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A disc standing on a floor with a tongue run out from it, the tongue's foot rounded, then the inside corner where the
 * tongue's wall meets the disc's, tighter than the round laid after round the disc's foot: that round runs up the
 * tongue's foot round to the corner, where no ball of its size rests inside the corner's round. It eases down to the
 * corner round's size as it runs on up the corner, tangent to both.
 */
class FootRoundEasedIntoCornerTest {
    @Test
    fun aFootRoundEasesDownToATighterUprightRound() {
        val made = footed(cornered(TIGHT))
        checkedProperties(made)
        assertTrue(made.faces.any { (it.surface as? Pipe)?.law != null }, "the foot round eases down along the corner")
        assertTrue(Rounds.of(made).filter { it.face in cornerOf(made) }.all { abs(it.radius - TIGHT) <= NEAR }, "the corner keeps its size")
    }

    private fun cornerOf(body: Body): Set<FaceName> = body.faces.filter { it.name.value.startsWith("corner[") }.mapTo(HashSet()) { it.name }

    /** The disc on its floor with the tongue, its foot rounded, and the inside corner where it meets the disc rounded by [corner]. */
    private fun cornered(corner: Double): Body {
        val tongued = Booleans.union(
            Booleans.union(box(SIDE, SIDE, FLOOR, Vec3(-SIDE / 2, -SIDE / 2, 0.0)), disc()).orThrow(),
            tongue(),
        ).orThrow()
        val pipe = Blends.fillet(tongued, between(tongued, wallOf(tongued), floorOf(tongued)), TONGUE_FOOT, "pipe").orThrow()
        return Blends.fillet(pipe, between(pipe, wallOf(pipe), discOf(pipe)), corner, "corner").orThrow()
    }

    /** [body] with the disc's foot rounded, run on up the tongue's foot round and round the corner's. */
    private fun footed(body: Body): Body {
        val named = { prefix: String -> body.faces.filter { it.name.value.startsWith(prefix) } }
        val pairs = listOf(
            listOf(discOf(body)) to listOf(floorOf(body)),
            listOf(discOf(body)) to named("pipe["),
            named("corner[") to named("pipe["),
        )
        val foot = pairs.flatMap { (a, b) -> a.flatMap { x -> b.flatMap { y -> between(body, x, y) } } }.distinct()
        return Blends.fillet(body, foot, FOOT, "foot").orThrow()
    }

    private fun between(body: Body, a: Face, b: Face): List<Edge> = body.edges.filter { edge ->
        body.facesOn(edge).let { a in it && b in it }
    }

    /** The tongue's wall facing −y, which meets the disc's in the inside corner. */
    private fun wallOf(body: Body): Face = body.faces.single { face ->
        (face.surface as? Plane)?.let { abs(it.frame.z.y) > HALF_TURN && abs(it.frame.origin.y + HALF) <= NEAR } == true &&
            face.edges.all { abs(it.midpoint.y + HALF) <= NEAR }
    }

    private fun floorOf(body: Body): Face = body.faces.single { face ->
        face.surface is Plane &&
            face.edges.all { abs(it.midpoint.z - FLOOR) <= NEAR }
    }

    private fun discOf(body: Body): Face = body.faces.single {
        (it.surface as? Cylinder)?.radius?.let { r -> abs(r - DISC) <= NEAR } == true
    }

    private fun disc(): Body = cylinder(DISC, HEIGHT, Frame(Vec3(0.0, 0.0, FLOOR), Vec3.X, Vec3.Y))

    private fun tongue(): Body = box(LONG, WIDE, TONGUE, Vec3(-LONG - INSIDE, -HALF, FLOOR))

    private companion object {
        const val SIDE = 70.0
        const val FLOOR = 4.0
        const val DISC = 22.0
        const val HEIGHT = 10.0
        const val LONG = 15.0
        const val INSIDE = 15.0
        const val WIDE = 6.0
        const val HALF = 3.0
        const val TONGUE = 6.0
        const val TONGUE_FOOT = 0.7
        const val TIGHT = 0.42
        const val FOOT = 0.5
        const val HALF_TURN = 0.5
        const val NEAR = 1e-6
    }
}
