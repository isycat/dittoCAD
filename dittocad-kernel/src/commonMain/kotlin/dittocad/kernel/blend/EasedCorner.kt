package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Bow
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A size easing [from] one value [to] another, over at most [room] of an edge, its rate along the edge [steepest] at
 * most; over at most [roundRoom] to keep its canal regular all round, which leaves the edge's far end for whatever the
 * blend meets there.
 */
internal class Ease(
    val from: Double,
    val to: Double,
    val room: Double,
    val steepest: Double = Double.POSITIVE_INFINITY,
    val roundRoom: Double = room,
)

/**
 * How a unit of size moves a blend's balls' centres: by [lift] off its edge and, round a circle, [spread] out from its
 * centre; beside a cylinder, along its [bow] too.
 */
internal class Lay(val lift: Vec3, val spread: Double, val convex: Boolean, val bow: Bow? = null)

/**
 * The edge a blend runs on into at a corner, [edge], between the corner's flat face and [side], with [g], the third
 * edge there, between [side] and the blend's other face; [sweep] or [rim] a blend of it as the one running on is made,
 * for its faces' directions.
 */
internal class Onward(val edge: Edge, val side: Face, val g: Edge, val sweep: Sweep?, val rim: Rim?) {
    companion object {
        /**
         * The onward [edge] at a corner, beside the [side] and third edge there, its faces' [uses], as a blend of
         * [section] would be made along it; null where none is.
         */
        fun of(edge: Edge, beside: Pair<Face, Edge>, uses: List<Pair<Face, Coedge>>, section: Section, tolerance: Tolerance): Onward? {
            val (side, g) = beside
            val forward = uses.single { it.second.forward }.first
            val backward = uses.single { !it.second.forward }.first
            val sweep = if (edge.curve is Line && side.surface is Plane) Sweep(edge, forward, backward, section, tolerance) else null
            val rim = if (edge.curve is Circle && Rim.fits(edge, uses, tolerance)) Rim(edge, uses, section, "", tolerance) else null
            return Onward(edge, side, g, sweep, rim).takeIf { sweep != null || rim != null }
        }
    }
}

/**
 * A stretch of [base], an edge where a flat face [plane] meets a [side] square to it along a line or a circle, over which
 * a blend's size eases from [from] at the vertex [at], one of the edge's ends, to [to] further along the edge, with no
 * turn and no change of bend at either end ([Easing]): its balls, each touching both faces, sweep a canal surface on an
 * [EasedSpine], and a chamfer runs straight between its two contacts. At each end it is tangent to whatever has its
 * size's section there: a blend running on into the stretch, a ball it ends in, or, eased to nothing, the sharp edge.
 *
 * The canal's circles must not cross one another where the blend lies: they lean back and bow as the size bends, and
 * the next ball's circle stays clear of this one's while the size's bend, times the ball, is less than about
 * 1/(√2 − 1) ([Easing.keepsCirclesApart]), which the smootherstep's bend of 10/√3 times the easing over the length
 * squared keeps to over a length of about 1.55·√(size·easing) or more. The stretch is 2.5·√(size·easing) where the edge
 * has room for it, longer where it must be ([lengthFor]), within [room].
 */
