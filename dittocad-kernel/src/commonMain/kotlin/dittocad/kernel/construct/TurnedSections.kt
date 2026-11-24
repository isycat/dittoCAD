package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.isWhole
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A solid of revolution's half section: the axis through [origin] along [axis], and the one closed [loop] the solid's
 * faces cut in the half plane [across] and [axis] span, each point's x its distance along the axis from [origin] and its
 * y its distance from the axis. Turned a whole turn about the axis, the loop makes the solid again. [faces] are the
 * faces each piece of the loop stands for, in the loop's order; a piece along the axis stands for none.
 */
class TurnedSection(val origin: Vec3, val axis: Vec3, val across: Vec3, val loop: ProfileLoop.Path, val faces: List<List<FaceName>>)

/** Finds where a solid is a solid of revolution, every face turned about one axis, and its half section. */
object TurnedSections {
    /**
     * [body]'s half section, where every face is a plane square to one axis, or a cylinder, cone, sphere or torus about
     * it, and the faces cut one closed loop in a half plane through it; refused otherwise, naming the face that is not.
     * Each corner of the loop is where the two curves its faces cut meet, so the loop is as exact as the surfaces are;
     * the body's edges only say which faces meet. [tolerance] is widened to how loosely the body's edges lie.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<TurnedSection> = outcomeOf {
        val linear = maxOf(tolerance.linear, body.fit * LOOSENESS)
        val (origin, axis) = axisOf(body)
        val half = HalfPlane(origin, axis, squareTo(axis), linear, sizeOf(body))
        val loop = half.loopOf(body.faces.map { face -> half.pieceOf(face) })
        half.checkVolume(loop, body)
        // From the end of the solid nearest the axis's start, so the section's points read from nothing along it.
        val start = (listOf(loop.path.start) + loop.path.segments.map(Segment::end)).minOf { it.x }
        TurnedSection(origin + axis * start, axis, half.across, loop.path.shifted(Vec2(-start, 0.0)), loop.faces)
    }

    /**
     * For each face of [read], the face of [made] that lies where it does: on the same surface, holding a point inside
     * it, within [linear]; null for a face no face of [made] lies on. A solid made again from what was found of
     * [read] reproduces it where every face has one, and [made] has as many.
     */
    fun matched(read: Body, made: Body, linear: Double): Map<FaceName, FaceName?> {
        val tolerance = Tolerance(linear = linear, angular = linear / sizeOf(read))
        return read.faces.associate { face ->
            val inside = face.interiorPoints().firstOrNull()
            face.name to inside?.let { p ->
                made.faces.firstOrNull {
                    it.surface.coincidesWith(face.surface, tolerance, p) &&
                        it.locate(p, tolerance) != Containment.OUTSIDE
                }
            }?.name
        }
    }

    /** The axis the faces turn about: the first round face's, else through a ball's centre square to a flat face. */
    private fun axisOf(body: Body): Pair<Vec3, Vec3> {
        val turned = body.faces.firstNotNullOfOrNull { face ->
            when (val surface = face.surface) {
                is Cylinder -> surface.frame.origin to surface.frame.z
                is Cone -> surface.frame.origin to surface.frame.z
                is Torus -> surface.frame.origin to surface.frame.z
                else -> null
            }
        }
        val ball = body.faces.firstNotNullOfOrNull { it.surface as? Sphere }
        val flat = body.faces.firstNotNullOfOrNull { it.surface as? Plane }
        return turned ?: ball?.let { it.frame.origin to (flat?.frame?.z ?: it.frame.z) } ?: fail(
            FailureKind.INVALID_INPUT,
            "it has no round face, so it turns about no axis",
            faces = body.faces.map { it.name },
        )
    }

    /** How many times its edges' looseness a solid's corners may lie off the curves its faces cut. */
    internal const val LOOSENESS = 4.0
}

/** How big [body] is, at least a millimetre: what an angle is measured against to say how far it moves a point. */
internal fun sizeOf(body: Body): Double = maxOf((body.bounds.max - body.bounds.min).length, 1.0)

