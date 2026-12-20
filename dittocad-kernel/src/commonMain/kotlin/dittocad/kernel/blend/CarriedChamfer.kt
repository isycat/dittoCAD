package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chamfers one edge (or a tangent chain of edges) by building the exact chamfer wedge carried past its free ends and
 * applying a Boolean subtraction (convex) or union (concave), mirroring [CarriedCut] for [Section.Flat].
 * Handles straight edges (between planes and/or parallel cylinders) and circular edges (between coaxial planes,
 * cylinders, and cones, both closed and partial arcs).
 */
internal object CarriedChamfer {
    fun of(body: Body, edges: List<Edge>, section: Section.Flat, name: String, asked: Tolerance): Body? {
        if (edges.isEmpty()) return null
        val fit = asked.over(body)
        val ends = edges.filterNot(Edge::isClosed).flatMap { listOf(it.startVertex, it.endVertex) }
        val joints = ends.filterTo(LinkedHashSet()) { vertex -> ends.count { it === vertex } > 1 }
        val spec = ChamferSpec(section, name, fit)
        return outcomeOf {
            var current = body
            for (edge in edges) {
                val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return@outcomeOf null
                current = ChamferContext(body, edge, faces, joints, spec).apply(current)
                    ?: return@outcomeOf null
            }
            current.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
        }.orNull()
    }
}

private class ChamferSpec(val section: Section.Flat, val name: String, val fit: Tolerance)

private class ChamferTry(val body: Body, val pastLow: Boolean, val pastHigh: Boolean) {
    val clean: Boolean get() = !pastLow && !pastHigh
}

private class ChamferContext(val body: Body, val edge: Edge, faces: List<Face>, val joints: Set<Vertex>, val spec: ChamferSpec) {
    val first: Face
    val second: Face
    val d1: Double
    val d2: Double
    val convex: Boolean
    val section: Section.Flat get() = spec.section
    val name: String get() = spec.name
    val fit: Tolerance get() = spec.fit
    val size: Double = max(section.distance, section.second)
    private val own: Set<FaceName>

    init {
        val useA = faces[0].loops.flatMap(Loop::coedges).first { it.edge === edge }
        first = if (useA.forward) faces[0] else faces[1]
        second = if (useA.forward) faces[1] else faces[0]
        own = setOf(first.name, second.name)
        val alongFirst = first.name in section.along || section.along.isEmpty()
        d1 = if (alongFirst) section.distance else section.second
        d2 = if (alongFirst) section.second else section.distance
        val mid = edge.midpoint
        val travel = edge.curve.derivative((edge.start + edge.end) * 0.5).normalized()
        val intoFirst = (first.normalAt(mid) cross travel).normalized()
        convex = (intoFirst dot second.normalAt(mid)) < 0.0
    }

    val walls: List<Face> by lazy {
        listOf(first, second).flatMap { face ->
            face.edges.filter { it !== edge }.flatMap { between ->
                body.facesOn(between).filter { other ->
                    other.name !in own && other.surface is Plane && rises(face, other, between) == convex
                }
            }
        }.distinct().filter { wall ->
            val ahead = { p: Vec3 ->
                (wall.surface.signedDistance(p) * (if (wall.forward) 1.0 else -1.0)) * (if (convex) 1.0 else -1.0)
            }
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { ahead(it) >= -fit.linear }
        }
    }

    private fun rises(face: Face, other: Face, between: Edge): Boolean {
        val use = face.loops.flatMap(Loop::coedges).firstOrNull { it.edge === between } ?: return false
        val at = between.midpoint
        val runs = between.curve.derivative((between.start + between.end) * 0.5).normalized() * (if (use.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross runs) dot other.normalAt(at)) > fit.angular
    }

    fun apply(on: Body): Body? = when (val curve = edge.curve) {
        is Line -> StraightChamfer(this).apply(on, curve)
            ?: GeneralChamfer(this).apply(on, curve)
            ?: PlanarBevelChamfer(this).apply(on, curve)
        is Circle -> CircularChamfer(this).apply(on, curve)
            ?: GeneralChamfer(this).apply(on, curve)
            ?: PlanarBevelChamfer(this).apply(on, curve)
        else -> GeneralChamfer(this).apply(on, curve) ?: PlanarBevelChamfer(this).apply(on, curve)
    }

    fun ended(tool: Body): Body = walls.fold(tool) { left, wall ->
        val plane = wall.surface as Plane
        val outward = plane.frame.z * (if (wall.forward == convex) 1.0 else -1.0)
        val box = left.bounds
        val half = box.size * 0.5
        val minDot = ((box.center - plane.frame.origin) dot outward) -
            (abs(outward.x) * half.x + abs(outward.y) * half.y + abs(outward.z) * half.z)
        if (minDot > fit.linear) return@fold left
        val reach = box.size.length + (box.center - plane.frame.origin).length
        val frame = Frame.fromZ(plane.frame.origin, outward)
        val corner = plane.frame.origin - (frame.x + frame.y) * reach - frame.z * (2.0 * reach)
        val past = Solids.box(Vec3(2.0 * reach, 2.0 * reach, 2.0 * reach), "$name.past", Frame(corner, frame.x, frame.y), fit).orFail()
        Booleans.subtract(left, past, fit).orFail()
    }

    fun holdsEdge(lump: Body): Boolean = lump.bounds.contains(edge.midpoint, max(fit.linear, body.fit))