internal class EasedStretch(
    private val base: Edge,
    private val at: Vertex,
    val sides: Pair<Face, Face>,
    private val section: Section,
    private val ease: Ease,
    private val lay: Lay,
    /** The base's parameter the easing starts at: [at]'s, unless the blend it runs on from ends elsewhere. */
    val start: Double = base.parameterOf(at.position),
) {
    private val plane = sides.first
    private val side = sides.second
    private val from = ease.from
    private val to = ease.to
    private val convex = lay.convex
    private val curve: Curve = base.curve
    private val perLength = (curve as? Circle)?.let { 1.0 / it.radius } ?: 1.0
    private val easing = abs(from - to)
    private val length = lengthFor(ease, curve is Line)

    /** Where the easing ends, along the edge away from [at]. */
    val end = start + (if (base.startVertex === at) 1.0 else -1.0) * length * perLength

    /** Whether the stretch is long enough for its canal's circles to keep apart, on faces square to each other. */
    val fits: Boolean get() = spine.size.keepsCirclesApart(1.0 / perLength)

    val spine = EasedSpine(curve, lay.lift, lay.spread, Easing(from, to, start, end), minOf(start, end)..maxOf(start, end), lay.bow)
    val onPlane = contactOn(plane, side)
    val onSide = contactOn(side, plane)

    /** The contact on [face]: under the balls' centres, a chamfer of two distances' under centres at the face's own share of its size. */
    private fun contactOn(face: Face, other: Face): ContactCurve {
        val share = (section as? Section.Flat)?.let { it.on(face, other) / it.size } ?: 1.0
        val size = spine.size
        val centres = if (share ==
            1.0
        ) {
            spine
        } else {
            EasedSpine(curve, lay.lift, lay.spread, size.copy(from = size.from * share, to = size.to * share), spine.span, lay.bow)
        }
        return ContactCurve(centres, face.surface)
    }

    /** The size's section across the base at [t], from its contact with the plane to the one with the side. */
    fun sectionAt(t: Double, onPlane: Vertex, onSide: Vertex): Edge = when (section) {
        is Section.Round -> along(
            Circle(Frame.fromZ(spine.point(t), curve.derivative(t)), spine.size.value(t)),
            onPlane,
            onSide,
            curve.point(t),
        )
        is Section.Flat -> segment(onPlane, onSide)
    }

    /** The canal's face between its contacts' edges and the sections or points at its ends, named [name]. */
    fun face(alongPlane: Edge, alongSide: Edge, ends: List<Edge>, name: FaceName): Face {
        val (surface, forward) = surface()
        return Face(surface, forward, listOf(closedLoop(listOf(alongPlane) + ends + alongSide, surface, forward)), name)
    }

    /**
     * A fillet's canal, its seam opposite the blend, its normal away from the spine where the blend is convex; a chamfer's
     * ruled surface from the contact on the plane to the one on the side, its normal turned out of the body.
     */
    private fun surface(): Pair<Surface, Boolean> {
        val middle = (start + end) / 2
        if (section is Section.Round) {
            val probe = Pipe(spine, maxOf(from, to), plane.surface, -PI, law = spine.size)
            val sideAngle = wrapped(probe.parameters(onSide.point(middle)).y, -PI, TWO_PI)
            return probe.copy(seam = sideAngle / 2 - PI) to convex
        }
        val ruled = Ruled(onPlane, onSide)
        val out = curve.point(middle) - ruled.point(Vec2(middle, HALF))
        return ruled to (((ruled.normal(Vec2(middle, HALF)) dot out) > 0.0) == convex)
    }

    companion object {
        /** How long a stretch the size eases over, over √(size·easing), where the edge has room. */
        const val EASED = 2.5
        private const val LONGER = 1.1

        /** The smootherstep's steepest rate, over its mean. */
        private const val STEEPEST = 1.875
        private const val HALF = 0.5

        /**
         * How long a stretch [ease] takes along a straight edge: 2.5·√(size·easing), or as long as keeps its rate within
         * its steepest, and longer, a tenth at a time, where the size bends too sharply for the canal's circles to keep
         * apart all round it, along a [straight] edge within its round room; where that is too short, or round an arc,
         * the least within its room that keeps them apart where the blend lies. Where its room is shorter than that, it
         * leaves a tenth of it if it can: an edge taken whole would end on its far corner, there or not as rounding has it.
         */
        fun lengthFor(ease: Ease, straight: Boolean = true): Double {
            val (from, to) = ease.from to ease.to
            val easing = abs(from - to)
            val least = maxOf(EASED * sqrt(maxOf(from, to) * easing), STEEPEST * easing / ease.steepest)
            val lengths = { room: Double -> generateSequence(least) { it * LONGER }.takeWhile { it < room } }
            val allRound = lengths(ease.roundRoom).firstOrNull { Easing(from, to, 0.0, it).keepsCirclesApart(1.0, true) }
            return allRound.takeIf { straight }
                ?: lengths(ease.room).firstOrNull { Easing(from, to, 0.0, it).keepsCirclesApart(1.0) }
                ?: minOf(least, ease.room).let { most ->
                    (most / LONGER).takeIf { most == ease.room && Easing(from, to, 0.0, it).keepsCirclesApart(1.0) } ?: most
                }
        }

        /** A stretch along [onward]'s edge from [at], between [plane] and its side, laid as its sweep or rim has it. */
        fun along(onward: Onward, at: Vertex, plane: Face, ease: Ease): EasedStretch? {
            val section = onward.sweep?.section ?: onward.rim?.section ?: return null
            val square = onward.sweep?.let { abs(it.into(plane) dot it.into(onward.side)) <= SQUARE } != false
            val lay = onward.sweep?.let { Lay(it.into(plane) + it.into(onward.side), 0.0, it.convex) }
                ?: onward.rim?.let { Lay((onward.edge.curve as Circle).frame.z * it.up, it.outward, it.convex) }
            return lay?.takeIf {
                square
            }?.let { EasedStretch(onward.edge, at, plane to onward.side, section, ease, it) }?.takeIf { it.fits }
        }

        /**
         * A stretch along the edge of [ball], a rolled blend's, a line, from [at], easing as [ease] says from [start] on
         * it: between the blend's two faces, each a plane or a cylinder about an axis along the line, not both cylinders,
         * its balls lying on the side of both that the blend's do ([layAcross]). Null on any other faces, or where some
         * size the ease passes through has no ball touching both.
         */
        fun across(ball: Ending, at: Vertex, ease: Ease, start: Double, tolerance: Tolerance): EasedStretch? {
            val (sides, lay) = layAcross(ball, ease, tolerance) ?: return null
            return EasedStretch(ball.edge, at, sides, Section.Round(ball.size), ease, lay, start).takeIf { it.fits }
        }

        /** How near square, as a cosine, the faces either side of a stretch's base are. */
        private const val SQUARE = 1e-9

        /** The length of [edge], and half of it, the most a stretch at one of its ends may take where one is at the other too. */
        fun lengthOf(edge: Edge): Double = (edge.end - edge.start) * ((edge.curve as? Circle)?.radius ?: 1.0)

        fun halfOf(edge: Edge): Double = lengthOf(edge) / 2
    }
}

