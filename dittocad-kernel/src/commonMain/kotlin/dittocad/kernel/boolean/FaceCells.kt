package dittocad.kernel.boolean

import dittocad.kernel.geometry.Cell
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bendAbout
import dittocad.kernel.geometry.beyond
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Tells cells of space that hold no point of a face, so a search for where two faces' surfaces meet leaves them out: the
 * back of a fillet's tube pokes through a wall beside it, outside both faces, and a trace of that curve across the
 * faces' boxes took hundreds of milliseconds only for the curve to be dropped.
 *
 * A cell holds no point of a face that lies clear of the face's box, or where the face's surface bends so little within
 * it ([ONE_SHEET]) that it holds one sheet of the surface, no edge of the face comes within the cell, as far as the edge
 * strays ([reach]), so the sheet lies all inside the face or all outside it, and the sheet's point nearest the cell's
 * centre lies outside the face. A cell past the surface's border is told nothing of.
 */
internal class FaceCells(private val tolerance: Tolerance, private val reach: (Edge) -> Double) {
    private val bounds = LinkedHashMap<Edge, EdgeBounds>()

    /** The last few cells whose sheet of each face's surface was found all inside the face or all outside it. */
    private val told = LinkedHashMap<Face, ArrayDeque<Told>>()

    /** Whether a cell holds no point of whichever of [face] and [other] lies on the surface it is seen from. */
    fun holdsNone(face: Face, other: Face): (Cell) -> Boolean = { cell ->
        val noneOnFace = face.surface === cell.surface && holdsNone(face, cell)
        noneOnFace || (other.surface === cell.surface && holdsNone(other, cell))
    }

    private fun holdsNone(face: Face, cell: Cell): Boolean = when {
        distance(face.extent, cell.centre) > cell.radius -> true
        cell.bend * cell.radius > ONE_SHEET || face.surface.beyond(cell.centre) > 0.0 -> false
        else -> outside(face, cell)
    }

    /** Whether the one sheet of [face]'s surface within [cell] lies outside the face, with no edge of it in the cell. */
    private fun outside(face: Face, cell: Cell): Boolean {
        val centre = cell.centre
        val radius = cell.radius
        // How far from the centre no edge comes, as far as it strays, sought up to a few times the cell's radius.
        val clear = face.edges.minOf { edge -> boundsOf(edge).clearance(centre, radius * WIDEST + reach(edge)) - reach(edge) }
        if (clear <= radius) return false
        // A sheet that shares a point with a ball found before to hold one sheet and no edge lies on that ball's side of
        // the face: the two are one piece of the surface, crossed by no edge.
        val known = told.getOrPut(face) { ArrayDeque() }
        return known.lastOrNull { it.centre.distanceTo(cell.nearest) <= it.radius }?.outside ?: told(face, cell, clear, known)
    }

    /** Where [cell]'s sheet lies, told of the ball as far as no edge comes ([clear]) and the surface keeps to one sheet. */
    private fun told(face: Face, cell: Cell, clear: Double, known: ArrayDeque<Told>): Boolean {
        val outside = face.locate(cell.nearest, tolerance) == Containment.OUTSIDE
        val reach = clear.takeIf { face.surface.bendAbout(cell.centre, it) * it <= ONE_SHEET } ?: cell.radius
        if (known.size == KEPT) known.removeFirst()
        known.addLast(Told(cell.centre, reach, outside))
        return outside
    }

    /** A cell of [radius] about [centre] whose sheet of a face's surface was found to lie all [outside] the face or all inside. */
    private class Told(val centre: Vec3, val radius: Double, val outside: Boolean)

    private fun boundsOf(edge: Edge): EdgeBounds = bounds.getOrPut(edge) { EdgeBounds(edge) }

