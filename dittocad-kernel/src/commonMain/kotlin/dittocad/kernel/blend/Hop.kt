package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.missesRoll
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over

/**
 * Where a fillet's ball, rolled along [edge] between [wall] and [left], would touch [left] past its border: [left] runs
 * on smoothly into [onto] across [valley], and the ball touches [onto] instead, passing over the strip of [left] between
 * the edge and the valley. It does so along the whole edge where there is no [crossing], or from where its contact
 * crosses the valley on.
 */
internal class Hop(val edge: Edge, val wall: Face, val left: Face, val onto: Face, val valley: Edge, val crossing: Crossing? = null) {
    /** Whether the ball beside [at], a point of the edge, rolls on the next face. */
    fun rollsAt(at: Vec3): Boolean = crossing == null || (edge.curve.parameter(at) > crossing.from) == crossing.ahead

    /**
     * The points of the valley where the ball, of [size], stands over it touching the face it leaves and the wall, each
     * with its centre, inside the solid along a [convex] edge, in order along the valley as far as the ball rolls: none
     * where it comes to none there, several as on the rim round a post a corner's round comes near twice.
     */
    fun crossings(size: Double, convex: Boolean): List<Pair<Vec3, Vec3>> {
        val out = if (convex) -size else size
        val centreOver = { p: Vec3 -> p + left.normalAt(p) * out }
        val (from, to) = stretchBeside(valley, edge, size)
        return rootsOn(valley, from, to) { p -> outward(wall, centreOver(p)) - out }
            .map(valley.curve::point)
            .map { it to centreOver(it) }
    }

    /** The crossing of a ball with its [centre] over the valley at [foot], rolling onto the next face [ahead] of it or behind. */
    fun crossingAt(foot: Vec3, centre: Vec3, convex: Boolean, ahead: Boolean): Crossing? {
        val along = (wall.normalAt(centre) cross left.normalAt(foot)).normalized()
        val square = Plane(Frame.fromZ(centre, along))
        // The plane may cut an edge that turns back twice: the ball stands at the cut nearest where it touches.
        val cuts = rootsOn(edge, edge.start, edge.end) { square.signedDistance(it) }
        return cuts.minByOrNull { edge.curve.point(it).distanceTo(foot) }?.let { Crossing(it, ahead, square, foot, centre, convex) }
    }
}

/**
 * Where a hop's ball crosses the valley: at [from], the edge's parameter, it rolls onto the next face on the side [ahead]
 * says (past it where true, before it where false). [section] is the plane square to the ball's path there through its
 * [centre], inside the solid where the edge is [convex]; the ball touches both faces there at [foot], on the valley.
 */
internal class Crossing(val from: Double, val ahead: Boolean, val section: Plane, val foot: Vec3, val centre: Vec3, val convex: Boolean)

/**
 * The hops of the balls of [chosen] edges of this body, rolled at [size], across edges whose middles are [reached] ([Hop]);
 * of those that cross over part-way, the ones whose fillet fills an inside edge.
 */
internal fun Body.hopsOf(chosen: List<Edge>, size: Double, reached: List<Vec3>, name: String, tolerance: Tolerance): List<Hop> =
    hopsAcross(chosen, size, name, tolerance) { edge, valley ->
        !valley.meets(edge) && reached.any { it.distanceTo(valley.midpoint) <= tolerance.linear }
    }.filter { it.crossing?.convex != true }

/**
 * The hops of the balls of [chosen] edges of this body, rolled at [size], that cross part-way along their edge over a
 * smooth edge from one of its own ends ([Hop]), short of that end.
 */
internal fun Body.hopsAtEnds(chosen: List<Edge>, size: Double, name: String, tolerance: Tolerance): List<Hop> =
    hopsAcross(chosen, size, name, tolerance) { edge, valley -> valley.meets(edge) }.filter { it.crossing != null }

/**
 * The hops of the balls of [chosen] edges of this body, rolled at [size], that roll on the next face along their whole
 * edge, across whichever smooth edge of a face the ball would touch only past its border ([Hop]): the fillet of such an
 * edge lies between its other face and the next one, whatever else failed to build it.
 */
internal fun Body.wholeHopsOf(chosen: List<Edge>, size: Double, name: String, tolerance: Tolerance): List<Hop> =
    hopsAcross(chosen, size, name, tolerance, Sought.WHOLE, among = null).filter { it.crossing == null }

