package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Removes fillets that resurfacing and [Wedges.removed] decline — [Cylinder] fillets (including those meeting [Sphere]
 * corner balls), coaxial revolved [Torus] fillets, and general swept [BSplineSurface]/curved fillets — by building the
 * exact 4-sided wedge bounded by the two side faces' surfaces and a chord behind the fillet, carrying ends into corner
 * balls so overlapping wedges swallow them, uniting (convex) or subtracting (concave), and restoring the side faces' names.
 */
internal object CurvedRoundWedge {
    internal const val PREFIX = "cround:"

    fun removed(body: Body, rounds: List<Round>, asked: Tolerance): Body? = try {
        outcomeOf {
            stillWanted()
            removeChain(body, rounds, asked.over(body))
        }.orNull()
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    private fun removeChain(body: Body, rounds: List<Round>, fit: Tolerance): Body? {
        if (rounds.isEmpty()) return null
        val convex = rounds.first().arc.convex
        if (rounds.any { it.arc.convex != convex }) return null
        val chain = rounds.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        val spheres = chain.filterTo(LinkedHashSet()) { body.faceCalled(it)?.surface is Sphere }
        val wedges = RoundWedgeBuilder(body, spheres, chain, fit).buildAll(rounds)
        return wedges?.let { list ->
            applyWedges(body, list, convex, fit)?.let { merged ->
                val sides = list.flatMap { listOf(it.sideA, it.sideB) + it.ends }.distinctBy { it.name }
                val named = restoreNames(merged, sides, fit)
                val askedNonSphere = rounds.mapTo(LinkedHashSet()) { it.face } - spheres
                val clean = named.faces.none { it.name.value.startsWith(PREFIX) } && named.facesCalledAny(askedNonSphere).isEmpty()
                named.takeIf { clean && BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
            }
        }
    }

    private fun applyWedges(body: Body, wedges: List<Wedge>, convex: Boolean, fit: Tolerance): Body? {
        var current = body
        for (wedge in wedges) {
            stillWanted()
            val next = if (convex) {
                Booleans.union(current, wedge.body, fit)
            } else {
                Booleans.subtract(current, wedge.body, fit)
            }
            current = next.orNull() ?: return null
        }
        return current
    }

    private fun restoreNames(body: Body, sides: List<Face>, fit: Tolerance): Body {
        var changed = false
        val slack = fit.linear * 8.0
        val faces = body.faces.map { face ->
            if (!face.name.value.startsWith(PREFIX)) return@map face
            val at = face.edges.firstOrNull()?.midpoint ?: return@map face
            val match = sides.firstOrNull { s -> face.surface.coincidesWith(s.surface, fit, at) }
                ?: sides.firstOrNull { s ->
                    face.edges.isNotEmpty() && face.edges.all { e -> abs(s.surface.signedDistance(e.midpoint)) <= slack }
                }
            if (match != null) {
                changed = true
                Face(face.surface, face.forward, face.loops, match.name, match.origins + match.name)
            } else {
                face
            }
        }
        return if (changed) Body(faces) else body
    }
}

private data class Wedge(val body: Body, val sideA: Face, val sideB: Face, val ends: List<Face>)

private data class SectionQuad(val a: Vec2, val inner: Vec2, val b: Vec2, val corner: Vec2) {
    fun points(): List<Vec2> = listOf(a, inner, b, corner)
}

private class RoundWedgeBuilder(
    private val body: Body,
    private val spheres: Set<FaceName>,
    private val chain: Set<FaceName>,
    private val fit: Tolerance,
) {
    fun buildAll(rounds: List<Round>): List<Wedge>? {
        val wedges = mutableListOf<Wedge>()
        for (round in rounds) {
            stillWanted()
            val face = body.faceCalled(round.face) ?: return null
            if (face.surface is Sphere) continue
            val built = buildOne(face, round) ?: return null
            wedges += built
        }
        return wedges.takeIf { it.isNotEmpty() }
    }

    private fun buildOne(face: Face, round: Round): Wedge? {
        val analytic = when (val surf = face.surface) {
            is Torus -> torusWedge(face, round, surf)
            is Cylinder -> cylinderWedge(face, round, surf)
            else -> null
        }
        return analytic ?: SweptWedgeBuilder(body, face, round, fit).build()
    }

    private fun endFaces(face: Face, round: Round): List<Face> = face.edges.filter { it !in round.rails }
        .flatMap { e -> body.facesOn(e).filter { it !== face && it.name !in round.chain } }
        .distinctBy { it.name }

    private fun railAndSides(round: Round, accept: (Face) -> Boolean): Pair<Pair<Face, Face>, Pair<Edge, Edge>>? {
        val sideA = round.sides.first.firstNotNullOfOrNull { body.faceCalled(it)?.takeIf(accept) } ?: return null
        val sideB = round.sides.second.firstNotNullOfOrNull { body.faceCalled(it)?.takeIf(accept) } ?: return null
        val railA = round.rails.firstOrNull { edge -> body.facesOn(edge).any { it.name in round.sides.first } } ?: return null
        val railB = round.rails.firstOrNull { edge -> body.facesOn(edge).any { it.name in round.sides.second } } ?: return null
        return (sideA to sideB) to (railA to railB)
    }

    private fun torusWedge(face: Face, round: Round, torus: Torus): Wedge? {
        val axis = torus.frame.z
        val origin = torus.frame.origin
        val (sides, rails) = railAndSides(round) { coaxial(it, origin, axis, fit) } ?: return null
        val (sideA, sideB) = sides
        val radialA = (rails.first.midpoint - origin).let { v -> v - axis * (v dot axis) }
        val quad = radialA.takeIf { it.length > fit.linear }?.let { torusSection(torus, rails.first.midpoint, rails.second.midpoint) }
        val fullCircle = face.edges.any { it.isClosed && it.curve is Circle }
        val sweep = quad?.let { torusSweep(face, round, torus, fullCircle) } ?: return null
        val (startAngle, sweepAngle) = sweep
        val startX = if (fullCircle) radialA.normalized() else (torus.frame.x * cos(startAngle) + torus.frame.y * sin(startAngle))
        val revFrame = Frame(origin, startX, axis)
        val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val tag = "${CurvedRoundWedge.PREFIX}${round.face.value}"
        val tool0 = torusProfile(sideA.surface, sideB.surface, revFrame, quad)
            ?.let { Solids.revolve(it, revFrame, revAxis, sweepAngle, tag, fit).orNull() }
        return tool0?.let { raw ->
            val tool = if (spheres.isNotEmpty()) clipByBallWalls(face, round, sideA to sideB, raw) else raw
            Wedge(tool, sideA, sideB, endFaces(face, round))
        }
    }

    private fun torusSection(torus: Torus, pA: Vec3, pB: Vec3): SectionQuad? {
        val origin = torus.frame.origin
        val axis = torus.frame.z
        fun toRZ(p: Vec3): Vec2 {
            val v = p - origin
            val z = v dot axis
            return Vec2((v - axis * z).length, z)
        }
        val a2 = toRZ(pA)
        val b2 = toRZ(pB)
        val c2 = Vec2(torus.major, 0.0)
        val uA = unit2D(a2 - c2, fit.linear)
        val uB = unit2D(b2 - c2, fit.linear)
        if (uA == null || uB == null) return null
        val denom = 1.0 + (uA.x * uB.x + uA.y * uB.y)
        val bis = unit2D(uA + uB, fit.angular)
        if (denom <= fit.angular || bis == null) return null
        val halfMinor = torus.minor * 0.5
        val corner2 = Vec2(c2.x + (uA.x + uB.x) * (torus.minor / denom), c2.y + (uA.y + uB.y) * (torus.minor / denom))
        val inner2 = Vec2(c2.x + bis.x * halfMinor, c2.y + bis.y * halfMinor)
        val quad = SectionQuad(a2, inner2, b2, corner2)
        return quad.takeIf { quad.points().all { it.x > fit.linear } }
    }

    private fun torusSweep(face: Face, round: Round, torus: Torus, fullCircle: Boolean): Pair<Double, Double>? {
        if (fullCircle) return 0.0 to TWO_PI
        val sampleSteps = 8
        val pts = face.edges.flatMap { e ->
            (0..sampleSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / sampleSteps.toDouble()) }
        }
        val sector = angularSpan(pts, torus.frame, fit) ?: return null
        val almostFull = TWO_PI - 0.5
        val (baseStart, baseSweep) = if (sector.second >= almostFull) 0.0 to TWO_PI else sector
        if (baseSweep >= TWO_PI - fit.angular || spheres.isEmpty()) return baseStart to baseSweep
        return extendTorusSweep(face, round, torus, baseStart to baseSweep)
    }

    private fun extendTorusSweep(face: Face, round: Round, torus: Torus, span: Pair<Double, Double>): Pair<Double, Double> {
        val origin = torus.frame.origin
        var (startAngle, sweepAngle) = span
        fun offsetAngle(p: Vec3): Double {
            val v = p - origin
            val angle = atan2(v dot torus.frame.y, v dot torus.frame.x).let { if (it < 0.0) it + TWO_PI else it }
            return (angle - startAngle).mod(TWO_PI)
        }
        val endEdges = face.edges.filter { it !in round.rails }
        val midSweep = sweepAngle * 0.5
        val lowBall = endEdges.any { e -> offsetAngle(e.midpoint) < midSweep && body.facesOn(e).any { it.name in spheres } }
        val highBall = endEdges.any { e -> offsetAngle(e.midpoint) >= midSweep && body.facesOn(e).any { it.name in spheres } }
        val maxShare = 0.4
        val ballScale = 1.5
        val extra = min((TWO_PI - sweepAngle) * maxShare, torus.minor * ballScale / max(torus.major, fit.linear))
        if (lowBall) {
            startAngle -= extra
            sweepAngle += extra
        }
        if (highBall) sweepAngle += extra
        return startAngle to sweepAngle
    }

    private fun torusProfile(surfA: Surface, surfB: Surface, revFrame: Frame, quad: SectionQuad): Profile? {
        if (surfA !is Torus && surfB !is Torus) {
            val rawPoly = quad.points()
            return Profile.polygon(if (signedArea2(rawPoly) > 0.0) rawPoly else rawPoly.asReversed())
        }
        val c2d = corner2D(surfA, surfB, revFrame, quad.corner, fit) ?: return null
        if (c2d.x <= fit.linear) return null
        return torusProfileRZ(surfA to surfB, revFrame, quad.copy(corner = c2d))
    }

    private fun torusProfileRZ(surfaces: Pair<Surface, Surface>, revFrame: Frame, quad: SectionQuad): Profile {
        val origin = revFrame.origin
        val axis = revFrame.z
        fun seg(from: Vec2, to: Vec2, s: Surface): Segment = when (s) {
            is Torus -> arcOrLine(from, to, Vec2(s.major, (s.frame.origin - origin) dot axis), fit)
            else -> Segment.LineTo(to)
        }
        return quadPathProfile(quad, surfaces, ::seg)
    }

    private fun cylinderWedge(face: Face, round: Round, cyl: Cylinder): Wedge? {
        val axis = cyl.frame.z
        val origin = cyl.frame.origin
        val (sides, rails) = railAndSides(round) { parallelSide(it, axis, fit) } ?: return null
        val (zMin, zMax, hasBall) = cylinderAxialSpan(face, round, cyl) ?: return null
        val (sideA, sideB) = sides
        val frame = Frame(origin + axis * zMin, cyl.frame.x, cyl.frame.y)
        val tag = "${CurvedRoundWedge.PREFIX}${round.face.value}"
        val tool0 = cylinderProfile(sideA.surface to sideB.surface, cyl, frame, rails.first.midpoint to rails.second.midpoint)
            ?.let { Solids.extrude(it, frame, zMax - zMin, tag, fit).orNull() }
        return tool0?.let { raw ->
            val tool = if (hasBall) clipByBallWalls(face, round, sides, raw) else raw
            Wedge(tool, sideA, sideB, endFaces(face, round))
        }
    }

    private fun cylinderAxialSpan(face: Face, round: Round, cyl: Cylinder): Triple<Double, Double, Boolean>? {
        val axis = cyl.frame.z
        val origin = cyl.frame.origin
        val zs = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }.map { (it - origin) dot axis }
        var zMin = zs.min()
        var zMax = zs.max()
        if (zMax - zMin <= fit.linear) return null
        val midZ = (zMin + zMax) * 0.5
        val endEdges = face.edges.filter { it !in round.rails }
        val lowBall = endEdges.any { e -> ((e.midpoint - origin) dot axis) < midZ && body.facesOn(e).any { it.name in spheres } }
        val highBall = endEdges.any { e -> ((e.midpoint - origin) dot axis) > midZ && body.facesOn(e).any { it.name in spheres } }
        val ballExtend = cyl.radius * 1.5
        if (lowBall) zMin -= ballExtend
        if (highBall) zMax += ballExtend
        return Triple(zMin, zMax, lowBall || highBall)
    }

