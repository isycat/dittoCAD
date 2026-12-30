package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** One piece of a sweep's path, ending at [end]; it starts where the previous piece ended. */
sealed interface PathPiece {
    val end: Vec3

    data class LineTo(override val end: Vec3) : PathPiece

    /** A circular arc round [centre], turning right-handed about [axis]: a whole circle when it ends where it starts. */
    data class ArcTo(override val end: Vec3, val centre: Vec3, val axis: Vec3) : PathPiece
}

/** The path a profile is swept along: lines and circular arcs from [start], each leaving as the last arrived. */
data class SweepPath(val start: Vec3, val pieces: List<PathPiece>) {
    init {
        require(pieces.isNotEmpty()) { "a sweep's path needs at least one piece" }
    }

    val isFinite: Boolean
        get() = start.isFinite && pieces.all { it.end.isFinite && (it !is PathPiece.ArcTo || (it.centre.isFinite && it.axis.isFinite)) }

    /** Where piece [index] starts: the path's start for the first, the previous piece's end otherwise. */
    private fun startAt(index: Int): Vec3 = if (index == 0) start else pieces[index - 1].end

    /** How far round its axis an arc from [from] turns: a whole turn where it ends where it starts. */
    private fun turnOf(arc: PathPiece.ArcTo, from: Vec3): Double {
        val (out, reach) = (from - arc.centre) to (arc.end - arc.centre)
        val turn = wrapped(atan2((out cross reach) dot arc.axis.normalized(), out dot reach), 0.0, TWO_PI)
        return if (turn * out.length <= Tolerance.DEFAULT.linear) TWO_PI else turn
    }

    private fun lengthOf(piece: PathPiece, from: Vec3): Double = when (piece) {
        is PathPiece.LineTo -> from.distanceTo(piece.end)
        is PathPiece.ArcTo -> (from - piece.centre).length * turnOf(piece, from)
    }

    /** The path's length along its lines and round its arcs. */
    val length: Double
        get() {
            var total = 0.0
            for (i in pieces.indices) total += lengthOf(pieces[i], startAt(i))
            return total
        }

    fun reversed(): SweepPath = SweepPath(
        pieces.last().end,
        List(pieces.size) { k ->
            val i = pieces.lastIndex - k
            val from = startAt(i)
            when (val piece = pieces[i]) {
                is PathPiece.LineTo -> PathPiece.LineTo(from)
                is PathPiece.ArcTo -> piece.copy(end = from, axis = -piece.axis)
            }
        },
    )

    /** Moves from the start at increasing distances, turning through each bend and corner where requested. */
    fun motions(distances: List<Double>, follows: Boolean): List<Transform> {
        val lengths = DoubleArray(pieces.size) { i -> lengthOf(pieces[i], startAt(i)) }
        val ends = DoubleArray(pieces.size + 1)
        for (i in pieces.indices) ends[i + 1] = ends[i] + lengths[i]
        var index = 0
        var rotation = Transform.IDENTITY
        return distances.map { distance ->
            while (index < pieces.lastIndex && distance > ends[index + 1]) {
                if (follows) {
                    val piece = pieces[index]
                    val startOf = startAt(index)
                    val incoming = piece.tangent(startOf, piece.end)
                    val outgoing = pieces[index + 1].tangent(piece.end, piece.end)
                    val corner = incoming cross outgoing
                    val bend = piece.turn(lengths[index], startOf) after rotation
                    rotation = if (corner.length == 0.0) {
                        bend
                    } else {
                        Transform.rotation(corner.normalized(), atan2(corner.length, incoming dot outgoing)) after bend
                    }
                }
                index++
            }
            val piece = pieces[index]
            val startOfPiece = startAt(index)
            val along = (distance - ends[index]).coerceIn(0.0, lengths[index])
            val turn = piece.turn(along, startOfPiece)
            val point = when (piece) {
                is PathPiece.LineTo -> startOfPiece + (piece.end - startOfPiece).normalized() * along
                is PathPiece.ArcTo -> piece.centre + turn.direction(startOfPiece - piece.centre)
            }
            val move = Transform.translation(point - start)
            if (follows) Transform.translation(point) after turn after rotation after Transform.translation(-start) else move
        }
    }