    fun cut(on: Body, tool: Body): Pair<Body, List<Body>> = if (convex) {
        val (made, taken) = Booleans.subtractSeeingTaken(on, tool, fit).orFail()
        made to taken.ifEmpty { Booleans.intersect(on, tool, fit).orFail().shells.map { Body(it) } }
    } else {
        Booleans.union(on, tool, fit).orFail() to Booleans.subtract(tool, on, fit).orFail().shells.map { Body(it) }
    }

    fun isolatedCut(on: Body, tool: Body, mine: List<Body>, lumps: List<Body>): Body? =
        isolateCutLump(tool, mine to lumps, Triple(size, name, fit), { cut(on, it) }, ::holdsEdge)

    fun sectionTriangle(frame: Frame, mid: Vec3, pA: Vec3, pB: Vec3, extOverride: Double? = null): List<Vec2>? {
        val (a, b, m) = Triple(to2(frame, pA), to2(frame, pB), to2(frame, mid))
        val (dir, nOut, depth) = triangleFrame(a, b, m) ?: return null
        val concaveShare = size * 0.05
        val depthShare = depth * 0.25
        val minExt = fit.linear * 4.0
        val ext = extOverride ?: if (convex) size else min(concaveShare, depthShare).coerceAtLeast(minExt)
        val pts = listOf(a - dir * ext, b + dir * ext, m + nOut * (depth + ext))
        return ccw(pts)
    }

    fun meridianTriangle(frame: Frame, mid: Vec3, pA: Vec3, pB: Vec3): List<Vec2>? {
        val (a, b, m) = Triple(to2(frame, pA), to2(frame, pB), to2(frame, mid))
        val (dir, nOut, depth) = triangleFrame(a, b, m) ?: return null
        // Keep all revolved triangle vertices strictly at r > 0 so the revolved tool never crosses the axis.
        val extA = if (dir.x > fit.angular) min(size, (a.x - fit.linear * 2.0) / dir.x).coerceAtLeast(0.0) else size
        val extB = if (dir.x < -fit.angular) min(size, (b.x - fit.linear * 2.0) / -dir.x).coerceAtLeast(0.0) else size
        val apexExt = if (nOut.x < -fit.angular) {
            min(depth + size, (m.x - fit.linear * 2.0) / -nOut.x).coerceAtLeast(fit.linear)
        } else {
            depth + size
        }
        val pts = listOf(a - dir * extA, b + dir * extB, m + nOut * apexExt)
        return pts.takeIf { it.all { p -> p.x > fit.linear } }?.let(::ccw)
    }

    private fun to2(frame: Frame, p: Vec3): Vec2 = frame.toLocal(p).let { Vec2(it.x, it.y) }

    private fun triangleFrame(a: Vec2, b: Vec2, m: Vec2): Triple<Vec2, Vec2, Double>? {
        val chord = b - a
        val len = chord.length
        if (len <= fit.linear) return null
        val dir = Vec2(chord.x / len, chord.y / len)
        val rawN = Vec2(-dir.y, dir.x)
        val toCorner = m - a
        val cross = rawN.x * toCorner.x + rawN.y * toCorner.y
        if (abs(cross) <= fit.linear) return null
        val nOut = if (cross > 0.0) rawN else Vec2(-rawN.x, -rawN.y)
        return Triple(dir, nOut, abs(cross))
    }

    private fun ccw(pts: List<Vec2>): List<Vec2> {
        val area2 = (pts[1].x - pts[0].x) * (pts[2].y - pts[0].y) - (pts[1].y - pts[0].y) * (pts[2].x - pts[0].x)
        return if (area2 > 0.0) pts else pts.asReversed()
    }
}

private class StraightChamfer(private val ctx: ChamferContext) {
    private val edge = ctx.edge
    private val fit = ctx.fit
    private val size = ctx.size

    private class LineSetup(
        val line: Line,
        val dir: Vec3,
        val frame: Frame,
        val poly: List<Vec2>,
        val range: ClosedFloatingPointRange<Double>,
        val freeEnds: Pair<Boolean, Boolean>,
    )

    fun apply(on: Body, line: Line): Body? {
        val setup = prepare(line) ?: return null
        val firstTry = outcomeOf { runMode(on, setup, false, false) }.orNull()
        if (firstTry != null && firstTry.clean) return firstTry.body
        val secondTry = outcomeOf { runMode(on, setup, firstTry?.pastLow ?: true, firstTry?.pastHigh ?: true) }.orNull()
        return secondTry?.takeIf { it.clean }?.body
    }

    private fun prepare(line: Line): LineSetup? {
        val mid = edge.midpoint
        val t = line.direction.normalized()
        val intoA = (ctx.first.normalAt(mid) cross t).normalized()
        val intoB = (t cross ctx.second.normalAt(mid)).normalized()
        val pA = offsetOnStraight(ctx.first, mid, t, intoA, ctx.d1)
        val pB = offsetOnStraight(ctx.second, mid, t, intoB, ctx.d2)
        val frame = Frame.fromZ(line.origin, t)
        val poly = if (pA != null && pB != null && pA.distanceTo(pB) > fit.linear) ctx.sectionTriangle(frame, mid, pA, pB) else null
        return poly?.let {
            val from = min(edge.start, edge.end)
            val to = max(edge.start, edge.end)
            val freeLow = (if (edge.start <= edge.end) edge.startVertex else edge.endVertex) !in ctx.joints
            val freeHigh = (if (edge.start <= edge.end) edge.endVertex else edge.startVertex) !in ctx.joints
            LineSetup(line, t, frame, it, from..to, freeLow to freeHigh)
        }
    }

