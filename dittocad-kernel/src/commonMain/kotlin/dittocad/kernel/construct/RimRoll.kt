package dittocad.kernel.construct

import dittocad.kernel.blend.footOf
import dittocad.kernel.blend.seamBetween
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.atan2

/** The ball of [rim] rolled round the fillet on [thin], over each face above it in turn, from the first wall to the last. */
internal class RimRoll(private val body: Body, private val rim: RimOver, val thin: Cylinder, private val tolerance: Tolerance) {
    private val runs = EdgeRuns(body, tolerance)
    private val radius = rim.section.radius

    /** The axis at the height the ball stood at. */
    private val middle = rim.section.frame.origin.let { at -> thin.frame.origin + rim.up * ((at - thin.frame.origin) dot rim.up) }
    private val ways = rim.sides.map { side -> -side.wall.normalAt(side.rail.midpoint) }
    private val turn = if (((ways.first() cross ways.last()) dot rim.up) > 0.0) rim.up else -rim.up

    /** Further than the ball's round reached over the fillet as it was, the smaller one lying within that. */
    val reach: Double = ((rim.fillet.surface as Cylinder).radius + radius) * 2

    /** The round of the last wall's rim, run on past where the ball's met it. */
    val met: Surface = rim.last.round.surface.let { (it as? BSplineSurface)?.runOnPastBorders(reach, tolerance) ?: it }

    /** The ways the ball rolls, one over each face, and where it stands at the start and past each. */
    val paths: List<Path>
    val stations: List<Station>

    init {
        val from = rim.first.arc?.ends?.single { it !in rim.first.rail.ends } ?: rimUnmet(rim.fillet)
        val floor = rim.round.edges.mapNotNull { body.across(it, rim.round) }.distinct()
            .single { face -> face !== rim.first.round && face.edges.any { from in it.ends } }
        val start = Path(floor, rim.section.frame.origin)
        val steps = generateSequence(Step(start, start.standing(start.beside(ways.first()) ?: rimUnmet(rim.fillet)), null)) { step ->
            step.next()
        }.toList()
        paths = steps.map { it.path }
        stations = steps.map { it.from } + (steps.last().ended ?: rimUnmet(rim.fillet))
    }

    /** The edge the ball rolls over from each face onto the next. */
    val crossed: List<Edge> = paths.zipWithNext { one, next -> body.shared(one.top, next.top).first { one.over(it) != null } }

    /** How far round the fillet [point] lies from the first wall. */
    fun angle(point: Vec3): Double {
        val out = point - middle
        return wrapped(atan2(out dot (turn cross ways.first()), out dot ways.first()), -PI / 2, 2 * PI)
    }

    /** Whether [point] lies further out from the fillet's axis than [other]. */
    fun outside(point: Vec3, other: Vec3): Boolean = thin.signedDistance(point) > thin.signedDistance(other)

    /** The ball come to [from], rolling along [path], the one [before] it left behind. */
    private inner class Step(val path: Path, val from: Station, val before: Step?) {
        private val onto: Pair<Face, Vec3>? = path.top.edges.mapNotNull { edge ->
            val beyond = body.across(edge, path.top)?.takeIf { it !== rim.round && RoundReading.smooth(path.top, it, edge) && !rolled(it) }
            beyond?.let { face -> path.over(edge)?.let { face to path.centre(it) } }
        }.filter { angle(it.second) > angle(from.centre) }.minByOrNull { angle(it.second) }

        val ended: Station? = path.ended()?.takeIf { end -> onto == null || angle(end.centre) <= angle(onto.second) }

        private fun rolled(face: Face): Boolean = generateSequence(this) { it.before }.any { it.path.top === face }

        fun next(): Step? = onto?.takeIf { ended == null }?.let { (top, centre) -> Step(Path(top, centre), path.standing(centre), this) }
    }

    /** A place the ball comes to: its [centre], and where it touches the face above and the fillet. */
    inner class Station(val centre: Vec3, onTop: Vec3, onThin: Vec3) {
        val top = Vertex(onTop)
        val thin = Vertex(onThin)
        val section: Frame = (onTop - centre).let { out -> Frame.fromZ(centre, (out cross (onThin - centre)).normalized(), out) }
        val circle = Circle(section, radius)
    }

    /** The way the ball rolls over [top] through [near], and where it touches that face and the fillet. */
    inner class Path(val top: Face, private val near: Vec3) {
        private val spine: Curve = run {
            val within = top.surface.offset(if (top.forward) -radius else radius)
            val round = Cylinder(thin.frame, thin.radius + radius)
            val curves = (intersect(within, round, tolerance, Aabb.of(listOf(middle)).grown(reach)) as? SurfaceIntersection.Curves)?.curves
            curves?.minByOrNull { it.point(it.parameter(near)).distanceTo(near) } ?: rimUnmet(rim.fillet)
        }
        val onTop: Curve = footOf(spine, top.surface, tolerance)
        val onThin: Curve = footOf(spine, thin, tolerance)

        val surface: Surface = run {
            val turned = { probe: Surface, contact: Curve -> probe.parameters(contact.point(contact.parameter(near))).y }
            val seamed = { probe: Surface -> seamBetween(turned(probe, onTop), turned(probe, onThin)) }
            when (spine) {
                is Circle -> Torus(spine.frame, spine.radius, radius).let { it.copy(seam = seamed(it)) }
                else -> Pipe(spine, radius, top.surface, -PI).let { it.copy(seam = seamed(it)) }
            }
        }

        fun centre(touching: Vec3): Vec3 = touching - top.normalAt(touching) * radius

        /** The centre of the ball straight [way] out from the axis. */
        fun beside(way: Vec3): Vec3? = runs.contacts(spine, Plane(Frame.fromZ(middle, turn cross way)), near)
            .filter { (it - middle) dot way > 0.0 }.minByOrNull { it.distanceTo(near) }

        fun standing(centre: Vec3): Station = Station(centre, centre + top.normalAt(centre) * radius, touchingThin(centre))

        private fun touchingThin(centre: Vec3): Vec3 = thin.point(thin.parameters(centre))

        /** Where the ball leaves [top] over the straight [edge]. */
        fun over(edge: Edge): Vec3? = (edge.curve as? Line)?.let { line ->
            val upright = Plane(Frame.fromZ(line.origin, line.direction cross top.normalAt(edge.midpoint)))
            val within = tolerance.linear + (body.looseness[edge] ?: 0.0)
            runs.contacts(onTop, upright, near).filter { it.distanceTo(line.point(line.parameter(it))) <= within }
                .filter { line.parameter(it) in edge.start..edge.end }.minByOrNull(::angle)
        }

        /** Where the ball comes to the last wall's rim: straight out from the wall, or where it runs out into that rim's round. */
        fun ended(): Station? = beside(ways.last())?.let { beside ->
            if (rim.last.arc != null) {
                standing(beside)
            } else {
                runs.contacts(onTop, met, near).minByOrNull { angle(centre(it)) }?.let { Station(centre(it), it, touchingThin(beside)) }
            }
        }
    }
}