    private fun cylinderProfile(surfaces: Pair<Surface, Surface>, cyl: Cylinder, frame: Frame, railMidpoints: Pair<Vec3, Vec3>): Profile? {
        val a2 = frame.toLocal(railMidpoints.first).let { Vec2(it.x, it.y) }
        val b2 = frame.toLocal(railMidpoints.second).let { Vec2(it.x, it.y) }
        val uA = Vec2(a2.x / cyl.radius, a2.y / cyl.radius)
        val uB = Vec2(b2.x / cyl.radius, b2.y / cyl.radius)
        val bis = unit2D(uA + uB, fit.angular)
        val denom = 1.0 + (uA.x * uB.x + uA.y * uB.y)
        if (bis == null || denom <= fit.angular) return null
        val halfRadius = cyl.radius * 0.5
        val inner2 = Vec2(bis.x * halfRadius, bis.y * halfRadius)
        val approxCorner = Vec2((uA.x + uB.x) * (cyl.radius / denom), (uA.y + uB.y) * (cyl.radius / denom))
        val (surfA, surfB) = surfaces
        return if (surfA is Plane && surfB is Plane) {
            val rawPoly = listOf(a2, inner2, b2, approxCorner)
            Profile.polygon(if (signedArea2(rawPoly) > 0.0) rawPoly else rawPoly.asReversed())
        } else {
            corner2D(surfA, surfB, frame, approxCorner, fit)?.let {
                curvedWedgeProfile(surfaces, frame, SectionQuad(a2, inner2, b2, it))
            }
        }
    }