/** How much of the bisector's rate a blend easing at a corner may take. */
private const val SPARE = 0.9

/**
 * Where a blend wider than the round it runs on into comes to that round: a flat face's rim, blended by more than the
 * upright under it is rounded, runs on smoothly into the upright's arc ([Rim.swallows]). No ball of the blend's size
 * rolls round the arc; one of the arc's own radius closes over it, touching the face at the arc's axis, as where the
 * blend is just as wide ([Rim.closesToApex]). Over a stretch of [partner], the blend running on into the arc, its size
 * eases down to the arc's radius ([EasedStretch]), within [room] of it and [roundRoom] to keep its canal
 * regular all round. So the blend is tangent all along, to the blend it leaves and to the
 * ball it ends in, and runs on from the blend just as wide as the arc, which has no stretch, as the blend grows past it.
 */
internal class EasedCorner(
    private val vertex: Vertex,
    private val arc: Rim,
    private val partner: Onward,
    room: Double,
    roundRoom: Double,
    private val name: FaceName,
) {
    private val plane = arc.plane
    private val side = partner.side
    private val g = partner.g
    private val section = partner.sweep?.section ?: checkNotNull(partner.rim).section

    // At a corner sharper than square the contacts of the blends either side come nearer each other on the plane: each
    // grows away from the arc no faster than the bisector draws away from the side, or they would cross.
    private val stretch = EasedStretch.along(
        partner,
        vertex,
        plane,
        Ease(
            arc.size,
            section.size,
            room,
            SPARE / tan((arc.edge.end - arc.edge.start) / 2),
            roundRoom,
        ),
    )

    val fits: Boolean get() = stretch != null

    fun joint(): Joint {
        val eased = checkNotNull(stretch)
        val angle = (arc.edge.curve as Circle).parameter(vertex.position)
        val apex = checkNotNull(arc.apex)
        val onWall = Vertex(arc.wallCircle.point(angle))
        val atArc = arc.sectionAt(apex, onWall, vertex.position)
        val fromPlane = Vertex(eased.onPlane.point(eased.end))
        val fromSide = Vertex(eased.onSide.point(eased.end))
        val atPartner = eased.sectionAt(eased.end, fromPlane, fromSide)
        val alongPlane = along(eased.onPlane, fromPlane, apex, vertex.position)
        val alongSide = along(eased.onSide, fromSide, onWall, vertex.position)
        return Joint(
            ends = mapOf(g to onWall),
            contacts = mapOf(
                (arc.edge to plane) to apex,
                (arc.edge to arc.wall) to onWall,
                (partner.edge to plane) to fromPlane,
                (partner.edge to side) to fromSide,
            ),
            links = mapOf(plane to listOf(alongPlane), side to listOf(alongSide)),
            blendEnds = mapOf(arc.edge to listOf(atArc), partner.edge to listOf(atPartner)),
            corners = listOf(eased.face(alongPlane, alongSide, listOf(atPartner, atArc), name)),
        )
    }
}

