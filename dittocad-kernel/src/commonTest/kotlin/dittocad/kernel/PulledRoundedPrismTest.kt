package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

private const val TALL = 20.0
private const val ROUND = 1.5
private const val PULLS = 2.0

/**
 * A face pulled with rounds beside it is the body made with that face further out and the same rounds, whether the
 * faces the rounds run on into stand square to it or lean, as the sides of a triangle do: a round carried with its
 * face would leave a leaning side, so it is made anew where the side and the face then meet.
 */
class PulledRoundedPrismTest {
    private fun prism(points: List<Vec2>, tall: Double = TALL): Body =
        Solids.extrude(Profile.polygon(points), Frame.WORLD, tall, "p").orThrow()

    private fun uprights(body: Body): List<Edge> =
        body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }

    private fun rim(body: Body): List<Edge> = body.faceNamed(FaceName("p.top"))!!.edges

    /** Where the line through [a] and [b] meets the line through [c] and [d]. */
    private fun meeting(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Vec2 {
        val (along, other) = (b - a) to (d - c)
        val t = ((c.x - a.x) * other.y - (c.y - a.y) * other.x) / (along.x * other.y - along.y * other.x)
        return a + along * t
    }

    /** [points] with the side that the prism's face [named] stands on moved [by] outward. */
    private fun withSideOut(points: List<Vec2>, named: FaceName, by: Double): List<Vec2> {
        val plane = prism(points).faceNamed(named)!!.surface
        val on = { p: Vec2 -> abs(plane.signedDistance(Vec3(p.x, p.y, 0.0))) <= ON }
        val at = { index: Int -> points[(index + points.size) % points.size] }
        val side = points.indices.single { on(at(it)) && on(at(it + 1)) }
        val (from, to) = at(side) to at(side + 1)
        val out = (to - from).let { Vec2(it.y, -it.x) * (by / it.length) }
        val moved = mapOf(
            side to meeting(at(side - 1), from, from + out, to + out),
            (side + 1) % points.size to meeting(to, at(side + 2), from + out, to + out),
        )
        return points.indices.map { moved[it] ?: points[it] }
    }

    /**
     * Every shape with the edges [blended] names rounded and [face] pulled, against the same shape made [native] with
     * that face further out and rounded the same: what differs, or is refused, of each shape.
     */
    private fun differing(face: FaceName, blended: (Body) -> List<Edge>, native: (List<Vec2>) -> Body): List<String> =
        MatrixSweep.SHAPES.mapNotNull { (shape, points) ->
            val rounded = { body: Body -> Blends.fillet(body, blended(body), ROUND, "r").orThrow() }
            val expected = checkedProperties(rounded(native(points))).volume
            when (val pulled = Shells.moveFace(rounded(prism(points)), face, PULLS)) {
                is Outcome.Failed -> "$shape: refused, ${pulled.failure.message}"
                is Outcome.Done -> checkedProperties(pulled.value).volume.let { volume ->
                    "$shape: volume $volume, made so $expected".takeIf { abs(volume - expected) > CLOSE * expected }
                }
            }
        }

    @Test
    fun aSidePulledBesideRoundedUprightsIsThePrismMadeWithThatSideFurtherOut() =
        assertEquals(emptyList(), differing(SIDE, ::uprights) { prism(withSideOut(it, SIDE, PULLS)) })

    @Test
    fun aSidePulledUnderARoundedRimIsThePrismMadeWithThatSideFurtherOut() =
        assertEquals(emptyList(), differing(SIDE, ::rim) { prism(withSideOut(it, SIDE, PULLS)) })

    @Test
    fun aTopPulledWithItsRoundedRimIsThePrismMadeTaller() =
        assertEquals(emptyList(), differing(FaceName("p.top"), ::rim) { prism(it, TALL + PULLS) })

    private companion object {
        val SIDE = FaceName("p.side1")
        const val ON = 1e-9
        const val CLOSE = 1e-9
    }
}