    private fun curvedWedgeProfile(surfaces: Pair<Surface, Surface>, frame: Frame, quad: SectionQuad): Profile {
        fun seg(from: Vec2, to: Vec2, s: Surface): Segment = when (s) {
            is Cylinder -> arcOrLine(from, to, frame.toLocal(s.frame.origin).let { Vec2(it.x, it.y) }, fit)
            else -> Segment.LineTo(to)
        }
        return quadPathProfile(quad, surfaces, ::seg)
    }

    /** Clips a wedge extended into sphere corner balls against flat faces bounding those spheres so no horns protrude. */
    private fun clipByBallWalls(face: Face, round: Round, sides: Pair<Face, Face>, tool: Body): Body {
        val uniqueWalls = ballWallPlanes(face, round, setOf(sides.first.name, sides.second.name))
        if (uniqueWalls.isEmpty()) return tool
        val sign = if (round.arc.convex) 1.0 else -1.0
        val facePts = face.edges.map { it.midpoint }
        return uniqueWalls.fold(tool) { clipped, wall -> clipAgainstWall(clipped, wall, facePts, sign) }
    }

    private fun ballWallPlanes(face: Face, round: Round, ownSides: Set<FaceName>): List<Face> {
        val touchedBalls = face.edges.filter { it !in round.rails }
            .flatMap { e -> body.facesOn(e).filter { it.name in spheres } }
            .distinctBy { it.name }
        val wallPlanes = touchedBalls.flatMap { ball ->
            body.facesBeside(ball).flatMap { nb -> adjacentPlanesOfBall(nb, face.name, ownSides) }
        }
        return wallPlanes.distinctBy { it.name }
    }