/**
 * Where a blended edge ends at a vertex its edge runs on smoothly from into an edge [onward] not blended, between the
 * same flat face [plane] and a [side] that runs on smoothly from the blend's other face [wall]: the blend runs out,
 * its size easing to nothing along [onward] ([EasedStretch]), so it leaves the sharp edge with no turn and no step,
 * as a fillet chosen on part of a tangent chain is wanted to.
 */
internal class FadedEnd(
    private val vertex: Vertex,
    private val blended: Edge,
    ease: Ease,
    faces: Pair<Face, Face>,
    private val onward: Onward,
    private val name: FaceName,
) {
    private val plane = faces.first
    private val wall = faces.second
    private val side = onward.side
    private val stretch = EasedStretch.along(onward, vertex, plane, ease)

    val fits: Boolean get() = stretch != null

    private fun blendBeyond(lone: Ending): Ending? =
        onward.sweep?.ending ?: onward.rim?.takeIf { lone.flat && plane.surface is Cylinder }?.ending

    /**
     * The joint, where [lone]'s blend, on a curved edge, has the stretch's own section at the vertex: or, where its cuts
     * beside the plane come to the edge between its other face and the side before its edge comes to the vertex, as a
     * chamfer under a sloping face along a rounded corner, that blend handed over to the stretch as to a blend of its size
     * along the onward edge ([SmoothRun]), the stretch starting on the section the hand-over ends it on at the vertex.
     * Null where the hand-over would end the stretch anywhere else. [turns] are the vertex's, [tolerance] and [fit] the
     * hand-over's.
     */
    fun handedFrom(lone: Ending, turns: List<Turn>, tolerance: Tolerance, fit: Tolerance, cornerName: (List<Face>) -> FaceName): Joint? {
        val faded = checkNotNull(stretch)
        val (startOnPlane, startOnSide) = faded.onPlane.point(faded.start) to faded.onSide.point(faded.start)
        val near = { a: Vec3?, b: Vec3 -> a != null && a.distanceTo(b) <= tolerance.linear }
        val onCut = { face: Face, p: Vec3 -> lone.contactOn(face).let { near(it.point(it.parameter(p)), p) } }
        val edges = turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
        val touching = { edge: Edge, a: Face, b: Face ->
            turns.count { (it.arriving.edge === edge || it.leaving.edge === edge) && (it.face === a || it.face === b) }
        }
        val between = { a: Face, b: Face -> edges.single { touching(it, a, b) == 2 } }
        val beyond = blendBeyond(lone)
        val meets = onCut(plane, startOnPlane) && onCut(wall, startOnSide)
        val run = if (meets || beyond == null) {
            null
        } else {
            SmoothRun(vertex, lone, beyond, between, cornerName, tolerance, fit).joint()
        }
        val onS = run?.contacts?.get(onward.edge to plane)
        val onSide = run?.contacts?.get(onward.edge to side)
        val section = run?.blendEnds?.get(onward.edge)?.singleOrNull()
        return when {
            run == null -> joint().takeIf { meets }
            section == null || !near(onS?.position, startOnPlane) || !near(onSide?.position, startOnSide) -> null
            else -> joint(Triple(checkNotNull(onS), checkNotNull(onSide), section)).let { started ->
                Joint(
                    ends = started.ends.filterKeys { it !in run.ends } + run.ends,
                    contacts = run.contacts.filterKeys { it.first === lone.edge },
                    links = (run.links.keys + started.links.keys).associateWith { run.links[it].orEmpty() + started.links[it].orEmpty() },
                    blendEnds = run.blendEnds.filterKeys { it === lone.edge },
                    corners = run.corners + started.corners,
                )
            }
        }
    }

    /**
     * The joint, the stretch starting from [start] where given: its contacts on the plane and the side and the section
     * between them that the blend it runs out from ends on, as where that blend is handed over to it ([SmoothRun]).
     */
    fun joint(start: Triple<Vertex, Vertex, Edge>? = null): Joint {
        val faded = checkNotNull(stretch)
        val onPlane = start?.first ?: Vertex(faded.onPlane.point(faded.start))
        val onSide = start?.second ?: Vertex(faded.onSide.point(faded.start))
        val out = Vertex(onward.edge.curve.point(faded.end))
        val atBlend = start?.third ?: faded.sectionAt(faded.start, onPlane, onSide)
        val alongPlane = along(faded.onPlane, onPlane, out, vertex.position)
        val alongSide = along(faded.onSide, onSide, out, vertex.position)
        return Joint(
            ends = mapOf(onward.g to onSide, onward.edge to out),
            contacts = mapOf((blended to plane) to onPlane, (blended to wall) to onSide),
            links = mapOf(plane to listOf(alongPlane), side to listOf(alongSide)),
            blendEnds = mapOf(blended to listOf(atBlend)),
            corners = listOf(faded.face(alongPlane, alongSide, listOf(atBlend), name)),
        )
    }
}