    private fun PathPiece.turn(distance: Double, from: Vec3) = when (this) {
        is PathPiece.LineTo -> Transform.IDENTITY
        is PathPiece.ArcTo -> Transform.rotation(axis.normalized(), distance / from.distanceTo(centre))
    }

    private fun PathPiece.tangent(from: Vec3, at: Vec3) = when (this) {
        is PathPiece.LineTo -> (end - from).normalized()
        is PathPiece.ArcTo -> (axis cross (at - centre)).normalized()
    }

    /**
     * The path from its start for [portion] of its length, 1 the whole of it: the pieces that fit whole, and the piece
     * the portion ends on cut there, a line shortened and an arc turned less far. A portion of 1 or more is the path itself.
     */
    fun upTo(portion: Double): SweepPath {
        if (portion >= 1.0) return this
        val lengths = DoubleArray(pieces.size) { i -> lengthOf(pieces[i], startAt(i)) }
        var total = 0.0
        for (len in lengths) total += len
        val reach = total * portion
        var acc = 0.0
        var last = pieces.lastIndex
        var beforeLast = 0.0
        for (i in pieces.indices) {
            if (acc + lengths[i] >= reach) {
                last = i
                beforeLast = acc
                break
            }
            acc += lengths[i]
            beforeLast = acc
        }
        val part = if (lengths[last] > 0.0) ((reach - beforeLast) / lengths[last]).coerceIn(0.0, 1.0) else 1.0
        val from = startAt(last)
        val cut = when (val piece = pieces[last]) {
            is PathPiece.LineTo -> PathPiece.LineTo(from + (piece.end - from) * part)
            is PathPiece.ArcTo -> {
                val turned = Transform.rotation(piece.axis.normalized(), turnOf(piece, from) * part, piece.centre).point(from)
                piece.copy(end = turned)
            }
        }
        return SweepPath(start, pieces.take(last) + cut)
    }
}

/** One stretch of a sweep, along which every point of the profile runs one curve and every piece of it one surface. */
internal sealed interface Leg {
    /** The motion that carries the profile from where it is drawn to where the leg starts. */
    val before: Transform

    /** The motion that carries the profile from where it is drawn to [part] of the way along the leg. */
    fun motion(part: Double): Transform

    /** The edge a point of the profile runs along the leg, from [start] to [end], which a mitre may have moved along it. */
    fun rail(start: Vertex, end: Vertex, tolerance: Tolerance): Edge

    /** The surface [piece] sweeps along the leg from [section], the profile's frame where the leg starts; null where it sweeps nothing. */
    fun surfaceOf(piece: ProfilePiece, section: Frame, tolerance: Tolerance): Surface?

    /** Whether [p] stays where it is along the whole leg, as a point on a bend's axis does. */
    fun holds(p: Vec3, tolerance: Tolerance): Boolean

    /** Where [piece], drawn in [section], is split before it is carried along the leg, in the profile's own coordinates. */
    fun splits(piece: ProfilePiece, section: Frame, tolerance: Tolerance): List<Vec2>
}

/** Where [p], drawn in the frame's xy plane, lies. */
internal fun Frame.place(p: Vec2): Vec3 = toWorld(Vec3(p.x, p.y, 0.0))

/** A leg straight along [offset]: a line sweeps a plane, an arc a cylinder. */
internal class Straight(override val before: Transform, private val offset: Vec3) : Leg {
    override fun motion(part: Double): Transform = Transform.translation(offset * part) after before

    override fun rail(start: Vertex, end: Vertex, tolerance: Tolerance): Edge {
        val along = offset.normalized()
        val length = (end.position - start.position) dot along
        if (length <= tolerance.linear) {
            fail(
                FailureKind.INVALID_INPUT,
                "a line of a sweep's path is too short for the corners at its ends to clear its profile",
                listOf(start.position),
                remedy = "use a longer line, or a narrower profile",
            )
        }
        return Edge(Line(start.position, along), 0.0, length, start, end)
    }