internal fun ProfileLoop.Path.shifted(by: Vec2) = ProfileLoop.Path(
    start + by,
    segments.map { segment ->
        when (segment) {
            is Segment.LineTo -> Segment.LineTo(segment.end + by)
            is Segment.ArcTo -> Segment.ArcTo(segment.end + by, segment.centre + by, segment.counterclockwise)
            is Segment.CurveTo -> segment
        }
    },
)

/**
 * The half plane through the axis at [origin] along [axis] that [across] points into, where points are read as their
 * distance along the axis and from it; [linear] is how near two points are one, [size] how big the solid is.
 */
private class HalfPlane(val origin: Vec3, val axis: Vec3, val across: Vec3, val linear: Double, size: Double) {
    private val angular = linear / size

    private val sections = SectionLoops(linear, angular) { p -> origin + axis * p.x + across * p.y }

    private val alongTheAxis = Traced.Line(Vec2(0.0, 0.0), Vec2(1.0, 0.0))

    fun flat(p: Vec3): Vec2 {
        val offset = p - origin
        val along = offset dot axis
        return Vec2(along, (offset - axis * along).length)
    }

    private fun along(p: Vec3): Double = (p - origin) dot axis

    private fun parallel(z: Vec3): Boolean = (z cross axis).length <= angular

    private fun onAxis(p: Vec3): Boolean = flat(p).y <= linear

    private fun notTurned(face: Face, why: String): Nothing =
        fail(FailureKind.INVALID_INPUT, "face ${face.name.value} $why", faces = listOf(face.name))

    /** What [face] cuts, refused where it does not turn about the axis. */
    private fun traceOf(face: Face): Traced = when (val surface = face.surface) {
        is Plane -> if (parallel(surface.frame.z)) {
            Traced.Line(Vec2(along(surface.frame.origin), 0.0), Vec2(0.0, 1.0))
        } else {
            notTurned(face, "is flat but not square to the axis")
        }
        is Cylinder -> roundOn(face, surface.frame.z, surface.frame.origin) {
            Traced.Line(Vec2(along(surface.frame.origin), surface.radius), Vec2(1.0, 0.0))
        }
        is Cone -> roundOn(face, surface.frame.z, surface.frame.origin) {
            val sense = if ((surface.frame.z dot axis) > 0.0) 1.0 else -1.0
            val direction = Vec2(sense, surface.slope)
            Traced.Line(Vec2(along(surface.frame.origin), surface.radius), direction * (1.0 / direction.length))
        }
        is Torus -> roundOn(face, surface.frame.z, surface.frame.origin) {
            Traced.Round(Vec2(along(surface.frame.origin), surface.major), surface.minor)
        }
        is Sphere -> if (onAxis(surface.frame.origin)) {
            Traced.Round(Vec2(along(surface.frame.origin), 0.0), surface.radius)
        } else {
            notTurned(face, "is part of a ball whose centre is off the axis")
        }
        else -> notTurned(face, "is not flat, round, conical, a ball or a ring")
    }

    private fun roundOn(face: Face, z: Vec3, at: Vec3, trace: () -> Traced): Traced =
        if (parallel(z) && onAxis(at)) trace() else notTurned(face, "turns about another axis")

    /** The piece [face] stands for: its trace between the rings its edges run round the axis on, or the axis. */
    fun pieceOf(face: Face): SectionPiece {
        val trace = traceOf(face)
        val inner = face.interiorPoints().firstOrNull()?.let(::flat) ?: topOf(trace)
        val rings = face.edges.mapNotNull { edge ->
            val points = edge.samples(RING_SAMPLES).map(::flat)
            points.takeIf { all -> all.all { it.distanceTo(all.first()) <= linear } }?.first()
        }
        val ends = rings.fold(emptyList<Vec2>()) { kept, ring -> if (kept.any { it.distanceTo(ring) <= linear }) kept else kept + ring }
        val closed = when {
            ends.size == 1 -> ends + axisEnd(face, trace, ends.single(), inner)
            ends.size > 2 -> notTurned(face, "meets more than two rings about the axis")
            ends.isEmpty() && !face.isWhole -> notTurned(face, "runs round the axis on no ring")
            // A whole ball reaches the axis at its poles.
            ends.isEmpty() && trace is Traced.Round && trace.centre.y <= linear ->
                crossings(trace, alongTheAxis).sortedBy { it.x }
            else -> ends
        }
        return SectionPiece(trace, closed, inner, listOf(face.name))
    }

