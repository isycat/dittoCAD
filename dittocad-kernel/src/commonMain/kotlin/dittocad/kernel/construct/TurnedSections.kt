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
import dittocad.kernel.topology.Edge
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
 * y its distance from the axis. Turned [angle] radians about the axis, right-handed about it from [across], the loop
 * makes the solid again. [faces] are the faces each piece of the loop stands for, in the loop's order; a piece along
 * the axis stands for none.
 */
class TurnedSection(
    val origin: Vec3,
    val axis: Vec3,
    val across: Vec3,
    val loop: ProfileLoop.Path,
    val faces: List<List<FaceName>>,
    val angle: Double = TWO_PI,
)

/** Candidate face comparisons made when matching faces of a turned section: work, counted and never timed. */
internal object TurnedSectionWork {
    var matchChecks = 0L
}

/** Finds where a solid is a solid of revolution, every face turned about one axis, and its half section. */
object TurnedSections {
    /**
     * [body]'s half section, where every face is a plane square to one axis, or a cylinder, cone, sphere or torus about
     * it, and the faces cut one closed loop in a half plane through it; refused otherwise, naming the face that is not.
     * A solid turned part of a turn has two flat sides more, in two half planes through the axis: its section lies in
     * the side the turn starts from.
     * Each corner of the loop is where the two curves its faces cut meet, so the loop is as exact as the surfaces are;
     * the body's edges only say which faces meet. [tolerance] is widened to how loosely the body's edges lie.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<TurnedSection> = outcomeOf {
        val linear = maxOf(tolerance.linear, body.fit * LOOSENESS)
        val (origin, axis) = axisOf(body)
        val sides = Sides(body, origin, axis, linear)
        val (across, angle) = sides.turn()
        val half = HalfPlane(origin, axis, across, linear, sizeOf(body))
        val loop = half.loopOf(body.faces.filterNot { it in sides.faces }.map { face -> half.pieceOf(face) })
        half.checkVolume(loop, body, angle)
        // From the end of the solid nearest the axis's start, so the section's points read from nothing along it.
        val start = (listOf(loop.path.start) + loop.path.segments.map(Segment::end)).minOf { it.x }
        TurnedSection(origin + axis * start, axis, half.across, loop.path.shifted(Vec2(-start, 0.0)), loop.faces, angle)
    }

    /** The flat sides of [body] turned part of a turn about the axis through [origin] along [axis]: planes through it. */
    private class Sides(private val body: Body, private val origin: Vec3, private val axis: Vec3, private val linear: Double) {
        private val angular = linear / sizeOf(body)

        val faces = body.faces.filter { face ->
            (face.surface as? Plane)?.frame?.let { abs(it.z dot axis) <= angular && abs((origin - it.origin) dot it.z) <= linear } == true
        }

        private fun offAxis(p: Vec3): Vec3 = (p - origin).let { it - axis * (it dot axis) }

        private fun outward(p: Vec3): Vec3 = offAxis(p).normalized()