/** The hops of the ball of [edge] carried on past its ends: across any smooth edge of its faces, one from its own end too. */
internal fun Body.hopsFromEnds(edge: Edge, size: Double, name: String, tolerance: Tolerance): List<Hop> =
    hopsAcross(listOf(edge), size, name, tolerance) { _, _ -> true }

/**
 * The hops of the balls of [chosen] edges of this body, rolled at [size], that roll off a face onto the next part-way
 * along their edge, across whichever smooth edge of a face the ball would touch past its border ([Hop]), where the
 * fillet fills an inside edge.
 */
internal fun Body.crossingHopsOf(chosen: List<Edge>, size: Double, name: String, tolerance: Tolerance): List<Hop> =
    hopsAcross(chosen, size, name, tolerance, Sought.FILLING, among = null).filter { it.crossing?.convex == false }

/** Which hops are looked for: any, those along the whole edge, or those from a crossing on where the fillet fills an inside edge. */
private enum class Sought { ANY, WHOLE, FILLING }

private fun Body.hopsAcross(
    chosen: List<Edge>,
    size: Double,
    name: String,
    tolerance: Tolerance,
    sought: Sought = Sought.ANY,
    among: ((edge: Edge, valley: Edge) -> Boolean)?,
): List<Hop> {
    val uses = usesOf
    val section = Section.Round(size)
    return chosen.filter { !it.isClosed }.flatMap { edge ->
        val users = uses[edge]?.takeIf { it.size == 2 && it.count { use -> use.second.forward } == 1 } ?: return@flatMap emptyList()
        val plain by lazy { tried { RollingBall(edge, users, section, name, tolerance) } }
        users.flatMap { (left, _) ->
            val wall = users.single { it.first !== left }.first
            val valleys = valleysOf(edge, left, wall, among, tolerance).ifEmpty { return@flatMap emptyList() }
            // Where the ball between the edge's own faces touches this one past its border: none where it never does.
            val past = plain?.let { ball -> pastBorder(ball, edge, left, tolerance) }
            // Sought with no failure to go by, only a ball known to touch past the face's border hops: to pass over it whole,
            // at every station.
            if (among == null && (past?.size ?: 0) < (if (sought == Sought.WHOLE) STATIONS + 1 else 1)) return@flatMap emptyList()
            valleys.filter { (valley, _) -> past.reachesValley(valley, sought) }.mapNotNull { (valley, onto) ->
                val hop = Hop(edge, wall, left, onto, valley)
                // Rolling the ball onto the next face is dear: not where it crosses to it nowhere.
                if (sought == Sought.FILLING && !hop.crossesFilling(plain, size)) return@mapNotNull null
                if (onto.missesRollFrom(wall, size, tolerance)) return@mapNotNull null
                val moved = users.map { if (it.first === left) onto to it.second else it }
                val rolled = tried { RollingBall(edge, moved, section, name, tolerance) } ?: return@mapNotNull null
                hopOf(hop, plain, rolled, size, tolerance)
            }
        }
    }
}

/** Whether [plain], the ball of [size] between the edge's own faces, fills an inside edge and stands somewhere over the valley. */
private fun Hop.crossesFilling(plain: RollingBall?, size: Double): Boolean =
    plain?.convex == false && crossings(size, convex = false).isNotEmpty()

/** Whether [this] past-border sampling may cross [valley]: at the middle for a whole hop, or anywhere otherwise. */
private fun List<PastBorder>?.reachesValley(valley: Edge, sought: Sought): Boolean = when {
    this == null -> true
    sought == Sought.WHOLE -> this[STATIONS / 2].mayCross(valley)
    else -> any { it.mayCross(valley) }
}

// A hop has to touch the next face itself, even when the path continues past its ends.
private fun Face.missesRollFrom(wall: Face, size: Double, tolerance: Tolerance): Boolean {
    val tube = wall.surface as? Cylinder ?: return false
    val patch = surface as? BSplineSurface ?: return false
    return patch.missesRoll(tube, if (forward == wall.forward) -size else size, tolerance)
}

/**
 * The smooth edges of [left] the ball of [edge] may roll across, each with the face beyond it: those [among] takes, or
 * where it is null any but those from one of the edge's own ends, and none that [wall] lies beyond.
 */
internal fun Body.valleysOf(
    edge: Edge,
    left: Face,
    wall: Face,
    among: ((edge: Edge, valley: Edge) -> Boolean)?,
    tolerance: Tolerance,
): List<Pair<Edge, Face>> = left.edges.filter { valley ->
    // A smooth edge from one of the edge's own ends is the corner's there, where the ball runs on along the next edge.
    valley !== edge && if (among == null) !valley.meets(edge) else among(edge, valley)
}.mapNotNull { valley ->
    val onto = usesOf[valley]?.map { it.first }?.singleOrNull { it !== left }?.takeIf { it !== wall } ?: return@mapNotNull null
    (valley to onto).takeIf { smoothAlong(valley, left, onto, tolerance) }
}

