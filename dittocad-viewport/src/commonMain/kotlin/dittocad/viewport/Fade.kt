package dittocad.viewport

import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.EdgePolyline
import dittocad.kernel.mesh.FaceMesh
import kotlin.math.abs

/**
 * How a volume that runs on without end is drawn along [way], a unit direction: whole between [whole]'s two distances
 * along it, where it acts on something, and fading out to nothing over [length] past each end that runs on, [before]
 * and [after]; an end that does not run on, as a profile's, stands where it is.
 */
class Fade(val way: Vec3, val whole: ClosedFloatingPointRange<Double>, val length: Double, val before: Boolean, val after: Boolean) {
    /** How much of the volume shows [at] a distance along [way]: whole within [whole], then smoothly less to none. */
    fun shownAt(at: Double): Double {
        val past = when {
            after && at > whole.endInclusive -> (at - whole.endInclusive) / length
            before && at < whole.start -> (whole.start - at) / length
            else -> return 1.0
        }.coerceIn(0.0, 1.0)
        return 1.0 - past * past * (THREE - 2.0 * past)
    }

    /** Where [at], a distance along [way] within [extent], is drawn: an end that runs on drawn [length] past [whole]. */
    internal fun drawnAt(at: Double, extent: ClosedFloatingPointRange<Double>): Double = when {
        after && at > whole.endInclusive && extent.endInclusive > whole.endInclusive ->
            whole.endInclusive + (at - whole.endInclusive) * length / (extent.endInclusive - whole.endInclusive)
        before && at < whole.start && extent.start < whole.start ->
            whole.start - (whole.start - at) * length / (whole.start - extent.start)
        else -> at
    }

    /** The distances along [way] where its bands start and end: the ends of [whole] that run on, and the steps past them. */
    internal fun cuts(): List<Double> = (if (before) (0..BANDS).map { whole.start - length * it / BANDS } else emptyList()) +
        (if (after) (0..BANDS).map { whole.endInclusive + length * it / BANDS } else emptyList())

    companion object {
        /** How many bands a fade is drawn in, each a little less shown than the one before. */
        const val BANDS = 16
        private const val THREE = 3.0
    }
}

/**
 * [mesh] drawn as [fades] say, each along its own way: each end that runs on drawn its fade's length past where it acts
 * and no further, every face cut into bands across each fade's way there, each piece shown as much as every fade's
 * [Fade.shownAt] at its middle lets it, and none past a fade, as its end there, which is no end of what it is. Edges are
 * drawn only where the volume is whole. The faces' whole pieces come first, in [mesh]'s order, so each face and edge is
 * found at its whole piece; with each face's piece, the share of it shown.
 */
fun faded(mesh: BodyMesh, fades: List<Fade>): Pair<BodyMesh, List<Double>> {
    if (mesh.faces.all { it.positions.isEmpty() }) return mesh to List(mesh.faces.size) { 1.0 }
    var pieces = mesh.faces.map { listOf(1.0 to it) }
    var edges = mesh.edges
    for (fade in fades) {
        val along = { point: Vec3 -> point dot fade.way }
        val all = pieces.flatMap { bands -> bands.flatMap { it.second.positions } }.map(along)
        val extent = all.min()..all.max()
        val moved = { point: Vec3 -> point + fade.way * (fade.drawnAt(along(point), extent) - along(point)) }
        val cuts = fade.cuts().distinct().sorted()
        pieces = pieces.map { bands ->
            bands.flatMap { (much, piece) ->
                banded(piece, moved, along, cuts).map { (middle, band) -> much * fade.shownAt(middle) to band }
                    .filter { it.first > 0.0 }
            }
        }
        edges = edges.flatMap { edge -> wholeRuns(edge, moved, along, fade.whole, fade) }
    }
    val faces = pieces.flatMap { bands -> bands.filter { it.first >= 1.0 } } +
        pieces.flatMap { bands -> bands.filter { it.first < 1.0 } }
    return BodyMesh(faces.map { it.second }, edges) to faces.map { it.first }
}

/**
 * [face] with its points [moved], cut across at each of [cuts], distances along the fade's way as [along] measures
 * them: a piece for each band it crosses, with the distance of the band's middle.
 */
