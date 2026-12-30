package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.PlanarPath
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * A blended circle where a plane square to a cylinder's axis meets it: a fillet sweeps a torus round the axis, a chamfer a
 * cone. Or a fillet of a cylinder's own radius along the edge where a slanted plane or a cone meets the cylinder: its ball
 * is [Pinned] on the axis and touches the [plane] face at its [apex] alone, as on a square top.
 */
internal class Rim(val edge: Edge, uses: List<Pair<Face, Coedge>>, val section: Section, name: String, private val tolerance: Tolerance) {
    private val pinned = Pinned.of(edge, uses, section, tolerance)
    private val onWallUse = pinned?.let { p -> uses.single { it.first === p.wall } } ?: uses.single { it.first.surface is Cylinder }
    private val onPlaneUse = uses.single { it !== onWallUse }
    val plane: Face = onPlaneUse.first
    val wall: Face = onWallUse.first
    private val frame = pinned?.frame ?: (edge.curve as Circle).frame
    private val axis = frame.z
    private val point = edge.curve.point(edge.start)

    /** The point on the axis level with the edge on a square top; a setback along the axis from a pinned ball's centre. */
    private val centre = pinned?.level ?: frame.origin
    private val radial = (point - centre).let { it - axis * (it dot axis) }.normalized()

    /** Where the edge starts round the axis, as an angle of the circles' frame, and how far round it runs from there. */
    private val angles: Pair<Double, Double> by lazy {
        if (pinned == null) return@lazy edge.start to edge.end - edge.start
        val round = Circle(Frame(centre, frame.x, frame.y), 1.0)
        val (from, to) = listOf(edge.startVertex, edge.endVertex).map { round.parameter(it.position) }
        from to wrapped(to - from, 0.0, 2 * PI)
    }
    private val start: Double get() = angles.first
    private val span: Double get() = angles.second

    /** The arc the edge runs round the axis, level with [centre]: the edge itself on a square top. */
    private fun roundAxis(): Edge =
        Edge(Circle(Frame(centre, frame.x, frame.y), radius), start, start + span, edge.startVertex, edge.endVertex)