    /** The top of a trace: a point inside a whole ball's or ring's half section. */
    private fun topOf(trace: Traced): Vec2 = when (trace) {
        is Traced.Round -> trace.centre + Vec2(0.0, trace.radius)
        is Traced.Line -> trace.point
    }

    /** Where a face that runs round the axis on one ring, [ring], closes to a point on the axis: towards [inner]. */
    private fun axisEnd(face: Face, trace: Traced, ring: Vec2, inner: Vec2): Vec2 =
        crossings(trace, alongTheAxis).filter { it.distanceTo(ring) > linear }.minByOrNull { it.distanceTo(inner) }
            ?: notTurned(face, "runs round the axis on one ring and never reaches the axis")

    /**
     * The one closed loop [faces]' pieces make, the ends on the axis that no second piece meets joined in pairs along
     * it, in order along it.
     */
    fun loopOf(faces: List<SectionPiece>): SectionLoop {
        val pieces = sections.merged(faces)
        val onAxis = sections.corners(pieces).filter { (at, meeting) ->
            meeting.size == 1 && at.y <= linear
        }.map { it.first }.sortedBy { it.x }
        if (onAxis.size % 2 == 1) fail(FailureKind.INVALID_INPUT, "its faces reach the axis at an odd number of points")
        val axisLines = onAxis.chunked(2) { (a, b) -> SectionPiece(alongTheAxis, listOf(a, b), (a + b) * HALF, emptyList()) }
        return sections.loops(pieces + axisLines).singleOrNull() ?: fail(
            FailureKind.INVALID_INPUT,
            "its faces cut more than one loop through the axis: it is hollow inside, or more than one solid",
            faces = pieces.flatMap { it.faces },
        )
    }

    /** Refuses [found] where it turned makes a solid of another volume than [body]'s: faces of it the edges miss. */
    fun checkVolume(found: SectionLoop, body: Body) {
        val turned = TWO_PI * abs(moment(found.path))
        val volume = body.properties.volume
        if (abs(turned - volume) > VOLUME_SHARE * volume + linear * body.properties.area) {
            fail(
                FailureKind.INVALID_INPUT,
                "its faces turned about the axis make another volume than its own, so a face of it does not run all the way round",
                faces = body.faces.map { it.name },
            )
        }
    }

    /** The integral of the distance from the axis over the area [path] bounds, signed by its turning (Green's theorem). */
    private fun moment(path: ProfileLoop.Path): Double =
        (listOf(path.start) + path.segments.map(Segment::end)).zip(path.segments).sumOf { (from, segment) ->
            when (segment) {
                is Segment.LineTo -> lineMoment(from, segment.end)
                is Segment.ArcTo -> arcMoment(segment, from)
                is Segment.CurveTo -> error("a turned section holds no B-spline")
            }
        }

    // The integral of -y²/2 along x over the line, exactly: a cubic in its parameter.
    private fun lineMoment(from: Vec2, to: Vec2): Double = -(to.x - from.x) * (from.y * from.y + from.y * to.y + to.y * to.y) / LINE_MOMENT

    private fun arcMoment(arc: Segment.ArcTo, from: Vec2): Double {
        val (c, r) = arc.centre to arc.centre.distanceTo(from)
        val start = atan2(from.y - c.y, from.x - c.x)
        val sweep = wrapped(atan2(arc.end.y - c.y, arc.end.x - c.x) - start, 0.0, TWO_PI).let { if (it == 0.0) TWO_PI else it }
        val end = if (arc.counterclockwise) start + sweep else start - (TWO_PI - sweep).let { if (it == 0.0) TWO_PI else it }
        val f = { t: Double ->
            c.y * c.y * -cos(t) + 2 * c.y * r * (t / 2 - sin(2 * t) / 4) +
                r * r * (-cos(t) + cos(t).let { it * it * it } / 3)
        }
        return r / 2 * (f(end) - f(start))
    }

    companion object {
        private const val RING_SAMPLES = 8
        private const val VOLUME_SHARE = 1e-6
        private const val LINE_MOMENT = 6.0
        private const val HALF = 0.5
    }
}