/** Whether this edge ends at one of [edge]'s own ends. */
private fun Edge.meets(edge: Edge): Boolean = meets(edge.startVertex) || meets(edge.endVertex)

private fun Edge.meets(vertex: Vertex): Boolean = startVertex === vertex || endVertex === vertex

private const val STATIONS = 16

/** The points of [edge] a ball rolled along it is looked at from: its ends, and evenly between them. */
internal fun stationsAlong(edge: Edge): List<Vec3> = (0..STATIONS).map {
    edge.curve.point(edge.start + (edge.end - edge.start) * it / STATIONS)
}

/** [whole] where its ball, [rolled] onto the next face, does so along the whole edge or from one crossing on; else null. */
private fun hopOf(whole: Hop, plain: RollingBall?, rolled: RollingBall, size: Double, tolerance: Tolerance): Hop? {
    val edge = whole.edge
    val at = { i: Int -> edge.curve.point(edge.start + (edge.end - edge.start) * i / STATIONS) }
    val rolls = (0..STATIONS).map { i -> rollsOnto(rolled, at(i), whole, size, tolerance) }
    val touches = (0..STATIONS).map { i -> plain?.let { ball -> touchesWithin(ball, at(i), whole.left, tolerance) } == true }
    // The ball's contact crosses the valley once: where the centre over the valley is the radius from the wall. A valley from
    // one of the edge's ends is crossed beside that end, whatever another from the other end does.
    val turns = (0 until STATIONS).count { rolls[it] != rolls[it + 1] }
    val ahead = if (whole.valley.meets(edge)) whole.valley.meets(edge.endVertex) else rolls.last()
    val crosses = if (whole.valley.meets(edge)) rolls[if (ahead) STATIONS else 0] && turns > 0 else turns == 1
    return when {
        // A ball that never touches the face it leaves rolls on the next face all along: its corners see to its ends.
        touches.none { it } && rolls[STATIONS / 2] -> whole
        !crosses -> null
        else -> whole.crossings(size, rolled.convex).minByOrNull { (foot, _) -> edge.distanceTo(foot) }?.let { (foot, centre) ->
            whole.crossingAt(foot, centre, rolled.convex, ahead)?.let { Hop(edge, whole.wall, whole.left, whole.onto, whole.valley, it) }
        }
    }
}

/** A place where a ball touches a face's surface past the face's border: [at] on its edge, the ball touching at [foot]. */
private class PastBorder(val at: Vec3, val foot: Vec3) {
    /**
     * Whether the contact may have left the face across [valley]: a border it crossed lies between the edge and the
     * contact, under the ball, so no farther from the contact than the edge is.
     */
    fun mayCross(valley: Edge): Boolean = valley.curve.point(valley.curve.parameter(foot)).distanceTo(foot) <= at.distanceTo(foot)
}

/** The stations of [edge] where [ball], rolled along it, touches [left]'s surface outside the face. */
private fun pastBorder(ball: RollingBall, edge: Edge, left: Face, tolerance: Tolerance): List<PastBorder> = (0..STATIONS).mapNotNull { i ->
    val at = edge.curve.point(edge.start + (edge.end - edge.start) * i / STATIONS)
    val centre = ball.path.point(ball.path.parameter(at))
    val foot = left.surface.point(left.surface.parameters(centre))
    PastBorder(at, foot).takeIf { left.locate(foot, tolerance) == Containment.OUTSIDE }
}

/** Whether [ball], at the place on its path nearest [p], touches [left] within it. */
private fun touchesWithin(ball: RollingBall, p: Vec3, left: Face, tolerance: Tolerance): Boolean {
    val centre = ball.path.point(ball.path.parameter(p))
    return left.locate(left.surface.point(left.surface.parameters(centre)), tolerance) != Containment.OUTSIDE
}

/**
 * Whether the ball [rolled] between [hop]'s wall and the face it rolls onto, at the place on its path nearest [p],
 * touches that face within it and passes over the face it leaves: that one's surface is nearest it outside the face,
 * or no nearer than the ball reaches.
 */