    override fun surfaceOf(piece: ProfilePiece, section: Frame, tolerance: Tolerance): Surface {
        val centre = piece.centre
        val curve = piece.curve
        val square = (offset.normalized() cross section.z).length <= tolerance.angular
        return if (curve != null || (centre != null && !square)) {
            // Ruled along the leg: along the piece in u, along the leg in v; an arc carried aslant sweeps no cylinder.
            val placed = piece.across(section)
            BSplineSurface(
                placed.degree,
                1,
                placed.knots,
                listOf(0.0, 0.0, 1.0, 1.0),
                placed.points.map { listOf(it, it + offset) },
                placed.weights?.map { listOf(it, it) },
            )
        } else if (centre == null) {
            Plane(Frame.fromZ(section.place(piece.from), offset cross (section.place(piece.to) - section.place(piece.from)), offset))
        } else {
            Cylinder(section.copy(origin = section.place(centre)), centre.distanceTo(piece.from))
        }
    }

    override fun holds(p: Vec3, tolerance: Tolerance): Boolean = false

    override fun splits(piece: ProfilePiece, section: Frame, tolerance: Tolerance): List<Vec2> = emptyList()
}

/**
 * A leg turning [angle] right-handed about [axis] through [centre], the path starting along [radial] from the centre:
 * each piece sweeps a surface of revolution ([Turning]). [mirrored] is whether the profile, seen with its distance from
 * the axis to the right and the axis up, is the mirror image of how it is drawn. A bend as tight as its profile is wide
 * has the profile reach its axis: what lies on the axis stays where it is, and the solid closes to it.
 */
internal class Bend(
    override val before: Transform,
    private val centre: Vec3,
    private val axis: Vec3,
    private val radial: Vec3,
    private val angle: Double,
    private val mirrored: Boolean,
) : Leg {
    override fun motion(part: Double): Transform = Transform.rotation(axis, angle * part, centre) after before

    override fun rail(start: Vertex, end: Vertex, tolerance: Tolerance): Edge {
        val hub = centre + axis * ((start.position - centre) dot axis)
        val out = start.position - hub
        return Edge(Circle(Frame.fromZ(hub, axis, out), out.length), 0.0, angle, start, end)
    }

    override fun surfaceOf(piece: ProfilePiece, section: Frame, tolerance: Tolerance): Surface? {
        val turned = turned(piece, section)
        requireClear(turned, section.place(piece.from), tolerance)
        return turning(tolerance).surfaceOf(turned)
    }

    override fun holds(p: Vec3, tolerance: Tolerance): Boolean = ((p - centre) cross axis).length <= tolerance.linear

    override fun splits(piece: ProfilePiece, section: Frame, tolerance: Tolerance): List<Vec2> =
        turning(tolerance).splits(turned(piece, section)).map { at ->
            section.toLocal(centre + radial * at.x + axis * at.y).let { Vec2(it.x, it.y) }
        }

    private fun turning(tolerance: Tolerance) = Turning({ height -> Frame.fromZ(centre + axis * height, axis, radial) }, tolerance)

    /** [piece], drawn in [section], as the bend turns it: by its distance from the axis and its height along it. */
    private fun turned(piece: ProfilePiece, section: Frame): ProfilePiece {
        val local = { p: Vec2 -> (section.place(p) - centre).let { Vec2(it dot radial, it dot axis) } }
        return ProfilePiece(
            local(piece.from),
            local(piece.to),
            piece.centre?.let(local),
            piece.counterclockwise != mirrored,
            piece.name,
            piece.materialLeft,
            piece.curve?.let { curve -> curveEdge(curve) { p -> local(p).let { Vec3(it.x, it.y, 0.0) } } },
        )
    }

    /** The profile does not reach across the bend's axis, and no arc of it lies on a circle that does. */
    private fun requireClear(turned: ProfilePiece, at: Vec3, tolerance: Tolerance) {
        if (turned.leastX < -tolerance.linear) {
            fail(
                FailureKind.INVALID_INPUT,
                "a sweep's path bends more tightly than its profile is wide, so the solid would pass through itself",
                listOf(at),
                remedy = "use a wider bend, or a profile that keeps outside the bend's centre",
            )
        }
        val arcCentre = turned.centre ?: return
        if (abs(arcCentre.x) > tolerance.linear && arcCentre.x - arcCentre.distanceTo(turned.from) < -tolerance.linear) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a sweep round a bend that lies within the circle of an arc of its profile is not built yet: " +
                    "the arc sweeps a torus that passes through itself",
                listOf(at),
            )
        }
    }
}

