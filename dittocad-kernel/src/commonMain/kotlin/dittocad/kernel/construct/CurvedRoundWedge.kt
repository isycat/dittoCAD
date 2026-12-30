package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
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
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Removes fillets that resurfacing and [Wedges.removed] decline — [Cylinder] fillets (including those meeting [Sphere]
 * corner balls), coaxial revolved [Torus] fillets, and general swept [BSplineSurface]/curved fillets — by building the
 * exact 4-sided wedge bounded by the two side faces' surfaces and a chord behind the fillet, carrying ends into corner
 * balls or slanted end faces, uniting (convex) or subtracting (concave), and restoring the side faces' names.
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

    /**
     * Generalized topological fillet removal without Booleans: extends neighbor faces directly across arbitrary smooth
     * surfaces (including tori, spheres, and B-splines), re-trims boundary edges on both edge-adjacent and vertex-only
     * neighbors, and verifies [BodyCheck.findingsSince] is empty.
     */
    fun unroundTopological(body: Body, closing: Set<FaceName>, rounds: List<Round>, asked: Tolerance): Body? = try {
        outcomeOf {
            stillWanted()
            TopologicalUnround(body, closing, rounds, asked.over(body)).remove()
        }.orNull()
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    fun hasHardStraight(bare: Body, was: Body, rounds: List<Round>): Boolean = rounds.any { isHardStraightRound(bare, was, it) }

    /**
     * Batched fillet restoration on [bare] for chains [rounds] of [was] at uniform [radius]: splits out straight
     * plane-plane legs whose ends meet multiple curved faces (where direct blending declines), blends the rest via
     * [blendEasy], and merges wall-clipped analytic fillet wedges seamlessly at exact tangent cross-section seams.
     */
    fun roundedBatched(spec: BatchedRoundSpec, blendEasy: (Body, List<Round>) -> Body): Body? = try {
        outcomeOf {
            stillWanted()
            BatchedRoundWedges(spec).apply(blendEasy)
        }.orNull()
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    private fun removeChain(body: Body, rounds: List<Round>, fit: Tolerance): Body? {
        if (rounds.isEmpty()) return null
        val chain = rounds.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        val spheres = chain.filterTo(LinkedHashSet()) { body.faceCalled(it)?.surface is Sphere }
        val wedges = RoundWedgeBuilder(body, spheres, chain, fit).buildAll(rounds) ?: return null
        val sides = wedges.flatMap { listOf(it.sideA, it.sideB) + it.ends }.distinctBy { it.name }
        val askedNonSphere = rounds.mapTo(LinkedHashSet()) { it.face } - spheres
        return applyWedges(body, wedges, fit)?.let { finish(it, body, sides, askedNonSphere, fit) }
    }

    private fun finish(merged: Body, body: Body, sides: List<Face>, askedNonSphere: Set<FaceName>, fit: Tolerance): Body? {
        val named = restoreNames(merged, sides, fit)
        val clean = named.faces.none { it.name.value.startsWith(PREFIX) } && named.facesCalledAny(askedNonSphere).isEmpty()
        return named.takeIf { clean && BodyCheck.wholeSince(it, listOf(body), fit) }
    }

    private fun applyWedges(body: Body, wedges: List<Wedge>, fit: Tolerance): Body? {
        var current = body
        for (wedge in wedges) {
            stillWanted()
            val next = if (wedge.convex) Booleans.union(current, wedge.body, fit) else Booleans.subtract(current, wedge.body, fit)
            current = next.orNull() ?: return null
        }
        return current
    }

    private fun restoreNames(body: Body, sides: List<Face>, fit: Tolerance): Body {
        val slack = fit.linear * 8.0
        val replaced = LinkedHashMap<Face, List<Face>>()
        for (face in body.faces) {
            if (!face.name.value.startsWith(PREFIX)) continue
            val at = face.edges.firstOrNull()?.midpoint ?: continue
            val match = sides.firstOrNull { s -> face.surface.coincidesWith(s.surface, fit, at) }
                ?: sides.firstOrNull { s ->
                    face.edges.isNotEmpty() && face.edges.all { e -> abs(s.surface.signedDistance(e.midpoint)) <= slack }
                }
            if (match != null) replaced[face] = listOf(Face(face.surface, face.forward, face.loops, match.name, match.origins + match.name))
        }
        return if (replaced.isEmpty()) body else carriedBody(body, replaced, emptyList())
    }
}

internal data class BatchedRoundSpec(val bare: Body, val was: Body, val rounds: List<Round>, val radius: Double, val fit: Tolerance)

private data class Wedge(val body: Body, val sideA: Face, val sideB: Face, val ends: List<Face>, val convex: Boolean)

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
        val sweep = quad?.let { torusSweep(face, round, torus, fullCircle, it) } ?: return null
        val (startAngle, sweepAngle) = sweep
        val startX = if (fullCircle) radialA.normalized() else (torus.frame.x * cos(startAngle) + torus.frame.y * sin(startAngle))
        val revFrame = Frame(origin, startX, axis)
        val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val tag = "${CurvedRoundWedge.PREFIX}${round.face.value}"
        val tool0 = torusProfile(sideA.surface, sideB.surface, revFrame, quad)
            ?.let { Solids.revolve(it, revFrame, revAxis, sweepAngle, tag, fit).orNull() }
        return tool0?.let { raw ->
            val ends = endFaces(face, round)
            val ballWalls = if (spheres.isNotEmpty()) ballWallFaces(face, round, setOf(sideA.name, sideB.name)) else emptyList()
            val clipWalls = (ballWalls + ends.filter { it.surface is Plane }).distinctBy { it.name }
            val tool = clipByWalls(face, round, clipWalls, raw)
            Wedge(tool, sideA, sideB, (ends + ballWalls).distinctBy { it.name }, round.arc.convex)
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
        val corner2 = Vec2(c2.x + (uA.x + uB.x) * (torus.minor / denom), c2.y + (uA.y + uB.y) * (torus.minor / denom))
        val inner2 = compactInner2D(a2 to b2, c2, bis, torus.minor, fit.linear)
        val quad = SectionQuad(a2, inner2, b2, corner2)
        return quad.takeIf { quad.points().all { it.x > fit.linear } }
    }

    private fun torusSweep(face: Face, round: Round, torus: Torus, fullCircle: Boolean, quad: SectionQuad): Pair<Double, Double>? {
        if (fullCircle) return 0.0 to TWO_PI
        val sampleSteps = 8
        val pts = face.edges.flatMap { e ->
            (0..sampleSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / sampleSteps.toDouble()) }
        }
        val sector = angularSpan(pts, torus.frame, fit) ?: return null
        val almostFull = TWO_PI - 0.5
        val (baseStart, baseSweep) = if (sector.second >= almostFull) 0.0 to TWO_PI else sector
        if (baseSweep >= TWO_PI - fit.angular) return baseStart to baseSweep
        return extendTorusSweep(face, round, torus, quad, baseStart to baseSweep)
    }

    private fun extendTorusSweep(
        face: Face,
        round: Round,
        torus: Torus,
        quad: SectionQuad,
        span: Pair<Double, Double>,
    ): Pair<Double, Double> {
        val origin = torus.frame.origin
        var (startAngle, sweepAngle) = span
        fun offsetAngle(p: Vec3): Double {
            val v = p - origin
            val angle = atan2(v dot torus.frame.y, v dot torus.frame.x).let { if (it < 0.0) it + TWO_PI else it }
            return (angle - startAngle).mod(TWO_PI)
        }
        val endEdges = face.edges.filter { it !in round.rails }
        val midSweep = sweepAngle * 0.5
        val lowEdges = endEdges.filter { offsetAngle(it.midpoint) < midSweep }
        val highEdges = endEdges.filter { offsetAngle(it.midpoint) >= midSweep }
        val lowBall = spheres.isNotEmpty() && lowEdges.any { e -> body.facesOn(e).any { it.name in spheres } }
        val highBall = spheres.isNotEmpty() && highEdges.any { e -> body.facesOn(e).any { it.name in spheres } }
        val maxShare = 0.4
        val ballExtra = min((TWO_PI - sweepAngle) * maxShare, torus.minor / max(torus.major, fit.linear))
        val ctx = TorusCtx(face, round, torus, quad)
        val lowExtra = if (lowBall) ballExtra else slantedTorusRunOn(ctx, TorusEnd(lowEdges, startAngle, -1.0))
        val highExtra = if (highBall) ballExtra else slantedTorusRunOn(ctx, TorusEnd(highEdges, startAngle + sweepAngle, 1.0))
        val maxExtra = (TWO_PI - sweepAngle) * maxShare
        val clampedLow = lowExtra.coerceIn(0.0, maxExtra)
        val clampedHigh = highExtra.coerceIn(0.0, maxExtra)
        startAngle -= clampedLow
        sweepAngle += clampedLow + clampedHigh
        return startAngle to min(sweepAngle, TWO_PI)
    }

    private data class TorusCtx(val face: Face, val round: Round, val torus: Torus, val quad: SectionQuad)

    private data class TorusEnd(val edges: List<Edge>, val atAngle: Double, val dirSign: Double)

    private data class CylCtx(val face: Face, val round: Round, val cyl: Cylinder, val quad: SectionQuad, val ownSides: Set<FaceName>)

    private data class AxialEnd(val sectionPts: List<Vec3>, val atZ: Double, val way: Vec3)

    private fun slantedTorusRunOn(ctx: TorusCtx, end: TorusEnd): Double {
        val ends = end.edges.flatMap { e -> body.facesOn(e).filter { it !== ctx.face && it.name !in chain } }.distinctBy { it.name }
        if (ends.isEmpty()) return 0.0
        val rad = ctx.torus.frame.x * cos(end.atAngle) + ctx.torus.frame.y * sin(end.atAngle)
        val tang = (-ctx.torus.frame.x * sin(end.atAngle) + ctx.torus.frame.y * cos(end.atAngle)) * end.dirSign
        val secPts = listOf(ctx.quad.a, ctx.quad.b, ctx.quad.corner).map { ctx.torus.frame.origin + rad * it.x + ctx.torus.frame.z * it.y }
        return ends.mapNotNull { slantedTorusEndNeed(ctx, end.edges, it, tang, secPts) }.maxOrNull() ?: 0.0
    }

    private fun slantedTorusEndNeed(ctx: TorusCtx, edges: List<Edge>, end: Face, tang: Vec3, secPts: List<Vec3>): Double? {
        val edge = edges.firstOrNull { it in end.edges } ?: return null
        val at = edge.midpoint
        val n = end.normalAt(at)
        val slant = n dot tang
        val sign = if (ctx.round.arc.convex) 1.0 else -1.0
        if (abs(slant) <= fit.angular || (end.surface !is Plane && slant * sign >= 0.0)) return null
        val dist = when (val s = end.surface) {
            is Plane -> secPts.maxOf { p -> ((s.frame.origin - p) dot n) / slant }
            is Cylinder, is Cone, is BSplineSurface -> max(secPts.maxOf { p -> ((at - p) dot n) / slant }, 0.0) + ctx.torus.minor * 0.35
            else -> return null
        }
        val radiusEff = max(ctx.quad.corner.x, ctx.torus.major)
        val maxAng = min(ctx.torus.minor * 6.0 / max(radiusEff, fit.linear), 0.8)
        val ang = dist / max(radiusEff, fit.linear)
        return ang.takeIf { it.isFinite() && it > 0.0 && it <= maxAng }
    }

    private fun torusProfile(surfA: Surface, surfB: Surface, revFrame: Frame, quad: SectionQuad): Profile? {
        val curved = surfA is Torus || surfB is Torus || surfA is Sphere || surfB is Sphere
        if (!curved) {
            val rawPoly = quad.points()
            return Profile.polygon(if (signedArea2(rawPoly) > 0.0) rawPoly else rawPoly.asReversed())
        }
        val c2d = corner2D(surfA, surfB, revFrame, quad.corner, fit)?.takeIf { it.x > fit.linear } ?: return null
        return torusProfileRZ(surfA to surfB, revFrame, quad.copy(corner = c2d))
    }

    private fun torusProfileRZ(surfaces: Pair<Surface, Surface>, revFrame: Frame, quad: SectionQuad): Profile {
        val origin = revFrame.origin
        val axis = revFrame.z
        fun seg(from: Vec2, to: Vec2, s: Surface): Segment = when (s) {
            is Torus -> arcOrLine(from, to, Vec2(s.major, (s.frame.origin - origin) dot axis), fit)
            is Sphere -> arcOrLine(from, to, Vec2(0.0, (s.frame.origin - origin) dot axis), fit)
            else -> Segment.LineTo(to)
        }
        return quadPathProfile(quad, surfaces, ::seg)
    }

    private fun cylinderWedge(face: Face, round: Round, cyl: Cylinder): Wedge? {
        val found = railAndSides(round) { parallelSide(it, cyl.frame.z, fit) } ?: return null
        val (sides, rails) = found
        val (sideA, sideB) = sides
        val baseFrame = Frame(cyl.frame.origin, cyl.frame.x, cyl.frame.y)
        val railMids = rails.first.midpoint to rails.second.midpoint
        val quad = cylinderQuad(sideA.surface to sideB.surface, cyl, baseFrame, railMids) ?: return null
        val ctx = CylCtx(face, round, cyl, quad, setOf(sideA.name, sideB.name))
        return cylinderAxialSpan(ctx, baseFrame)?.let { extrudeCylinderWedge(ctx, sideA to sideB, it) }
    }

    private fun extrudeCylinderWedge(ctx: CylCtx, sides: Pair<Face, Face>, span: Triple<Double, Double, Boolean>): Wedge? {
        val (sideA, sideB) = sides
        val (zMin, zMax, hasBall) = span
        val frame = Frame(ctx.cyl.frame.origin + ctx.cyl.frame.z * zMin, ctx.cyl.frame.x, ctx.cyl.frame.y)
        val tag = "${CurvedRoundWedge.PREFIX}${ctx.round.face.value}"
        val profile = cylinderProfileFromQuad(sideA.surface to sideB.surface, frame, ctx.quad)
        val tool0 = Solids.extrude(profile, frame, zMax - zMin, tag, fit).orNull() ?: return null
        val ends = endFaces(ctx.face, ctx.round)
        val ballWalls = if (hasBall) ballWallFaces(ctx.face, ctx.round, ctx.ownSides) else emptyList()
        val clipWalls = (ballWalls + ends.filter { it.surface is Plane }).distinctBy { it.name }
        val tool = clipByEllipseEnds(ctx.face, ctx.round, clipByWalls(ctx.face, ctx.round, clipWalls, tool0))
        return Wedge(tool, sideA, sideB, (ends + ballWalls).distinctBy { it.name }, ctx.round.arc.convex)
    }

    private fun cylinderAxialSpan(ctx: CylCtx, frame: Frame): Triple<Double, Double, Boolean>? {
        val axis = ctx.cyl.frame.z
        val origin = ctx.cyl.frame.origin
        val sampleSteps = 8
        val zs = ctx.face.edges.flatMap { e ->
            (0..sampleSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / sampleSteps.toDouble()) }
        }.map { (it - origin) dot axis }
        var zMin = zs.min()
        var zMax = zs.max()
        if (zMax - zMin <= fit.linear) return null
        val midZ = (zMin + zMax) * 0.5
        val endEdges = ctx.face.edges.filter { it !in ctx.round.rails }
        val lowEdges = endEdges.filter { ((it.midpoint - origin) dot axis) < midZ }
        val highEdges = endEdges.filter { ((it.midpoint - origin) dot axis) > midZ }
        val lowBalls = lowEdges.flatMap { e -> body.facesOn(e).filter { it.name in spheres } }.distinctBy { it.name }
        val highBalls = highEdges.flatMap { e -> body.facesOn(e).filter { it.name in spheres } }.distinctBy { it.name }
        val sectionPts = listOf(ctx.quad.a, ctx.quad.b, ctx.quad.corner).map { frame.origin + frame.x * it.x + frame.y * it.y }
        val lowEnd = AxialEnd(sectionPts, zMin, -axis)
        val highEnd = AxialEnd(sectionPts, zMax, axis)
        zMin -= if (lowBalls.isNotEmpty()) ballRunOn(lowBalls, ctx, lowEnd) else slantedRunOn(lowEdges, ctx, lowEnd)
        zMax += if (highBalls.isNotEmpty()) ballRunOn(highBalls, ctx, highEnd) else slantedRunOn(highEdges, ctx, highEnd)
        return Triple(zMin, zMax, lowBalls.isNotEmpty() || highBalls.isNotEmpty())
    }

    /**
     * Exact extension past [AxialEnd.atZ] along [AxialEnd.way] into corner sphere(s) [balls]: stops at the third wall
     * plane/surface of the corner, never protruding past the corner ball.
     */
    private fun ballRunOn(balls: List<Face>, ctx: CylCtx, end: AxialEnd): Double {
        val walls = balls.flatMap { ball ->
            body.facesBeside(ball).flatMap { nb -> adjacentFacesOfBall(nb, ctx.face.name, ctx.ownSides) }
        }.distinctBy { it.name }
        val maxReach = ctx.cyl.radius * 1.5
        val best = walls.mapNotNull { wall ->
            when (val s = wall.surface) {
                is Plane -> {
                    val n = s.frame.z * (if (wall.forward) 1.0 else -1.0)
                    val slant = n dot end.way
                    if (abs(slant) <= fit.angular) {
                        null
                    } else {
                        end.sectionPts.maxOf { p ->
                            val pAt = p + ctx.cyl.frame.z * (end.atZ - ((p - ctx.cyl.frame.origin) dot ctx.cyl.frame.z))
                            ((s.frame.origin - pAt) dot n) / slant
                        }.takeIf { it > fit.linear && it <= maxReach }
                    }
                }
                is Cylinder, is Cone -> end.sectionPts.mapNotNull { p ->
                    val pAt = p + ctx.cyl.frame.z * (end.atZ - ((p - ctx.cyl.frame.origin) dot ctx.cyl.frame.z))
                    curveSurfaceContact(Line(pAt, end.way), 0.0, maxReach, s, fit).parameters
                        .filter { it > fit.linear && it <= maxReach }.minOrNull()
                }.maxOrNull()
                else -> null
            }
        }.maxOrNull()
        return best ?: ctx.cyl.radius
    }

    /**
     * Distance past [AxialEnd.atZ] along [AxialEnd.way] needed for the sharp-corner lines through [AxialEnd.sectionPts]
     * to clear slanted end faces of [edges]: reaches past faces leaning away or to planar end trims.
     */
    private fun slantedRunOn(edges: List<Edge>, ctx: CylCtx, end: AxialEnd): Double {
        val ends = edges.flatMap { e -> body.facesOn(e).filter { it !== ctx.face && it.name !in chain } }.distinctBy { it.name }
        return ends.mapNotNull { slantedEndNeed(edges, it, ctx, end) }.maxOrNull() ?: 0.0
    }

    private fun slantedEndNeed(edges: List<Edge>, endFace: Face, ctx: CylCtx, end: AxialEnd): Double? {
        val surface = when (val s = endFace.surface) {
            is Plane, is Cone, is Cylinder, is BSplineSurface -> s
            else -> null
        } ?: return null
        val at = edges.firstOrNull { it in endFace.edges }?.midpoint ?: return null
        val n = endFace.normalAt(at)
        val slant = n dot end.way
        val sign = if (ctx.round.arc.convex) 1.0 else -1.0
        val maxReach = ctx.cyl.radius * 8.0
        val baseZ = (at - ctx.cyl.frame.origin) dot ctx.cyl.frame.z
        val leansRight = abs(slant) > fit.angular && (surface is Plane || slant * sign < 0.0)
        return if (!leansRight || abs(baseZ - end.atZ) > maxReach) {
            null
        } else {
            slantedFaceDist(surface, at, n, slant, ctx to end).takeIf { it.isFinite() && it > 0.0 && it <= maxReach }
        }
    }

    private fun slantedFaceDist(surface: Surface, at: Vec3, n: Vec3, slant: Double, ctxEnd: Pair<CylCtx, AxialEnd>): Double {
        val (ctx, end) = ctxEnd
        val maxReach = ctx.cyl.radius * 8.0
        val pad = ctx.cyl.radius * 0.25
        fun atEnd(p: Vec3) = p + ctx.cyl.frame.z * (end.atZ - ((p - ctx.cyl.frame.origin) dot ctx.cyl.frame.z))
        fun tangentHit() = end.sectionPts.maxOf { p -> ((at - atEnd(p)) dot n) / slant }.coerceAtLeast(0.0)
        return when (surface) {
            is Plane -> end.sectionPts.maxOf { p -> ((surface.frame.origin - atEnd(p)) dot n) / slant }
            is Cone, is Cylinder -> {
                val rayHit = end.sectionPts.mapNotNull { p ->
                    outcomeOf {
                        curveSurfaceContact(Line(atEnd(p), end.way), 0.0, maxReach, surface, fit).parameters
                            .filter { it >= 0.0 && it <= maxReach }.minOrNull()
                    }.orNull()
                }.maxOrNull()
                max(rayHit ?: 0.0, tangentHit()) + pad
            }
            else -> tangentHit() + pad
        }
    }

    private fun cylinderQuad(surfaces: Pair<Surface, Surface>, cyl: Cylinder, frame: Frame, railMidpoints: Pair<Vec3, Vec3>): SectionQuad? {
        val a2 = frame.toLocal(railMidpoints.first).let { Vec2(it.x, it.y) }
        val b2 = frame.toLocal(railMidpoints.second).let { Vec2(it.x, it.y) }
        val uA = Vec2(a2.x / cyl.radius, a2.y / cyl.radius)
        val uB = Vec2(b2.x / cyl.radius, b2.y / cyl.radius)
        val bis = unit2D(uA + uB, fit.angular)
        val denom = 1.0 + (uA.x * uB.x + uA.y * uB.y)
        if (bis == null || denom <= fit.angular) return null
        val inner2 = compactInner2D(a2 to b2, Vec2(0.0, 0.0), bis, cyl.radius, fit.linear)
        val approxCorner = Vec2((uA.x + uB.x) * (cyl.radius / denom), (uA.y + uB.y) * (cyl.radius / denom))
        val (surfA, surfB) = surfaces
        val corner = if (surfA is Plane && surfB is Plane) approxCorner else corner2D(surfA, surfB, frame, approxCorner, fit) ?: return null
        return SectionQuad(a2, inner2, b2, corner)
    }

    private fun cylinderProfileFromQuad(surfaces: Pair<Surface, Surface>, frame: Frame, quad: SectionQuad): Profile {
        val (surfA, surfB) = surfaces
        return if (surfA is Plane && surfB is Plane) {
            val rawPoly = quad.points()
            Profile.polygon(if (signedArea2(rawPoly) > 0.0) rawPoly else rawPoly.asReversed())
        } else {
            curvedWedgeProfile(surfaces, frame, quad)
        }
    }

    private fun curvedWedgeProfile(surfaces: Pair<Surface, Surface>, frame: Frame, quad: SectionQuad): Profile {
        fun seg(from: Vec2, to: Vec2, s: Surface): Segment = when (s) {
            is Cylinder -> arcOrLine(from, to, frame.toLocal(s.frame.origin).let { Vec2(it.x, it.y) }, fit)
            else -> Segment.LineTo(to)
        }
        return quadPathProfile(quad, surfaces, ::seg)
    }

    /** Clips a wedge extended into corner balls or slanted end planes against bounding walls so no horns protrude. */
    private fun clipByWalls(face: Face, round: Round, walls: List<Face>, tool: Body): Body {
        if (walls.isEmpty()) return tool
        val sign = if (round.arc.convex) 1.0 else -1.0
        val facePts = face.edges.map { it.midpoint }
        return walls.fold(tool) { clipped, wall ->
            when (wall.surface) {
                is Plane -> clipAgainstPlane(clipped, wall, facePts, sign)
                is Cylinder -> clipAgainstCylinder(clipped, wall, facePts, round.arc.convex)
                else -> clipped
            }
        }
    }

    private fun ballWallFaces(face: Face, round: Round, ownSides: Set<FaceName>): List<Face> {
        val touchedBalls = face.edges.filter { it !in round.rails }
            .flatMap { e -> body.facesOn(e).filter { it.name in spheres } }
            .distinctBy { it.name }
        return touchedBalls.flatMap { ball ->
            body.facesBeside(ball).flatMap { nb -> adjacentFacesOfBall(nb, face.name, ownSides) }
        }.distinctBy { it.name }
    }

    private fun adjacentFacesOfBall(nb: Face, faceName: FaceName, ownSides: Set<FaceName>): List<Face> = when {
        nb.name in ownSides -> emptyList()
        nb.surface is Plane && nb.name !in chain -> listOf(nb)
        nb.name in chain && nb.name != faceName ->
            body.facesBeside(nb).filter { it.surface is Plane && it.name !in chain && it.name !in ownSides }
        else -> emptyList()
    }

    private fun clipAgainstPlane(clipped: Body, wall: Face, facePts: List<Vec3>, sign: Double): Body {
        val plane = wall.surface as Plane
        val outward = plane.frame.z * (if (wall.forward) 1.0 else -1.0)
        return clipByHalfSpace(clipped, plane.frame.origin, outward, facePts, sign)
    }

    /** Clips a wedge against slanted planar [Ellipse] end edges on curved end faces so the wedge does not overhang tangent walls. */
    private fun clipByEllipseEnds(face: Face, round: Round, tool: Body): Body {
        if (!round.arc.convex) return tool
        val facePts = face.edges.map { it.midpoint }
        val planes = face.edges.filter { it !in round.rails }.mapNotNull { edge ->
            val ellipse = edge.curve as? Ellipse ?: return@mapNotNull null
            val end = body.facesOn(edge).firstOrNull { it !== face && it.name !in chain } ?: return@mapNotNull null
            if (end.surface is Plane) return@mapNotNull null
            val raw = ellipse.frame.z
            val signed = facePts.map { (it - ellipse.frame.origin) dot raw }
            val outward = when {
                signed.all { it <= fit.linear } -> raw
                signed.all { it >= -fit.linear } -> -raw
                else -> return@mapNotNull null
            }
            ellipse.frame.origin to outward
        }
        return planes.fold(tool) { clipped, (origin, outward) -> clipByHalfSpace(clipped, origin, outward, facePts, 1.0) }
    }

    private fun clipByHalfSpace(clipped: Body, origin: Vec3, outward: Vec3, facePts: List<Vec3>, sign: Double): Body {
        stillWanted()
        if (facePts.any { ((it - origin) dot outward) * sign > fit.linear }) return clipped
        val reach = clipped.bounds.size.length + (clipped.bounds.center - origin).length
        val clipFrame = Frame.fromZ(origin, outward * sign)
        val corner = origin - (clipFrame.x + clipFrame.y) * reach
        val span = 2.0 * reach
        val past = Solids.box(
            Vec3(span, span, span),
            "${CurvedRoundWedge.PREFIX}clip",
            Frame(corner, clipFrame.x, clipFrame.y),
            fit,
        ).orNull() ?: return clipped
        return Booleans.subtract(clipped, past, fit).orNull()?.takeIf { !it.isEmpty } ?: clipped
    }

    private fun clipAgainstCylinder(clipped: Body, wall: Face, facePts: List<Vec3>, convex: Boolean): Body {
        stillWanted()
        val cyl = wall.surface as Cylinder
        val sign = if (convex) 1.0 else -1.0
        val wallSign = if (wall.forward) 1.0 else -1.0
        if (facePts.any { (cyl.signedDistance(it) * wallSign) * sign > fit.linear }) return clipped
        val reach = clipped.bounds.size.length + (clipped.bounds.center - cyl.frame.origin).length
        val base = cyl.frame.origin - cyl.frame.z * reach
        val wallSolid = Solids.cylinder(
            cyl.radius,
            2.0 * reach,
            "${CurvedRoundWedge.PREFIX}clip",
            Frame(base, cyl.frame.x, cyl.frame.y),
            fit,
        ).orNull() ?: return clipped
        val keepInside = (wallSign * sign) > 0.0
        val res = if (keepInside) Booleans.intersect(clipped, wallSolid, fit) else Booleans.subtract(clipped, wallSolid, fit)
        return res.orNull()?.takeIf { !it.isEmpty } ?: clipped
    }
}

