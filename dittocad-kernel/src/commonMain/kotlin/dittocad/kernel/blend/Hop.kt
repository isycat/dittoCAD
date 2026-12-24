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
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over

/**
 * Where a fillet's ball, rolled along [edge] between [wall] and [left], would touch [left] past its border: [left] runs
 * on smoothly into [onto] across [valley], and the ball touches [onto] instead, passing over the strip of [left] between
 * the edge and the valley. It does so along the whole edge where there is no [crossing], or from where its contact
 * crosses the valley on.
 */
internal class Hop(val edge: Edge, val wall: Face, val left: Face, val onto: Face, val valley: Edge, val crossing: Crossing? = null)

/**
 * Where a hop's ball crosses the valley: at [from], the edge's parameter, it rolls onto the next face on the side [ahead]
 * says (past it where true, before it where false). [section] is the plane square to the ball's path there through its
 * [centre]; the ball touches both faces there at [foot], on the valley.
 */
internal class Crossing(val from: Double, val ahead: Boolean, val section: Plane, val foot: Vec3, val centre: Vec3)

/** The hops of the balls of [chosen] edges of this body, rolled at [size], across edges whose middles are [reached] ([Hop]). */
internal fun Body.hopsOf(chosen: List<Edge>, size: Double, reached: List<Vec3>, name: String, tolerance: Tolerance): List<Hop> =
    hopsAcross(chosen, size, name, tolerance) { valley -> reached.any { it.distanceTo(valley.midpoint) <= tolerance.linear } }

/**
 * The hops of the balls of [chosen] edges of this body, rolled at [size], that roll on the next face along their whole
 * edge, across whichever smooth edge of a face the ball would touch only past its border ([Hop]): the fillet of such an
 * edge lies between its other face and the next one, whatever else failed to build it.
 */
internal fun Body.wholeHopsOf(chosen: List<Edge>, size: Double, name: String, tolerance: Tolerance): List<Hop> =
    hopsAcross(chosen, size, name, tolerance, among = null).filter { it.crossing == null }

private fun Body.hopsAcross(chosen: List<Edge>, size: Double, name: String, tolerance: Tolerance, among: ((Edge) -> Boolean)?): List<Hop> {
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
            // Sought with no failure to go by, only a ball known to pass over the face whole hops: past its border at every station.
            if (among == null && (past == null || past.size <= STATIONS)) return@flatMap emptyList()
            valleys.filter { (valley, _) -> past == null || past.any { it.mayCross(valley) } }.mapNotNull { (valley, onto) ->
                if (onto.missesRollFrom(wall, size, tolerance)) return@mapNotNull null
                val moved = users.map { if (it.first === left) onto to it.second else it }
                val rolled = tried { RollingBall(edge, moved, section, name, tolerance) } ?: return@mapNotNull null
                hopOf(Hop(edge, wall, left, onto, valley), plain, rolled, size, tolerance)
            }
        }
    }
}

// A hop has to touch the next face itself, even when the path continues past its ends.
private fun Face.missesRollFrom(wall: Face, size: Double, tolerance: Tolerance): Boolean {
    val tube = wall.surface as? Cylinder ?: return false
    val patch = surface as? BSplineSurface ?: return false
    return patch.missesRoll(tube, if (forward == wall.forward) -size else size, tolerance)
}

/**
 * The smooth edges of [left] the ball of [edge] may roll across, each with the face beyond it: those [among] takes, or
 * any where it is null, but none from one of the edge's own ends, nor one that [wall] lies beyond.
 */