        /**
         * The half plane the turn starts from and how far it turns: a whole turn from a plain direction where there
         * are no sides, else from the side the solid lies right-handed about the axis from to the other.
         */
        fun turn(): Pair<Vec3, Double> {
            if (faces.isEmpty()) return squareTo(axis) to TWO_PI
            val ways = faces.flatMap {
                it.interiorPoints()
            }.filter { offAxis(it).length > linear }.map(::outward).fold(emptyList<Vec3>()) { kept, way ->
                if (kept.any { (it - way).length <= angular }) kept else kept + way
            }
            val inside = body.faces.filterNot { it in faces }.flatMap { it.interiorPoints() }
                .firstOrNull { offAxis(it).length > linear }
            if (ways.size != 2 || inside == null) {
                fail(
                    FailureKind.INVALID_INPUT,
                    "its flat faces through the axis are not the two sides of one turn",
                    faces = faces.map {
                        it.name
                    },
                )
            }
            val (first, second) = ways
            val angleOf = { way: Vec3 -> atan2(way dot (axis cross first), way dot first).let { if (it < 0) it + TWO_PI else it } }
            val between = angleOf(second)
            return if (angleOf(outward(inside)) < between) first to between else second to TWO_PI - between
        }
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
                made.holdTree.holding(p, linear).sorted().asSequence().map(made.faces::get).firstOrNull {
                    TurnedSectionWork.matchChecks++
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
internal class HalfPlane(val origin: Vec3, val axis: Vec3, val across: Vec3, val linear: Double, size: Double) {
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
        fail(FailureKind.INVALID_INPUT, "a face of it $why", faces = listOf(face.name))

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

    /**
     * The piece [face] stands for: its trace between the rings its edges run round the axis on, or the axis; where one of
     * [rims], edges it meets what is outside its group on, runs round on no ring, the piece runs on without end there.
     */
    fun pieceOf(face: Face, rims: Set<Edge> = emptySet()): SectionPiece {
        val trace = traceOf(face)
        val inner = face.interiorPoints().firstOrNull()?.let(::flat) ?: topOf(trace)
        val rings = face.edges.filter(::isRing).map { flat(it.samples(RING_SAMPLES).first()) }
        val ends = rings.fold(emptyList<Vec2>()) { kept, ring -> if (kept.any { it.distanceTo(ring) <= linear }) kept else kept + ring }
        val open = face.edges.any { it in rims && !isRing(it) }
        val closed = when {
            open && ends.size == 1 -> ends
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

    private fun isRing(edge: Edge): Boolean =
        edge.samples(RING_SAMPLES).map(::flat).let { all -> all.all { it.distanceTo(all.first()) <= linear } }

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

    /**
     * The loop a piece turned about the axis standing out of a solid adds, [faces]' pieces running from a point on the
     * axis to the ring its foot stands on: closed square to the axis there, on the face it stands on, and along the axis.
     * A pin standing on a face not square to its axis, as on a shaft's side, meets it on no ring: its wall, running along
     * the axis, is carried on to [footAt] along it, inside what it stands on, and closed there.
     */
    fun footLoopOf(faces: List<SectionPiece>, footAt: Double? = null): SectionLoop {
        val merged = sections.merged(faces)
        val open = merged.indices.filter { merged[it].ends.size == 1 }
        val pieces = if (footAt != null && open.size == 1) {
            merged.mapIndexed { i, piece -> if (i == open.single()) carriedTo(piece, footAt) else piece }
        } else {
            merged
        }
        val (tips, feet) = sections.corners(pieces).filter { it.second.size == 1 }.partition { it.first.y <= linear }
        if (tips.size != 1 || feet.size != 1 || pieces.any { it.ends.size == 1 }) {
            fail(
                FailureKind.INVALID_INPUT,
                "a piece turned about an axis standing out of it does not run from the axis to one ring at its foot",
            )
        }
        val (tip, foot) = tips.single().first to feet.single().first
        val under = Vec2(foot.x, 0.0)
        val closing = listOf(
            SectionPiece(Traced.Line(under, Vec2(0.0, 1.0)), listOf(under, foot), (under + foot) * HALF, emptyList()),
            SectionPiece(alongTheAxis, listOf(tip, under), (tip + under) * HALF, emptyList()),
        )
        return sections.loops(pieces + closing).singleOrNull() ?: fail(
            FailureKind.INVALID_INPUT,
            "a piece turned about an axis standing out of it does not close into one loop",
        )
    }

    /** [piece], a wall that runs on past its one end, carried along its line to [x] along the axis. */
    private fun carriedTo(piece: SectionPiece, x: Double): SectionPiece {
        val line = (piece.trace as? Traced.Line)?.takeIf { abs(it.direction.x) > angular } ?: fail(
            FailureKind.INVALID_INPUT,
            "a piece turned about an axis standing out of it meets it on a face not square to that axis, and its wall " +
                "there does not run along the axis",
            faces = piece.faces,
        )
        val foot = line.point + line.direction * ((x - line.point.x) / line.direction.x)
        return SectionPiece(piece.trace, piece.ends + foot, (piece.ends.single() + foot) * HALF, piece.faces)
    }

    /**
     * The loop a cut turned about the axis takes away, [faces]' pieces running from a point on the axis out to one rim
     * on the solid's outside: carried on from the rim along the axis to [beyond], past the solid on the rim's side
     * ([beyond] gives the far end each way), down to the axis there and back along it.
     */
    fun runOutLoopOf(faces: List<SectionPiece>, beyond: (Double) -> Double, past: Double): SectionLoop {
        val pieces = sections.merged(faces)
        val loose = sections.corners(pieces).filter { it.second.size == 1 }
        val (tips, rims) = loose.partition { it.first.y <= linear }
        val open = pieces.indices.filter { pieces[it].ends.size == 1 }
        if (tips.isEmpty()) return ringLoopOf(pieces, rims.map { it.first }, open.size, beyond, past)
        if (tips.size != 1 || rims.size + open.size != 1) {
            fail(FailureKind.INVALID_INPUT, "a cut turned about an axis in it runs from the axis out of the solid more than once, or never")
        }
        val rim = open.singleOrNull()?.let { at -> at to null } ?: (rims.single().second.single() to rims.single().first)
        val (piece, corner) = pieces[rim.first] to rim.second
        val along = (piece.trace as? Traced.Line)?.takeIf { abs(it.direction.y) <= angular }
        val from = corner ?: along?.nearest(piece.inner) ?: fail(
            FailureKind.INVALID_INPUT,
            "a cut turned about an axis in it runs out of the solid on a face not round about it",
            faces = piece.faces,
        )
        val far = beyond(if (corner != null) from.x - piece.inner.x else piece.inner.x - piece.ends.single().x)
        val out = Vec2(far, from.y)
        // A wall along the axis runs on itself to beyond; any other face's rim is carried on by a line along the axis.
        val carried = when {
            along != null -> {
                val ends = piece.ends.filter { corner == null || it.distanceTo(corner) > linear } + out
                pieces.mapIndexed { i, one -> if (i == rim.first) SectionPiece(one.trace, ends, one.inner, one.faces) else one }
            }
            else -> pieces + SectionPiece(Traced.Line(from, Vec2(1.0, 0.0)), listOf(from, out), (from + out) * HALF, emptyList())
        }
        val axisEnd = Vec2(far, 0.0)
        val tip = tips.single().first
        val closing = listOf(
            SectionPiece(Traced.Line(axisEnd, Vec2(0.0, 1.0)), listOf(axisEnd, out), (axisEnd + out) * HALF, emptyList()),
            SectionPiece(alongTheAxis, listOf(tip, axisEnd), (tip + axisEnd) * HALF, emptyList()),
        )
        return sections.loops(carried + closing).singleOrNull() ?: fail(
            FailureKind.INVALID_INPUT,
            "a cut turned about an axis in it does not close into one loop",
        )
    }

    /**
     * The loop a cut turned about the axis takes away that reaches it nowhere, as a chamfer round a hexagon's corners
     * does: its one piece, a cone's line, from its one rim of [rims] on a face square to the axis out through the solid's side to
     * [past] from the axis, closed along the axis to [beyond] on the rim's side and back to the rim, what lies beyond the
     * line from the axis taken away.
     */
    private fun ringLoopOf(pieces: List<SectionPiece>, rims: List<Vec2>, open: Int, beyond: (Double) -> Double, past: Double): SectionLoop {
        val piece = pieces.singleOrNull()?.takeIf { rims.size == 1 && open == 1 } ?: fail(
            FailureKind.INVALID_INPUT,
            "a cut turned about an axis in it runs from the axis out of the solid more than once, or never",
        )
        val corner = rims.single()
        val line = (piece.trace as? Traced.Line)?.takeIf { abs(it.direction.y) > angular }
        val out = line?.let { it.point + it.direction * ((past - it.point.y) / it.direction.y) }
        val far = beyond(corner.x - piece.inner.x)
        // The line runs out from the rim past the faces' own points, away from the end it is carried on to.
        val outward = out != null && ((out - corner) dot (piece.inner - corner)) > 0.0 && (out.x - corner.x) * (far - corner.x) <= 0.0
        if (line == null || out == null || !outward) {
            fail(
                FailureKind.INVALID_INPUT,
                "a cut turned about an axis in it runs out of the solid on a face not round about it",
                faces = piece.faces,
            )
        }
        val (top, side) = Vec2(far, past) to Vec2(far, corner.y)
        val closing = listOf(
            SectionPiece(line, listOf(corner, out), piece.inner, piece.faces),
            SectionPiece(Traced.Line(out, Vec2(1.0, 0.0)), listOf(out, top), (out + top) * HALF, emptyList()),
            SectionPiece(Traced.Line(top, Vec2(0.0, 1.0)), listOf(top, side), (top + side) * HALF, emptyList()),
            SectionPiece(Traced.Line(side, Vec2(1.0, 0.0)), listOf(side, corner), (side + corner) * HALF, emptyList()),
        )
        return sections.loops(closing).single()
    }

    /** Refuses [found] where turned [angle] it makes a solid of another volume than [body]'s: faces of it the edges miss. */
    fun checkVolume(found: SectionLoop, body: Body, angle: Double = TWO_PI) {
        val turned = angle * abs(moment(found.path))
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