    private companion object {
        /**
         * The most a surface may bend across a cell, as its radius over the radius it turns on, for the cell to hold one
         * sheet of it, a graph over its tangent plane whose part within the cell is in one piece: under a half, the
         * square of the distance from the centre stays convex along the sheet.
         */
        const val ONE_SHEET = 0.25

        /** How many cells told of each face are kept: a search goes on beside and into the last few. */
        const val KEPT = 32

        /** How many times a cell's radius a ball told of a face may reach. */
        const val WIDEST = 8.0
    }
}

/** A face as a value: faces two evaluations make alike, of one surface and one boundary, are one ([FaceCells]'s asks). */
internal data class FaceValue(val surface: Surface, val forward: Boolean, val loops: List<List<CoedgeValue>>) {
    constructor(face: Face) : this(
        face.surface,
        face.forward,
        face.loops.map { loop ->
            loop.coedges.map { use ->
                val edge = use.edge
                CoedgeValue(edge.curve, edge.start, edge.end, edge.startVertex.position, edge.endVertex.position, use.forward)
            }
        },
    )
}

/** An edge's use in a loop as a value: its curve, its span, where its ends lie and which way the loop runs along it. */
internal data class CoedgeValue(val curve: Curve, val start: Double, val end: Double, val from: Vec3, val to: Vec3, val forward: Boolean)

/**
 * Boxes holding an edge's pieces, halved as they are asked about: each piece's box is its ends' and the points where
 * its curve reaches furthest along an axis between them ([Curve.outermost]), as the edge's own bounds are.
 */
private class EdgeBounds(private val edge: Edge) {
    private val pieces = LinkedHashMap<Int, Aabb>()
    private val prunesSubspan = edge.curve is IntersectionCurve || edge.curve is ContactCurve
    private val extremePoints: List<Pair<Double, Vec3>> by lazy {
        edge.curve.extremes(AXES, edge.start, edge.end).map { it to edge.curve.point(it) }
    }

    /** How far, at least, every point of the edge lies from [p], up to [upTo]: no more than that is sought. */
    fun clearance(p: Vec3, upTo: Double): Double = clearance(1, edge.start to edge.end, p, upTo)

    /** The clearance of piece [index], numbered as in a heap: the halves of piece k are 2k and 2k + 1. */
    private fun clearance(index: Int, span: Pair<Double, Double>, p: Vec3, upTo: Double): Double {
        val (from, to) = span
        val box = boxOf(index, from, to)
        val off = distance(box, p)
        val depth = Int.SIZE_BITS - 1 - index.countLeadingZeroBits()
        if (off >= upTo || depth >= MOST_HALVINGS || box.size.length <= upTo / CLOSE) return minOf(off, upTo)
        val middle = (from + to) / 2
        val first = clearance(2 * index, from to middle, p, upTo)
        return if (first == 0.0) 0.0 else minOf(first, clearance(2 * index + 1, middle to to, p, minOf(upTo, first)))
    }

    private fun boxOf(index: Int, from: Double, to: Double): Aabb = pieces.getOrPut(index) {
        if (index == 1) return@getOrPut edge.bounds
        val inside = if (prunesSubspan) {
            edge.curve.outermost(AXES, from, to).map(edge.curve::point)
        } else {
            extremePoints.filter { (t, _) -> t > from && t < to }.map { it.second }
        }
        val ends = listOfNotNull(edge.startVertex.position.takeIf { from == edge.start }, edge.endVertex.position.takeIf { to == edge.end })
        Aabb.of(listOf(edge.curve.point(from), edge.curve.point(to)) + inside + ends)
    }

    private companion object {
        const val MOST_HALVINGS = 12

        val AXES = listOf(Vec3.X, Vec3.Y, Vec3.Z)

        /** How many times smaller than the reach asked a piece's box is to count as coming within it. */
        const val CLOSE = 4.0
    }
}

private fun distance(box: Aabb, p: Vec3): Double {
    val x = max(max(box.minX - p.x, 0.0), p.x - box.maxX)
    val y = max(max(box.minY - p.y, 0.0), p.y - box.maxY)
    val z = max(max(box.minZ - p.z, 0.0), p.z - box.maxZ)
    return sqrt(x * x + y * y + z * z)
}