/**
 * The plane a corner of the path is cut by, through the corner at [point], square to [normal], which halves the corner:
 * the legs either side end on it, each the mirror image of the other in it.
 */
internal class Mitre(private val point: Vec3, private val normal: Vec3) {
    /** Where the line through [p] along [along] meets the plane. */
    fun onto(p: Vec3, along: Vec3): Vec3 = p + along * (((point - p) dot normal) / (along dot normal))

    /** How much longer a length square to both [along] and the corner's axis is, run out along [along] onto the plane. */
    fun stretch(along: Vec3): Double = 1.0 / abs(along dot normal)

    /** The direction that lies in the plane and square to [along]: the corner's axis. */
    fun axis(along: Vec3): Vec3 = (along cross normal).normalized()
}

/**
 * A path as the legs a profile is carried along: whether it closes, whether it leaves to the side the profile's normal
 * points, the mitre at the start of each leg that leaves a corner, and the motion that carries the profile once along
 * the whole of it.
 */
internal class Course(val legs: List<Leg>, val closed: Boolean, val ahead: Boolean, val mitres: Map<Int, Mitre>, val whole: Transform)

/**
 * Reads [path] as legs for a profile drawn in [frame]'s xy plane. The path starts on that plane and square to it, to
 * either side. Where a piece leaves as the last arrived, its leg follows the profile's own heading, which keeps it
 * within the linear tolerance of the piece it is read from. Where a line leaves a line another way, the corner is a
 * mitre: the profile turns about the corner to the new heading, and both legs end on the plane that halves the corner.
 * A whole circle is two legs of half a turn, so no face meets itself. A path that ends where it starts closes.
 */
internal class CourseReader(private val frame: Frame, private val path: SweepPath, private val tolerance: Tolerance) {
    private val ahead by lazy { (headingOf(path.pieces.first(), path.start) dot frame.z) > 0.0 }
    private val mitres = LinkedHashMap<Int, Mitre>()

    private fun heading(carried: Transform): Vec3 = carried.direction(frame.z) * (if (ahead) 1.0 else -1.0)

    fun read(): Course {
        if (abs((path.start - frame.origin) dot frame.z) > tolerance.linear) {
            fail(FailureKind.INVALID_INPUT, "a sweep's path starts on the plane its profile is drawn on", listOf(path.start))
        }
        val legs = ArrayList<Leg>(path.pieces.size)
        var from = path.start
        for (piece in path.pieces) {
            addLegsOf(piece, from, legs)
            from = piece.end
        }
        val closed = path.pieces.last().end.distanceTo(path.start) <= tolerance.linear
        val round = legs.last().motion(1.0)
        if (!closed) return Course(legs, closed, ahead, mitres, round)
        // A closed path's last corner is where it starts: the first leg leaves it as any leg leaves a corner.
        val first = headingOf(path.pieces.first(), path.start)
        val length = path.start.distanceTo(path.pieces.first().end)
        if (smooth(first, heading(round), length)) return Course(legs, closed, ahead, mitres, round)
        if (legs.first() !is Straight || legs.last() !is Straight) refuse(false, path.start)
        return Course(legs, closed, ahead, mitres, cornered(first, round, 0))
    }