    private fun padFor(free: Boolean, stopped: Boolean, carry: Double): Double = when {
        ctx.convex && free && !stopped -> carry
        ctx.walls.isEmpty() -> 0.0
        else -> size
    }

    private fun runMode(on: Body, setup: LineSetup, stopLow: Boolean, stopHigh: Boolean): ChamferTry? {
        val carry = max(size * 4.0, (setup.range.endInclusive - setup.range.start) * 0.5)
        val low = setup.range.start - padFor(setup.freeEnds.first, stopLow, carry)
        val high = setup.range.endInclusive + padFor(setup.freeEnds.second, stopHigh, carry)
        val clipped = extrudeClipped(setup, low, high)
        val (made, lumps) = ctx.cut(on, clipped)
        val mine = lumps.filter(ctx::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) return null
        val ps = mine.flatMap { it.vertices }.map { (it.position - setup.line.origin) dot setup.dir }
        val slack = size + max(fit.linear, ctx.body.fit)
        val pastLow = setup.freeEnds.first && !stopLow && ps.any { it < setup.range.start - slack }
        val pastHigh = setup.freeEnds.second && !stopHigh && ps.any { it > setup.range.endInclusive + slack }
        val done = if (mine.size == lumps.size || pastLow || pastHigh) {
            made
        } else {
            trimAndCut(on, setup, low..high, ps, Triple(clipped, mine, lumps))
        }
        return done?.let { ChamferTry(it, pastLow, pastHigh) }
    }

    private fun extrudeClipped(setup: LineSetup, low: Double, high: Double): Body {
        val toolFrame = Frame(setup.line.point(low), setup.frame.x, setup.frame.y)
        val wedge = Solids.extrude(Profile.polygon(setup.poly), toolFrame, high - low, "${ctx.name}.chamfer", fit).orFail()
        return ctx.ended(wedge)
    }

    private fun trimAndCut(
        on: Body,
        setup: LineSetup,
        bounds: ClosedFloatingPointRange<Double>,
        ps: List<Double>,
        fallback: Triple<Body, List<Body>, List<Body>>,
    ): Body? {
        val lo = max(bounds.start, ps.min() - size)
        val hi = min(bounds.endInclusive, ps.max() + size)
        val (m2, l2) = ctx.cut(on, extrudeClipped(setup, lo, hi))
        return if (l2.all(ctx::holdsEdge)) m2 else ctx.isolatedCut(on, fallback.first, fallback.second, fallback.third)
    }

    private fun offsetOnStraight(face: Face, mid: Vec3, t: Vec3, into: Vec3, dist: Double): Vec3? = when (val s = face.surface) {
        is Plane -> mid + into * dist
        is Cylinder -> offsetOnCylinder(s, mid, t, into, dist)
        else -> null
    }

    private fun offsetOnCylinder(s: Cylinder, mid: Vec3, t: Vec3, into: Vec3, dist: Double): Vec3? {
        val theta = dist / s.radius
        val valid = (s.frame.z cross t).length <= fit.angular && theta < PI - fit.angular
        if (!valid) return null
        val center = s.frame.origin + s.frame.z * ((mid - s.frame.origin) dot s.frame.z)
        val r0 = (mid - center).normalized()
        return center + (r0 * cos(theta) + into * sin(theta)) * s.radius
    }
}

private class CircularChamfer(private val ctx: ChamferContext) {
    private val edge = ctx.edge
    private val fit = ctx.fit
    private val size = ctx.size
    private val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    private class CircleSetup(val circle: Circle, val meridianFrame: Frame, val poly: List<Vec2>)

    private class ArcSpec(
        val setup: CircleSetup,
        val range: ClosedFloatingPointRange<Double>,
        val freeEnds: Pair<Boolean, Boolean>,
        val carry: Double,
        val wallReach: Double,
    )

    fun apply(on: Body, circle: Circle): Body? {
        val setup = prepare(circle) ?: return null
        if (edge.isClosed) {
            val profile = Profile.polygon(setup.poly)
            val tool = Solids.revolve(profile, setup.meridianFrame, revAxis, TWO_PI, "${ctx.name}.chamfer", fit).orNull() ?: return null
            val (made, lumps) = ctx.cut(on, ctx.ended(tool))
            return made.takeIf { lumps.any(ctx::holdsEdge) && lumps.all(ctx::holdsEdge) }
        }
        return applyArc(on, setup)
    }

    private fun prepare(circle: Circle): CircleSetup? {
        val axis = circle.frame.z
        val origin = circle.frame.origin
        if (!coaxialWith(ctx.first, origin, axis) || !coaxialWith(ctx.second, origin, axis)) return null
        val mid = circle.point((edge.start + edge.end) * 0.5)
        val radial = ((mid - origin) - axis * ((mid - origin) dot axis)).normalized()
        val tangent = (axis cross radial).normalized()
        val intoA = (ctx.first.normalAt(mid) cross tangent).normalized()
        val intoB = (tangent cross ctx.second.normalAt(mid)).normalized()
        val pA = offsetOnCoaxial(ctx.first, mid, axis to radial, intoA, ctx.d1)
        val pB = offsetOnCoaxial(ctx.second, mid, axis to radial, intoB, ctx.d2)
        val meridianFrame = Frame(origin, radial, axis)
        val poly = if (pA != null && pB != null && validCoaxialPair(origin, radial, pA, pB)) {
            ctx.meridianTriangle(meridianFrame, mid, pA, pB)
        } else {
            null
        }
        return poly?.let { CircleSetup(circle, meridianFrame, it) }
    }