/**
 * Where a blend [from], rolled along a curved edge, runs on smoothly at [vertex] into the blend [to] of the edge on, of
 * another size, the two sharing one face and the other face of each running on smoothly into the other's along the third
 * edge there, [g]: as a foot round runs up an inside corner whose upright round is tighter than it. The size eases from
 * the one to the other along a stretch of the edge on ([EasedStretch]), within [room] of it, tangent to both blends.
 */
internal class EasedRun(
    private val vertex: Vertex,
    run: Pair<Ending, Ending>,
    private val g: Edge,
    ease: Ease,
    tolerance: Tolerance,
    private val name: FaceName,
) {
    private val from = run.first
    private val to = run.second
    private val shared = listOf(from.first, from.second).single { it === to.first || it === to.second }
    private val wall = listOf(from.first, from.second).single { it !== shared }
    private val side = listOf(to.first, to.second).single { it !== shared }
    private val stretch = EasedStretch.across(to, vertex, ease, to.edge.parameterOf(vertex.position), tolerance)?.let { trial ->
        // The blend it runs on from ends where its ball first touches the side, on the third edge: where the contacts of
        // balls of its size between the shared face and the side meet that edge, not always in the vertex's section.
        val way = (to.edge.curve as Line).direction
        val onSide = (if (shared === trial.sides.first) trial.onSide else trial.onPlane).point(trial.start)
        tried { meetingNear(Line(onSide, way), g.curve, onSide, tolerance) }?.let { met ->
            EasedStretch.across(to, vertex, ease, trial.start + ((met - onSide) dot way) / (way dot way), tolerance)
        }
    }

    /** Whether the stretch fits and starts on [from]'s own ball where it ends at the vertex. */
    val fits: Boolean = stretch != null && listOf(shared, wall).all { face ->
        val start = (if (face === shared) stretch.onShared else stretch.onOther).point(stretch.start)
        from.contactOn(face).let { it.point(it.parameter(start)) }.distanceTo(start) <= tolerance.linear
    }

    private val EasedStretch.onShared get() = if (shared === sides.first) onPlane else onSide
    private val EasedStretch.onOther get() = if (shared === sides.first) onSide else onPlane

    fun joint(): Joint {
        val eased = checkNotNull(stretch)
        val onSharedStart = Vertex(eased.onShared.point(eased.start))
        val onSideStart = Vertex(eased.onOther.point(eased.start))
        val onSharedEnd = Vertex(eased.onShared.point(eased.end))
        val onSideEnd = Vertex(eased.onOther.point(eased.end))
        val first = shared === eased.sides.first
        val section = { t: Double, a: Vertex, b: Vertex -> if (first) eased.sectionAt(t, a, b) else eased.sectionAt(t, b, a) }
        val atFrom = section(eased.start, onSharedStart, onSideStart)
        val atTo = section(eased.end, onSharedEnd, onSideEnd)
        val alongShared = along(eased.onShared, onSharedStart, onSharedEnd, vertex.position)
        val alongSide = along(eased.onOther, onSideStart, onSideEnd, vertex.position)
        val (alongFirst, alongSecond) = if (first) alongShared to alongSide else alongSide to alongShared
        return Joint(
            ends = mapOf(g to onSideStart),
            contacts = mapOf(
                (from.edge to shared) to onSharedStart,
                (from.edge to wall) to onSideStart,
                (to.edge to shared) to onSharedEnd,
                (to.edge to side) to onSideEnd,
            ),
            links = mapOf(shared to listOf(alongShared), side to listOf(alongSide)),
            blendEnds = mapOf(from.edge to listOf(atFrom), to.edge to listOf(atTo)),
            corners = listOf(eased.face(alongFirst, alongSecond, listOf(atFrom, atTo), name)),
        )
    }
}