    private fun headingOf(piece: PathPiece, from: Vec3): Vec3 = when (piece) {
        is PathPiece.LineTo -> (piece.end - from).also { requireLength(it.length, from) }.normalized()
        is PathPiece.ArcTo -> {
            requireLength(piece.axis.length, from)
            requireLength((from - piece.centre).length, from)
            (piece.axis.normalized() cross (from - piece.centre)).also { requireLength(it.length, from) }.normalized()
        }
    }

    private fun requireLength(length: Double, at: Vec3) {
        if (length <= tolerance.linear) fail(FailureKind.INVALID_INPUT, "a piece of a sweep's path has no length", listOf(at))
    }

    /** Whether a piece of [length] leaving along [given] stays within tolerance of one leaving along [travel]. */
    private fun smooth(given: Vec3, travel: Vec3, length: Double) = (given - travel).length * length <= tolerance.linear

    private fun addLegsOf(piece: PathPiece, from: Vec3, legs: MutableList<Leg>) {
        val given = headingOf(piece, from)
        val arrived = legs.lastOrNull()?.motion(1.0) ?: Transform.IDENTITY
        when (piece) {
            is PathPiece.LineTo -> {
                val length = from.distanceTo(piece.end)
                val smooth = smooth(given, heading(arrived), length)
                if (!smooth && legs.lastOrNull() !is Straight) refuse(legs.isEmpty(), from)
                val carried = if (smooth) arrived else cornered(given, arrived, legs.size)
                val travel = heading(carried)
                legs.add(Straight(carried, travel * ((piece.end - from) dot travel)))
            }

            is PathPiece.ArcTo -> {
                val (out, reach) = (from - piece.centre) to (piece.end - piece.centre)
                val unit = piece.axis.normalized()
                val offCircle = abs(out dot unit) > tolerance.linear ||
                    abs(reach dot unit) > tolerance.linear ||
                    abs(out.length - reach.length) > tolerance.linear
                if (offCircle) fail(FailureKind.INVALID_INPUT, "an arc of a sweep's path is off its circle", listOf(from, piece.end))
                val turn = wrapped(atan2((out cross reach) dot unit, out dot reach), 0.0, TWO_PI)
                val whole = turn * out.length <= tolerance.linear
                val travel = heading(arrived)
                if (!smooth(given, travel, out.length * (if (whole) TWO_PI else turn))) refuse(legs.isEmpty(), from)
                // The leg's own axis and centre, square to the heading the profile arrives with.
                val axis = (unit - travel * (unit dot travel)).normalized()
                val radial = travel cross axis
                val centre = arrived.point(path.start) - radial * out.length
                if (whole) {
                    val half = Bend(arrived, centre, axis, radial, PI, ahead)
                    legs.add(half)
                    legs.add(Bend(half.motion(1.0), centre, axis, -radial, PI, ahead))
                } else {
                    legs.add(Bend(arrived, centre, axis, radial, turn, ahead))
                }
            }
        }
    }

    /** A corner is built between two lines: where the path [first] leaves its profile, or where an arc ends, it is not yet. */
    private fun refuse(first: Boolean, at: Vec3): Nothing {
        val what = if (first) "along a path that does not start square to its profile" else "round a corner where an arc of the path ends"
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "sweeping $what is not built yet", listOf(at))
    }

    /**
     * The motion that carries the profile round the corner at the start of leg [station], from how it [arrived] to
     * heading along [given], the corner's mitre noted.
     */
    private fun cornered(given: Vec3, arrived: Transform, station: Int): Transform {
        val at = arrived.point(path.start)
        val travel = heading(arrived)
        val across = travel cross given
        if (across.length <= tolerance.angular) {
            fail(FailureKind.INVALID_INPUT, "a sweep's path doubles back on itself", listOf(at), remedy = "leave each corner another way")
        }
        mitres[station] = Mitre(at, (travel + given).normalized())
        return Transform.rotation(across, atan2(across.length, travel dot given), at) after arrived
    }
}