    private fun validCoaxialPair(origin: Vec3, radial: Vec3, pA: Vec3, pB: Vec3): Boolean =
        pA.distanceTo(pB) > fit.linear && ((pA - origin) dot radial) > fit.linear && ((pB - origin) dot radial) > fit.linear

    private fun applyArc(on: Body, setup: CircleSetup): Body? {
        val from = min(edge.start, edge.end)
        val to = max(edge.start, edge.end)
        val freeLow = (if (edge.start <= edge.end) edge.startVertex else edge.endVertex) !in ctx.joints
        val freeHigh = (if (edge.start <= edge.end) edge.endVertex else edge.startVertex) !in ctx.joints
        val rest = TWO_PI - (to - from)
        val maxCarryShare = rest * 0.45
        val minCarry = max(size * 4.0 / setup.circle.radius, (to - from) * 0.5)
        val wallShare = rest * 0.2
        val wallReach = if (ctx.walls.isEmpty()) 0.0 else min(wallShare, size / setup.circle.radius)
        val arc = ArcSpec(setup, from..to, freeLow to freeHigh, min(maxCarryShare, minCarry), wallReach)
        val firstTry = outcomeOf { runArcMode(on, arc, false, false) }.orNull()
        if (firstTry != null && firstTry.clean) return firstTry.body
        val secondTry = outcomeOf { runArcMode(on, arc, firstTry?.pastLow ?: true, firstTry?.pastHigh ?: true) }.orNull()
        return secondTry?.takeIf { it.clean }?.body
    }

    private fun arcPad(free: Boolean, stopped: Boolean, arc: ArcSpec): Double =
        if (ctx.convex && free && !stopped) arc.carry else arc.wallReach

    private fun arcAngles(circle: Circle, range: ClosedFloatingPointRange<Double>, mine: List<Body>): List<Double> {
        val midA = (range.start + range.endInclusive) * 0.5
        return mine.flatMap { it.vertices }.map { v ->
            val a = circle.parameter(v.position)
            a + TWO_PI * round((midA - a) / TWO_PI)
        }
    }

    private fun runArcMode(on: Body, arc: ArcSpec, stopLow: Boolean, stopHigh: Boolean): ChamferTry? {
        val low = arc.range.start - arcPad(arc.freeEnds.first, stopLow, arc)
        val high = arc.range.endInclusive + arcPad(arc.freeEnds.second, stopHigh, arc)
        val tool = revolveClipped(arc.setup, low, (high - low).coerceAtMost(TWO_PI))
        val (made, lumps) = ctx.cut(on, tool)
        val mine = lumps.filter(ctx::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) return null
        val angles = arcAngles(arc.setup.circle, arc.range, mine)
        val slack = (size + max(fit.linear, ctx.body.fit)) / arc.setup.circle.radius
        val pastLow = arc.freeEnds.first && !stopLow && angles.any { it < arc.range.start - slack }
        val pastHigh = arc.freeEnds.second && !stopHigh && angles.any { it > arc.range.endInclusive + slack }
        val done = if (mine.size == lumps.size || pastLow || pastHigh) {
            made
        } else {
            trimArcAndCut(on, arc.setup, low..high, angles, Triple(tool, mine, lumps))
        }
        return done?.let { ChamferTry(it, pastLow, pastHigh) }
    }

    private fun revolveClipped(setup: CircleSetup, startAngle: Double, sweep: Double): Body {
        val circle = setup.circle
        val startRadial = circle.frame.x * cos(startAngle) + circle.frame.y * sin(startAngle)
        val revFrame = Frame(circle.frame.origin, startRadial, circle.frame.z)
        return ctx.ended(Solids.revolve(Profile.polygon(setup.poly), revFrame, revAxis, sweep, "${ctx.name}.chamfer", fit).orFail())
    }

    private fun trimArcAndCut(
        on: Body,
        setup: CircleSetup,
        bounds: ClosedFloatingPointRange<Double>,
        angles: List<Double>,
        fallback: Triple<Body, List<Body>, List<Body>>,
    ): Body? {
        val lo = max(bounds.start, angles.min() - size / setup.circle.radius)
        val hi = min(bounds.endInclusive, angles.max() + size / setup.circle.radius)
        if (hi - lo >= TWO_PI - fit.angular) return ctx.isolatedCut(on, fallback.first, fallback.second, fallback.third)
        val (m2, l2) = ctx.cut(on, revolveClipped(setup, lo, hi - lo))
        return if (l2.all(ctx::holdsEdge)) m2 else ctx.isolatedCut(on, fallback.first, fallback.second, fallback.third)
    }

    private fun coaxialWith(face: Face, origin: Vec3, axis: Vec3): Boolean = when (val s = face.surface) {
        is Plane -> (s.frame.z cross axis).length <= fit.angular
        is Cylinder -> (s.frame.z cross axis).length <= fit.angular && s.frame.offAxis(origin) <= fit.linear
        is Cone -> (s.frame.z cross axis).length <= fit.angular && s.frame.offAxis(origin) <= fit.linear
        else -> false
    }

    private fun offsetOnCoaxial(face: Face, mid: Vec3, meridian: Pair<Vec3, Vec3>, into: Vec3, dist: Double): Vec3? = when (face.surface) {
        is Plane, is Cylinder, is Cone -> {
            val (axis, radial) = meridian
            // Project into direction onto the (radial, axis) meridian plane to keep exact distance along the meridian line.
            val m = radial * (into dot radial) + axis * (into dot axis)
            if (m.length <= fit.angular) null else mid + m.normalized() * dist
        }
        else -> null
    }
}