    private fun adjacentPlanesOfBall(nb: Face, faceName: FaceName, ownSides: Set<FaceName>): List<Face> = when {
        nb.name in ownSides -> emptyList()
        nb.surface is Plane && nb.name !in chain -> listOf(nb)
        nb.name in chain && nb.name != faceName ->
            body.facesBeside(nb).filter { it.surface is Plane && it.name !in chain && it.name !in ownSides }
        else -> emptyList()
    }

    private fun clipAgainstWall(clipped: Body, wall: Face, facePts: List<Vec3>, sign: Double): Body {
        stillWanted()
        val plane = wall.surface as Plane
        val outward = plane.frame.z * (if (wall.forward) 1.0 else -1.0)
        if (facePts.any { ((it - plane.frame.origin) dot outward) * sign > fit.linear }) return clipped
        val reach = clipped.bounds.size.length + (clipped.bounds.center - plane.frame.origin).length
        val clipFrame = Frame.fromZ(plane.frame.origin, outward * sign)
        val corner = plane.frame.origin - (clipFrame.x + clipFrame.y) * reach
        val span = 2.0 * reach
        val past = Solids.box(
            Vec3(span, span, span),
            "${CurvedRoundWedge.PREFIX}clip",
            Frame(corner, clipFrame.x, clipFrame.y),
            fit,
        ).orNull() ?: return clipped
        return Booleans.subtract(clipped, past, fit).orNull()?.takeIf { !it.isEmpty } ?: clipped
    }
}