private fun banded(face: FaceMesh, moved: (Vec3) -> Vec3, along: (Vec3) -> Double, cuts: List<Double>): List<Pair<Double, FaceMesh>> {
    val points = face.positions.map(moved)
    val bounds = listOf(Double.NEGATIVE_INFINITY) + cuts + Double.POSITIVE_INFINITY
    return bounds.zipWithNext().mapNotNull { (low, high) ->
        val positions = ArrayList<Vec3>()
        val normals = ArrayList<Vec3>()
        val triangles = ArrayList<Int>()
        for (t in 0 until face.triangles.size / CORNERS) {
            val corners = (0 until CORNERS).map { face.triangles[t * CORNERS + it] }
            val clipped = clip(corners.map { Corner(points[it], face.normals[it], along(points[it])) }, low, high)
            if (clipped.size < CORNERS) continue
            val first = positions.size
            clipped.forEach {
                positions += it.at
                normals += it.normal
            }
            for (k in 1 until clipped.size - 1) triangles += listOf(first, first + k, first + k + 1)
        }
        val middle = when {
            low.isInfinite() && high.isInfinite() -> 0.0
            low.isInfinite() -> high - BEYOND
            high.isInfinite() -> low + BEYOND
            else -> (low + high) / 2
        }
        triangles.takeIf { it.isNotEmpty() }?.let { middle to FaceMesh(face.face, positions, normals, it.toIntArray(), face.passing) }
    }
}

/** A corner of a triangle being cut: its place, its normal and its distance along the fade's way. */
private class Corner(val at: Vec3, val normal: Vec3, val along: Double)

/** The polygon [corners] kept between [low] and [high] along the fade's way, as a slab cuts it. */
private fun clip(corners: List<Corner>, low: Double, high: Double): List<Corner> =
    keep(keep(corners, low, above = true), high, above = false)

/** [polygon] kept on one side of [at]: [above] it or below it. */
private fun keep(polygon: List<Corner>, at: Double, above: Boolean): List<Corner> {
    if (at.isInfinite() || polygon.isEmpty()) return polygon
    fun inside(corner: Corner) = if (above) corner.along >= at else corner.along <= at
    return polygon.indices.flatMap { index ->
        val (here, next) = polygon[index] to polygon[(index + 1) % polygon.size]
        val crossing = if (inside(here) != inside(next)) {
            val share = (at - here.along) / (next.along - here.along)
            Corner(here.at + (next.at - here.at) * share, (here.normal + (next.normal - here.normal) * share).normalized(), at)
        } else {
            null
        }
        listOfNotNull(here.takeIf(::inside), crossing)
    }
}

/** The runs of [edge], its points [moved], that lie where [fade] shows its volume whole, between [whole]'s ends that run on. */
private fun wholeRuns(
    edge: EdgePolyline,
    moved: (Vec3) -> Vec3,
    along: (Vec3) -> Double,
    whole: ClosedFloatingPointRange<Double>,
    fade: Fade,
): List<EdgePolyline> {
    val low = if (fade.before) whole.start else Double.NEGATIVE_INFINITY
    val high = if (fade.after) whole.endInclusive else Double.POSITIVE_INFINITY
    val kept = edge.points.map(moved).zipWithNext().mapNotNull { (from, to) ->
        val (a, b) = along(from) to along(to)
        // A piece across the way, as an edge on a cut's plane where it ends whole, stays where it is within [ON] of it.
        val (enter, leave) = if (abs(b - a) <= ON) {
            (if (a in low - ON..high + ON) 0.0 else 1.0) to 0.0
        } else {
            val (one, other) = (low - a) / (b - a) to (high - a) / (b - a)
            maxOf(0.0, minOf(one, other)) to minOf(1.0, maxOf(one, other))
        }
        if (enter > leave) null else (from + (to - from) * enter) to (from + (to - from) * leave)
    }
    // Pieces that meet run on as one line.
    val runs = kept.fold(emptyList<List<Vec3>>()) { runs, (from, to) ->
        val last = runs.lastOrNull()
        if (last != null && last.last() == from) runs.dropLast(1) + listOf(last + to) else runs + listOf(listOf(from, to))
    }
    return runs.map { EdgePolyline(edge.edge, it) }
}

private const val CORNERS = 3

// How near where a volume ends whole an edge counts as on it, in millimetres.
private const val ON = 1e-6

// How far inside a band that runs on without bound its middle is taken to be, in millimetres.
private const val BEYOND = 1e-3