private class GeneralChamfer(private val ctx: ChamferContext) {
    private val edge = ctx.edge
    private val fit = ctx.fit
    private val size = ctx.size

    private class CurveSpec(
        val curve: Curve,
        val from: Double,
        val to: Double,
        val startV: Vertex,
        val endV: Vertex,
        val speeds: Triple<Double, Double, Double>,
    ) {
        val span: Double = to - from
        val speedStart: Double get() = speeds.first
        val speedMid: Double get() = speeds.second
        val speedEnd: Double get() = speeds.third
    }

    private class EndCarry(val free: Boolean, val stopped: Boolean, val vertex: Vertex, val speed: Double)

    /** General swept 3-rail ruled BSplineSurface chamfer wedge for any open curve between any two smooth surfaces. */
    fun apply(on: Body, curve: Curve): Body? {
        val spec = curveSpec(curve) ?: return null
        val buildWedge = generalWedgeBuilder(spec) ?: return applyTight(on, spec)
        val tryMode = { stopLow: Boolean, stopHigh: Boolean, carryFreeConcave: Boolean ->
            outcomeOf { runMode(on, spec, buildWedge, Triple(stopLow, stopHigh, carryFreeConcave)) }.orNull()
        }
        val firstTry = tryMode(false, false, false)
        val chosen = firstTry?.takeIf { it.clean }?.body
            ?: tryMode(firstTry?.pastLow ?: true, firstTry?.pastHigh ?: true, false)?.takeIf { it.clean }?.body
            ?: tryMode(true, true, false)?.takeIf { it.clean }?.body
            ?: if (!ctx.convex) tryMode(false, false, true)?.takeIf { it.clean }?.body else null
        return chosen ?: applyTight(on, spec)
    }

    private fun curveSpec(curve: Curve): CurveSpec? {
        if (edge.isClosed) return null
        val from = min(edge.start, edge.end)
        val to = max(edge.start, edge.end)
        val span = to - from
        val speedMid = curve.derivative((from + to) * 0.5).length
        val speedStart = curve.derivative(from).length
        val speedEnd = curve.derivative(to).length
        val valid = span > 0.0 && span * speedMid > fit.linear && speedStart * span > fit.linear && speedEnd * span > fit.linear
        if (!valid) return null
        val reversed = edge.start > edge.end
        val startV = if (reversed) edge.endVertex else edge.startVertex
        val endV = if (reversed) edge.startVertex else edge.endVertex
        return CurveSpec(curve, from, to, startV, endV, Triple(speedStart, speedMid, speedEnd))
    }

    private fun runMode(
        on: Body,
        spec: CurveSpec,
        buildWedge: (Double, Double) -> Body?,
        flags: Triple<Boolean, Boolean, Boolean>,
    ): ChamferTry? {
        val (stopLow, stopHigh, carryFreeConcave) = flags
        val freeLow = spec.startV !in ctx.joints
        val freeHigh = spec.endV !in ctx.joints
        val low = spec.from - carryStep(EndCarry(freeLow, stopLow, spec.startV, spec.speedStart), spec.span, carryFreeConcave)
        val high = spec.to + carryStep(EndCarry(freeHigh, stopHigh, spec.endV, spec.speedEnd), spec.span, carryFreeConcave)
        val wedge = buildWedge(low, high) ?: return null
        val tool = ctx.ended(wedge)
        val (made, lumps) = ctx.cut(on, tool)
        val mine = lumps.filter(ctx::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) return null
        val ps = reachedParams(spec, mine)
        val slack = size + max(fit.linear, ctx.body.fit)
        val pastLow = freeLow && !stopLow && ps.any { it < spec.from - slack / spec.speedStart }
        val pastHigh = freeHigh && !stopHigh && ps.any { it > spec.to + slack / spec.speedEnd }
        val done = if (mine.size == lumps.size || pastLow || pastHigh) {
            made
        } else {
            trimAndCut(on, spec, buildWedge, low..high, Triple(ps, tool, mine to lumps))
        }
        val sound = done?.takeIf { pastLow || pastHigh || BodyCheck.findingsSince(it, listOf(on), fit).isEmpty() }
        return sound?.let { ChamferTry(it, pastLow, pastHigh) }
    }

    private fun reachedParams(spec: CurveSpec, mine: List<Body>): List<Double> {
        val midT = (spec.from + spec.to) * 0.5
        val period = spec.curve.period
        return mine.flatMap { it.vertices }.map { v ->
            val a = spec.curve.parameter(v.position)
            if (period != null) a + period * round((midT - a) / period) else a
        }
    }

    private fun trimAndCut(
        on: Body,
        spec: CurveSpec,
        buildWedge: (Double, Double) -> Body?,
        bounds: ClosedFloatingPointRange<Double>,
        data: Triple<List<Double>, Body, Pair<List<Body>, List<Body>>>,
    ): Body? {
        val (ps, tool, lumpSets) = data
        val lo = max(bounds.start, ps.min() - size / spec.speedStart)
        val hi = min(bounds.endInclusive, ps.max() + size / spec.speedEnd)
        return buildWedge(lo, hi)?.let(ctx::ended)?.let { trimmed ->
            val (m2, l2) = ctx.cut(on, trimmed)
            if (l2.all(ctx::holdsEdge)) m2 else null
        } ?: ctx.isolatedCut(on, tool, lumpSets.first, lumpSets.second)
    }