private fun Body.valleysOf(edge: Edge, left: Face, wall: Face, among: ((Edge) -> Boolean)?, tolerance: Tolerance): List<Pair<Edge, Face>> {
    // A smooth edge from one of the edge's own ends is the corner's there, where the ball runs on along the next edge.
    val ends = setOf(edge.startVertex, edge.endVertex)
    return left.edges.filter { valley ->
        valley !== edge && valley.startVertex !in ends && valley.endVertex !in ends && among?.invoke(valley) != false
    }.mapNotNull { valley ->
        val onto = usesOf[valley]?.map { it.first }?.singleOrNull { it !== left }?.takeIf { it !== wall } ?: return@mapNotNull null
        (valley to onto).takeIf { smoothAlong(valley, left, onto, tolerance) }
    }
}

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
    // The ball's contact crosses the valley once: where the centre over the valley is the radius from the wall.
    val turns = (0 until STATIONS).count { rolls[it] != rolls[it + 1] }
    return when {
        // A ball that never touches the face it leaves rolls on the next face all along: its corners see to its ends.
        touches.none { it } && rolls[STATIONS / 2] -> whole
        turns != 1 -> null
        else -> crossingOf(whole, size)?.let { (foot, centre) ->
            val along = (whole.wall.normalAt(centre) cross whole.left.normalAt(foot)).normalized()
            val square = Plane(Frame.fromZ(centre, along))
            rootOn(edge, edge.start, edge.end) { square.signedDistance(it) }?.let { from ->
                Hop(edge, whole.wall, whole.left, whole.onto, whole.valley, Crossing(from, rolls.last(), square, foot, centre))
            }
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
private fun rollsOnto(rolled: RollingBall, p: Vec3, hop: Hop, size: Double, tolerance: Tolerance): Boolean {
    val (left, onto) = hop.left to hop.onto
    val centre = rolled.path.point(rolled.path.parameter(p))
    val onOnto = onto.surface.point(onto.surface.parameters(centre))
    val onLeft = left.surface.point(left.surface.parameters(centre))
    return onto.locate(onOnto, tolerance) != Containment.OUTSIDE &&
        (left.locate(onLeft, tolerance) == Containment.OUTSIDE || onLeft.distanceTo(centre) >= size - tolerance.linear)
}

/**
 * The point of [hop]'s valley where a ball of [size] standing on both faces there, its centre that far off them, is
 * also that far from the wall, with that centre; the one nearest the edge where there are more, as on the rim round a
 * post a corner's round comes near twice; null where there is none within the valley as far as the ball rolls.
 */
private fun crossingOf(hop: Hop, size: Double): Pair<Vec3, Vec3>? {
    val valley = hop.valley
    val centreOver = { p: Vec3 -> p + hop.left.normalAt(p) * size }
    val (from, to) = stretchBeside(valley, hop.edge, size)
    val feet = rootsOn(valley, from, to) { p -> outward(hop.wall, centreOver(p)) - size }.map { valley.curve.point(it) }
    return feet.minByOrNull(hop.edge::distanceTo)?.let { it to centreOver(it) }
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
private fun outward(face: Face, p: Vec3): Double = face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0)

/** The first of [rootsOn]; null where there is none. */
private fun rootOn(edge: Edge, low: Double, high: Double, f: (Vec3) -> Double): Double? = rootsOn(edge, low, high, f).firstOrNull()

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
    // A run with an edge whose ball does not hop is blended as before: its fillet steps where the two kinds join.
    val hops = wholeHopsOf(edges, round.radius, name, tolerance).takeIf { hops -> edges.all { edge -> hops.any { it.edge === edge } } }
        ?: return null
    val passed = hops.map { it.left.name }.toSet()
    return outcomeOf { CarriedCut.of(this, edges, section, name, tolerance.over(this), hops = hops) }.orNull()
        ?.lessLoose(passed, shells.size)?.takeIf(inside)
}

/** This body less its lumps that faces named [passed] lie on, where it has more lumps than the [whole] it was cut from had. */
private fun Body.lessLoose(passed: Set<FaceName>, whole: Int): Body {
    if (shells.size <= whole) return this
    val kept = shells.filter { shell -> shell.none { it.name in passed } }
    return if (kept.isEmpty() || kept.size == shells.size) this else Body(kept.flatten())
}