/**
 * General 4-rail wedge for swept/curved fillets between arbitrary smooth surfaces: uses the exact surfaces of [sideA]
 * and [sideB] (with exact planar-cap intersection curves on curved sides) and supports tangent fade-out pinched ends.
 */
private class SweptWedgeBuilder(private val body: Body, private val face: Face, private val round: Round, private val fit: Tolerance) {
    private data class Setup(val railA: Edge, val sideA: Face, val sideB: Face, val closed: Boolean, val from: Double, val to: Double)

    private val borders = RoundBorders(fit)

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
            ?.let { Wedge(it, setup.sideA, setup.sideB, endFaces(), round.arc.convex) }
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
        val along = setup.railA.curve.derivative(t).takeIf { it.length > fit.linear }?.normalized() ?: return null
        val nA = setup.sideA.normalAt(pA)
        val radius = round.radius
        val centre = pA + nA * (if (round.arc.convex) -radius else radius)
        val surfB = setup.sideB.surface
        val pB = surfB.point(surfB.parameters(centre))
        val radiusSlack = max(fit.linear * 10.0, radius * 0.1)
        if (abs(centre.distanceTo(pB) - radius) > radiusSlack) return null
        return quadFromPoints(setup, pA to pB, centre, nA to along)
    }

    private fun quadFromPoints(setup: Setup, pts: Pair<Vec3, Vec3>, centre: Vec3, dirs: Pair<Vec3, Vec3>): List<Vec3>? {
        val (pA, pB) = pts
        val (nA, along) = dirs
        val chord = pA.distanceTo(pB)
        if (chord <= fit.linear * 2.0) return listOf(pA, pA, pA, pA)
        val uA = (pA - centre).normalized()
        val uB = (pB - centre).normalized()
        val denom = 1.0 + (uA dot uB)
        if (denom <= fit.angular) return null
        val bis = (uA + uB).normalized()
        val midChord = (pA + pB) * 0.5
        val depth = min(round.radius * 0.25, chord * 0.4)
        val inner = midChord - bis * depth
        val secN = sectionNormal(nA, setup.sideB.normalAt(pB), along)
        val seed = centre + (uA + uB) * (round.radius / denom)
        return solveCorner3D(setup.sideA.surface to setup.sideB.surface, centre, secN, seed)?.let { q -> listOf(pA, inner, pB, q) }
    }

    private fun sectionNormal(nA: Vec3, nB: Vec3, along: Vec3): Vec3 {
        val crossAB = nA cross nB
        return if (crossAB.length > fit.angular) {
            crossAB.normalized().let { if ((it dot along) >= 0.0) it else -it }
        } else {
            along
        }
    }

    private fun solveCorner3D(surfaces: Pair<Surface, Surface>, centre: Vec3, secN: Vec3, seed: Vec3): Vec3? {
        val (surfA, surfB) = surfaces
        var q = seed
        val tight = fit.linear * 0.01
        val maxStep = round.radius * 0.5
        val maxSteps = 32
        repeat(maxSteps) {
            val f1 = surfA.signedDistance(q)
            val f2 = surfB.signedDistance(q)
            val f3 = (q - centre) dot secN
            if (abs(f1) <= tight && abs(f2) <= tight && abs(f3) <= tight) return q
            val na = surfA.normal(surfA.parameters(q))
            val nb = surfB.normal(surfB.parameters(q))
            val c1 = nb cross secN
            val det = na dot c1
            if (abs(det) <= fit.angular) return null
            val raw = (c1 * f1 + (secN cross na) * f2 + (na cross nb) * f3) / det
            val step = if (raw.length > maxStep) raw * (maxStep / raw.length) else raw
            q -= step
        }
        val ok = abs(surfA.signedDistance(q)) <= fit.linear && abs(surfB.signedDistance(q)) <= fit.linear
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
        val curveTol = fit.linear * 0.1
        val rails = hermitesThrough(
            (0 until railCount).map { idx -> ({ t: Double -> eval(t)[idx] } to { t: Double -> deriv(t, idx) }) },
            setup.from,
            setup.to,
            curveTol,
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

    private fun buildTool(setup: Setup, rails: List<BSplineCurve>, flip: Boolean): Body? {
        val railCount = 4
        val pStart = rails.map { it.point(setup.from) }
        val pEnd = if (setup.closed) pStart else rails.map { it.point(setup.to) }
        val pinchStart = !setup.closed && isPinched(pStart)
        val pinchEnd = !setup.closed && isPinched(pEnd)
        val vStart = if (pinchStart) Vertex(pStart[0]).let { v -> List(railCount) { v } } else pStart.map(::Vertex)
        val vEnd = when {
            setup.closed -> vStart
            pinchEnd -> Vertex(pEnd[0]).let { v -> List(railCount) { v } }
            else -> pEnd.map(::Vertex)
        }
        val longEdges = (0 until railCount).map { i -> Edge(rails[i], setup.from, setup.to, vStart[i], vEnd[i]) }
        val midU = (setup.from + setup.to) * 0.5
        val centerMid = rails.fold(Vec3.ZERO) { acc, r -> acc + r.point(midU) } / railCount.toDouble()
        val rig = SweptRig(setup, rails, longEdges, flip, midU, centerMid)
        if (setup.closed) return Body((0 until railCount).map { i -> closedSideFace(rig, i) })
        val shortEnd = (!pinchStart && hasShortEdge(vStart)) || (!pinchEnd && hasShortEdge(vEnd))
        return if (shortEnd) null else buildOpenTool(rig, pinchStart to pinchEnd, vStart to vEnd)
    }

    private fun buildOpenTool(rig: SweptRig, pinched: Pair<Boolean, Boolean>, verts: Pair<List<Vertex>, List<Vertex>>): Body {
        val railCount = 4
        val (pinchStart, pinchEnd) = pinched
        val (vStart, vEnd) = verts
        val startPlane = if (pinchStart) null else flatCapPlane(vStart, -1.0)
        val endPlane = if (pinchEnd) null else flatCapPlane(vEnd, 1.0)
        val planes = startPlane to endPlane
        val built = (0 until railCount).map { i -> sideCapsFor(rig, i, planes, pinched to verts) }
        val sideFaces = (0 until railCount).map { i -> openSideFace(rig, built[i].first to built[i].second, i, built[i].third) }
        val startCaps = built.mapNotNull { it.first }
        val endCaps = built.mapNotNull { it.second }
        val caps = (if (pinchStart) emptyList() else capFaces(vStart, startCaps, startPlane, -1.0, "low")) +
            (if (pinchEnd) emptyList() else capFaces(vEnd, endCaps, endPlane, 1.0, "high"))
        return Body(caps + sideFaces)
    }

    private fun sideCapsFor(
        rig: SweptRig,
        i: Int,
        planes: Pair<Plane?, Plane?>,
        ends: Pair<Pair<Boolean, Boolean>, Pair<List<Vertex>, List<Vertex>>>,
    ): Triple<Coedge?, Coedge?, Face?> {
        val railCount = 4
        val j = (i + 1) % railCount
        val (pinchStart, pinchEnd) = ends.first
        val (vStart, vEnd) = ends.second
        val candidate = sideFaceFor(rig.setup, i, rig.flip)
        val endVerts = (if (pinchStart) null else (vStart[i] to vStart[j])) to (if (pinchEnd) null else (vEnd[i] to vEnd[j]))
        val exact = candidate?.let { exactSideCaps(it, rig, i, planes, endVerts) }
        if (exact != null) return Triple(exact.first, exact.second, candidate)
        val fallbackStart = if (pinchStart) null else Coedge(segmentEdge(vStart[i], vStart[j]), true)
        val fallbackEnd = if (pinchEnd) null else Coedge(segmentEdge(vEnd[i], vEnd[j]), true)
        return Triple(fallbackStart, fallbackEnd, null)
    }

    private fun isPinched(pts: List<Vec3>): Boolean {
        val pinchTol = fit.linear * 4.0
        return pts.all { it.distanceTo(pts[0]) <= pinchTol }
    }

    private fun hasShortEdge(verts: List<Vertex>): Boolean = verts.indices.any { i ->
        verts[i].position.distanceTo(verts[(i + 1) % verts.size].position) <= fit.linear
    }

    private fun exactSideCaps(
        side: Face,
        rig: SweptRig,
        i: Int,
        planes: Pair<Plane?, Plane?>,
        endVerts: Pair<Pair<Vertex, Vertex>?, Pair<Vertex, Vertex>?>,
    ): Pair<Coedge?, Coedge?>? {
        val j = (i + 1) % 4
        val surf = side.surface
        val (startVerts, finishVerts) = endVerts
        if (surf is Plane) {
            return startVerts?.let { Coedge(segmentEdge(it.first, it.second), true) } to
                finishVerts?.let { Coedge(segmentEdge(it.first, it.second), true) }
        }
        if (!railsLieOn(rig, i, j, surf)) return null
        val (sPlane, ePlane) = planes
        val cStart = if (startVerts == null) null else sPlane?.let { capCurveOn(surf, it, startVerts.first, startVerts.second) }
        val cEnd = if (finishVerts == null) null else ePlane?.let { capCurveOn(surf, it, finishVerts.first, finishVerts.second) }
        val ok = (startVerts == null || cStart != null) && (finishVerts == null || cEnd != null)
        return if (ok) cStart to cEnd else null
    }

    private fun railsLieOn(rig: SweptRig, i: Int, j: Int, surf: Surface): Boolean {
        val slack = fit.linear
        val steps = 8
        val span = rig.setup.to - rig.setup.from
        return (0..steps).all { k ->
            val u = rig.setup.from + span * k / steps.toDouble()
            abs(surf.signedDistance(rig.rails[i].point(u))) <= slack &&
                abs(surf.signedDistance(rig.rails[j].point(u))) <= slack
        }
    }

    private fun capCurveOn(surf: Surface, plane: Plane, a: Vertex, b: Vertex): Coedge? {
        val curve = borders.crossing(surf, plane, a, b) ?: return null
        val coedge = borders.between(curve, a, b) ?: return null
        val mid = coedge.edge.midpoint
        val chord = a.position.distanceTo(b.position)
        val midChord = (a.position + b.position) * 0.5
        val ok = abs(surf.signedDistance(mid)) <= fit.linear && abs(plane.signedDistance(mid)) <= fit.linear &&
            mid.distanceTo(midChord) <= max(chord * 2.0, round.radius * 2.0)
        return coedge.takeIf { ok }
    }

    private fun flatCapPlane(verts: List<Vertex>, outwardSign: Double): Plane? {
        val third = 3
        val rawN = (verts[1].position - verts[0].position) cross (verts[third].position - verts[0].position)
        if (rawN.length <= fit.linear * fit.linear) return null
        val plane = Plane(Frame.fromZ(verts[0].position, rawN.normalized() * outwardSign))
        return plane.takeIf { verts.all { v -> abs(plane.signedDistance(v.position)) <= fit.linear * 2.0 } }
    }

    private fun ruledSurface(rig: SweptRig, i: Int): BSplineSurface {
        val j = (i + 1) % 4
        val degreeU = 3
        val net = rig.rails[i].points.zip(rig.rails[j].points) { p, q -> listOf(p, q) }
        return BSplineSurface(degreeU, 1, rig.rails[i].knots, listOf(0.0, 0.0, 1.0, 1.0), net)
    }

    private fun sideFaceProps(rig: SweptRig, i: Int, exactSide: Face?): Triple<Surface, Boolean, Vec3> {
        val midV = 0.5
        if (exactSide != null) {
            val surf = exactSide.surface
            val approxMid = (rig.rails[i].point(rig.midU) + rig.rails[(i + 1) % 4].point(rig.midU)) * midV
            val mp = surf.point(surf.parameters(approxMid))
            val fwd = if (round.arc.convex) exactSide.forward else !exactSide.forward
            val outDir = surf.normal(surf.parameters(mp)) * (if (fwd) 1.0 else -1.0)
            return Triple(surf, fwd, outDir)
        }
        val ruled = ruledSurface(rig, i)
        val mp = ruled.point(Vec2(rig.midU, midV))
        val nAtMid = ruled.normal(Vec2(rig.midU, midV))
        val fwd = (nAtMid dot (mp - rig.centerMid)) > 0.0
        val outDir = nAtMid * (if (fwd) 1.0 else -1.0)
        return Triple(ruled, fwd, outDir)
    }

    private fun closedSideFace(rig: SweptRig, i: Int): Face {
        val j = (i + 1) % 4
        val candidate = sideFaceFor(rig.setup, i, rig.flip)?.takeIf { it.surface is Plane || railsLieOn(rig, i, j, it.surface) }
        val (surf, fwd, outDir) = sideFaceProps(rig, i, candidate)
        val runDir = rig.longEdges[i].curve.derivative(rig.midU)
        val inDir = rig.rails[j].point(rig.midU) - rig.rails[i].point(rig.midU)
        val loopFwd = ((outDir cross runDir) dot inDir) > 0.0
        val fn = FaceName("${CurvedRoundWedge.PREFIX}${round.face.value}.s$i")
        val loops = listOf(Loop(listOf(Coedge(rig.longEdges[i], loopFwd))), Loop(listOf(Coedge(rig.longEdges[j], !loopFwd))))
        return Face(surf, fwd, loops, fn, setOf(fn))
    }

    private fun openSideFace(rig: SweptRig, caps: Pair<Coedge?, Coedge?>, i: Int, exactSide: Face?): Face {
        val j = (i + 1) % 4
        val (surf, fwd, outDir) = sideFaceProps(rig, i, exactSide)
        val runDir = rig.longEdges[i].curve.derivative(rig.midU)
        val inDir = rig.rails[j].point(rig.midU) - rig.rails[i].point(rig.midU)
        val loopFwd = ((outDir cross runDir) dot inDir) > 0.0
        val coedges = buildList {
            add(Coedge(rig.longEdges[i], true))
            caps.second?.let { add(it) }
            add(Coedge(rig.longEdges[j], false))
            caps.first?.let { add(it.reversed()) }
        }
        val loop = Loop(coedges)
        val fn = FaceName("${CurvedRoundWedge.PREFIX}${round.face.value}.s$i")
        return Face(surf, fwd, listOf(if (loopFwd) loop else loop.reversed()), fn, setOf(fn))
    }

    private fun sideFaceFor(setup: Setup, i: Int, flip: Boolean): Face? {
        val indexA = if (!flip) 3 else 0
        val indexB = if (!flip) 2 else 1
        return when (i) {
            indexA -> setup.sideA
            indexB -> setup.sideB
            else -> null
        }
    }

    private fun capFaces(verts: List<Vertex>, edges: List<Coedge>, plane: Plane?, outwardSign: Double, tag: String): List<Face> {
        if (plane != null) {
            val loop = Loop(edges)
            val directed = if (outwardSign < 0.0) loop.reversed() else loop
            return listOf(Face(plane, true, listOf(directed), FaceName("${CurvedRoundWedge.PREFIX}${round.face.value}.$tag")))
        }
        val third = 3
        val diag = segmentEdge(verts[0], verts[2])
        val n1 = ((verts[1].position - verts[0].position) cross (verts[2].position - verts[0].position)).normalized() * outwardSign
        val n2 = ((verts[2].position - verts[0].position) cross (verts[third].position - verts[0].position)).normalized() * outwardSign
        val l1 = Loop(listOf(edges[0], edges[1], Coedge(diag, false)))
        val l2 = Loop(listOf(Coedge(diag, true), edges[2], edges[third]))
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

private fun compactInner2D(ends: Pair<Vec2, Vec2>, center: Vec2, bis: Vec2, radius: Double, linearTol: Double): Vec2 {
    val (a, b) = ends
    val mid = Vec2((a.x + b.x) * 0.5, (a.y + b.y) * 0.5)
    val chord = (a - b).length
    val depth = min(radius * 0.25, max(chord * 0.3, linearTol * 10.0))
    val off = ((mid.x - center.x) * bis.x + (mid.y - center.y) * bis.y) - depth
    val clamped = max(off, radius * 0.2)
    return Vec2(center.x + bis.x * clamped, center.y + bis.y * clamped)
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
    is Sphere -> ((s.frame.origin - origin) cross axis).length <= fit.linear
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

/**
 * Removes a fillet chain purely topologically without 3D Booleans: extends neighbor faces across arbitrary smooth
 * surfaces, re-trims boundary edges on both edge-adjacent and vertex-only neighbors, and verifies soundness.
 */
private class TopologicalUnround(
    private val body: Body,
    closing: Set<FaceName>,
    private val rounds: List<Round>,
    private val fit: Tolerance,
) {
    private val fillets = body.facesCalledAny(closing).toSet()
    private val maxR = rounds.maxOfOrNull { it.radius } ?: 0.0
    private val sides = rounds.associate { it.face to it.sides }
    private val beside = fillets.flatMap(body::facesBeside).filter { it !in fillets }.distinct()
    private val filletVerts = fillets.flatMap { it.edges }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
    private val besideSet = beside.toSet()
    private val vertexOnly = filletVerts.flatMapTo(LinkedHashSet()) { body.facesAt[it].orEmpty() }
        .filter { it !in fillets && it !in besideSet }
    private val affected = beside + vertexOnly
    private val owners = (fillets + affected).flatMap { f -> f.edges.map { it to f } }.groupBy({ it.first }, { it.second })
    private val box = fillets.map { it.bounds }.reduceOrNull { a, b -> a.union(b) }
    private val reach = box?.size?.length ?: 0.0
    private val extReach = max(maxR * 2.5, 1.0)
    private val slack = max(fit.linear * 20.0, 2e-4)
    private val paramTol = fit.linear * 1e-3
    private val periodTol = fit.linear * 1e-4

    private val allVertices = mutableListOf<Vertex>().apply { addAll(filletVerts) }
    private val vertexFaces = LinkedHashMap<Vertex, MutableSet<Face>>()
    private val cornerCache = LinkedHashMap<List<Face>, MutableList<Vertex>>()
    private val edges = LinkedHashMap<Pair<Set<Face>, Set<Vertex>>, Edge>()
    private val met = LinkedHashMap<Set<Face>, List<Curve>>()
    private val retrim = LinkedHashMap<Pair<Edge, Vertex>, Vertex>()

    private data class Run(val face: Face, val loop: Loop, val uses: List<Coedge>) {
        val whole: Boolean get() = uses.size == loop.coedges.size
        val before: Coedge get() = loop.coedges[(loop.coedges.indexOf(uses.first()) - 1 + loop.coedges.size) % loop.coedges.size]
        val after: Coedge get() = loop.coedges[(loop.coedges.indexOf(uses.last()) + 1) % loop.coedges.size]
    }

    private data class Step(val other: Face, val startPos: Vec3, val midHint: Vec3)

    fun remove(): Body? {
        val valid = fillets.isNotEmpty() && rounds.isNotEmpty() && box != null
        if (!valid || affected.any { it.surface is BSplineSurface }) return null
        val runsByFace = collectRuns().groupBy { it.face }
        return collectRunPaths(runsByFace)?.let { runPaths ->
            buildRetrimmedEdges()?.let { retrimmed ->
                rebuildFaces(runsByFace, runPaths, retrimmed)?.let { made ->
                    val taken = carriedBody(body, made + fillets.associateWith { emptyList() }, emptyList())
                    taken.takeIf { BodyCheck.wholeSince(it, listOf(body), fit) }
                }
            }
        }
    }

    private fun collectRunPaths(runsByFace: Map<Face, List<Run>>): Map<Run, List<Coedge>>? {
        val runPaths = LinkedHashMap<Run, List<Coedge>>()
        for ((_, its) in runsByFace) {
            for (run in its) {
                stillWanted()
                runPaths[run] = (if (run.whole) ringPath(run) else openPath(run)) ?: return null
            }
        }
        return runPaths
    }

    private fun along(e: Edge): Boolean = owners[e]?.any { it in fillets } == true

    private fun across(use: Coedge, face: Face): Face? = body.facesOn(use.edge).singleOrNull { it !== face }

    private fun otherSide(use: Coedge, face: Face): Face? {
        val fillet = across(use, face) ?: return null
        val near = use.edge.midpoint
        val sp = sides[fillet.name]
        return if (sp != null) knownOtherSide(fillet, sp, face, near) else inferredOtherSide(fillet, face, near)
    }

    private fun knownOtherSide(fillet: Face, sp: Pair<Set<FaceName>, Set<FaceName>>, face: Face, near: Vec3): Face? {
        val other = when (face.name) {
            in sp.first -> sp.second
            in sp.second -> sp.first
            else -> return null
        }
        return fillet.edges.flatMap { owners[it].orEmpty() }.filter { it.name in other && it !in fillets }.distinct()
            .minByOrNull { cand -> cand.edges.filter { it in fillet.edges }.minOf { it.midpoint.distanceTo(near) } }
    }

    private fun inferredOtherSide(fillet: Face, face: Face, near: Vec3): Face? {
        if (fillet.surface is Sphere) return null
        val nonFil = fillet.edges.mapNotNull { e ->
            val o = body.facesOn(e).singleOrNull { it !== fillet }?.takeIf { it !in fillets } ?: return@mapNotNull null
            Triple(e, o, RoundReading.smooth(fillet, o, e))
        }
        val smooths = nonFil.filter { it.third }.map { it.second }.distinct()
        val oppSmooth = if (face in smooths) smooths.filter { it !== face } else emptyList()
        if (oppSmooth.isNotEmpty()) {
            return oppSmooth.minByOrNull { cand -> cand.edges.filter { it in fillet.edges }.minOf { it.midpoint.distanceTo(near) } }
        }
        val distinctNbrs = nonFil.map { it.second }.distinct()
        return if (distinctNbrs.size == 2 && face in distinctNbrs) distinctNbrs.first { it !== face } else null
    }

    private fun intermediateEndFaces(fillet: Face, v: Vertex, face: Face, endFace: Face, target: Face): List<Face> {
        val uses = fillet.loops.firstOrNull { l -> l.coedges.any { it.startVertex === v || it.endVertex === v } }?.coedges
            ?: return emptyList()
        val startIdx = uses.indices.firstOrNull { i ->
            val u = uses[i]
            (u.startVertex === v || u.endVertex === v) && across(u, fillet) === endFace
        } ?: return emptyList()
        val dir = if (uses[startIdx].startVertex === v) 1 else -1
        return walkEndFaces(uses, startIdx, dir, fillet to face, endFace to target)
    }

    private fun walkEndFaces(
        uses: List<Coedge>,
        startIdx: Int,
        dir: Int,
        filletAndFace: Pair<Face, Face>,
        endAndTarget: Pair<Face, Face>,
    ): List<Face> {
        val (fillet, face) = filletAndFace
        val (endFace, target) = endAndTarget
        val n = uses.size
        val out = mutableListOf<Face>()
        var idx = (startIdx + dir + n) % n
        var steps = 0
        var result: List<Face>? = null
        while (steps < n && result == null) {
            val cur = across(uses[idx], fillet)
            when {
                cur === target -> result = out
                cur == null || cur === face || cur in fillets -> result = emptyList()
                else -> {
                    if (cur !== endFace && cur !in out) out += cur
                    if (out.size > 2) result = emptyList()
                }
            }
            idx = (idx + dir + n) % n
            steps++
        }
        return result.orEmpty()
    }

    private fun endBridgeSide(run: Run, first: Face, last: Face): Face? =
        run.uses.firstNotNullOfOrNull { u -> endBridgeForUse(u, run.face, first, last) }

    private fun endBridgeForUse(u: Coedge, face: Face, first: Face, last: Face): Face? {
        val fil = across(u, face) ?: return null
        val sp = sides[fil.name] ?: return null
        val other = when {
            first.name in sp.first && last.name !in sp.second -> sp.second
            first.name in sp.second && last.name !in sp.first -> sp.first
            last.name in sp.first && first.name !in sp.second -> sp.second
            last.name in sp.second && first.name !in sp.first -> sp.first
            else -> return null
        }
        val near = u.edge.midpoint
        return fil.edges.flatMap { owners[it].orEmpty() }.filter { it.name in other && it !in fillets }.distinct()
            .minByOrNull { cand -> cand.edges.filter { it in fil.edges }.minOf { it.midpoint.distanceTo(near) } }
    }

    private fun collectRuns(): List<Run> = beside.flatMap { face ->
        face.loops.flatMap { loop ->
            val uses = loop.coedges
            val starts = uses.indices.filter { along(uses[it].edge) && !along(uses[(it - 1 + uses.size) % uses.size].edge) }
            when {
                starts.isNotEmpty() -> starts.map { start ->
                    val len = uses.indices.first { !along(uses[(start + it) % uses.size].edge) }
                    Run(face, loop, (0 until len).map { uses[(start + it) % uses.size] })
                }
                uses.all { along(it.edge) } -> listOf(Run(face, loop, uses))
                else -> emptyList()
            }
        }
    }

    private fun ringPath(run: Run): List<Coedge>? {
        val face = run.face
        val crossed = run.uses.mapNotNull { u -> otherSide(u, face)?.let { Step(it, u.startVertex.position, u.edge.midpoint) } }
        val turn = collapsed(crossed).let { if (it.size > 1 && it.first().other === it.last().other) it.dropLast(1) else it }
        if (turn.size <= 1) return turn.singleOrNull()?.let { singleRing(run, it) }
        return ringCoedges(face, turn)
    }

    private fun ringCoedges(face: Face, turn: List<Step>): List<Coedge>? {
        val pts = turn.indices.map { i ->
            val nxt = turn[(i + 1) % turn.size]
            corner(face, turn[i].other, nxt.other, nxt.startPos) ?: return null
        }
        return turn.indices.map { i ->
            val from = pts[(i - 1 + turn.size) % turn.size]
            val e = edge(face, turn[i].other, from, pts[i], turn[i].midHint) ?: return null
            Coedge(e, e.startVertex === from)
        }
    }

    private fun singleRing(run: Run, only: Step): List<Coedge>? {
        val face = run.face
        val key = setOf(face, only.other) to emptySet<Vertex>()
        val e = edges[key] ?: run {
            val c = meeting(face, only.other).filter { it.period != null }.minByOrNull { off(it, only.startPos) } ?: return null
            val st = Vertex(c.point(0.0))
            Edge(c, 0.0, checkNotNull(c.period), st, st).also { edges[key] = it }
        }
        return listOf(Coedge(e, runsAlong(run.uses.first(), e.curve)))
    }

    private fun openPath(run: Run): List<Coedge>? {
        val face = run.face
        val uB = run.before
        val uA = run.after
        if (uB.edge.isClosed || uA.edge.isClosed) return null
        val first = across(uB, face)
        val last = across(uA, face)
        if (first == null || last == null) return null
        val st = run.uses.first().startVertex
        val en = run.uses.last().endVertex
        val rawCrossed = run.uses.mapNotNull { u -> otherSide(u, face)?.let { Step(it, u.startVertex.position, u.edge.midpoint) } }
        val endSteps = listOf(Step(first, st.position, uB.edge.midpoint)) + rawCrossed + listOf(Step(last, en.position, uA.edge.midpoint))
        val rawTurn = collapsed(endSteps)
        return if (rawTurn.size == 1) {
            edge(face, rawTurn[0].other, st, en, run.uses[run.uses.size / 2].edge.midpoint)
                ?.let { listOf(Coedge(it, it.startVertex === st)) }
        } else {
            resolveOpen(run, first, last, rawCrossed, rawTurn)?.let { (turn, inner) ->
                val retrimOk = recordRetrim(uB.edge, st, inner.first()) && recordRetrim(uA.edge, en, inner.last())
                if (retrimOk) openCoedges(face, turn, inner) else null
            }
        }
    }

    private fun openCoedges(face: Face, turn: List<Step>, inner: List<Vertex>): List<Coedge>? = buildList {
        for (i in 1 until turn.size - 1) {
            val from = inner[i - 1]
            val to = inner[i]
            if (from === to) continue
            val e = edge(face, turn[i].other, from, to, turn[i].midHint) ?: return null
            add(Coedge(e, e.startVertex === from))
        }
    }

    private fun resolveOpen(
        run: Run,
        first: Face,
        last: Face,
        rawCrossed: List<Step>,
        rawTurn: List<Step>,
    ): Pair<List<Step>, List<Vertex>>? {
        val withExtras = extraEndSteps(run, first, last, rawCrossed)
        return withExtras?.let { resolveTurn(run, it) }
            ?: resolveTurn(run, rawTurn)
            ?: bridgedOpen(run, first, last, rawCrossed)
    }

    private fun resolveTurn(run: Run, turn: List<Step>): Pair<List<Step>, List<Vertex>>? {
        val st = run.uses.first().startVertex
        val en = run.uses.last().endVertex
        val inner = (0 until turn.size - 1).map { i ->
            val nearPt = when (i) {
                0 -> st.position
                turn.size - 2 -> en.position
                else -> turn[i + 1].startPos
            }
            corner(run.face, turn[i].other, turn[i + 1].other, nearPt) ?: return null
        }
        return turn to inner
    }

    private fun extraEndSteps(run: Run, first: Face, last: Face, rawCrossed: List<Step>): List<Step>? {
        if (rawCrossed.isEmpty()) return null
        val face = run.face
        val st = run.uses.first().startVertex
        val en = run.uses.last().endVertex
        val startExtras = across(run.uses.first(), face)
            ?.let { fil -> intermediateEndFaces(fil, st, face, first, rawCrossed.first().other) }.orEmpty()
        val endExtras = across(run.uses.last(), face)
            ?.let { fil -> intermediateEndFaces(fil, en, face, last, rawCrossed.last().other).reversed() }.orEmpty()
        if (startExtras.isEmpty() && endExtras.isEmpty()) return null
        return collapsed(
            listOf(Step(first, st.position, run.before.edge.midpoint)) +
                startExtras.map { Step(it, st.position, st.position) } +
                rawCrossed +
                endExtras.map { Step(it, en.position, en.position) } +
                listOf(Step(last, en.position, run.after.edge.midpoint)),
        )
    }

    private fun bridgedOpen(run: Run, first: Face, last: Face, rawCrossed: List<Step>): Pair<List<Step>, List<Vertex>>? {
        if (rawCrossed.isNotEmpty()) return null
        val bridge = endBridgeSide(run, first, last)?.takeIf { it !== first && it !== last } ?: return null
        val st = run.uses.first().startVertex
        val en = run.uses.last().endVertex
        val bridged = collapsed(
            listOf(
                Step(first, st.position, run.before.edge.midpoint),
                Step(bridge, st.position, run.uses[run.uses.size / 2].edge.midpoint),
                Step(last, en.position, run.after.edge.midpoint),
            ),
        )
        return resolveTurn(run, bridged)
    }

    private fun recordRetrim(e: Edge, oldV: Vertex, newV: Vertex): Boolean {
        val prev = retrim[e to oldV]
        if (prev != null && prev !== newV) return false
        retrim[e to oldV] = newV
        return true
    }

    private fun buildRetrimmedEdges(): Map<Edge, Edge?>? {
        val out = LinkedHashMap<Edge, Edge?>()
        for (orig in retrim.keys.map { it.first }.distinct()) {
            val ns = retrim[orig to orig.startVertex] ?: orig.startVertex
            val ne = retrim[orig to orig.endVertex] ?: orig.endVertex
            if (ns === ne) {
                out[orig] = null
            } else {
                val fs = body.facesOn(orig)
                if (fs.size != 2) return null
                out[orig] = retrimPiece(orig, ns, ne, fs[0], fs[1]) ?: return null
            }
        }
        return out
    }

    private fun rebuildFaces(
        runsByFace: Map<Face, List<Run>>,
        runPaths: Map<Run, List<Coedge>>,
        retrimmed: Map<Edge, Edge?>,
    ): Map<Face, List<Face>>? {
        fun mapped(u: Coedge): Coedge? {
            if (u.edge !in retrimmed) return u
            val rebuilt = retrimmed[u.edge] ?: return null
            val newFrom = retrim[u.edge to u.startVertex] ?: u.startVertex
            return Coedge(rebuilt, rebuilt.startVertex === newFrom)
        }
        val made = LinkedHashMap<Face, List<Face>>()
        for (face in affected) {
            val its = runsByFace[face].orEmpty()
            val loops = face.loops.map { loop ->
                val stretches = its.filter { it.loop === loop }
                val wholeRun = stretches.singleOrNull()?.takeIf { it.whole }
                if (wholeRun != null) {
                    Loop(runPaths.getValue(wholeRun))
                } else {
                    val starts = stretches.associateBy { it.uses.first() }
                    val skipped = stretches.flatMapTo(LinkedHashSet()) { it.uses }
                    val raw = loop.coedges.flatMap { u ->
                        starts[u]?.let(runPaths::getValue) ?: if (u in skipped) emptyList() else listOfNotNull(mapped(u))
                    }
                    if (raw.isEmpty()) return null
                    Loop(stitchLoop(face, raw) ?: return null)
                }
            }
            made[face] = listOf(Face(face.surface, face.forward, loops, face.name, face.origins))
        }
        return made
    }

    private fun stitchLoop(face: Face, raw: List<Coedge>): List<Coedge>? = buildList {
        for (i in raw.indices) {
            val cur = raw[i]
            val nxt = raw[(i + 1) % raw.size]
            add(cur)
            if (cur.endVertex !== nxt.startVertex) {
                val v1 = cur.endVertex
                val v2 = nxt.startVertex
                val gapE = edges.entries.firstOrNull { (k, _) -> face in k.first && k.second == setOf(v1, v2) }?.value
                    ?: run {
                        val common = (vertexFaces[v1].orEmpty() intersect vertexFaces[v2].orEmpty()).filter { it !== face }
                        common.firstNotNullOfOrNull { other -> edge(face, other, v1, v2, (v1.position + v2.position) * 0.5) }
                    }
                    ?: return null
                add(Coedge(gapE, gapE.startVertex === v1))
            }
        }
    }

    private fun corner(face: Face, first: Face, second: Face, near: Vec3): Vertex? {
        val sorted = listOf(face, first, second).sortedBy { it.name.value }
        val cached = cornerCache[sorted]?.minByOrNull { it.position.distanceTo(near) }
        val maxDist = max(maxR * 4.0, 2.0)
        if (cached != null && cached.position.distanceTo(near) <= maxDist) {
            vertexFaces.getOrPut(cached) { LinkedHashSet() }.addAll(sorted)
            return cached
        }
        val pt = findTriplePoint(face, first, second, near) ?: return null
        val v = vertexAt(pt)
        cornerCache.getOrPut(sorted) { mutableListOf() }.add(v)
        vertexFaces.getOrPut(v) { LinkedHashSet() }.addAll(sorted)
        return v
    }

    private fun findTriplePoint(face: Face, first: Face, second: Face, near: Vec3): Vec3? {
        val sf = face.surface
        val s1 = first.surface
        val s2 = second.surface
        val cands = mutableListOf<Vec3>()
        for (c in meeting(face, first)) cands += rootsNear(c, near, s2)
        for (c in meeting(face, second)) cands += rootsNear(c, near, s1)
        for (c in meeting(first, second)) cands += rootsNear(c, near, sf)
        return cands.filter { pt -> distToSurf(sf, pt) <= slack && distToSurf(s1, pt) <= slack && distToSurf(s2, pt) <= slack }
            .minByOrNull { it.distanceTo(near) }
    }

    private fun vertexAt(pt: Vec3): Vertex {
        val mergeTol = max(fit.linear * 20.0, 1e-4)
        return allVertices.minByOrNull { it.position.distanceTo(pt) }?.takeIf { it.position.distanceTo(pt) <= mergeTol }
            ?: Vertex(pt).also { allVertices += it }
    }

    private fun slowPair(a: Surface, b: Surface): Boolean = (a is BSplineSurface && b !is Plane) || (b is BSplineSurface && a !is Plane)

    private fun meeting(a: Face, b: Face, extraBox: Aabb? = null): List<Curve> {
        if (extraBox != null) {
            stillWanted()
            val shared = a.edges.filter { it in b.edges }.map { it.curve }
            if (slowPair(a.surface, b.surface)) return shared
            val crossing = outcomeOf { intersect(a.surface, b.surface, fit, extraBox) }.orNull() as? SurfaceIntersection.Curves
            return shared + crossing?.curves.orEmpty()
        }
        return met.getOrPut(setOf(a, b)) {
            stillWanted()
            val shared = a.edges.filter { it in b.edges }.map { it.curve }
            if (slowPair(a.surface, b.surface)) return@getOrPut shared
            val crossing = outcomeOf { intersect(a.surface, b.surface, fit, queryBoxFor(a, b)) }.orNull() as? SurfaceIntersection.Curves
            shared + crossing?.curves.orEmpty()
        }
    }

    private fun queryBoxFor(a: Face, b: Face): Aabb {
        val chainBox = checkNotNull(box)
        val pairBox = a.bounds.union(b.bounds).grown(extReach)
        val lo = Vec3(
            max(pairBox.min.x, chainBox.min.x - extReach),
            max(pairBox.min.y, chainBox.min.y - extReach),
            max(pairBox.min.z, chainBox.min.z - extReach),
        )
        val hi = Vec3(
            min(pairBox.max.x, chainBox.max.x + extReach),
            min(pairBox.max.y, chainBox.max.y + extReach),
            min(pairBox.max.z, chainBox.max.z + extReach),
        )
        return if (lo.x <= hi.x && lo.y <= hi.y && lo.z <= hi.z) Aabb(lo, hi) else chainBox.grown(extReach)
    }

    private fun rootsNear(curve: Curve, near: Vec3, surface: Surface): List<Vec3> = outcomeOf {
        val t = curve.parameter(near)
        val d = curve.derivative(t).length
        if (d <= fit.linear) return@outcomeOf emptyList()
        val localReach = min(reach, max(maxR * 12.0, 10.0))
        val rawSpan = localReach / d
        val span = curve.period?.let { min(rawSpan, it * 0.5) } ?: rawSpan
        val dom = domainOf(curve)
        val lo = if (dom != null) max(dom.first, t - span) else t - span
        val hi = if (dom != null) min(dom.second, t + span) else t + span
        if (hi <= lo + paramTol) return@outcomeOf emptyList()
        if (surface is BSplineSurface && (curve is IntersectionCurve || curve is BSplineCurve)) return@outcomeOf emptyList()
        curveSurfaceContact(curve, lo, hi, surface, fit).parameters.map(curve::point)
    }.orNull().orEmpty()

    private fun domainOf(c: Curve): Pair<Double, Double>? = when {
        c.period != null -> null
        c is IntersectionCurve -> c.knots.first() to c.knots.last()
        c is BSplineCurve -> c.knots.first() to c.knots.last()
        else -> null
    }

    private fun retrimPiece(orig: Edge, newStart: Vertex, newEnd: Vertex, faceA: Face, faceB: Face): Edge? {
        val c = orig.curve
        return if (off(c, newStart.position) <= slack && off(c, newEnd.position) <= slack) {
            retrimOnSameCurve(orig, newStart, newEnd)
        } else {
            retrimOnAltCurve(orig, newStart, newEnd, faceA to faceB)
        }
    }

    private fun retrimOnSameCurve(orig: Edge, newStart: Vertex, newEnd: Vertex): Edge? {
        val c = orig.curve
        val period = c.period
        if (period == null) {
            val s = c.parameter(newStart.position)
            val e = c.parameter(newEnd.position)
            if (abs(e - s) <= paramTol) return null
            return if (s <= e) Edge(c, s, e, newStart, newEnd) else Edge(c, e, s, newEnd, newStart)
        }
        val rawS = c.parameter(newStart.position)
        val rawE = c.parameter(newEnd.position)
        val s = rawS + round((orig.start - rawS) / period) * period
        val e = rawE + round((orig.end - rawE) / period) * period
        val inPeriod = e > s + periodTol && e - s < period - periodTol
        return if (inPeriod) Edge(c, s, e, newStart, newEnd) else piece(c, newStart, newEnd, orig.midpoint)
    }

    private fun retrimOnAltCurve(orig: Edge, newStart: Vertex, newEnd: Vertex, faces: Pair<Face, Face>): Edge? {
        val (faceA, faceB) = faces
        val hint = orig.midpoint
        val pts = listOf(newStart.position, newEnd.position, orig.startVertex.position, orig.endVertex.position, hint)
        val fullBox = Aabb.of(pts).grown(extReach)
        val curves = meeting(faceA, faceB) + meeting(faceA, faceB, fullBox)
        val alt = curves.filter { off(it, newStart.position) <= slack && off(it, newEnd.position) <= slack }
            .minByOrNull { off(it, newStart.position) + off(it, newEnd.position) }
            ?: return null
        return piece(alt, newStart, newEnd, hint)
    }

    private fun edge(face: Face, other: Face, from: Vertex, to: Vertex, hint: Vec3?): Edge? {
        val key = setOf(face, other) to setOf(from, to)
        edges[key]?.let { return it }
        val ends = setOf(from, to)
        val shared = face.edges.firstOrNull { it in other.edges && (it.startVertex in ends || it.endVertex in ends) }
        val curve = shared?.curve?.takeIf { off(it, from.position) <= slack && off(it, to.position) <= slack }
            ?: meeting(face, other).filter { off(it, from.position) <= slack && off(it, to.position) <= slack }
                .minByOrNull { off(it, from.position) + off(it, to.position) }
            ?: return null
        return piece(curve, from, to, hint).also { edges[key] = it }
    }

    private fun piece(curve: Curve, from: Vertex, to: Vertex, hint: Vec3?): Edge {
        val s = curve.parameter(from.position)
        val e = curve.parameter(to.position)
        val period = curve.period ?: return if (s <= e) Edge(curve, s, e, from, to) else Edge(curve, e, s, to, from)
        val ahead = ((e - s) % period + period) % period
        val back = period - ahead
        val useAhead = if (hint != null) {
            val d1 = curve.point(s + ahead * 0.5).distanceTo(hint)
            val d2 = curve.point(e + back * 0.5).distanceTo(hint)
            if (abs(d1 - d2) > fit.linear * 10.0) d1 < d2 else ahead <= period / 2.0
        } else {
            ahead <= period / 2.0
        }
        return if (useAhead) Edge(curve, s, s + ahead, from, to) else Edge(curve, e, e + back, to, from)
    }

    private fun runsAlong(use: Coedge, curve: Curve): Boolean {
        val t = (use.edge.start + use.edge.end) * 0.5
        val way = use.edge.curve.derivative(t) * (if (use.forward) 1.0 else -1.0)
        return (curve.derivative(curve.parameter(use.edge.curve.point(t))) dot way) > 0.0
    }

    private fun collapsed(fs: List<Step>): List<Step> = fs.filterIndexed { i, s -> i == 0 || fs[i - 1].other !== s.other }

    private fun off(c: Curve, p: Vec3): Double = outcomeOf { c.point(c.parameter(p)).distanceTo(p) }.orNull() ?: Double.POSITIVE_INFINITY

    private fun distToSurf(s: Surface, p: Vec3): Double =
        outcomeOf { s.point(s.parameters(p)).distanceTo(p) }.orNull() ?: Double.POSITIVE_INFINITY
}

/**
 * Restores chains on [bare] at uniform [radius] by blending the curved and simple legs via [Blends.fillet] and
 * adding wall-clipped analytic straight wedges for plane-plane legs terminating at multi-curved vertices.
 */
private fun isHardStraightRound(bare: Body, was: Body, round: Round): Boolean {
    val isCyl = was.faceCalled(round.face)?.surface is Cylinder
    val sideNames = round.sides.first + round.sides.second
    if (!isCyl || sideNames.any { was.faceCalled(it)?.surface !is Plane }) return false
    val sA = round.sides.first.firstNotNullOfOrNull { bare.faceCalled(it) }
    val sB = round.sides.second.firstNotNullOfOrNull { bare.faceCalled(it) }
    val edge = if (sA != null && sB != null) Blends.edgesBetween(bare, sA.name, sB.name).singleOrNull() else null
    return edge?.curve is Line && listOf(edge.startVertex, edge.endVertex).any { v ->
        val atV = bare.facesAt[v].orEmpty().filter { it.name !in sideNames }
        atV.count { it.surface !is Plane } >= 2
    }
}

private class BatchedRoundWedges(private val spec: BatchedRoundSpec) {
    private val bare = spec.bare
    private val was = spec.was
    private val rounds = spec.rounds
    private val radius = spec.radius
    private val fit = spec.fit

    private data class BuiltWedge(val round: Round, val sliceBox: Body?, val piece: Body, val walls: List<Face>)

    private data class StraightLeg(
        val round: Round,
        val edge: Edge,
        val sides: Pair<Face, Face>,
        val axis: Vec3,
        val normals: Pair<Vec3, Vec3>,
    ) {
        val p0: Vec3 get() = edge.startVertex.position
        val p1: Vec3 get() = edge.endVertex.position
        val len: Double get() = p0.distanceTo(p1)
    }

    private data class LegOffset(val offset: Vec3, val r: Double, val sign: Double)

    private val cylTagPrefix = "${CurvedRoundWedge.PREFIX}fil:"

    fun apply(blendEasy: (Body, List<Round>) -> Body): Body? {
        val (hard, easy) = rounds.distinctBy { it.face }.partition(::isHardStraight)
        val convex = hard.takeIf { it.isNotEmpty() }?.map { it.arc.convex }?.distinct()?.singleOrNull() ?: return null
        val built = hard.mapNotNull(::buildWedge).takeIf { it.size == hard.size } ?: return null
        val partial = if (easy.isEmpty()) bare else outcomeOf { blendEasy(bare, easy) }.orNull()
        return partial?.let { mergeAndCheck(it, built, convex) }
    }

    private fun mergeAndCheck(partial: Body, built: List<BuiltWedge>, convex: Boolean): Body? {
        val sliced = applyCompound(partial, built.mapNotNull { it.sliceBox }, union = convex) ?: return null
        val merged = applyCompound(sliced, built.map { it.piece }, union = !convex) ?: return null
        val known = built.flatMap { it.walls }.distinctBy { it.name }
        val named = renameMerged(merged, known)
        val clean = named.faces.none { it.name.value.startsWith(CurvedRoundWedge.PREFIX) }
        return named.takeIf { clean && BodyCheck.wholeSince(it, listOf(was), fit) }
    }

    private fun isHardStraight(round: Round): Boolean = isHardStraightRound(bare, was, round)

    private fun buildWedge(round: Round): BuiltWedge? {
        stillWanted()
        return straightLeg(round)?.let { leg ->
            legOffset(leg)?.let { off -> rawFilletPiece(leg, off)?.let { clipLegEnds(leg, off, it) } }
        }
    }

    private fun straightLeg(round: Round): StraightLeg? {
        val sA = round.sides.first.firstNotNullOfOrNull { bare.faceCalled(it) } ?: return null
        val sB = round.sides.second.firstNotNullOfOrNull { bare.faceCalled(it) } ?: return null
        val edge = Blends.edgesBetween(bare, sA.name, sB.name).singleOrNull() ?: return null
        val axis = (edge.endVertex.position - edge.startVertex.position).normalized()
        return StraightLeg(round, edge, sA to sB, axis, sA.normalAt(edge.midpoint) to sB.normalAt(edge.midpoint))
    }

    private fun legOffset(leg: StraightLeg): LegOffset? {
        val (nA, nB) = leg.normals
        val denom = 1.0 + (nA dot nB)
        if (denom <= fit.angular) return null
        val sign = if (leg.round.arc.convex) 1.0 else -1.0
        val r = sign * radius
        return LegOffset(-(nA + nB) * (r / denom), r, sign)
    }

    private fun clipLegEnds(leg: StraightLeg, off: LegOffset, initialPiece: Body): BuiltWedge? {
        val wasFace = was.faceCalled(leg.round.face) ?: return null
        val sideNames = leg.round.sides.first + leg.round.sides.second
        val endWalls = was.facesBeside(wasFace).filter { it.name !in leg.round.chain && it.name !in sideNames }
            .mapNotNull { bare.faceCalled(it.name) }
        val tag = "${CurvedRoundWedge.PREFIX}${leg.round.face.value}"
        var piece = initialPiece
        var sliceBox: Body? = null
        val ends = listOf(Triple(leg.p0, -leg.axis, leg.edge.startVertex), Triple(leg.p1, leg.axis, leg.edge.endVertex))
        for ((endPt, outAxis, v) in ends) {
            val atV = bare.facesAt[v].orEmpty().filter { it.name !in sideNames }
            if (atV.none { f -> endWalls.any { it.name == f.name } }) {
                val inAxis = -outAxis
                val seamOrigin = exactSeamOrigin(v, endPt, inAxis, sideNames, off)
                piece = clipHalfSpace(piece, seamOrigin, outAxis, "$tag.jcut") ?: return null
                sliceBox = airTailBox(endPt, seamOrigin, inAxis, leg, off) ?: sliceBox
            } else {
                piece = clipEndWalls(piece, endWalls, leg.edge.midpoint, tag)
            }
        }
        return BuiltWedge(leg.round, sliceBox, piece, listOf(leg.sides.first, leg.sides.second) + endWalls)
    }

    private fun rawFilletPiece(leg: StraightLeg, off: LegOffset): Body? {
        val (nA, nB) = leg.normals
        val c0 = leg.p0 + off.offset
        val pad = radius * 2.5
        val frame = Frame(c0 - leg.axis * pad, nA, leg.axis cross nA)
        fun loc(v: Vec3) = Vec2(v dot frame.x, v dot frame.y)
        val rawPoly = listOf(Vec2(0.0, 0.0), loc(nA * off.r), loc(-off.offset), loc(nB * off.r))
        val poly = if (signedArea2(rawPoly) > 0.0) rawPoly else rawPoly.asReversed()
        val tag = "${CurvedRoundWedge.PREFIX}${leg.round.face.value}"
        val prism = Solids.extrude(Profile.polygon(poly), frame, leg.len + 2.0 * pad, tag, fit).orNull() ?: return null
        val cylFrame = Frame(c0 - leg.axis * (pad + radius), nA, leg.axis cross nA)
        val cyl = Solids.cylinder(radius, leg.len + 2.0 * (pad + radius), "$cylTagPrefix${leg.round.face.value}", cylFrame, fit).orNull()
            ?: return null
        return Booleans.subtract(prism, cyl, fit).orNull()
    }

    private fun exactSeamOrigin(v: Vertex, endPt: Vec3, inAxis: Vec3, sideNames: Set<FaceName>, off: LegOffset): Vec3 =
        bare.edgesEnding(v).firstNotNullOfOrNull { genEdge ->
            if (genEdge.curve !is Line) return@firstNotNullOfOrNull null
            val fs = bare.facesOn(genEdge)
            val wall = fs.firstOrNull { it.name in sideNames } ?: return@firstNotNullOfOrNull null
            val other = fs.firstOrNull { it !== wall && it.name !in sideNames } ?: return@firstNotNullOfOrNull null
            if (other.surface is Plane) return@firstNotNullOfOrNull null
            val rawG = genEdge.endVertex.position - genEdge.startVertex.position
            val gDir = if (rawG.length > fit.linear) rawG.normalized() else return@firstNotNullOfOrNull null
            val wN = wall.normalAt(endPt)
            val rawN = wN cross gDir
            val genPlaneN = if (rawN.length > fit.angular) rawN.normalized() else return@firstNotNullOfOrNull null
            val denomT = inAxis dot genPlaneN
            if (abs(denomT) <= fit.angular) return@firstNotNullOfOrNull null
            val t = -((off.offset + wN * off.r) dot genPlaneN) / denomT
            endPt + off.offset + inAxis * t
        } ?: (endPt + off.offset)

    private fun airTailBox(endPt: Vec3, seamOrigin: Vec3, inAxis: Vec3, leg: StraightLeg, off: LegOffset): Body? {
        val (nA, nB) = leg.normals
        val big = radius * 2.5
        val tA = (nA cross inAxis).let { t -> if ((t dot nB) * (-off.sign) > 0.0) t else -t }.normalized()
        val tB = (nB cross inAxis).let { t -> if ((t dot nA) * (-off.sign) > 0.0) t else -t }.normalized()
        val cornerOnSeam = endPt + inAxis * ((seamOrigin - endPt) dot inAxis)
        val airFrame = Frame(cornerOnSeam, nA, inAxis cross nA)
        fun loc(pt: Vec3) = Vec2(pt dot airFrame.x, pt dot airFrame.y)
        val raw = listOf(Vec2(0.0, 0.0), loc(tA * big), loc((tA + tB) * big), loc(tB * big))
        val poly = if (signedArea2(raw) > 0.0) raw else raw.asReversed()
        val tailLen = leg.len * 0.85
        val tag = "${CurvedRoundWedge.PREFIX}${leg.round.face.value}.tailcut"
        return Solids.extrude(Profile.polygon(poly), airFrame, tailLen, tag, fit).orNull()
    }

    private fun clipHalfSpace(body: Body, origin: Vec3, outNormal: Vec3, tag: String): Body? {
        val unitN = outNormal.normalized()
        val projected = body.bounds.center - unitN * ((body.bounds.center - origin) dot unitN)
        val reach = body.bounds.size.length + radius * 4.0
        val cf = Frame.fromZ(projected, unitN)
        val span = 2.0 * reach
        val past = Solids.box(Vec3(span, span, span), tag, Frame(projected - (cf.x + cf.y) * reach, cf.x, cf.y), fit).orNull()
            ?: return body
        return Booleans.subtract(body, past, fit).orNull()?.takeIf { !it.isEmpty }
    }

    private fun clipEndWalls(piece: Body, walls: List<Face>, keptPoint: Vec3, tag: String): Body = walls.fold(piece) { cur, wall ->
        stillWanted()
        when (val s = wall.surface) {
            is Plane -> {
                val rawN = s.frame.z * (if (wall.forward) 1.0 else -1.0)
                val cutN = if (((keptPoint - s.frame.origin) dot rawN) > 0.0) -rawN else rawN
                clipHalfSpace(cur, s.frame.origin, cutN, "$tag.pcut") ?: cur
            }
            is Cylinder -> {
                val along = (cur.bounds.center - s.frame.origin) dot s.frame.z
                val center = s.frame.origin + s.frame.z * along
                val half = cur.bounds.size.length + radius * 4.0
                val wallSolid = Solids.cylinder(
                    s.radius,
                    2.0 * half,
                    "$tag.ccut",
                    Frame(center - s.frame.z * half, s.frame.x, s.frame.y),
                    fit,
                ).orNull() ?: return@fold cur
                val keptDelta = keptPoint - s.frame.origin
                val radial = keptDelta - s.frame.z * (keptDelta dot s.frame.z)
                val keepInside = radial.length < s.radius
                val next = if (keepInside) Booleans.intersect(cur, wallSolid, fit) else Booleans.subtract(cur, wallSolid, fit)
                next.orNull()?.takeIf { !it.isEmpty } ?: cur
            }
            else -> cur
        }
    }

    private fun applyCompound(target: Body, tools: List<Body>, union: Boolean): Body? {
        if (tools.isEmpty()) return target
        val disjoint = tools.indices.all { i ->
            (i + 1 until tools.size).all { j -> !tools[i].bounds.overlaps(tools[j].bounds, fit.linear * 4.0) }
        }
        val op: (Body, Body) -> Body? = { a, b ->
            stillWanted()
            (if (union) Booleans.union(a, b, fit) else Booleans.subtract(a, b, fit)).orNull()
        }
        if (disjoint && tools.size > 1) {
            op(target, Body(tools.flatMap { it.faces }))?.let { return it }
        }
        return tools.fold<Body, Body?>(target) { acc, tool -> acc?.let { op(it, tool) } }
    }

    private fun renameMerged(merged: Body, known: List<Face>): Body {
        val slack = fit.linear * 8.0
        val replaced = LinkedHashMap<Face, List<Face>>()
        for (f in merged.facesSince(bare)) {
            val next = renamedFace(f, known, slack)
            if (next !== f) replaced[f] = listOf(next)
        }
        return if (replaced.isEmpty()) merged else carriedBody(merged, replaced, emptyList())
    }

    private fun renamedFace(f: Face, known: List<Face>, slack: Double): Face = when {
        f.name.value.startsWith(cylTagPrefix) && f.surface is Cylinder -> {
            val orig = FaceName(f.name.value.removePrefix(cylTagPrefix).substringBeforeLast('.'))
            Face(f.surface, f.forward, f.loops, orig, f.origins + orig)
        }
        f.name.value.startsWith(CurvedRoundWedge.PREFIX) -> {
            val at = f.edges.firstOrNull()?.midpoint
            val match = at?.let { pt -> known.firstOrNull { k -> f.surface.coincidesWith(k.surface, fit, pt) } }
                ?: known.firstOrNull { k ->
                    f.edges.isNotEmpty() && f.edges.all { e -> abs(k.surface.signedDistance(e.midpoint)) <= slack }
                }
            if (match != null) Face(f.surface, f.forward, f.loops, match.name, match.origins + match.name) else f
        }
        else -> f
    }
}