    private fun carryStep(end: EndCarry, span: Double, carryFreeConcave: Boolean): Double {
        val wallTolerance = max(fit.linear, ctx.body.fit) * 4.0
        val wallHere = ctx.walls.any { abs(it.surface.signedDistance(end.vertex.position)) <= wallTolerance }
        val quarterSpan = span * 0.25
        return when {
            !end.free || end.stopped -> 0.0
            ctx.convex -> max(size * 2.0 / end.speed, quarterSpan)
            wallHere -> size / end.speed
            carryFreeConcave -> min(size / end.speed, quarterSpan)
            else -> 0.0
        }
    }

    private fun generalWedgeBuilder(spec: CurveSpec): ((Double, Double) -> Body?)? {
        val startSec = chamferSection(spec.curve, spec.span, spec.from, tight = false) ?: return null
        val endSec = chamferSection(spec.curve, spec.span, spec.to, tight = false) ?: return null
        val midSec = chamferSection(spec.curve, spec.span, (spec.from + spec.to) * 0.5, tight = false) ?: return null
        val checkShares = listOf(0.25, 0.5, 0.75)
        if (checkShares.any { chamferSection(spec.curve, spec.span, spec.from + spec.span * it, tight = false) == null }) return null
        val midCross = (midSec.second - midSec.first) cross (midSec.third - midSec.first)
        val flipOrder = (midCross dot spec.curve.derivative((spec.from + spec.to) * 0.5)) < 0.0
        val ordered = { s: Triple<Vec3, Vec3, Vec3> -> if (flipOrder) Triple(s.second, s.first, s.third) else s }
        val s0 = ordered(startSec)
        val s1 = ordered(endSec)
        val tangentStart = spec.curve.derivative(spec.from)
        val tangentEnd = spec.curve.derivative(spec.to)
        val evalAt = { t: Double ->
            when {
                t <= spec.from -> (tangentStart * (t - spec.from)).let { d -> Triple(s0.first + d, s0.second + d, s0.third + d) }
                t >= spec.to -> (tangentEnd * (t - spec.to)).let { d -> Triple(s1.first + d, s1.second + d, s1.third + d) }
                else -> ordered(chamferSection(spec.curve, spec.span, t, tight = false) ?: startSec)
            }
        }
        val h = spec.span * sqrt(fit.linear / max(spec.span * spec.speedMid, 1.0)).coerceIn(1e-6, 1e-3)
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            when {
                t < spec.from -> tangentStart
                t > spec.to -> tangentEnd
                else -> {
                    val a = max(spec.from, t - h)
                    val b = min(spec.to, t + h)
                    (pick(evalAt(b)) - pick(evalAt(a))) / (b - a)
                }
            }
        }
        return { low, high ->
            val breaks = listOf(spec.from, spec.to).filter { it > low && it < high }
            val rails = fitThreeRails(evalAt, derivAt, low..high, breaks)
            buildRuledWedge(low, high, rails)
        }
    }

    /** Tight-overhang stopped chamfer wedge for narrow teeth/knurls where a full-size overhang grazes adjacent teeth. */
    private fun applyTight(on: Body, spec: CurveSpec): Body? {
        val midSec = chamferSection(spec.curve, spec.span, (spec.from + spec.to) * 0.5, tight = true) ?: return null
        val rawStart = chamferSection(spec.curve, spec.span, spec.from, tight = true) ?: return null
        val checkShares = listOf(0.25, 0.5, 0.75, 1.0)
        if (checkShares.any { chamferSection(spec.curve, spec.span, spec.from + spec.span * it, tight = true) == null }) return null
        val midCross = (midSec.second - midSec.first) cross (midSec.third - midSec.first)
        val flipOrder = (midCross dot spec.curve.derivative((spec.from + spec.to) * 0.5)) < 0.0
        val ordered = { s: Triple<Vec3, Vec3, Vec3> -> if (flipOrder) Triple(s.second, s.first, s.third) else s }
        val startSec = ordered(rawStart)
        val h = spec.span * sqrt(fit.linear / max(spec.span * spec.speedMid, 1.0)).coerceIn(1e-6, 1e-3)
        val evalAt = { t: Double -> ordered(chamferSection(spec.curve, spec.span, t, tight = true) ?: startSec) }
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            val a = max(spec.from, t - h)
            val b = min(spec.to, t + h)
            (pick(evalAt(b)) - pick(evalAt(a))) / (b - a)
        }
        val wedge = buildRuledWedge(spec.from, spec.to, fitThreeRails(evalAt, derivAt, spec.from..spec.to, emptyList())) ?: return null
        return outcomeOf {
            val clipped = ctx.ended(wedge)
            val (made, lumps) = ctx.cut(on, clipped)
            val mine = lumps.filter(ctx::holdsEdge)
            when {
                mine.isEmpty() -> null
                mine.size == lumps.size -> made
                else -> ctx.isolatedCut(on, clipped, mine, lumps)
            }
        }.orNull()
    }

    private fun fitThreeRails(
        evalAt: (Double) -> Triple<Vec3, Vec3, Vec3>,
        derivAt: (Double, (Triple<Vec3, Vec3, Vec3>) -> Vec3) -> Vec3,
        range: ClosedFloatingPointRange<Double>,
        breaks: List<Double>,
    ): List<BSplineCurve> = hermitesThrough(
        listOf(
            { t: Double -> evalAt(t).first } to { t: Double -> derivAt(t) { it.first } },
            { t: Double -> evalAt(t).second } to { t: Double -> derivAt(t) { it.second } },
            { t: Double -> evalAt(t).third } to { t: Double -> derivAt(t) { it.third } },
        ),
        range.start,
        range.endInclusive,
        fit.linear,
        breaks,
    )

    private fun chamferSection(curve: Curve, span: Double, t: Double, tight: Boolean): Triple<Vec3, Vec3, Vec3>? {
        val p = curve.point(t)
        val travel = curve.derivative(t).takeIf { it.length * span > fit.linear }?.normalized() ?: return null
        val intoA = (ctx.first.normalAt(p) cross travel).takeIf { it.length > fit.angular }?.normalized()
        val intoB = (travel cross ctx.second.normalAt(p)).takeIf { it.length > fit.angular }?.normalized()
        if (intoA == null || intoB == null) return null
        val pA = offsetOnSurface(ctx.first, p, travel, intoA, ctx.d1)
        val pB = offsetOnSurface(ctx.second, p, travel, intoB, ctx.d2)
        val chord = pB - pA
        return chord.takeIf { it.length > fit.linear }?.let { c ->
            val dir = c / c.length
            val toCorner = p - pA
            val perp = toCorner - dir * (toCorner dot dir)
            perp.length.takeIf { it > fit.linear }?.let { depth ->
                val ext = sectionExtension(depth, tight)
                Triple(pA - dir * ext, pB + dir * ext, p + (perp / depth) * (depth + ext))
            }
        }
    }

    private fun sectionExtension(depth: Double, tight: Boolean): Double {
        val concaveCap = size * 0.05
        val depthShare = depth * 0.25
        val tightShare = size * 0.1
        val minExt = fit.linear * 4.0
        return when {
            !ctx.convex -> min(concaveCap, depthShare).coerceAtLeast(minExt)
            tight -> max(tightShare, minExt)
            else -> size
        }
    }

    /** Point on [face]'s surface at exact distance [dist] from [p] along [into] in the plane normal to [travel]. */
    private fun offsetOnSurface(face: Face, p: Vec3, travel: Vec3, into: Vec3, dist: Double): Vec3 {
        val fallback = p + into * dist
        if (face.surface is Plane) return fallback
        val surface = face.surface
        var q = fallback
        var failed = false
        var converged = false
        val maxSteps = 8
        var step = 0
        while (step < maxSteps && !failed && !converged) {
            val uv = surface.parameters(q)
            val ns = surface.normal(uv)
            val f1 = (q - surface.point(uv)) dot ns
            val f2 = (q - p) dot travel
            val diff = q - p
            val r = diff.length
            val c1 = if (r > fit.linear) travel cross (diff / r) else Vec3.ZERO
            val det = ns dot c1
            val f3 = r - dist
            when {
                r <= fit.linear -> failed = true
                abs(f1) <= fit.linear && abs(f2) <= fit.linear && abs(f3) <= fit.linear -> converged = true
                abs(det) <= fit.angular -> failed = true
                else -> {
                    val u = diff / r
                    q -= (c1 * f1 + (u cross ns) * f2 + (ns cross travel) * f3) / det
                }
            }
            step++
        }
        val fitMargin = fit.linear * 4.0
        val errS = surface.point(surface.parameters(q)).distanceTo(q)
        val errT = abs((q - p) dot travel)
        val errD = abs(q.distanceTo(p) - dist)
        return q.takeIf { !failed && errS <= fitMargin && errT <= fitMargin && errD <= fitMargin } ?: fallback
    }

    private fun ruledPrismSide(ca: BSplineCurve, cb: BSplineCurve, edges: List<Edge>, midU: Double, tag: String): Face {
        val (ea, eb, capA, capB) = edges
        val net = ca.points.zip(cb.points) { p, q -> listOf(p, q) }
        val surf = BSplineSurface(ca.degree, 1, ca.knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        // u runs low->high, v runs ca->cb. Triangle (v0, v1, v2) has (v1-v0) x (v2-v0) along +u, so outward normal is dv x du.
        val orientedLoop = Loop(listOf(Coedge(capA, true), Coedge(eb, true), Coedge(capB, false), Coedge(ea, false)))
        val du = (ca.derivative(midU) + cb.derivative(midU)) * 0.5
        val dv = cb.point(midU) - ca.point(midU)
        val fwd = (surf.normal(Vec2(midU, 0.5)) dot (dv cross du)) > 0.0
        return Face(surf, fwd, listOf(orientedLoop), FaceName("${ctx.name}.chamfer.$tag"), setOf(FaceName("${ctx.name}.chamfer.$tag")))
    }

    private fun buildRuledWedge(low: Double, high: Double, rails: List<BSplineCurve>): Body? {
        val (r0, r1, r2) = rails
        val (v0a, v1a, v2a) = Triple(Vertex(r0.point(low)), Vertex(r1.point(low)), Vertex(r2.point(low)))
        val (v0b, v1b, v2b) = Triple(Vertex(r0.point(high)), Vertex(r1.point(high)), Vertex(r2.point(high)))
        val (e0, e1, e2) = Triple(Edge(r0, low, high, v0a, v0b), Edge(r1, low, high, v1a, v1b), Edge(r2, low, high, v2a, v2b))
        val (a01, a12, a20) = Triple(segment(v0a, v1a), segment(v1a, v2a), segment(v2a, v0a))
        val (b01, b12, b20) = Triple(segment(v0b, v1b), segment(v1b, v2b), segment(v2b, v0b))
        val midU = (low + high) * 0.5
        val nLow = ((v1a.position - v0a.position) cross (v2a.position - v0a.position)).normalized()
        val lowCap = Face(
            Plane(Frame.fromZ(v0a.position, -nLow)),
            true,
            listOf(Loop(listOf(Coedge(a01, true), Coedge(a12, true), Coedge(a20, true))).reversed()),
            FaceName("${ctx.name}.chamfer.low"),
            setOf(FaceName("${ctx.name}.chamfer.low")),
        )
        val nHigh = ((v1b.position - v0b.position) cross (v2b.position - v0b.position)).normalized()
        val highCap = Face(
            Plane(Frame.fromZ(v0b.position, nHigh)),
            true,
            listOf(Loop(listOf(Coedge(b01, true), Coedge(b12, true), Coedge(b20, true)))),
            FaceName("${ctx.name}.chamfer.high"),
            setOf(FaceName("${ctx.name}.chamfer.high")),
        )
        val wedge = Body(
            listOf(
                lowCap,
                highCap,
                ruledPrismSide(r0, r1, listOf(e0, e1, a01, b01), midU, "face"),
                ruledPrismSide(r1, r2, listOf(e1, e2, a12, b12), midU, "side1"),
                ruledPrismSide(r2, r0, listOf(e2, e0, a20, b20), midU, "side2"),
            ),
        )
        return wedge.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun segment(a: Vertex, b: Vertex): Edge {
        val d = b.position - a.position
        return Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
    }
}

private class PlanarBevelChamfer(private val ctx: ChamferContext) {
    private val edge = ctx.edge
    private val fit = ctx.fit
    private val size = ctx.size

    private class BevelSetup(
        val mid: Vec3,
        val travel: Vec3,
        val frame: Frame,
        val pA: Vec3,
        val pB: Vec3,
        val zRange: ClosedFloatingPointRange<Double>,
    )

    /**
     * Planar midpoint bevel prism for tight-curvature edges (such as knurl grooves or narrow teeth where the curve's
     * radius is smaller than the chamfer size so sweeping a normal section folds over itself).
     */
    fun apply(on: Body, curve: Curve): Body? {
        val setup = prepare(curve) ?: return null
        val zSpan = max(setup.zRange.endInclusive - setup.zRange.start, fit.linear * 10.0)
        val carry = max(size * 2.0, zSpan * 0.5)
        val convexTight = max(size * 0.15, fit.linear * 4.0)
        val concaveExt = min(size * 0.05, fit.linear * 20.0).coerceAtLeast(fit.linear * 4.0)
        val extOptions = if (ctx.convex) listOf(size, convexTight) else listOf(concaveExt)
        val endModes = if (ctx.convex) listOf(false to false, true to true, false to true, true to false) else listOf(true to true)
        return extOptions.firstNotNullOfOrNull { ext ->
            val poly = ctx.sectionTriangle(setup.frame, setup.mid, setup.pA, setup.pB, ext) ?: return@firstNotNullOfOrNull null
            endModes.firstNotNullOfOrNull { (stopLow, stopHigh) -> tryBevel(on, setup, poly, carry, stopLow to stopHigh) }
        }
    }

    private fun prepare(curve: Curve): BevelSetup? {
        if (edge.isClosed) return null
        val from = min(edge.start, edge.end)
        val to = max(edge.start, edge.end)
        val span = to - from
        val midT = (from + to) * 0.5
        val mid = curve.point(midT)
        val travel = curve.derivative(midT).takeIf { span > 0.0 && span * it.length > fit.linear }?.normalized() ?: return null
        val intoA = (ctx.first.normalAt(mid) cross travel).takeIf { it.length > fit.angular }?.normalized()
        val intoB = (travel cross ctx.second.normalAt(mid)).takeIf { it.length > fit.angular }?.normalized()
        val pA = intoA?.let { mid + it * ctx.d1 }
        val pB = intoB?.let { mid + it * ctx.d2 }
        return if (pA != null && pB != null && pA.distanceTo(pB) > fit.linear) {
            val samples = 8
            val zs = (0..samples).map { i -> (curve.point(from + span * i / samples.toDouble()) - mid) dot travel }
            BevelSetup(mid, travel, Frame.fromZ(mid, travel), pA, pB, zs.min()..zs.max())
        } else {
            null
        }
    }

    private fun tryBevel(on: Body, setup: BevelSetup, poly: List<Vec2>, carry: Double, stops: Pair<Boolean, Boolean>): Body? {
        val wallPad = size * 0.25
        val pad = { stopped: Boolean ->
            if (!stopped) {
                carry
            } else if (ctx.walls.isEmpty()) {
                0.0
            } else {
                wallPad
            }
        }
        val lo = setup.zRange.start - pad(stops.first)
        val hi = setup.zRange.endInclusive + pad(stops.second)
        if (hi - lo <= fit.linear) return null
        return outcomeOf {
            val toolFrame = Frame(setup.mid + setup.travel * lo, setup.frame.x, setup.frame.y)
            val wedge = Solids.extrude(Profile.polygon(poly), toolFrame, hi - lo, "${ctx.name}.chamfer", fit).orFail()
            val clipped = ctx.ended(wedge)
            val (made, lumps) = ctx.cut(on, clipped)
            val mine = lumps.filter(ctx::holdsEdge)
            when {
                mine.isEmpty() -> null
                mine.size == lumps.size -> made
                else -> ctx.isolatedCut(on, clipped, mine, lumps)
            }
        }.orNull()
    }
}
