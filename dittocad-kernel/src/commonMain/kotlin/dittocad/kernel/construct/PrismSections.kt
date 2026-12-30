package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import kotlin.math.abs

/**
 * A prism's section: the loops its walls cut in the plane of its bottom, through [origin] with x axis [x] and normal
 * [normal], the way to its top, [height] away. Each point of [loops] is in millimetres in that plane; the loops, outside
 * and holes alike, carried [height] along [normal], make the solid again. [faces] are the walls each piece of each loop
 * stands for.
 */
class PrismSection(
    val origin: Vec3,
    val x: Vec3,
    val normal: Vec3,
    val height: Double,
    val loops: List<ProfileLoop.Path>,
    val faces: List<List<List<FaceName>>>,
)

/** Finds where a solid is a prism, or prisms stacked: walls all along one way, flat ends square to it. */
object PrismSections {
    /**
     * [body]'s section, where along one way every face is a flat or round wall running along it, or a flat end square to
     * it at one of two heights; refused otherwise. The way tried first is a round wall's axis, then each flat face's
     * normal. Each corner is where the two walls meeting there cross, so the section is as exact as the surfaces are.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<PrismSection> = alongEachWay(body, tolerance) { along ->
        along.slabs(most = 1).single()
    }

    /**
     * [body] as prisms stacked along one way, where every face is a wall along it or a flat end square to it: one section
     * from each height an end lies at to the next, of the walls that pass between the two, all in one frame but each at
     * its own height. Stacked, each on the last, they make the solid again; refused as [of] is otherwise.
     */
    fun stacked(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<List<PrismSection>> =
        alongEachWay(body, tolerance) { it.slabs(most = Int.MAX_VALUE) }

    private fun <T> alongEachWay(body: Body, tolerance: Tolerance, found: (Along) -> T): Outcome<T> {
        val linear = maxOf(tolerance.linear, body.fit * TurnedSections.LOOSENESS)
        val angular = linear / sizeOf(body)
        val tried = waysOf(body, angular).asSequence().map { way -> outcomeOf { found(Along(way, body, linear, angular)) } }
        return tried.firstOrNull { it is Outcome.Done } ?: tried.firstOrNull() ?: outcomeOf {
            fail(FailureKind.INVALID_INPUT, "it has no flat or round face to run along", faces = body.faces.map { it.name })
        }
    }

    /** The ways [body]'s faces could run along, each once: round walls' axes, then flat faces' normals. */
    internal fun waysOf(body: Body, angular: Double): List<Vec3> {
        val kept = ArrayList<Vec3>()
        body.faces.forEach { face ->
            (face.surface as? Cylinder)?.frame?.z?.let { way ->
                if (kept.none { (it cross way).length <= angular }) kept += way.normalized()
            }
        }
        body.faces.forEach { face ->
            (face.surface as? Plane)?.frame?.z?.let { way ->
                if (kept.none { (it cross way).length <= angular }) kept += way.normalized()
            }
        }
        return kept
    }
}

/**
 * Faces of a solid read across [way]: in the plane square to it, with x axis [x], points measured from [centre], and
 * along it, heights measured from [centre] too. [linear] is how near two points are one, [angular] how near two ways.
 */
internal class Across(val way: Vec3, val x: Vec3, val centre: Vec3, private val linear: Double, private val angular: Double) {
    val y = way cross x

    fun flat(p: Vec3): Vec2 = (p - centre).let { Vec2(it dot x, it dot y) }

    fun height(p: Vec3): Double = (p - centre) dot way

    /** The point of the model at [p] of the plane, [height] along. */
    fun point(p: Vec2, height: Double): Vec3 = centre + x * p.x + y * p.y + way * height

    /** Whether [face] is flat and square to the way: an end. */
    fun isEnd(face: Face): Boolean = (face.surface as? Plane)?.let { (it.frame.z cross way).length <= angular } == true

    /** Whether [face] is a flat or round wall running along the way. */
    fun isWall(face: Face): Boolean = when (val surface = face.surface) {
        is Plane -> abs(surface.frame.z dot way) <= angular
        is Cylinder -> (surface.frame.z cross way).length <= angular
        else -> false
    }

    /** The least and most heights [face]'s edges reach. */
    fun heights(face: Face): ClosedFloatingPointRange<Double> =
        face.edges.flatMap { it.samples(SIDE_SAMPLES) }.map(::height).let { it.min()..it.max() }

    private fun notAlong(face: Face, why: String): Nothing = fail(FailureKind.INVALID_INPUT, "a face of it $why", faces = listOf(face.name))