/** General 4-rail ruled BSplineSurface wedge for swept/curved fillets between arbitrary smooth surfaces. */
private class SweptWedgeBuilder(private val body: Body, private val face: Face, private val round: Round, private val fit: Tolerance) {
    private data class Setup(val railA: Edge, val sideA: Face, val sideB: Face, val closed: Boolean, val from: Double, val to: Double)

    fun build(): Wedge? {
        val setup = setup() ?: return null
        val quadCache = LinkedHashMap<Double, List<Vec3>?>()
        fun quadAt(t: Double): List<Vec3>? = quadCache.getOrPut(t) { sampleQuad(setup, t) }
        val midT = (setup.from + setup.to) * 0.5
        val span = setup.to - setup.from
        val quarter = 0.25
        val threeQuarters = 0.75
        val q0 = quadAt(setup.from)
        val qMid = quadAt(midT)
        val sampledOk = q0 != null && qMid != null && (setup.closed || quadAt(setup.to) != null) &&
            quadAt(setup.from + span * quarter) != null && quadAt(setup.from + span * threeQuarters) != null
        if (!sampledOk) return null
        val flip = ((qMid[1] - qMid[0]) cross (qMid.last() - qMid[0])) dot setup.railA.curve.derivative(midT) < 0.0
        return fitRails(setup, q0, flip, ::quadAt)
            ?.let { buildTool(setup, it, flip) }
            ?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            ?.let { Wedge(it, setup.sideA, setup.sideB, endFaces()) }
    }

    private fun setup(): Setup? {
        val railA = round.rails.firstOrNull { edge -> body.facesOn(edge).any { it.name in round.sides.first } } ?: return null
        val sideA = round.sides.first.firstNotNullOfOrNull { body.faceCalled(it) } ?: return null
        val sideB = round.sides.second.firstNotNullOfOrNull { body.faceCalled(it) } ?: return null
        val period = railA.curve.period
        val closed = railA.isClosed && period != null
        val from = if (closed) 0.0 else min(railA.start, railA.end)
        val to = if (closed) period else max(railA.start, railA.end)
        return Setup(railA, sideA, sideB, closed, from, to).takeIf { to - from > fit.linear }
    }

    private fun sampleQuad(setup: Setup, t: Double): List<Vec3>? {
        stillWanted()
        val pA = setup.railA.curve.point(t)
        val rawT = setup.railA.curve.derivative(t)
        if (rawT.length <= fit.linear) return null
        val along = rawT.normalized()
        val nA = setup.sideA.normalAt(pA)
        val radius = round.radius
        val centre = pA + nA * (if (round.arc.convex) -radius else radius)
        val surfB = setup.sideB.surface
        val pB = surfB.point(surfB.parameters(centre))
        val radiusSlack = max(fit.linear * 10.0, radius * 0.1)
        val uA = (pA - centre).normalized()
        val uB = (pB - centre).normalized()
        val denom = 1.0 + (uA dot uB)
        if (abs(centre.distanceTo(pB) - radius) > radiusSlack || denom <= fit.angular) return null
        val secN = sectionNormal(nA, setup.sideB.normalAt(pB), along)
        val seed = centre + (uA + uB) * (radius / denom)
        val halfRadius = radius * 0.5
        val inner = centre + (uA + uB).normalized() * halfRadius
        return solveCorner3D(setup.sideA.surface, surfB, centre, secN, seed)?.let { q -> listOf(pA, inner, pB, q) }
    }

    private fun sectionNormal(nA: Vec3, nB: Vec3, along: Vec3): Vec3 {
        val crossAB = nA cross nB
        return if (crossAB.length > fit.angular) {
            crossAB.normalized().let { if ((it dot along) >= 0.0) it else -it }
        } else {
            along
        }
    }

