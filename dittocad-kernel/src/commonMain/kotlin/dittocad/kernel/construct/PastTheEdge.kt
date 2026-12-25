package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over

/**
 * A round that stands on flat ground with fillets at its foot, as a bead along a plate, moved out so far that its foot
 * passes the ground's edge. It goes out as it would on ground without end, fillets and all, and what then hangs over is cut
 * away straight up from the edge: no wall is put between the round and the fillets it left behind.
 */
internal class PastTheEdge(private val body: Body, private val face: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val foot = FaceName("${face.name.value}~foot")

    /** What stands on the ground: its faces, the flat [ground], and the [island] in it the foot goes round by. */
    private class Standing(val faces: List<Face>, val ground: Face, val island: Loop)

    /** The body with the round [distance] further out, [move] moving it on a body where it has room; null where it is not made so. */
    fun moved(distance: Double, move: (Body) -> Body?): Body? {
        val standing = (if (distance > tolerance.linear) standing() else null) ?: return null
        return gone(standing, distance, move)?.let { over(standing, it, distance) }?.let { trimmed ->
            Booleans.union(body, trimmed, tolerance).orNull()
        }?.takeIf { made ->
            made.faceCalled(foot) == null && made.faceCalled(face.name) != null && BodyCheck.soundSince(made, listOf(body), tolerance)
        }
    }

    /** What stands on the ground, moved on a floor that runs on past the ground's edges. */
    private fun gone(standing: Standing, distance: Double, move: (Body) -> Body?): Standing? {
        val alone = floor(standing, distance)?.let { Booleans.union(it, closed(standing), tolerance).orNull() }
        return alone?.let(move)?.let { made -> standingOn(made, standing.faces.mapTo(LinkedHashSet()) { it.name }) }
    }

    /** [gone] as a solid, as much of it as stands over the ground of [standing]. */
    private fun over(standing: Standing, gone: Standing, distance: Double): Body? {
        val height = gone.faces.map { it.bounds }.reduce { a, b -> a.union(b) }.size.length + distance
        val column = Prisms.of(whole(standing), height, "${face.name.value}~column", tolerance).orNull()
        return column?.let { Booleans.intersect(closed(gone), it, tolerance).orNull() }
    }

    /** The round's pieces and the fillets that follow them, where all of them end on one flat face, round one island in it. */
    private fun standing(): Standing? {
        val pieces = Slots.withFootedBalls(body, FaceMoves.piecesOf(body, face, tolerance), tolerance)
        val rounds = RoundsFollowing(body, pieces, sign = 1.0, tolerance).anew().map { it.face }
        return if (rounds.isEmpty()) null else standingOn(body, pieces + rounds)
    }

    private fun standingOn(on: Body, names: Set<FaceName>): Standing? {
        val faces = on.facesCalledAny(names)
        val rim = faces.flatMap { it.edges }.filterTo(LinkedHashSet<Edge>()) { edge -> on.facesOn(edge).any { it.name !in names } }
        val ground =
            rim.flatMap(on::facesOn).filter { it.name !in names }.distinct().singleOrNull()?.takeIf { it.surface is Plane } ?: return null
        val island = ground.loops.singleOrNull { loop -> loop.coedges.all { it.edge in rim } } ?: return null
        return if (faces.size == names.size && island.coedges.size == rim.size) Standing(faces, ground, island) else null
    }

    /** What stands there as a solid of its own, closed under its foot. */
    private fun closed(standing: Standing): Body =
        Body(standing.faces + Face(standing.ground.surface, !standing.ground.forward, listOf(standing.island), foot))

    /** The ground without the islands and holes in it. */
    private fun whole(standing: Standing): Face =
        standing.ground.let { Face(it.surface, it.forward, listOf(it.loops.maxBy(::sizeOf)), it.name) }

    private fun sizeOf(loop: Loop): Double = loop.coedges.map { it.edge.bounds }.reduce { a, b -> a.union(b) }.size.length

    /** A floor level with the ground, wide enough for all that stands on it however far it goes out. */
    private fun floor(standing: Standing, distance: Double): Body? {
        val up = standing.ground.normalAt(standing.island.coedges.first().edge.midpoint)
        val box = standing.faces.map { it.bounds }.reduce { a, b -> a.union(b) }
        val wide = 2.0 * (box.size.length + distance)
        val level = standing.island.coedges.first().edge.startVertex.position
        val middle = box.center - up * ((box.center - level) dot up)
        val flat = Frame.fromZ(middle, up)
        val corner = middle - (flat.x + flat.y) * (wide / 2.0) - up * wide
        return Solids.box(Vec3(wide, wide, wide), "${face.name.value}~floor", flat.copy(origin = corner), tolerance).orNull()
    }
}