/**
 * The two faces of [ball]'s blend, a straight one, the plane first, and how a unit of size moves the centres of balls
 * touching both on the blend's side: off two planes along the bisector, by `(n₁ + n₂) / (1 + n₁·n₂)`; off a plane and a
 * cylinder about an axis along the line, along the plane's normal and along its [Bow]. Null for faces of any other kind,
 * or where a size [ease] passes through has no such ball.
 */
private fun layAcross(ball: Ending, ease: Ease, tolerance: Tolerance): Pair<Pair<Face, Face>, Lay>? {
    val line = ball.edge.curve as? Line ?: return null
    val centre = ball.centre ?: return null
    val direction = line.direction.normalized()
    val foot = line.point(line.parameter(centre))
    val out = centre - foot
    val (plane, other) = listOf(ball.first, ball.second).sortedBy { it.surface !is Plane }
    val flat = plane.surface as? Plane ?: return null
    val towards = { normal: Vec3 -> if ((normal dot out) < 0.0) -normal else normal }
    val normal = towards(flat.frame.z)
    val convex = (plane.normalAt(foot) dot out) < 0.0
    val lay = when (val wall = other.surface) {
        is Plane -> towards(wall.frame.z).let { second -> Lay((normal + second) / (1.0 + (normal dot second)), 0.0, convex) }
        is Cylinder -> {
            val square = { p: Vec3 -> (p - wall.frame.origin).let { it - direction * (it dot direction) } }
            val across = (direction cross normal).normalized()
            val inward = if (square(centre).length > wall.radius) 1.0 else -1.0
            val bow = Bow(across, square(foot) dot across, (square(foot) dot normal) - inward * wall.radius)
            Lay(normal, 0.0, convex, bow).takeIf {
                (wall.frame.z cross direction).length <= tolerance.angular &&
                    bow.holds(minOf(ease.from, ease.to), maxOf(ease.from, ease.to))
            }
        }
        else -> null
    } ?: return null
    return (plane to other) to lay
}

/**
 * Two rolled blends of different sizes whose edges run on smoothly into each other at a corner of three faces, sharing
 * one, the other face of each running on smoothly into the other's along the third edge, not blended ([EasedRun]): the
 * size eases from one to the other along the straight one. Null at any other corner, or where it has no room.
 */