    private fun solveCorner3D(surfA: Surface, surfB: Surface, centre: Vec3, secN: Vec3, seed: Vec3): Vec3? {
        var q = seed
        val maxSteps = 24
        repeat(maxSteps) {
            val f1 = surfA.signedDistance(q)
            val f2 = surfB.signedDistance(q)
            val f3 = (q - centre) dot secN
            if (abs(f1) <= fit.linear && abs(f2) <= fit.linear && abs(f3) <= fit.linear) return q
            val na = surfA.normal(surfA.parameters(q))
            val nb = surfB.normal(surfB.parameters(q))
            val c1 = nb cross secN
            val det = na dot c1
            if (abs(det) <= fit.angular) return null
            val step = (c1 * f1 + (secN cross na) * f2 + (na cross nb) * f3) / det
            q -= step
        }
        val cornerSlack = fit.linear * 4.0
        val ok = abs(surfA.signedDistance(q)) <= cornerSlack && abs(surfB.signedDistance(q)) <= cornerSlack
        return q.takeIf { ok }
    }

    private fun fitRails(setup: Setup, q0: List<Vec3>, flip: Boolean, quadAt: (Double) -> List<Vec3>?): List<BSplineCurve>? {
        val span = setup.to - setup.from
        val minStep = 1e-6
        val maxStep = 1e-3
        val h = span * sqrt(fit.linear / max(span, 1.0)).coerceIn(minStep, maxStep)
        var broken = false
        fun eval(t: Double): List<Vec3> {
            val raw = quadAt(t) ?: run {
                broken = true
                q0
            }
            return if (!flip) raw else listOf(raw[0], raw.last(), raw[2], raw[1])
        }
        fun deriv(t: Double, idx: Int): Vec3 {
            val a = if (setup.closed) t - h else max(setup.from, t - h)
            val b = if (setup.closed) t + h else min(setup.to, t + h)
            return (eval(b)[idx] - eval(a)[idx]) / (b - a)
        }
        val railCount = 4
        val rails = hermitesThrough(
            (0 until railCount).map { idx -> ({ t: Double -> eval(t)[idx] } to { t: Double -> deriv(t, idx) }) },
            setup.from,
            setup.to,
            fit.linear,
        )
        return rails.takeUnless { broken }
    }

    private data class SweptRig(
        val setup: Setup,
        val rails: List<BSplineCurve>,
        val longEdges: List<Edge>,
        val flip: Boolean,
        val midU: Double,
        val centerMid: Vec3,
    )

    private fun buildTool(setup: Setup, rails: List<BSplineCurve>, flip: Boolean): Body {
        val vStart = rails.map { Vertex(it.point(setup.from)) }
        val vEnd = if (setup.closed) vStart else rails.map { Vertex(it.point(setup.to)) }
        val railCount = 4
        val longEdges = (0 until railCount).map { i -> Edge(rails[i], setup.from, setup.to, vStart[i], vEnd[i]) }
        val midU = (setup.from + setup.to) * 0.5
        val centerMid = rails.fold(Vec3.ZERO) { acc, r -> acc + r.point(midU) } / railCount.toDouble()
        val rig = SweptRig(setup, rails, longEdges, flip, midU, centerMid)
        if (setup.closed) return Body((0 until railCount).map { i -> closedSideFace(rig, i) })
        val startCaps = (0 until railCount).map { i -> segmentEdge(vStart[i], vStart[(i + 1) % railCount]) }
        val endCaps = (0 until railCount).map { i -> segmentEdge(vEnd[i], vEnd[(i + 1) % railCount]) }
        val sideFaces = (0 until railCount).map { i -> openSideFace(rig, startCaps[i] to endCaps[i], i) }
        val caps = capFaces(vStart, startCaps, -1.0, "low") + capFaces(vEnd, endCaps, 1.0, "high")
        return Body(caps + sideFaces)
    }