    /** What [wall] cuts across the way: a line or a circle; refused where it is no wall along the way. */
    fun traceOf(wall: Face): Traced = when (val surface = wall.surface) {
        is Plane -> if (abs(surface.frame.z dot way) <= angular) {
            val along = way cross surface.frame.z
            Traced.Line(flat(surface.frame.origin), flat(centre + along).let { it * (1.0 / it.length) })
        } else {
            notAlong(wall, "is flat but neither along the way the prism runs nor square to it")
        }
        is Cylinder -> if ((surface.frame.z cross way).length <= angular) {
            Traced.Round(flat(surface.frame.origin), surface.radius)
        } else {
            notAlong(wall, "is round about another way than the prism runs")
        }
        else -> notAlong(wall, "is neither flat nor round")
    }

    /**
     * The piece [wall] stands for at [at] along the way, or all along it where null: what it cuts across, between the
     * edges it runs along the way on there. Where [open], a flat wall may meet fewer than two such edges, as one running
     * out of the solid does.
     */
    fun pieceOf(wall: Face, at: Double? = null, open: Boolean = false): SectionPiece {
        val trace = traceOf(wall)
        val sides = ArrayList<Vec2>()
        wall.edges.forEach { edge ->
            val samples = edge.samples(SIDE_SAMPLES)
            val points = samples.map(::flat)
            val reach = samples.map(::height).let { it.min()..it.max() }
            val side = points.takeIf { all -> all.all { it.distanceTo(all.first()) <= linear } && (at == null || at in reach) }?.first()
            if (side != null && sides.none { it.distanceTo(side) <= linear }) sides += side
        }
        val ends = when {
            // A round wall all the way round, as a hole's, its seam if any on one edge.
            trace is Traced.Round && sides.size <= 1 -> emptyList()
            open && trace is Traced.Line && sides.size <= 2 -> sides
            sides.size != 2 -> notAlong(wall, "meets ${sides.size} edges along the prism, where a wall meets two")
            else -> sides
        }
        val inner = wall.interiorPoints().minByOrNull { p -> at?.let { abs(height(p) - it) } ?: 0.0 }?.let(::flat)
            ?: notAlong(wall, "has no point inside it")
        return SectionPiece(trace, ends, inner, listOf(wall.name))
    }

    companion object {
        const val SIDE_SAMPLES = 4
    }
}

/** [body] read as a prism, or prisms stacked, along [way]. */
private class Along(way: Vec3, private val body: Body, private val linear: Double, private val angular: Double) {
    private val across =
        Across(way, alignedSquareTo(way, body.faces, angular, PREFERRED), (body.bounds.min + body.bounds.max) * HALF, linear, angular)

    /** The prisms from each height an end lies at to the next, refused where there are more than [most]. */
    fun slabs(most: Int): List<PrismSection> {
        val (ends, walls) = body.faces.partition(across::isEnd)
        walls.forEach(across::traceOf)
        val heights = ArrayList<Double>()
        ends.forEach { end ->
            val h = across.height((end.surface as Plane).frame.origin)
            if (heights.none { abs(it - h) <= linear }) heights += h
        }
        heights.sort()
        if (heights.size < 2 || heights.size - 1 > most) {
            fail(
                FailureKind.INVALID_INPUT,
                "its flat ends lie at ${heights.size} heights, where a prism has two",
                faces = ends.map { it.name },
            )
        }
        val reaches = walls.associateWith(across::heights)
        val sections = SectionLoops(linear, angular) { p -> across.point(p, heights.first()) }
        val slabs = heights.zipWithNext { bottom, top ->
            val at = (bottom + top) * HALF
            val passing = walls.filter { at in reaches.getValue(it) }
            Triple(bottom, top, sections.loops(sections.merged(passing.map { across.pieceOf(it, at.takeIf { most > 1 }) })))
        }
        slabs.firstOrNull { it.third.isEmpty() }?.let {
            fail(FailureKind.INVALID_INPUT, "no wall passes between two heights its flat ends lie at", faces = ends.map { it.name })
        }
        // From where the part's own origin lies across it, where that is within the section, as a nut drawn about its
        // centre is; else from the solid's corner least along x and y: either way the section's points read plainly.
        val corners = slabs.flatMap { it.third }.flatMap { corners(it.path) }
        val (low, high) = Vec2(corners.minOf { it.x }, corners.minOf { it.y }) to Vec2(corners.maxOf { it.x }, corners.maxOf { it.y })
        val own = across.flat(Vec3.ZERO)
        val start = own.takeIf { it.x in low.x..high.x && it.y in low.y..high.y } ?: low
        return slabs.map { (bottom, top, loops) ->
            PrismSection(
                across.point(start, bottom),
                across.x,
                across.way,
                top - bottom,
                loops.map { it.path.shifted(start * -1.0) },
                loops.map { it.faces },
            )
        }
    }

    private fun corners(path: ProfileLoop.Path) = listOf(path.start) + path.segments.map(Segment::end)

    private companion object {
        const val HALF = 0.5
        val PREFERRED = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    }
}
