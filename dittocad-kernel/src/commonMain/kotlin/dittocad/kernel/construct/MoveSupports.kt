package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs

/**
 * What a flat face moved along its normal, or a cylinder's face moved out from its axis or in towards it, is arranged against: the face where it lands, wide enough to hold every place
 * its outline can reach there ([patch]), and the faces it may meet on the way ([walls]): each neighbour across one of its
 * edges as the body has it, each face at one of its corners whose surface runs along one of its edges, and, where a
 * neighbour runs smoothly into it, what that edge sweeps as the face goes. The patch and the swept faces are made for the
 * arrangement alone and never join the body.
 */
internal class MoveSupports(
    private val body: Body,
    private val face: Face,
    private val distance: Double,
    private val tolerance: Tolerance,
) {
    private val reach = abs(distance)
    private val at = face.edges.first().midpoint
    private val up = face.normalAt(at)
    private val uses: List<Coedge> = face.loops.flatMap { it.coedges }
    private val wide = face.bounds.size.length + reach
    private val wallOf: Map<Edge, Face> =
        uses.mapNotNull { use -> body.facesOn(use.edge).firstOrNull { it !== face }?.let { use.edge to it } }.toMap()

    /** A cylinder's axis, as a frame whose z it is; null for a flat face. */
    private val axis: Frame? = (face.surface as? Cylinder)?.frame

    /** Whether the face looks away from its cylinder's axis: moved out, the radius grows. */
    private val outward = axis?.let { ((at - it.origin) - it.z * ((at - it.origin) dot it.z)) dot up > 0.0 } ?: true

    /** The face's own place moved [distance] along its normal: the surface the arrangement is made on. */
    val landing: Surface = when (val surface = face.surface) {
        is Plane -> Plane(Frame(surface.frame.origin + up * distance, surface.frame.x, surface.frame.y))
        is Cylinder -> (surface.radius + if (outward) distance else -distance).let { radius ->
            // Moved in past its axis, the face has no cylinder left to land on.
            if (radius <=
                tolerance.linear
            ) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "a cylinder's face moved in past its axis is not arranged",
                    faces = listOf(face.name),
                )
            }
            Cylinder(surface.frame, radius)
        }
        else -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a face of this kind is not arranged where it lands", faces = listOf(face.name))
    }

    /** Whether [p] lies strictly between where the face was and where it lands. */
    fun passed(p: Vec3): Boolean {
        val height = heightOf(p)
        return height * distance > tolerance.linear * reach && abs(height) < reach - tolerance.linear
    }

    /** Whether the whole of [piece] lies in the band the face passes through: its inside and every point of its outline. */
    fun passed(piece: Face, inside: Vec3): Boolean = passed(inside) &&
        piece.edges.all { edge ->
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { p ->
                val height = heightOf(p) * (if (distance > 0.0) 1.0 else -1.0)
                height >= -tolerance.linear && height <= reach + tolerance.linear
            }
        }

    /** How far [p] lies out from the face, along its normal or, on a cylinder, away from its axis the way the face looks. */
    private fun heightOf(p: Vec3): Double = when (val surface = face.surface) {
        is Cylinder -> (surface.frame.offAxis(p) - surface.radius) * (if (outward) 1.0 else -1.0)
        else -> (p - at) dot up
    }

    // Only a straight edge can link the old rim to the landing. Without a link the entire loop bounds each side.
    fun leavesOpenRim(): Boolean = distance > tolerance.linear && wallOf.values.distinct().any { wall ->
        val loop = wall.loops.singleOrNull() ?: return@any false
        val rim = loop.coedges
        if (rim.any { it.edge.curve is Line } || rim.map { it.startVertex }.toSet().size != rim.size) return@any false
        if (rim.none { heightOf(it.startVertex.position) < -tolerance.linear }) return@any false
        val direction = when {
            axis == null -> up
            outward -> null
            else -> face.normalAt(rim.first { wallOf[it.edge] === wall }.edge.midpoint)
        }
        rim.all { behindLanding(wall, it.edge, direction) }
    }

    // A tangent plane separates the rim from a shrinking bore even when its control hull spans several radii.
    private fun behindLanding(wall: Face, edge: Edge, direction: Vec3?): Boolean {
        val gap = maxOf(tolerance.linear, FIT_MARGIN * maxOf(edge.endGap, wall.strays[edge] ?: 0.0))
        fun behind(p: Vec3) = when {
            landing is Plane -> ((p - landing.frame.origin) dot up) < -gap
            landing is Cylinder && direction != null -> ((p - landing.frame.origin) dot direction) < -landing.radius - gap
            else -> landing.signedDistance(p) < -gap
        }
        MoveWork.rimEdges++
        if (!behind(edge.startVertex.position) || !behind(edge.endVertex.position)) return false
        return when (val curve = edge.curve) {
            is BSplineCurve -> edge.start >= curve.from && edge.end <= curve.to && curve.points.all(::behind)
            is Circle, is Ellipse -> direction != null && behind(curve.point(edge.start)) && behind(curve.point(edge.end)) &&
                curve.extremes(direction, edge.start, edge.end).all { behind(curve.point(it)) }
            else -> false
        }
    }

    /** [p], a point where the face lands, taken back to where the face was. */
    fun back(p: Vec3): Vec3 = when (val surface = face.surface) {
        is Cylinder -> {
            val along = surface.frame.z * ((p - surface.frame.origin) dot surface.frame.z)
            val out = (p - surface.frame.origin) - along
            surface.frame.origin + along + out * (surface.radius / out.length)
        }
        else -> p - up * distance
    }

    /** The faces met where a neighbour ends sharply at the face: the body's own, with their own bounds. */
    val sharp: List<Face> by lazy {
        val beside = uses.mapNotNull { use -> wallOf[use.edge]?.takeUnless { smoothAlong(use.edge, face, it, tolerance) } }.distinct()
        val corners = uses.flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }.distinct()
            .flatMap { body.facesAt[it].orEmpty() }.distinct()
            .filter { it !== face && it !in wallOf.values }
            .filter { corner -> uses.any { use -> runsAlong(corner, use.edge) } }
        beside + corners
    }

    /**
     * Each wall's surface run on past its own bounds by the reach of the move and the face's size, a face made for the
     * arrangement so that it meets where the face lands; null for a wall whose surface is of no kind made so.
     */
    val continued: Map<Face, Face?> by lazy { sharp.associateWith(::continuedOf) }

    /** The cone [surface] runs on for [span] about [centre], stopped short of its apex, where it closes to a point. */
    private fun coneSheet(surface: Cone, centre: Vec3, span: Double, name: String): Face? {
        val middle = (centre - surface.frame.origin) dot surface.frame.z
        val wideAt = { high: Double -> surface.radius + surface.slope * high }
        val ends = listOf(middle - span / 2.0, middle + span / 2.0).map { high ->
            if (wideAt(high) <
                0.0
            ) {
                -surface.radius / surface.slope
            } else {
                high
            }
        }
        val rim = listOf(Vec2(0.0, ends[0]), Vec2(wideAt(ends[0]), ends[0]), Vec2(wideAt(ends[1]), ends[1]), Vec2(0.0, ends[1]))
        // At the apex the cone's own edge and the axis meet in one point.
        val outline = rim.filterIndexed { index, p -> index == 0 || p.distanceTo(rim[index - 1]) > tolerance.linear }
        val frame = Frame(surface.frame.origin, surface.frame.x, surface.frame.z)
        return Solids.revolve(Profile.polygon(outline), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, "$name.on", tolerance)
            .orFail().faces.firstOrNull { it.surface is Cone }
    }

    private fun continuedOf(wall: Face): Face? {
        val span = wall.bounds.size.length + 2.0 * wide
        val centre = wall.bounds.center
        val made = when (val surface = wall.surface) {
            is Plane -> {
                val on = centre - surface.frame.z * ((centre - surface.frame.origin) dot surface.frame.z)
                val frame = Frame(on, surface.frame.x, surface.frame.y * -1.0)
                Solids.extrude(
                    Profile.rectangle(span, span, Vec2(-span / 2.0, -span / 2.0)),
                    frame,
                    span,
                    "${wall.name.value}.on",
                    tolerance,
                ).orFail()
                    .faces.firstOrNull {
                        it.surface is Plane &&
                            abs((it.edges.first().midpoint - on) dot surface.frame.z) <= tolerance.linear
                    }
            }
            is Cylinder -> {
                val middle = (centre - surface.frame.origin) dot surface.frame.z
                val foot = Frame(surface.frame.origin + surface.frame.z * (middle - span / 2.0), surface.frame.x, surface.frame.y)
                Solids.cylinder(surface.radius, span, "${wall.name.value}.on", foot, tolerance).orFail().faces.firstOrNull {
                    it.surface is Cylinder
                }
            }
            is Cone -> coneSheet(surface, centre, span, wall.name.value)
            is BSplineSurface -> return splineSheet(wall, surface, span)
            else -> null
        } ?: return null
        val p = wall.edges.first().midpoint
        // On the wall's own surface, its outline running the way the wall's does.
        val loops = if ((made.normalAt(p) dot wall.normalAt(p)) > 0.0) made.loops else made.loops.map { it.reversed() }
        return Face(wall.surface, wall.forward, loops, made.name, made.origins)
    }

    /**
     * The wall's spline run on [span] past each border, a face over the whole of it bounded by its four borders and
     * running as the wall does: a tube where it closes round one way; null where it closes round both ways or a border
     * closes to a point.
     */
    private fun splineSheet(wall: Face, surface: BSplineSurface, span: Double): Face? {
        val run = surface.runOnPastBorders(span, tolerance).clamped()
        val net = run.net
        val alongU = { j: Int, from: Vertex, to: Vertex ->
            val curve = BSplineCurve(run.degreeU, run.knotsU, net.map { it[j] }, run.weights?.map { it[j] })
            Edge(curve, run.knotsU.first(), run.knotsU.last(), from, to)
        }
        val alongV = { i: Int, from: Vertex, to: Vertex ->
            val curve = BSplineCurve(run.degreeV, run.knotsV, net[i], run.weights?.get(i))
            Edge(curve, run.knotsV.first(), run.knotsV.last(), from, to)
        }
        val loops = when {
            run.periodU != null && run.periodV != null -> return null
            // A tube round u: its two rims, the first along u and the last back against it.
            run.periodU != null -> listOf(
                Loop(listOf(Coedge(Vertex(net.first().first()).let { alongU(0, it, it) }, true))),
                Loop(listOf(Coedge(Vertex(net.first().last()).let { alongU(net.first().lastIndex, it, it) }, false))),
            )
            run.periodV != null -> listOf(
                Loop(listOf(Coedge(Vertex(net.last().first()).let { alongV(net.lastIndex, it, it) }, true))),
                Loop(listOf(Coedge(Vertex(net.first().first()).let { alongV(0, it, it) }, false))),
            )
            else -> {
                val corners = listOf(net.first().first(), net.last().first(), net.last().last(), net.first().last())
                if (corners.indices.any { corners[it].distanceTo(corners[(it + 1) % 4]) <= tolerance.linear }) return null
                val (low, lowAcross, high, highAcross) = corners.map(::Vertex)
                // Round the parameters' rectangle the way u turns into v: the outline of the surface's own facing.
                listOf(
                    Loop(
                        listOf(
                            Coedge(alongU(0, low, lowAcross), true),
                            Coedge(alongV(net.lastIndex, lowAcross, high), true),
                            Coedge(alongU(net.first().lastIndex, highAcross, high), false),
                            Coedge(alongV(0, low, highAcross), false),
                        ),
                    ),
                )
            }
        }
        val name = FaceName("${wall.name.value}.on")
        return Face(run, wall.forward, if (wall.forward) loops else loops.map { it.reversed() }, name, setOf(name))
    }

    /** What each edge with a smooth neighbour sweeps as the face goes, a face made for the arrangement; null where its edge is of no such kind. */
    val swept: Map<Edge, Face?> by lazy {
        uses.filter { use -> wallOf[use.edge]?.let { smoothAlong(use.edge, face, it, tolerance) } == true }
            .associate { use -> use.edge to sweep(use.edge) }
    }

    /** How far the landing reaches past the face: beyond every wall's surface run on, so each cut across a wall ends on that wall's rim. */
    private val margin by lazy { 2.0 * wide + (sharp.maxOfOrNull { it.bounds.size.length } ?: 0.0) }

    /** The face where it lands, facing as the face does, its outline carried out on the landing by the bounds of the face and the reach of the move. */
    val patch: Face by lazy {
        val made = when (val surface = landing) {
            is Plane -> {
                val frame = Frame(surface.frame.origin, surface.frame.x, surface.frame.y * -1.0)
                val corners = outline().map { p -> frame.toLocal(p).let { Vec2(it.x, it.y) } }
                val low = Vec2(corners.minOf { it.x } - margin, corners.minOf { it.y } - margin)
                val high = Vec2(corners.maxOf { it.x } + margin, corners.maxOf { it.y } + margin)
                Solids.extrude(
                    Profile.rectangle(high.x - low.x, high.y - low.y, low),
                    frame,
                    reach,
                    "${face.name.value}.landing",
                    tolerance,
                ).orFail()
                    .faces.first {
                        it.surface is Plane && abs((it.edges.first().midpoint - surface.frame.origin) dot up) <= tolerance.linear
                    }
            }
            is Cylinder -> {
                val heights = outline().map { p -> (p - surface.frame.origin) dot surface.frame.z }
                val foot = Frame.fromZ(surface.frame.origin + surface.frame.z * (heights.min() - margin), surface.frame.z)
                Solids.cylinder(
                    surface.radius,
                    heights.max() - heights.min() + 2.0 * margin,
                    "${face.name.value}.landing",
                    foot,
                    tolerance,
                ).orFail()
                    .faces.first { it.surface is Cylinder }
            }
            else -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a face of this kind is not arranged where it lands", faces = listOf(face.name))
        }
        val p = made.edges.first().midpoint
        // It faces the way the face does at the point it was taken from.
        if ((made.normalAt(p) dot face.normalAt(back(p))) >
            0.0
        ) {
            made
        } else {
            Face(made.surface, !made.forward, made.loops.map { it.reversed() }, made.name, made.origins)
        }
    }

    /** Points on the face's outer outline. */
    private fun outline(): List<Vec3> = outer().coedges.flatMap { listOf(it.edge.startVertex.position, it.edge.midpoint) }

    private fun outer(): Loop = face.loops.maxBy { loop -> loop.coedges.sumOf { it.edge.bounds.size.length } }

    /** Whether [other]'s surface holds the whole of [edge]: its ends and its middle. */
    private fun runsAlong(other: Face, edge: Edge): Boolean =
        listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { p ->
            abs(off(other.surface, p)) <= tolerance.linear
        }

    /** How far [p] lies off [surface] along its normal, for the surfaces whose distance is in closed form; infinite for others. */
    private fun off(surface: Surface, p: Vec3): Double = when (surface) {
        is Plane -> (p - surface.frame.origin) dot surface.frame.z
        is Cylinder -> surface.frame.offAxis(p) - surface.radius
        is Cone -> surface.frame.offAxis(p) - surface.radius - surface.slope * ((p - surface.frame.origin) dot surface.frame.z)
        else -> Double.POSITIVE_INFINITY
    }

    /** The face [edge] sweeps along the move, run on by the reach either way along the edge and the move. */
    private fun sweep(edge: Edge): Face? = when (val curve = edge.curve) {
        is Line -> {
            val along = curve.direction
            val start = edge.startVertex.position - along * wide - up * wide
            val length = edge.startVertex.position.distanceTo(edge.endVertex.position) + 2.0 * wide
            val frame = Frame(start, along, up)
            val sheet = Solids.extrude(
                Profile.rectangle(length, 2.0 * wide, Vec2(0.0, 0.0)),
                frame,
                reach,
                "${face.name.value}.swept",
                tolerance,
            ).orFail()
            sheet.faces.first { abs((it.edges.first().midpoint - start) dot (along cross up)) <= tolerance.linear && it.surface is Plane }
        }
        is Circle -> {
            val axis = Frame.fromZ(curve.frame.origin - up * wide, up)
            Solids.cylinder(curve.radius, 2.0 * wide, "${face.name.value}.swept", axis, tolerance).orFail()
                .faces.first { it.surface !is Plane }
        }
        else -> null
    }
}