    private fun sideSurface(rig: SweptRig, i: Int): Triple<Surface, Vec3, Vec3> {
        val railCount = 4
        val j = (i + 1) % railCount
        val degreeU = 3
        val net = rig.rails[i].points.zip(rig.rails[j].points) { p, q -> listOf(p, q) }
        val ruled = BSplineSurface(degreeU, 1, rig.rails[i].knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        val midV = 0.5
        val mp = ruled.point(Vec2(rig.midU, midV))
        val exactPlane = planeForSide(rig.setup, i, rig.flip)
        val surf: Surface = exactPlane ?: ruled
        val nAtMid = exactPlane?.frame?.z ?: ruled.normal(Vec2(rig.midU, midV))
        return Triple(surf, nAtMid, mp)
    }

    private fun closedSideFace(rig: SweptRig, i: Int): Face {
        val railCount = 4
        val j = (i + 1) % railCount
        val (surf, nAtMid, mp) = sideSurface(rig, i)
        val fwd = (nAtMid dot (mp - rig.centerMid)) > 0.0
        val fn = FaceName("${CurvedRoundWedge.PREFIX}${round.face.value}.s$i")
        val loops = listOf(Loop(listOf(Coedge(rig.longEdges[i], fwd))), Loop(listOf(Coedge(rig.longEdges[j], !fwd))))
        return Face(surf, fwd, loops, fn, setOf(fn))
    }

    private fun openSideFace(rig: SweptRig, caps: Pair<Edge, Edge>, i: Int): Face {
        val railCount = 4
        val j = (i + 1) % railCount
        val (surf, nAtMid, mp) = sideSurface(rig, i)
        val fwd = (nAtMid dot (mp - rig.centerMid)) > 0.0
        val outDir = nAtMid * (if (fwd) 1.0 else -1.0)
        val runDir = rig.longEdges[i].curve.derivative(rig.midU)
        val inDir = rig.rails[j].point(rig.midU) - rig.rails[i].point(rig.midU)
        val loopFwd = ((outDir cross runDir) dot inDir) > 0.0
        val loop = Loop(
            listOf(
                Coedge(rig.longEdges[i], true),
                Coedge(caps.second, true),
                Coedge(rig.longEdges[j], false),
                Coedge(caps.first, false),
            ),
        )
        val fn = FaceName("${CurvedRoundWedge.PREFIX}${round.face.value}.s$i")
        return Face(surf, fwd, listOf(if (loopFwd) loop else loop.reversed()), fn, setOf(fn))
    }

    private fun planeForSide(setup: Setup, i: Int, flip: Boolean): Plane? {
        val surfA = setup.sideA.surface as? Plane
        val surfB = setup.sideB.surface as? Plane
        val indexA = if (!flip) 3 else 0
        val indexB = if (!flip) 2 else 1
        return when (i) {
            indexA -> surfA
            indexB -> surfB
            else -> null
        }
    }

    private fun capFaces(verts: List<Vertex>, edges: List<Edge>, outwardSign: Double, tag: String): List<Face> {
        val third = 3
        val rawN = (verts[1].position - verts[0].position) cross (verts[third].position - verts[0].position)
        val plane = Plane(Frame.fromZ(verts[0].position, rawN.normalized() * outwardSign))
        val halfLinear = fit.linear * 0.5
        if (verts.all { abs(plane.signedDistance(it.position)) <= halfLinear }) {
            val loop = Loop(edges.map { Coedge(it, true) })
            val directed = if (outwardSign < 0.0) loop.reversed() else loop
            return listOf(Face(plane, true, listOf(directed), FaceName("${CurvedRoundWedge.PREFIX}${round.face.value}.$tag")))
        }
        val diag = segmentEdge(verts[0], verts[2])
        val n1 = ((verts[1].position - verts[0].position) cross (verts[2].position - verts[0].position)).normalized() * outwardSign
        val n2 = ((verts[2].position - verts[0].position) cross (verts[third].position - verts[0].position)).normalized() * outwardSign
        val l1 = Loop(listOf(Coedge(edges[0], true), Coedge(edges[1], true), Coedge(diag, false)))
        val l2 = Loop(listOf(Coedge(diag, true), Coedge(edges[2], true), Coedge(edges[third], true)))
        val prefix = "${CurvedRoundWedge.PREFIX}${round.face.value}.$tag"
        val dir1 = if (outwardSign < 0.0) l1.reversed() else l1
        val dir2 = if (outwardSign < 0.0) l2.reversed() else l2
        return listOf(
            Face(Plane(Frame.fromZ(verts[0].position, n1)), true, listOf(dir1), FaceName("${prefix}1")),
            Face(Plane(Frame.fromZ(verts[0].position, n2)), true, listOf(dir2), FaceName("${prefix}2")),
        )
    }

    private fun endFaces(): List<Face> = face.edges.filter { it !in round.rails }
        .flatMap { e -> body.facesOn(e).filter { it !== face && it.name !in round.chain } }
        .distinctBy { it.name }
}

private fun segmentEdge(a: Vertex, b: Vertex): Edge {
    val d = b.position - a.position
    return Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
}

private fun unit2D(v: Vec2, tol: Double): Vec2? {
    val l = v.length
    return if (l <= tol) null else Vec2(v.x / l, v.y / l)
}

private fun arcOrLine(from: Vec2, to: Vec2, center: Vec2, fit: Tolerance): Segment {
    val u = from - center
    val v = to - center
    val cross = u.x * v.y - u.y * v.x
    return if (abs(cross) <= fit.linear * fit.linear) Segment.LineTo(to) else Segment.ArcTo(to, center, cross > 0.0)
}

private fun quadPathProfile(quad: SectionQuad, surfaces: Pair<Surface, Surface>, seg: (Vec2, Vec2, Surface) -> Segment): Profile {
    val (surfA, surfB) = surfaces
    val ccw = signedArea2(quad.points()) > 0.0
    val loop = if (ccw) {
        ProfileLoop.Path(
            quad.a,
            listOf(
                Segment.LineTo(quad.inner),
                Segment.LineTo(quad.b),
                seg(quad.b, quad.corner, surfB),
                seg(quad.corner, quad.a, surfA),
            ),
        )
    } else {
        ProfileLoop.Path(
            quad.a,
            listOf(
                seg(quad.a, quad.corner, surfA),
                seg(quad.corner, quad.b, surfB),
                Segment.LineTo(quad.inner),
                Segment.LineTo(quad.a),
            ),
        )
    }
    return Profile(loop)
}

private fun corner2D(surfA: Surface, surfB: Surface, frame: Frame, seed: Vec2, fit: Tolerance): Vec2? {
    var q = seed
    fun distAndGrad(s: Surface, p: Vec2): Pair<Double, Vec2> {
        val p3 = frame.origin + frame.x * p.x + frame.y * p.y
        val n = s.normal(s.parameters(p3))
        return s.signedDistance(p3) to Vec2(n dot frame.x, n dot frame.y)
    }
    val maxSteps = 10
    repeat(maxSteps) {
        val (f1, g1) = distAndGrad(surfA, q)
        val (f2, g2) = distAndGrad(surfB, q)
        if (abs(f1) <= fit.linear && abs(f2) <= fit.linear) return q
        val det = g1.x * g2.y - g1.y * g2.x
        if (abs(det) <= fit.angular) return null
        q = Vec2(q.x - (f1 * g2.y - f2 * g1.y) / det, q.y - (g1.x * f2 - g2.x * f1) / det)
    }
    val slack = fit.linear * 4.0
    val ok = abs(distAndGrad(surfA, q).first) <= slack && abs(distAndGrad(surfB, q).first) <= slack
    return q.takeIf { ok }
}

private fun parallelSide(face: Face, axis: Vec3, fit: Tolerance): Boolean = when (val s = face.surface) {
    is Plane -> abs(s.frame.z dot axis) <= fit.angular
    is Cylinder -> (s.frame.z cross axis).length <= fit.angular
    else -> false
}

private fun coaxial(face: Face, origin: Vec3, axis: Vec3, fit: Tolerance): Boolean = when (val s = face.surface) {
    is Plane -> (s.frame.z cross axis).length <= fit.angular
    is Cylinder -> (s.frame.z cross axis).length <= fit.angular && s.frame.offAxis(origin) <= fit.linear
    is Cone -> (s.frame.z cross axis).length <= fit.angular && s.frame.offAxis(origin) <= fit.linear
    is Torus -> (s.frame.z cross axis).length <= fit.angular && s.frame.offAxis(origin) <= fit.linear
    else -> false
}

private fun signedArea2(pts: List<Vec2>): Double {
    var sum = 0.0
    for (i in pts.indices) {
        val a = pts[i]
        val b = pts[(i + 1) % pts.size]
        sum += a.x * b.y - b.x * a.y
    }
    return sum
}

private fun angularSpan(points: List<Vec3>, frame: Frame, fit: Tolerance): Pair<Double, Double>? {
    val angles = points.mapNotNull { p ->
        val v = p - frame.origin
        val x = v dot frame.x
        val y = v dot frame.y
        if (x * x + y * y <= fit.linear * fit.linear) null else atan2(y, x).let { if (it < 0.0) it + TWO_PI else it }
    }.sorted()
    if (angles.size < 2) return null
    var maxGap = -1.0
    var gapEnd = angles.first()
    for (i in angles.indices) {
        val next = angles[(i + 1) % angles.size]
        val gap = if (i == angles.lastIndex) (next + TWO_PI - angles[i]) else (next - angles[i])
        if (gap > maxGap) {
            maxGap = gap
            gapEnd = next
        }
    }
    return gapEnd to (TWO_PI - maxGap)
}