internal fun rollsOnto(rolled: RollingBall, p: Vec3, hop: Hop, size: Double, tolerance: Tolerance): Boolean {
    val (left, onto) = hop.left to hop.onto
    val centre = rolled.path.point(rolled.path.parameter(p))
    val onOnto = onto.surface.point(onto.surface.parameters(centre))
    val onLeft = left.surface.point(left.surface.parameters(centre))
    return onto.locate(onOnto, tolerance) != Containment.OUTSIDE &&
        (left.locate(onLeft, tolerance) == Containment.OUTSIDE || onLeft.distanceTo(centre) >= size - tolerance.linear)
}

/** The parameters of [valley] between which a ball of [size] rolled along [edge] can touch it: all of it where it is no longer. */
private fun stretchBeside(valley: Edge, edge: Edge, size: Double): Pair<Double, Double> {
    val near = valley.parameterOf(edge.midpoint)
    val along = stationsAlong(edge).zipWithNext { a, b -> a.distanceTo(b) }.sum()
    val reach = (along + size) / valley.curve.derivative(near).length
    if (2 * reach >= valley.end - valley.start) return valley.start to valley.end
    return if (valley.isClosed) near - reach to near + reach else maxOf(valley.start, near - reach) to minOf(valley.end, near + reach)
}

/** How far [p] lies outside [face]'s surface, along the face's outward normal. */
internal fun outward(face: Face, p: Vec3): Double = face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0)

/** The parameters of [edge] between [low] and [high] where [f] of its point changes sign on a sampling, each by bisection, in order. */
private fun rootsOn(edge: Edge, low: Double, high: Double, f: (Vec3) -> Double): List<Double> {
    val samples = 64
    val ts = (0..samples).map { low + (high - low) * it / samples }
    val values = ts.map { f(edge.curve.point(it)) }
    return (0 until samples).filter { values[it] == 0.0 || values[it] * values[it + 1] < 0.0 }.map { i ->
        var (a, b) = ts[i] to ts[i + 1]
        var fa = values[i]
        repeat(BISECTIONS) {
            val m = (a + b) / 2
            val fm = f(edge.curve.point(m))
            if (fa * fm <= 0.0) {
                b = m
            } else {
                a = m
                fa = fm
            }
        }
        (a + b) / 2
    }
}

private const val BISECTIONS = 60

/**
 * The fillet of [edges] of this body where a ball passes over one of its edge's faces whole and rolls on the face that
 * one runs into smoothly, along the whole edge ([wholeHopsOf]): cut away between the faces the ball does touch
 * ([CarriedCut]), so the strip it passes over goes with the cut and no face is left on that strip's surface under the
 * next face. What is left of a strip above the face the ball rolls on, cut loose from the body, lies past the ball and
 * goes too. Null where the ball of any of the edges does not, or the cut is not sound or does not stay [inside].
 */
internal fun Body.rolledPast(edges: List<Edge>, section: Section, name: String, tolerance: Tolerance, inside: (Body) -> Boolean): Body? {
    val round = (section as? Section.Round)?.takeUnless { it.varies } ?: return null
    if (edges.any { edge -> !mayWholeHop(edge, tolerance) }) return null
    // A run with an edge whose ball does not hop is blended as before: its fillet steps where the two kinds join.
    val hops = edges.flatMap { edge -> wholeHopsOf(listOf(edge), round.radius, name, tolerance).ifEmpty { return null } }
    val passed = hops.map { it.left.name }.toSet()
    return outcomeOf { CarriedCut.of(this, edges, section, name, tolerance.over(this), hops = hops) }.orNull()
        ?.lessLoose(passed, shells.size)?.takeIf(inside)
}

/** Whether [edge] is open between two opposing faces with at least one smooth non-meeting valley a ball could hop across. */
private fun Body.mayWholeHop(edge: Edge, tolerance: Tolerance): Boolean {
    if (edge.isClosed) return false
    val users = usesOf[edge]?.takeIf { it.size == 2 && it.count { use -> use.second.forward } == 1 } ?: return false
    return users.any { (left, _) ->
        val wall = users.single { it.first !== left }.first
        valleysOf(edge, left, wall, among = null, tolerance).isNotEmpty()
    }
}

/** This body less its lumps that faces named [passed] lie on, where it has more lumps than the [whole] it was cut from had. */
private fun Body.lessLoose(passed: Set<FaceName>, whole: Int): Body {
    if (shells.size <= whole) return this
    val kept = shells.filter { shell -> shell.none { it.name in passed } }
    return if (kept.isEmpty() || kept.size == shells.size) this else Body(kept.flatten())
}