    init {
        if (pinned == null && !fits(edge, uses, tolerance)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "blends on circular edges where a plane meets a cylinder at a slant are not built yet: they sweep a pipe round an ellipse",
                listOf(point),
                listOf(plane.name, wall.name),
            )
        }
    }

    private fun travel(use: Coedge): Vec3 = edge.curve.derivative(edge.start).normalized() * (if (use.forward) 1.0 else -1.0)

    private val intoPlane = plane.normalAt(point) cross travel(onPlaneUse.second)
    private val intoWall = wall.normalAt(point) cross travel(onWallUse.second)

    /** Whether the plane's face lies outside the circle (1) or inside it (-1). */
    val outward = if ((intoPlane dot radial) > 0.0) 1.0 else -1.0

    /** Whether the wall runs up the axis from the circle (1) or down it (-1). */
    val up = if ((intoWall dot axis) > 0.0) 1.0 else -1.0

    val convex: Boolean = (intoPlane dot wall.normalAt(point)) < 0.0

    val radius = pinned?.radius ?: (edge.curve as Circle).radius

    // An even fillet carries the whole circular section along the seam.
    private val evenWidth = section is Section.Round && section.corner == BlendCorner.EVEN &&
        outward < 0.0 && !edge.isClosed && pinned == null
    val swallows: Boolean = !evenWidth && outward < 0.0 && !edge.isClosed && askedOn(plane, wall) > radius + tolerance.linear

    val cutsThrough = swallows && when (section) {
        is Section.Round -> section.corner == BlendCorner.TOOL_ACCURATE
        is Section.Flat -> section.corner == BlendCorner.TOOL_ACCURATE
    }
    private val setback = if (swallows && !cutsThrough) radius else section.size

    /** How far back the blend runs across the plane, and along the wall: a chamfer of two distances by each face's own. */
    private val inPlane = backOn(plane, wall)
    private val alongWall = backOn(wall, plane)

    private fun backOn(face: Face, other: Face): Double = if (swallows && !cutsThrough) radius else askedOn(face, other)

    private fun askedOn(face: Face, other: Face): Double = (section as? Section.Flat)?.on(face, other) ?: section.size

    /** The blend's size, which every distance at its ends scales with. */
    val size: Double get() = setback

    /** The section shrinks to one point at or before the plane. */
    val closesToApex: Boolean = cutsThrough || (!evenWidth && outward < 0.0 && abs(radius - inPlane) <= tolerance.linear)

    /**
     * The point on the axis where a blend that [closesToApex] touches the plane: one vertex, shared by both its ends.
     * Round a whole circle the plane's face closes to it and is gone, the blend a dome or a cone over the wall.
     */
    val apex: Vertex? = when {
        cutsThrough && section is Section.Round -> Vertex(centre + axis * (up * (setback - sqrt(radius * (2 * setback - radius)))))
        cutsThrough -> Vertex(centre + axis * (up * alongWall * ((inPlane - radius) / inPlane)))
        closesToApex -> Vertex(pinned?.apex ?: centre)
        else -> null
    }

    /**
     * The blend's surface: for a fillet the torus its ball's centre circle sweeps, its seam opposite the blend, or the
     * ball itself where that circle closes to a point; for a chamfer the cone.
     */
    val ballCentre: Vec3 = pinned?.centre ?: (centre + axis * (up * alongWall))

    val wallCircle = Circle(Frame(ballCentre, frame.x, frame.y), radius)
    private val even = if (evenWidth) EvenFillet(edge, wallCircle, centre - ballCentre, outward) else null

    val surface: Surface = even?.surface ?: when (section) {
        is Section.Round -> if (closesToApex && !cutsThrough) {
            ballAbout(ballCentre, pinned?.let { roundAxis() } ?: edge, setback)
        } else {
            Torus(
                Frame(ballCentre, frame.x, frame.y),
                radius + outward * setback,
                setback,
                atan2(-up, -outward) - PI,
            )
        }
        is Section.Flat -> if (cutsThrough) {
            Cone(Frame(ballCentre, frame.x, frame.y), radius, up * (inPlane / alongWall))
        } else {
            Cone(Frame(centre, frame.x, frame.y), radius + outward * inPlane, -outward * up * (inPlane / alongWall))
        }
    }

    /** Whether the blend face's outward normal is its surface's natural one: away from a convex fillet's tube or the removed edge. */
    val surfaceForward: Boolean = when (val shape = surface) {
        is Cone -> (shape.signedDistance(point) > 0.0) == convex
        else -> if (evenWidth) (wall.normalAt(point) dot radial) * up < 0.0 else convex
    }

    /** Where the blend touches the plane and the wall, and the path of a fillet's ball between them. */
    private val apexRadius = if (closesToApex) 0.0 else radius + outward * inPlane
    val planeCircle = even?.top ?: Circle(Frame(centre, frame.x, frame.y), apexRadius)
    private val ballCircle = Circle(Frame(ballCentre, frame.x, frame.y), apexRadius)

    /** The circle its ball's centre runs on, with the wall's side of it: outwards (+1) or inwards (-1). */
    val path: PlanarPath get() = PlanarPath.Round(ballCircle, -outward)

    /** The plane its ball's centre runs in, its z towards the plane face. */
    val pathPlane: Frame get() = Frame.fromZ(ballCircle.frame.origin, planeCircle.frame.origin - ballCircle.frame.origin)

    /** The face across the edge from [face]. */
    fun other(face: Face): Face = if (face === plane) wall else plane

    /** Where the blend's contact on [wall] meets [edge] near [at]: exact meridian-latitude crossing on a pinned torus. */
    fun wallContactAt(edge: Edge, at: Vec3): Vec3 {
        if (pinned?.onTorus == true) {
            (edge.curve as? Circle)?.let { circle ->
                val hit = circle.point(circle.parameter(ballCentre))
                if (wallCircle.point(wallCircle.parameter(hit)).distanceTo(hit) <= tolerance.linear) return hit
            }
            val plane = Plane(wallCircle.frame)
            curveSurfaceContact(edge.curve, edge.start, edge.end, plane, tolerance).parameters
                .map(edge.curve::point)
                .minByOrNull { it.distanceTo(at) }
                ?.let { return it }
        }
        return wallCircle.point(wallCircle.parameter(at))
    }

    /** The blend's section where the plane through the axis at [onPlane] cuts it, from there to [onWall], facing [near]. */
    fun sectionAt(onPlane: Vertex, onWall: Vertex, near: Vec3): Edge = even?.rail(onWall, onPlane) ?: when (section) {
        is Section.Flat -> segment(onPlane, onWall)
        is Section.Round -> {
            // An apex lies on the axis, at no angle round it: the wall's contact gives the angle there. A pinned ball's
            // section runs from its centre's foot on the slanted face to the wall, square to neither.
            val angle = wallCircle.parameter((if (closesToApex) onWall else onPlane).position)
            val ball = if (cutsThrough) {
                val toward = (onWall.position - ballCentre).normalized()
                ballCentre + toward * (radius - setback)
            } else {
                ballCircle.point(angle)
            }
            val square = if (pinned == null) wallCircle.derivative(angle) else (onPlane.position - ball) cross (onWall.position - ball)
            along(Circle(Frame.fromZ(ball, square), setback), onPlane, onWall, near)
        }
    }

    private fun contact(at: Circle): Edge {
        val vertex = Vertex(at.point(edge.start))
        return Edge(at, edge.start, edge.end, vertex, vertex)
    }

    val onPlane: Edge by lazy { contact(planeCircle) }
    val onWall: Edge by lazy { contact(wallCircle) }

    /** The contact circle that replaces the edge on [face]. */
    fun contactOn(face: Face): Edge? = when {
        face === plane -> onPlane
        face === wall -> onWall
        else -> null
    }

    val face: Face by lazy {
        Face(
            surface,
            surfaceForward,
            listOfNotNull(
                Loop(listOf(Coedge(onPlane, !onPlaneUse.second.forward))).takeUnless { closesToApex },
                Loop(listOf(Coedge(onWall, !onWallUse.second.forward))),
            ),
            FaceName(listOf(plane.name.value, wall.name.value).sorted().joinToString("|", "$name[", "]")),
        )
    }

    /**
     * The largest setback that leaves both faces a width: the plane's room across to its other edges, the wall's along the
     * axis, halved towards an edge that [moving] also blends, and inside the circle no more than its radius. An edge of
     * the wall that the blend's ends carry on or cover, [carried], leaves it room: the blend runs on over it and is cut
     * by the faces past it there, as a rim round is where the wall stands only a little way up out of a step.
     */
    fun limit(moving: Set<Edge>, carried: Set<Edge>): Double {
        val ends = setOf(edge.startVertex, edge.endVertex)
        val beside = { other: Edge -> other !== edge && (edge.isClosed || (other.startVertex !in ends && other.endVertex !in ends)) }
        val across = if (edge.isClosed) {
            plane.edges.filter { it !== edge }.map { other ->
                val (near, far) = distances(other)
                (if (outward > 0.0) near - radius else radius - far) / (if (other in moving) 2.0 else 1.0)
            }
        } else {
            emptyList()
        }
        val along = wallClearances(moving, carried, beside)
        // The fit check compares against the larger distance. Each side limits only its own share of it.
        val radial = across + listOfNotNull(radius.takeIf { outward < 0.0 && !closesToApex && !evenWidth })
        val width = radial.minOrNull()?.let { it * (size / inPlane) } ?: Double.MAX_VALUE
        val height = along.minOrNull()?.let { it * (size / alongWall) } ?: Double.MAX_VALUE
        return minOf(width, height)
    }

    private fun wallClearances(moving: Set<Edge>, carried: Set<Edge>, beside: (Edge) -> Boolean): List<Double> =
        if (pinned?.onTorus == true) {
            wall.edges.filter { beside(it) && it !in carried }.map { other ->
                other.samples(SAMPLES).minOf { it.distanceTo(ballCentre) } / (if (other in moving) 2.0 else 1.0)
            }
        } else {
            // An edge of the wall behind the circle's plane is none the blend comes to: a pin a slot cuts into is one wall
            // either side of the slot, and its far end lies round the axis within the arc, the whole pin's length behind it.
            wall.edges.filter { beside(it) && it !in carried && overArc(it) }.mapNotNull { other ->
                other.heights().filter { it > tolerance.linear }.minOrNull()?.let { it / (if (other in moving) 2.0 else 1.0) }
            }
        }

    /**
     * Whether [other] comes round the axis within the arc's own span, where the wall rising from the arc may reach it:
     * a wall that a slot cuts across holds the other side's rim too, level with this one, which leaves it room, and the
     * edges that meet the arc's ends there only touch its span.
     */
    private fun overArc(other: Edge): Boolean {
        if (edge.isClosed) return true
        for (i in 0..SAMPLES) {
            val angle = wrapped(wallCircle.parameter(sampleAt(other, i)) - start, 0.0, 2 * PI)
            if (angle in INSIDE..span - INSIDE) return true
        }
        return false
    }

    private fun sampleAt(other: Edge, index: Int): Vec3 = when (index) {
        0 -> other.startVertex.position
        SAMPLES -> other.endVertex.position
        else -> other.curve.point(other.start + (other.end - other.start) * index / SAMPLES)
    }

    /** The nearest and farthest distances of [other], in the plane, from the circle's centre. */
    private fun distances(other: Edge): Pair<Double, Double> = when (val curve = other.curve) {
        is Line -> other.distanceTo(centre) to maxOf(
            other.startVertex.position.distanceTo(centre),
            other.endVertex.position.distanceTo(centre),
        )
        is Circle -> {
            val apart = curve.frame.origin.distanceTo(centre)
            abs(apart - curve.radius) to apart + curve.radius
        }
        else -> {
            var near = Double.POSITIVE_INFINITY
            var far = Double.NEGATIVE_INFINITY
            for (i in 0..SAMPLES) {
                val dist = sampleAt(other, i).distanceTo(centre)
                if (dist < near) near = dist
                if (dist > far) far = dist
            }
            near to far
        }
    }

    /** How far up the wall from the circle [this] edge's points lie, at its ends and its extremes along the axis. */
    private fun Edge.heights(): List<Double> = (listOf(startVertex.position, endVertex.position) + extremes(axis).map(curve::point))
        .map { (it - centre) dot axis * up }

    companion object {
        private const val SAMPLES = 64

        /** How far in from an arc's ends, in radians, a point of another edge lies within its span. */
        private const val INSIDE = 1e-9

        /** Whether [edge] is a circle where a plane square to a cylinder's axis meets it, the case a rim builds. */
        fun fits(edge: Edge, uses: List<Pair<Face, Coedge>>, tolerance: Tolerance): Boolean {
            val circle = edge.curve as? Circle ?: return false
            val plane = uses.singleOrNull { it.first.surface is Plane }?.first ?: return false
            val cylinder = uses.singleOrNull { it.first.surface is Cylinder }?.first?.surface as? Cylinder ?: return false
            val axis = circle.frame.z
            return (outwardNormal(plane) cross axis).length <= tolerance.angular &&
                (cylinder.frame.z cross axis).length <= tolerance.angular &&
                abs(cylinder.signedDistance(circle.frame.origin) + cylinder.radius) <= tolerance.linear
        }
    }
}
