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

/** Finds where a solid is a prism: walls all along one way, a flat bottom and top square to it. */
object PrismSections {
    /**
     * [body]'s section, where along one way every face is a flat or round wall running along it, or a flat end square to
     * it at one of two heights; refused otherwise. The way tried first is a round wall's axis, then each flat face's
     * normal. Each corner is where the two walls meeting there cross, so the section is as exact as the surfaces are.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<PrismSection> {
        val linear = maxOf(tolerance.linear, body.fit * TurnedSections.LOOSENESS)
        val angular = linear / sizeOf(body)
        val ways =
            body.faces.mapNotNull { (it.surface as? Cylinder)?.frame?.z } + body.faces.mapNotNull { (it.surface as? Plane)?.frame?.z }
        val distinct = ways.fold(emptyList<Vec3>()) { kept, way -> if (kept.any { (it cross way).length <= angular }) kept else kept + way }
        val tried = distinct.asSequence().map { way -> outcomeOf { Along(way.normalized(), body, linear, angular).section() } }
        return tried.firstOrNull { it is Outcome.Done } ?: tried.firstOrNull() ?: outcomeOf {
            fail(FailureKind.INVALID_INPUT, "it has no flat or round face to run along", faces = body.faces.map { it.name })
        }
    }
}

/** [body] read as a prism along [way]. */
private class Along(private val way: Vec3, private val body: Body, private val linear: Double, private val angular: Double) {
    private val x = squareTo(way, listOf(Vec3.X, Vec3.Y, Vec3.Z))
    private val y = way cross x
    private val centre = (body.bounds.min + body.bounds.max) * HALF

    private fun flat(p: Vec3): Vec2 = (p - centre).let { Vec2(it dot x, it dot y) }

    private fun height(p: Vec3): Double = (p - centre) dot way

    private fun notAlong(face: Face, why: String): Nothing =
        fail(FailureKind.INVALID_INPUT, "face ${face.name.value} $why", faces = listOf(face.name))

    fun section(): PrismSection {
        val (ends, walls) = body.faces.partition { face ->
            (face.surface as? Plane)?.let { (it.frame.z cross way).length <= angular } ==
                true
        }
        val pieces = walls.map(::pieceOf)
        val heights = ends.map { height((it.surface as Plane).frame.origin) }
            .fold(emptyList<Double>()) { kept, h -> if (kept.any { abs(it - h) <= linear }) kept else kept + h }
            .sorted()
        if (heights.size != 2) {
            fail(
                FailureKind.INVALID_INPUT,
                "its flat ends lie at ${heights.size} heights, where a prism has two",
                faces = ends.map {
                    it.name
                },
            )
        }
        val (bottom, top) = heights
        val sections = SectionLoops(linear, angular) { p -> centre + x * p.x + y * p.y + way * bottom }
        val loops = sections.loops(sections.merged(pieces))
        // From the solid's corner least along x and y, so the section's points read plainly.
        val start = Vec2(loops.minOf { corners(it.path).minOf { p -> p.x } }, loops.minOf { corners(it.path).minOf { p -> p.y } })
        return PrismSection(
            centre + x * start.x + y * start.y + way * bottom,
            x,
            way,
            top - bottom,
            loops.map { it.path.shifted(start * -1.0) },
            loops.map { it.faces },
        )
    }

    private fun corners(path: ProfileLoop.Path) = listOf(path.start) + path.segments.map(Segment::end)

    /** The piece [wall] stands for: what it cuts across the prism, between the edges it runs along the prism on. */
    private fun pieceOf(wall: Face): SectionPiece {
        val trace = when (val surface = wall.surface) {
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
        val sides = wall.edges.mapNotNull { edge ->
            val points = edge.samples(SIDE_SAMPLES).map(::flat)
            points.takeIf { all -> all.all { it.distanceTo(all.first()) <= linear } }?.first()
        }.fold(emptyList<Vec2>()) { kept, side -> if (kept.any { it.distanceTo(side) <= linear }) kept else kept + side }
        val ends = when {
            // A round wall all the way round, as a hole's, its seam if any on one edge.
            trace is Traced.Round && sides.size <= 1 -> emptyList()
            sides.size != 2 -> notAlong(wall, "meets ${sides.size} edges along the prism, where a wall meets two")
            else -> sides
        }
        val inner = wall.interiorPoints().firstOrNull()?.let(::flat) ?: notAlong(wall, "has no point inside it")
        return SectionPiece(trace, ends, inner, listOf(wall.name))
    }

    private companion object {
        const val SIDE_SAMPLES = 4
        const val HALF = 0.5
    }
}
