package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test

/** Blends reaching a vertex where more than three faces meet, against the body less each blend's swept section. */
class FanCornerTest {
    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    /** A square pyramid on a 20 mm base, its four faces sloping at 45° to an apex at (10, 10, 10). */
    private fun pyramid(): Body = listOf(
        Transform.rotation(Vec3.X, PI / 4),
        Transform.rotation(Vec3.Y, -PI / 4),
        Transform.translation(Vec3(0.0, 20.0, 0.0)) after Transform.rotation(Vec3.X, -PI / 4),
        Transform.translation(Vec3(20.0, 0.0, 0.0)) after Transform.rotation(Vec3.Y, PI / 4),
    ).mapIndexed { index, placement -> box(100.0, 100.0, 100.0, Vec3(-50.0, -50.0, 0.0), "c$index").transformed(placement) }
        .fold(box(20.0, 20.0, 15.0)) { body, cut -> Booleans.subtract(body, cut).orThrow() }

    /**
     * What a blend of [size] takes from [body] along [edge], run on past both its ends: a fillet's section, the corner
     * less the ball's arc, or a chamfer's triangle, swept along the edge.
     */
    private fun sweptSection(body: Body, edge: Edge, size: Double, round: Boolean): Body {
        val faces = body.faces.filter { edge in it.edges }
        val along = (edge.endVertex.position - edge.startVertex.position).normalized()
        val into = faces.map { face ->
            val use = face.loops.flatMap { it.coedges }.first { it.edge === edge }
            face.normalAt(edge.midpoint) cross (if (use.forward) along else -along)
        }
        val frame = Frame(edge.startVertex.position - along * 5.0, into[0], along cross into[0])
        val other = Vec2(into[1] dot frame.x, into[1] dot frame.y)
        val angle = acos(other.x)
        val setback = if (round) size / tan(angle / 2) else size
        val onA = Vec2(setback, 0.0)
        val onB = other * setback
        val centre = (Vec2(1.0, 0.0) + other) * (size / sin(angle))
        val counterclockwise = ((onA - centre) cross (onB - centre)) > 0.0
        val across = if (round) Segment.ArcTo(onB, centre, counterclockwise) else Segment.LineTo(onB)
        val section = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), listOf(Segment.LineTo(onA), across, Segment.LineTo(Vec2(0.0, 0.0)))))
        val length = edge.startVertex.position.distanceTo(edge.endVertex.position) + 10.0
        return Solids.extrude(section, frame, length, "sweep").orThrow()
    }

    /** [body] less every edge's swept section, one after another. */
    private fun lessSections(body: Body, edges: List<Edge>, size: Double, round: Boolean): Body =
        lessSections(body, edges.associateWith { size }, round)

    /** [body] less each edge's swept section of its own size, one after another. */
    private fun lessSections(body: Body, sizes: Map<Edge, Double>, round: Boolean): Body =
        sizes.entries.fold(body) { cut, (edge, size) -> Booleans.subtract(cut, sweptSection(body, edge, size, round)).orThrow() }

    /**
     * Three of the apex's four edges blended: each meets its neighbour in a seam, the two seams meet at a point on all
     * three blends, and the outer two seam on down to the edge left sharp, which they reach together.
     */
    @Test
    fun threeOfFourEdgesBlendedAtAnApexMeetInThreeSeams() {
        val body = pyramid()
        val three = (0..2).flatMap { edge(body, "c$it.bottom", "c${it + 1}.bottom") }
        for ((size, round) in listOf(1.0 to true, 1.5 to true, 1.0 to false)) {
            val blended = if (round) Blends.fillet(body, three, size, "f") else Blends.chamfer(body, three, size, "c")
            assertNear(
                checkedProperties(lessSections(body, three, size, round)).volume,
                checkedProperties(blended.orThrow()).volume,
                what = "the ${if (round) "fillets" else "chamfers"} of $size against their swept sections cut away",
            )
        }
    }

    /** Two opposite edges of the apex blended: they meet in one seam from the one edge left sharp to the other. */
    @Test
    fun twoOppositeEdgesBlendedAtAnApexMeetInOneSeam() {
        val body = pyramid()
        val opposite = edge(body, "c0.bottom", "c1.bottom") + edge(body, "c2.bottom", "c3.bottom")
        for ((size, round) in listOf(1.0 to true, 1.5 to true, 1.0 to false)) {
            val blended = if (round) Blends.fillet(body, opposite, size, "f") else Blends.chamfer(body, opposite, size, "c")
            assertNear(
                checkedProperties(lessSections(body, opposite, size, round)).volume,
                checkedProperties(blended.orThrow()).volume,
                what = "the ${if (round) "fillets" else "chamfers"} of $size against their swept sections cut away",
            )
        }
    }

    /**
     * Two neighbouring edges of the apex filleted at different radii: they meet in the branch of their surfaces' meeting
     * from where they touch on the face they share, down to the fourth face, which cuts each on to its own edge.
     */
    @Test
    fun twoNeighbouringEdgesFilletedAtDifferentRadiiAtAnApexMeetInASeamTheFourthFaceCuts() {
        val body = pyramid()
        val (first, second) = edge(body, "c0.bottom", "c1.bottom").single() to edge(body, "c1.bottom", "c2.bottom").single()
        for ((a, b) in listOf(1.0 to 1.5, 1.5 to 1.0, 1.0 to 1.0 + 1e-5)) {
            val radii = mapOf(first to a, second to b)
            assertNear(
                checkedProperties(lessSections(body, radii, round = true)).volume,
                checkedProperties(Blends.filletEach(body, radii, "f").orThrow()).volume,
                what = "fillets of $a and $b against their swept sections cut away",
            )
        }
    }
}
