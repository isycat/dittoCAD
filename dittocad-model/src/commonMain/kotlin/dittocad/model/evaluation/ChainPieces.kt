package dittocad.model.evaluation

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import kotlin.math.abs

/** One fillet of a chain: its [face], and the faces it lies between, [sides]. */
internal class BlendPiece(val face: FaceName, val sides: Pair<Set<FaceName>, Set<FaceName>>) {
    fun lies(a: FaceName, b: FaceName): Boolean = (a in sides.first && b in sides.second) || (b in sides.first && a in sides.second)

    fun lies(edge: EdgeReference): Boolean = lies(FaceName(edge.first.value), FaceName(edge.second.value))

    /** A point inside this fillet's face on [body], as an edge says which of several it means ([EdgeReference.near]). */
    fun pointOn(body: Body): List<Double>? = body.faceCalled(face)?.interiorPoints()?.firstOrNull()?.let { listOf(it.x, it.y, it.z) }
}

/** Every face on the one side of these with every face on the other. */
internal fun Pair<Set<FaceName>, Set<FaceName>>.pairs(): List<Pair<FaceName, FaceName>> = first.flatMap { a -> second.map { b -> a to b } }

/** A [blend] of [body] and the fillets it is a chain of, read where a row asks for some of them alone. */
internal class ChainPieces(val blend: HeldBlend, private val body: Body, read: () -> List<BlendPiece>) {
    private val pieces by lazy(read)

    private val tolerance = Tolerance.DEFAULT.over(body)

    /** Whether [edge] says it means a fillet of this chain, near a point on it. */
    fun isPinnedBy(edge: EdgeReference): Boolean = edge.near != null && pieces.any { it.lies(edge) && holds(it, edge) }

    /** Whether [row] says of every fillet of this chain between [a] and [b] that it means it. */
    fun isPinnedWholeBy(row: BlendFeature, a: FaceName, b: FaceName): Boolean {
        val pins = row.edgesNamed.filter { it.near != null && it.joins(a, b) }.ifEmpty { return false }
        return pieces.filter { it.lies(a, b) }.let { between ->
            between.isNotEmpty() &&
                between.all { piece -> pins.any { holds(piece, it) } }
        }
    }

    /**
     * This blend as [row] holds it: whole, unless others of [rows], those of its shape, name the fillets of it [row] does not, as where a
     * fillet of a file's chain was given a size of its own; then only the fillets [row] names, and for the first such row
     * the balls they meet at. Null where [row] names none of them.
     */
    fun heldBy(row: BlendFeature, rows: SizedRows): HeldBlend? {
        if (rows.size < 2 || pieces.size < 2 || pieces.all { names(row, it) }) return blend
        val (own, rest) = pieces.partition { names(row, it) }
        val near = rows.naming(pieces.flatMap { it.sides.pairs() }).map { it.definition }
        val sharing = near.filter { other -> pieces.any { names(other, it) } }
        if (sharing.any { other -> pieces.all { names(other, it) } } ||
            rest.any { piece -> sharing.none { names(it, piece) } }
        ) {
            return blend
        }
        if (own.isEmpty()) return null
        val balls = if (sharing.first() == row) blend.faces - pieces.mapTo(LinkedHashSet()) { it.face } else emptySet()
        val sides = own.flatMapTo(LinkedHashSet()) { it.sides.first } to own.flatMapTo(LinkedHashSet()) { it.sides.second }
        return HeldBlend(own.mapTo(LinkedHashSet()) { it.face } + balls, blend.size, blend.second, sides, apart = true)
    }

    /** Whether an edge of [row] lies between the two sides of [piece], and means it where it says which of several it means. */
    private fun names(row: BlendFeature, piece: BlendPiece): Boolean =
        row.edgesNamed.any { it.lies(piece) && (it.near == null || !isPinnedBy(it) || holds(piece, it)) }

    private fun EdgeReference.lies(piece: BlendPiece) = piece.lies(this)

    /** Whether the point [edge] is named near lies on the fillet [piece]. */
    private fun holds(piece: BlendPiece, edge: EdgeReference): Boolean {
        val (x, y, z) = edge.near ?: return false
        val face = body.faceCalled(piece.face) ?: return false
        val at = Vec3(x, y, z)
        return abs(face.surface.signedDistance(at)) <= tolerance.linear && face.locate(at, tolerance) != Containment.OUTSIDE
    }
}