internal fun Corners.easedRun(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? {
    if (faces.size != CORNER_FACES || edges.size != CORNER_FACES) return null
    val blended = edges.filter(::isBlended).takeIf { it.size == 2 && it.all(alone::containsKey) }?.map(alone::getValue) ?: return null
    val (a, b) = blended.takeIf { (a, b) -> a.size != b.size } ?: return null
    val tangent = { e: Edge -> e.curve.derivative(e.parameterOf(vertex.position)).normalized() }
    val g = edges.single { it !== a.edge && it !== b.edge }
    val beside = turns.filter { it.arriving.edge === g || it.leaving.edge === g }.map(Turn::face).distinct()
    val smooth = beside.size == 2 && (beside[0].normalAt(vertex.position) - beside[1].normalAt(vertex.position)).length <= SMOOTH
    if (!smooth || (tangent(a.edge) cross tangent(b.edge)).length > SMOOTH) return null
    return listOf(a to b, b to a).filter { (_, to) -> to.edge.curve is Line }.firstNotNullOfOrNull { run ->
        val (from, to) = run
        val ease = Ease(from.size, to.size, roomAlong(to.edge, vertex), roundRoom = roundRoom(to.edge, from.edge, vertex))
        EasedRun(vertex, run, g, ease, tolerance, cornerName(faces)).takeIf { it.fits }?.joint()
    }
}

/**
 * How much of [edge] a stretch easing from [vertex] may take: part of it where a blend may ease at its other end
 * too, down to an arc there or out to nothing, so that a stretch at each end leaves some of the edge between them;
 * else all of it.
 */
internal fun Corners.roomAlong(edge: Edge, vertex: Vertex): Double {
    val far = if (edge.startVertex === vertex) edge.endVertex else edge.startVertex
    val others = turnsAt(far).flatMap { listOf(it.arriving.edge, it.leaving.edge) }.filter { it !== edge }
    // A blended edge eases there down to an arc it swallows; one not blended, out from a blend that ends there.
    val blended = { e: Edge -> e in sweeps || e in arcs || e in alone }
    val easesThere = others.any { arcs[it]?.swallows == true } || (!blended(edge) && others.any(blended))
    return EasedStretch.lengthOf(edge) * if (easesThere) SHARED else 1.0
}

/**
 * How much of [edge] a stretch easing from [vertex], where the blend of [from] ends, may take to keep its canal regular
 * all round ([Ease.roundRoom]): part of it, and of the edge the blend comes to so at its other end, where it runs on
 * smoothly there too. So the two ends of a blend ease over one length though the edges they run along differ: each was
 * as long as its own edge had room for, a rounded corner's one end twice the other.
 */
internal fun Corners.roundRoom(edge: Edge, from: Edge, vertex: Vertex): Double =
    minOf(EasedStretch.lengthOf(edge), EasedStretch.lengthOf(mirrored(edge, from, vertex)?.first ?: edge)) * SHARED

/**
 * How much of [edge], not blended, the blend of [from], of [size], may take running out along it from [vertex]: no more
 * than it may of the straight edge it runs out along at its other end, so that both run-outs are as long, whichever edge
 * is longer; what the edge has of its own where the other end leaves no room for one.
 */
internal fun Corners.runOutRoom(edge: Edge, from: Edge, vertex: Vertex, size: Double): Double {
    val own = roomAlong(edge, vertex)
    val other = mirrored(edge, from, vertex)?.takeIf { (beyond, _) -> beyond.curve is Line && edge.curve is Line }
    return other?.let { (beyond, at) -> roomAlong(beyond, at) }
        ?.takeIf { it < own && Easing(size, 0.0, 0.0, it).keepsCirclesApart(1.0) } ?: own
}

/** The edge the blend of [from] runs on along at its other end, as it does along [edge] from [vertex], and the vertex there. */
private fun Corners.mirrored(edge: Edge, from: Edge, vertex: Vertex): Pair<Edge, Vertex>? {
    val passed = linkedSetOf(from)
    var at = from.otherEnd(vertex)
    var beyond = onwardAt(at, from)
    // Where it runs out along an edge not blended, it is rolled first along every blended edge between its two ends.
    val rolledOver = { next: Edge -> !isBlended(edge) && isBlended(next) && passed.add(next) }
    while (beyond != null && rolledOver(beyond)) {
        at = beyond.otherEnd(at)
        beyond = onwardAt(at, beyond)
    }
    return beyond?.takeIf { it !in passed && isBlended(it) == isBlended(edge) }?.let { it to at }
}

private fun Edge.otherEnd(vertex: Vertex): Vertex = if (startVertex === vertex) endVertex else startVertex

/** The one edge at [vertex] that [edge] runs on into smoothly. */
private fun Corners.onwardAt(vertex: Vertex, edge: Edge): Edge? {
    val tangent = { e: Edge -> e.curve.derivative(e.parameterOf(vertex.position)).normalized() }
    return turnsAt(vertex).flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
        .singleOrNull { it !== edge && (tangent(it) cross tangent(edge)).length <= SMOOTH }
}
