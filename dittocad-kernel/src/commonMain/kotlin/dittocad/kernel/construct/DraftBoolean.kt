package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Drafts a single face by Boolean union of its outward wedge and/or subtraction of its inward wedge when resurfacing
 * cannot preserve the old edge/vertex topology. Handles planar faces (using adjacent wall half-spaces where convex and
 * swept prisms otherwise) and coaxial cylindrical or conical faces (full revolution or angular sector).
 */
internal object DraftBoolean {
    fun draftedOrNull(body: Body, name: FaceName, angle: Double, neutral: Frame, asked: Tolerance): Body? = try {
        outcomeOf {
            val fit = asked.over(body)
            val face = body.faceCalled(name)?.takeIf { it.edges.isNotEmpty() } ?: return@outcomeOf null
            val move = DraftMove(setOf(name), angle, neutral, fit)
            val (target, targetForward) = outcomeOf { move.surfaceOf(face) to move.forwardOf(face) }.orNull() ?: return@outcomeOf null
            val result = dispatch(body, face, target, targetForward, fit) ?: return@outcomeOf null
            val vb = MassProperties.of(body).volume
            val dv = abs(MassProperties.of(result).volume - vb)
            val relativeFloor = 1e-9
            val volScale = max(fit.linear * fit.linear * fit.linear, abs(vb) * relativeFloor)
            result.takeIf { dv > volScale }
        }.orNull()
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    private fun dispatch(body: Body, face: Face, target: Surface, targetForward: Boolean, fit: Tolerance): Body? {
        val valid = { made: Body -> BodyCheck.findingsSince(made, listOf(body), fit).isEmpty() }
        val wedge = WedgeDraft(body, face, target, targetForward, fit)
        return when {
            face.surface is Plane && target is Plane ->
                PlanarDraft(body, face, target, targetForward, fit).draft()?.takeIf(valid) ?: wedge.draftGeneralWedge()?.takeIf(valid)
            (face.surface is Cylinder || face.surface is Cone) && target is Cone ->
                CoaxialDraft(body, face, target, targetForward, fit).draft()?.takeIf(valid) ?: wedge.draftGeneralWedge()?.takeIf(valid)
            face.surface !is Plane && target is Plane ->
                wedge.draftGeneralWedge()?.takeIf(valid) ?: wedge.draftCurvedToPlane(target)?.takeIf(valid)
            else -> dispatchGeneral(wedge, target, valid)
        }
    }

    private fun dispatchGeneral(wedge: WedgeDraft, target: Surface, valid: (Body) -> Boolean): Body? {
        val ruled = target as? BSplineSurface
        return if (ruled != null && wedge.hasLeaningConvexPlane(ruled)) {
            wedge.draftRuledSlab(ruled)?.takeIf(valid) ?: wedge.draftGeneralWedge()?.takeIf(valid)
        } else {
            wedge.draftGeneralWedge()?.takeIf(valid) ?: ruled?.let { wedge.draftRuledSlab(it)?.takeIf(valid) }
        }
    }
}

private class PlanarDraft(
    private val body: Body,
    private val face: Face,
    private val target: Plane,
    private val targetForward: Boolean,
    private val fit: Tolerance,
) {
    private data class DepthRange(val maxIn: Double, val maxOut: Double, val cosTilt: Double) {
        fun hasIn(fit: Tolerance) = maxIn > fit.linear
        fun hasOut(fit: Tolerance) = maxOut > fit.linear
    }

    private data class PrismaticWalls(
        val outPlanes: List<Face>,
        val inPlanes: List<Face>,
        val outCones: List<Face>,
        val inCones: List<Face>,
        val outFlare: Set<Face>,
        val inFlare: Set<Face>,
    ) {
        val hasClips: Boolean
            get() = outPlanes.isNotEmpty() || inPlanes.isNotEmpty() || outCones.isNotEmpty() || inCones.isNotEmpty()
    }

    private data class HalfSpec(
        val outSide: Boolean,
        val depth: Double,
        val span: Double,
        val clipPlanes: List<Face>,
        val clipCones: List<Face>,
        val flareWalls: Set<Face>,
    )

    fun draft(): Body? {
        val n0 = face.normalAt(face.edges.first().midpoint)
        val n1 = if (targetForward) target.frame.z else -target.frame.z
        val cosTilt = n0 dot n1
        val samples = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
        val d1s = samples.map { signedOutward(target, targetForward, it) }
        val range = DepthRange(d1s.max(), -d1s.min(), cosTilt)
        val beside = face.edges.mapNotNull { edge -> body.facesOn(edge).firstOrNull { it !== face }?.let { edge to it } }
        val hasDraft = range.hasIn(fit) || range.hasOut(fit)
        if (cosTilt <= fit.angular || !hasDraft || beside.isEmpty()) return null
        val walls = beside.map { it.second }.distinct()
        val convex = if (isConvexPlanar(n0, samples, walls)) {
            draftConvex(walls, range)?.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
        } else {
            null
        }
        if (convex != null) return convex
        val sweepDir = sweepDirection(n0, n1, beside, fit)
        val aligned = if ((sweepDir dot n0) < 1.0 - fit.angular) draftPrismatic(n0, sweepDir, beside, range) else null
        return aligned ?: draftPrismatic(n0, n0, beside, range)
    }

    private fun isConvexPlanar(n0: Vec3, samples: List<Vec3>, walls: List<Face>): Boolean = face.loops.size == 1 && walls.all { wall ->
        val plane = wall.surface as? Plane ?: return@all false
        val wallNormal = if (wall.forward) plane.frame.z else -plane.frame.z
        (wallNormal dot n0) < 1.0 - fit.angular && samples.all { signedOutward(plane, wall.forward, it) <= fit.linear }
    }

    /** Exact polyhedral wedge bounded by the old face, the target plane, and the continued adjacent plane walls. */
    private fun draftConvex(walls: List<Face>, range: DepthRange): Body? {
        val reach = max(range.maxIn, range.maxOut) / range.cosTilt
        val margin = reach + face.bounds.size.length
        val bounds = grown(body.bounds, margin) to margin
        val afterOut = if (range.hasOut(fit)) {
            convexVolume(walls, bounds, out = true)?.let { Booleans.union(body, it, fit).orNull() } ?: return null
        } else {
            body
        }
        return if (!range.hasIn(fit)) {
            afterOut
        } else {
            convexVolume(walls, bounds, out = false)?.let { cutter ->
                whileWanted(::wantedStill)
                Booleans.subtract(afterOut, cutter, fit).orNull()
            }
        }
    }

    private fun convexVolume(walls: List<Face>, bounds: Pair<Aabb, Double>, out: Boolean): Body? {
        val facePlane = face.surface as Plane
        whileWanted(::wantedStill)
        val faceTag = "${face.name.value}.${if (out) "out" else "in"}"
        val faceSide = halfSpaceBox(facePlane, if (out) face.forward else !face.forward, bounds, faceTag, fit)
        val targetSide = halfSpaceBox(target, if (out) !targetForward else targetForward, bounds, "${face.name.value}.draft", fit)
        var piece = if (faceSide != null && targetSide != null) {
            Booleans.intersect(faceSide, targetSide, fit).orNull()?.takeIf { it.faces.isNotEmpty() }
        } else {
            null
        } ?: return null
        for (wall in walls) {
            whileWanted(::wantedStill)
            piece = halfSpaceBox(wall.surface as Plane, !wall.forward, bounds, "${wall.name.value}.wall", fit)
                ?.let { Booleans.intersect(piece, it, fit).orNull() }
                ?.takeIf { it.faces.isNotEmpty() }
                ?: return null
        }
        return piece
    }

    private fun draftPrismatic(n0: Vec3, sweepDir: Vec3, beside: List<Pair<Edge, Face>>, range: DepthRange): Body? {
        val n1 = if (targetForward) target.frame.z else -target.frame.z
        val cosNormal = sweepDir dot n0
        val cosSweep = sweepDir dot n1
        if (cosNormal <= fit.angular || cosSweep <= fit.angular) return null
        val besideMap = LinkedHashMap<Edge, Face>(beside.size).apply {
            for ((edge, wall) in beside) put(edge, wall)
        }
        val walls = classifyWalls(n0, sweepDir, beside, range)
        val padFactor = 0.05
        val pad = max(range.maxIn, range.maxOut) * padFactor + fit.linear * 4.0
        val scale = cosNormal / cosSweep
        val span = face.bounds.size.length + max(range.maxIn, range.maxOut) * scale + pad
        val denseEdgeLimit = 16
        val preferOverlap = face.loops.size > 1 || walls.hasClips || face.edges.size > denseEdgeLimit
        val prismBuilder = SweptPrismBuilder(face, n0, sweepDir, besideMap, fit)
        val outSpec = HalfSpec(true, range.maxOut * scale + pad, span, walls.outPlanes, walls.outCones, walls.outFlare)
        val inSpec = HalfSpec(false, range.maxIn * scale + pad, span, walls.inPlanes, walls.inCones, walls.inFlare)
        val outOffsets = offsetsFor(range.maxOut, pad, preferOverlap, negative = true)
        val inOffsets = offsetsFor(range.maxIn, pad, preferOverlap, negative = false)
        val applyOut = { on: Body -> if (range.hasOut(fit)) applyHalf(on, prismBuilder, outSpec, outOffsets) else on }
        val applyIn = { on: Body -> if (range.hasIn(fit)) applyHalf(on, prismBuilder, inSpec, inOffsets) else on }
        val outThenIn = applyOut(body)?.let(applyIn)
        return if (outThenIn != null || !range.hasOut(fit) || !range.hasIn(fit)) outThenIn else applyIn(body)?.let(applyOut)
    }

    private fun offsetsFor(maxDist: Double, pad: Double, preferOverlap: Boolean, negative: Boolean): List<Double> {
        val overlapShare = 0.25
        val sign = if (negative) -1.0 else 1.0
        val overlap = sign * min(maxDist * overlapShare, pad)
        val alt = sign * min(maxDist, pad)
        return (if (preferOverlap) listOf(overlap, 0.0, alt) else listOf(0.0, overlap, alt)).distinct()
    }

    private class MutableWallGroup {
        val planes = mutableListOf<Face>()
        val cones = mutableListOf<Face>()
        val flare = LinkedHashSet<Face>()
    }

    private fun classifyWalls(n0: Vec3, sweepDir: Vec3, beside: List<Pair<Edge, Face>>, range: DepthRange): PrismaticWalls {
        val samples = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
        val vertices = face.edges.map { it.startVertex.position }
        val outGroup = MutableWallGroup()
        val inGroup = MutableWallGroup()
        val active = beside.mapNotNull { (edge, wall) -> leaningWall(edge, wall, n0, sweepDir, samples to vertices) }
        for ((edge, wall, sweepLean) in active) {
            if (range.hasOut(fit)) classifySideWall(edge, wall, sweepLean, outGroup, out = true)
            if (range.hasIn(fit)) classifySideWall(edge, wall, sweepLean, inGroup, out = false)
        }
        return PrismaticWalls(
            distinctPlanes(outGroup.planes.distinct(), fit),
            distinctPlanes(inGroup.planes.distinct(), fit),
            outGroup.cones.distinct(),
            inGroup.cones.distinct(),
            outGroup.flare,
            inGroup.flare,
        )
    }

    private fun leaningWall(
        edge: Edge,
        wall: Face,
        n0: Vec3,
        sweepDir: Vec3,
        facePoints: Pair<List<Vec3>, List<Vec3>>,
    ): Triple<Edge, Face, Double>? {
        if (wall.surface !is Plane && wall.surface !is Cone) return null
        val wn = wall.normalAtMiddleOf(edge)
        val sweepLean = wn dot sweepDir
        if ((wn dot n0) >= 1.0 - fit.angular || abs(sweepLean) <= fit.angular) return null
        val pts = if (wall.surface is Cone && !wall.forward) facePoints.second else facePoints.first
        return Triple(edge, wall, sweepLean).takeIf { pts.all { signedOutward(wall.surface, wall.forward, it) <= fit.linear } }
    }

    private fun classifySideWall(edge: Edge, wall: Face, sweepLean: Double, group: MutableWallGroup, out: Boolean) {
        val dStart = signedOutward(target, targetForward, edge.startVertex.position)
        val dMid = signedOutward(target, targetForward, edge.midpoint)
        val dEnd = signedOutward(target, targetForward, edge.endVertex.position)
        val crosses = if (out) min(dStart, min(dMid, dEnd)) < -fit.linear else max(dStart, max(dMid, dEnd)) > fit.linear
        if (!crosses) return
        val signedLean = if (out) sweepLean else -sweepLean
        if (signedLean > fit.angular) {
            if (wall.surface is Plane) group.planes += wall else group.cones += wall
        } else if (wall.surface is Plane && signedLean < -fit.angular) {
            group.flare += wall
        }
    }

    private fun applyHalf(on: Body, builder: SweptPrismBuilder, spec: HalfSpec, offsets: List<Double>): Body? =
        offsets.firstNotNullOfOrNull { offset -> tryHalf(on, builder, spec, offset) }

    private fun tryHalf(on: Body, builder: SweptPrismBuilder, spec: HalfSpec, offset: Double): Body? {
        whileWanted(::wantedStill)
        val startOff = if (spec.outSide) offset else -spec.depth
        val endOff = if (spec.outSide) spec.depth else offset
        val piece = buildFlaredPrism(builder, startOff, endOff, spec.flareWalls)?.let { prism ->
            buildClipBox(prism.bounds, spec)?.let { clipBox ->
                whileWanted(::wantedStill)
                Booleans.intersect(prism, clipBox, fit).orNull()?.takeIf { it.faces.isNotEmpty() }
            }
        } ?: return null
        fun finish(tool: Body): Body? {
            whileWanted(::wantedStill)
            val res = if (spec.outSide) Booleans.union(on, tool, fit) else Booleans.subtract(on, tool, fit)
            return res.orNull()?.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
        }
        val coneClipped = if (spec.clipCones.isNotEmpty()) clipByCones(piece, spec.clipCones, spec.span)?.let(::finish) else null
        return coneClipped ?: finish(piece)
    }

    private fun buildFlaredPrism(builder: SweptPrismBuilder, startOff: Double, endOff: Double, flareWalls: Set<Face>): Body? {
        val (rawPrism, sideWalls) = builder.build(startOff, endOff, fitCones = true)
            ?: builder.build(startOff, endOff, fitCones = false)
            ?: return null
        if (flareWalls.isEmpty() || face.loops.size > 1) return rawPrism
        val onto = flareWallMap(rawPrism, sideWalls, flareWalls)
        if (onto.isEmpty()) return rawPrism
        val laid = outcomeOf { Resurfacing(rawPrism, OntoWalls(onto, fit), fit, going = ::wantedStill).result() }.orNull()
        val minVol = fit.linear * fit.linear * fit.linear
        return laid?.takeIf { BodyCheck.findings(it, fit).isEmpty() && MassProperties.of(it).volume > minVol } ?: rawPrism
    }

    private fun flareWallMap(
        rawPrism: Body,
        sideWalls: Map<FaceName, Pair<Edge, Face>>,
        flareWalls: Set<Face>,
    ): Map<FaceName, Pair<Surface, Boolean>> {
        val onto = LinkedHashMap<FaceName, Pair<Surface, Boolean>>()
        for ((sideName, pair) in sideWalls) {
            val (edge, wall) = pair
            if (wall !in flareWalls) continue
            val sideFace = rawPrism.faceNamed(sideName) ?: continue
            val held = (wall.normalAtMiddleOf(edge) dot sideFace.normalAt(sideFace.edges.first().midpoint)) > 0.0
            onto[sideName] = wall.surface to (wall.forward == held)
        }
        return onto
    }

    private fun buildClipBox(prismBounds: Aabb, spec: HalfSpec): Body? {
        val targetKeep = if (spec.outSide) !targetForward else targetForward
        var clipBox = halfSpaceBox(target, targetKeep, prismBounds to spec.span, "${face.name.value}.draft", fit) ?: return null
        for (wall in spec.clipPlanes) {
            whileWanted(::wantedStill)
            clipBox = halfSpaceBox(wall.surface as Plane, !wall.forward, clipBox.bounds to spec.span, "${wall.name.value}.clip", fit)
                ?.let { Booleans.intersect(clipBox, it, fit).orNull() }
                ?.takeIf { it.faces.isNotEmpty() }
                ?: return null
        }
        return clipBox
    }

    private fun clipByCones(solid: Body, cones: List<Face>, span: Double): Body? {
        var current = solid
        for (wall in cones) {
            whileWanted(::wantedStill)
            val coneBody = coneSolid(wall.surface as Cone, current.bounds, span, "${wall.name.value}.clip", fit) ?: return null
            val next = if (wall.forward) Booleans.intersect(current, coneBody, fit) else Booleans.subtract(current, coneBody, fit)
            current = next.orNull()?.takeIf { it.faces.isNotEmpty() } ?: return null
        }
        return current
    }
}

private class CoaxialDraft(
    private val body: Body,
    private val face: Face,
    private val target: Cone,
    private val targetForward: Boolean,
    private val fit: Tolerance,
) {
    private val axis = target.frame.z
    private val origin = target.frame.origin
    private val hole = !targetForward
    private val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    fun draft(): Body? {
        val samples = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
        val zs = samples.map { (it - origin) dot axis }
        val zMin = zs.min()
        val zMax = zs.max()
        val spanOk = zMax - zMin > fit.linear &&
            max(rOldAt(zMin), rOldAt(zMax)) > fit.linear &&
            max(rNewAt(zMin), rNewAt(zMax)) > fit.linear
        val (baseStart, baseSweep) = if (spanOk) sectorSpan() ?: return null else return null
        val direct = runCoaxial(zMin, zMax, baseStart, baseSweep)
        val padDivisor = 256.0
        val angPad = max(fit.angular, baseSweep / padDivisor)
        return when {
            direct != null || baseSweep >= 2.0 * PI - fit.angular -> direct
            baseSweep + 2.0 * angPad < 2.0 * PI - fit.angular -> runCoaxial(zMin, zMax, baseStart - angPad, baseSweep + 2.0 * angPad)
            else -> null
        }
    }

    private fun rOldAt(z: Double): Double = when (val s = face.surface) {
        is Cylinder -> s.radius
        is Cone -> abs(s.radius + s.slope * (((origin + axis * z) - s.frame.origin) dot s.frame.z))
        else -> -1.0
    }

    private fun rNewAt(z: Double): Double = target.radius + target.slope * z

    private fun sectorSpan(): Pair<Double, Double>? {
        val fullSweep = 2.0 * PI
        if (face.edges.any { it.isClosed && it.curve is Circle }) return 0.0 to fullSweep
        val steps = 16
        val arcSamples = face.edges.flatMap { e ->
            (0..steps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / steps.toDouble()) }
        }
        val sector = angularSpan(arcSamples, target.frame, fit) ?: return null
        val almostFull = fullSweep - 0.5
        return if (sector.second <= fit.angular || sector.second >= almostFull) 0.0 to fullSweep else sector
    }

    private fun runCoaxial(zMin: Double, zMax: Double, startAngle: Double, sweepAngle: Double): Body? {
        val startX = target.frame.x * cos(startAngle) + target.frame.y * sin(startAngle)
        val frame = Frame(origin, startX, axis)
        val stops = zStops(zMin, zMax)
        val half = 0.5
        var current = body
        for (i in 0 until stops.lastIndex) {
            val za = stops[i]
            val zb = stops[i + 1]
            current = if (rNewAt((za + zb) * half) < 0.0) {
                applyCollapsedBand(current, frame, sweepAngle, za to zb)
            } else {
                applyBand(current, frame, sweepAngle, za to zb)
            } ?: return null
        }
        return current.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
    }

    private fun zStops(zMin: Double, zMax: Double): List<Double> {
        val splits = mutableListOf(zMin, zMax)
        if (abs(target.slope) > fit.angular) {
            val zApex = -target.radius / target.slope
            if (zApex > zMin + fit.linear && zApex < zMax - fit.linear) splits += zApex
        }
        val baseStops = splits.sorted()
        val allStops = mutableListOf<Double>()
        val half = 0.5
        for (i in 0 until baseStops.lastIndex) {
            val za = baseStops[i]
            val zb = baseStops[i + 1]
            allStops += za
            if (rNewAt((za + zb) * half) >= 0.0) {
                crossingZ(za, zb)?.let { allStops += it }
            }
        }
        allStops += baseStops.last()
        return allStops
    }

    private fun crossingZ(za: Double, zb: Double): Double? {
        val dA = (max(0.0, rNewAt(za)) - rOldAt(za)) * if (hole) 1.0 else -1.0
        val dB = (max(0.0, rNewAt(zb)) - rOldAt(zb)) * if (hole) 1.0 else -1.0
        if (dA * dB >= -fit.linear * fit.linear) return null
        val zZero = za + (zb - za) * (dA / (dA - dB))
        return zZero.takeIf { it > za + fit.linear && it < zb - fit.linear }
    }

    private fun polyPts(lowR: Pair<Double, Double>, highR: Pair<Double, Double>, zs: Pair<Double, Double>): List<Vec2> {
        val raw = listOf(
            Vec2(max(0.0, lowR.first), zs.first),
            Vec2(max(0.0, highR.first), zs.first),
            Vec2(max(0.0, highR.second), zs.second),
            Vec2(max(0.0, lowR.second), zs.second),
        )
        return raw.filterIndexed { i, p -> p.distanceTo(raw[(i + raw.size - 1) % raw.size]) > fit.linear }
    }

    private fun applyCollapsedBand(on: Body, frame: Frame, sweepAngle: Double, zs: Pair<Double, Double>): Body? {
        val (z0, z1) = zs
        if (z1 - z0 <= fit.linear) return on
        whileWanted(::wantedStill)
        val ro0 = rOldAt(z0)
        val ro1 = rOldAt(z1)
        if (max(ro0, ro1) <= fit.linear) return on
        val epsShare = 0.1
        val eps = max(ro0, ro1) * epsShare + fit.linear * 4.0
        val pts = polyPts(0.0 to 0.0, (ro0 + eps) to (ro1 + eps), zs)
        val minVerts = 3
        val tool = pts.takeIf { it.size >= minVerts }
            ?.let { Solids.revolve(Profile.polygon(it), frame, revAxis, sweepAngle, "${face.name.value}.draft", fit).orNull() }
        return tool?.let { if (!hole) Booleans.subtract(on, it, fit).orNull() else Booleans.union(on, it, fit).orNull() }
    }

    private fun applyBand(on: Body, frame: Frame, sweepAngle: Double, zs: Pair<Double, Double>): Body? {
        val (z0, z1) = zs
        if (z1 - z0 <= fit.linear) return on
        whileWanted(::wantedStill)
        val ro0 = rOldAt(z0)
        val ro1 = rOldAt(z1)
        val rn0 = max(0.0, rNewAt(z0))
        val rn1 = max(0.0, rNewAt(z1))
        if (max(ro0, ro1) <= fit.linear && max(rn0, rn1) <= fit.linear) return on
        val da = (rn0 - ro0) * if (hole) 1.0 else -1.0
        val db = (rn1 - ro1) * if (hole) 1.0 else -1.0
        val maxD = max(abs(da), abs(db))
        val epsOut = maxD * 0.5 + fit.linear * 4.0
        return when {
            da >= -fit.linear && db >= -fit.linear && max(da, db) > fit.linear ->
                applySubtractBand(on, frame, sweepAngle, zs, Triple(da, db, epsOut))
            da <= fit.linear && db <= fit.linear && min(da, db) < -fit.linear ->
                applyAddBand(on, frame, sweepAngle, zs, epsOut)
            else -> on
        }
    }

    private fun applySubtractBand(
        on: Body,
        frame: Frame,
        sweepAngle: Double,
        zs: Pair<Double, Double>,
        deltaInfo: Triple<Double, Double, Double>,
    ): Body? {
        val (z0, z1) = zs
        val (da, db, epsOut) = deltaInfo
        val maxD = max(abs(da), abs(db))
        makeSubtract(on, frame, sweepAngle, z0 to z1, epsOut)?.let { return it }
        val spanShare = 0.05
        val pads = listOf(
            min((z1 - z0) * spanShare, fit.linear * 10.0).coerceAtLeast(fit.linear * 4.0),
            min((z1 - z0) * spanShare, maxD * 0.1),
        ).distinct()
        return pads.firstNotNullOfOrNull { pad ->
            val za = if (da > fit.linear && rNewAt(z0 - pad) >= 0.0) z0 - pad else z0
            val zb = if (db > fit.linear && rNewAt(z1 + pad) >= 0.0) z1 + pad else z1
            if (za == z0 && zb == z1) null else makeSubtract(on, frame, sweepAngle, za to zb, epsOut)
        }
    }

    private fun makeSubtract(on: Body, frame: Frame, sweepAngle: Double, zs: Pair<Double, Double>, epsOut: Double): Body? {
        whileWanted(::wantedStill)
        val ra0 = rOldAt(zs.first)
        val ra1 = rOldAt(zs.second)
        val na0 = max(0.0, rNewAt(zs.first))
        val na1 = max(0.0, rNewAt(zs.second))
        val insetShare = 0.25
        val pts = if (hole) {
            val i0 = max(0.0, ra0 - min(ra0 * insetShare, epsOut))
            val i1 = max(0.0, ra1 - min(ra1 * insetShare, epsOut))
            polyPts(i0 to i1, na0 to na1, zs)
        } else {
            polyPts(na0 to na1, (ra0 + epsOut) to (ra1 + epsOut), zs)
        }
        val minVerts = 3
        if (pts.size < minVerts) return null
        val tool = Solids.revolve(Profile.polygon(pts), frame, revAxis, sweepAngle, "${face.name.value}.draft", fit).orNull() ?: return null
        return Booleans.subtract(on, tool, fit).orNull()?.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
    }

    private fun applyAddBand(on: Body, frame: Frame, sweepAngle: Double, zs: Pair<Double, Double>, epsOut: Double): Body? {
        val insetShare = 0.25
        val epsIn = min(min(rOldAt(zs.first), rOldAt(zs.second)) * insetShare, epsOut)
        return makeAdd(on, frame, sweepAngle, zs, epsIn) ?: makeAdd(on, frame, sweepAngle, zs, 0.0)
    }

    private fun makeAdd(on: Body, frame: Frame, sweepAngle: Double, zs: Pair<Double, Double>, useEps: Double): Body? {
        whileWanted(::wantedStill)
        val ro0 = rOldAt(zs.first)
        val ro1 = rOldAt(zs.second)
        val rn0 = max(0.0, rNewAt(zs.first))
        val rn1 = max(0.0, rNewAt(zs.second))
        val insetShare = 0.25
        val pts = if (!hole) {
            val i0 = max(0.0, ro0 - min(ro0 * insetShare, useEps))
            val i1 = max(0.0, ro1 - min(ro1 * insetShare, useEps))
            polyPts(i0 to i1, rn0 to rn1, zs)
        } else {
            polyPts(rn0 to rn1, (ro0 + useEps) to (ro1 + useEps), zs)
        }
        val minVerts = 3
        if (pts.size < minVerts) return null
        val tool = Solids.revolve(Profile.polygon(pts), frame, revAxis, sweepAngle, "${face.name.value}.draft", fit).orNull() ?: return null
        return Booleans.union(on, tool, fit).orNull()?.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
    }
}

private class WedgeDraft(
    private val body: Body,
    private val face: Face,
    private val target: Surface,
    private val targetForward: Boolean,
    private val fit: Tolerance,
) {
    /**
     * Drafts a curved face whose drafted target is a [Plane] across both outward and inward sides using non-coincident
     * offset slabs clipped by the target half-spaces.
     */
    fun draftCurvedToPlane(planeTarget: Plane): Body? {
        val samples = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
        val d1s = samples.map { signedOutward(planeTarget, targetForward, it) }
        val maxIn = d1s.max()
        val maxOut = -d1s.min()
        if (maxIn <= fit.linear && maxOut <= fit.linear) return null
        val n1 = if (targetForward) planeTarget.frame.z else -planeTarget.frame.z
        val minCosFloor = 0.2
        val minCos = samples.minOf { abs(face.normalAt(it) dot n1) }.coerceAtLeast(minCosFloor)
        val pad = max(maxIn, maxOut) * 0.05 + fit.linear * 4.0
        val span = face.bounds.size.length + max(maxIn, maxOut) / minCos + pad
        val afterOut = if (maxOut > fit.linear) {
            curvedToPlaneHalf(body, planeTarget, maxOut / minCos + pad, span, out = true) ?: return null
        } else {
            body
        }
        return if (maxIn > fit.linear) {
            curvedToPlaneHalf(afterOut, planeTarget, maxIn / minCos + pad, span, out = false)
        } else {
            afterOut
        }
    }

    private fun curvedToPlaneHalf(on: Body, planeTarget: Plane, dist: Double, span: Double, out: Boolean): Body? {
        whileWanted(::wantedStill)
        val signedDist = if (out) dist else -dist
        val back = CurvedOffsetSlab.backShiftOf(face, signedDist, fit)
        val slab = back?.let { CurvedOffsetSlab.slabBetween(body, face, it, signedDist, fit) }
            ?: CurvedOffsetSlab.slabOf(body, face, signedDist, fit)
            ?: return null
        val keepPos = if (out) !targetForward else targetForward
        val piece = halfSpaceBox(planeTarget, keepPos, slab.bounds to span, "${face.name.value}.draft", fit)
            ?.let { Booleans.intersect(slab, it, fit).orNull() }
            ?.takeIf { it.faces.isNotEmpty() }
            ?: return null
        whileWanted(::wantedStill)
        return if (out) Booleans.union(on, piece, fit).orNull() else Booleans.subtract(on, piece, fit).orNull()
    }

    /**
     * General one-sided draft wedge between any smooth face and its drafted target surface: builds a closed wedge
     * sharing neutral edges directly and uniting (outward) or subtracting (inward).
     */
    fun draftGeneralWedge(): Body? {
        if (face.loops.isEmpty()) return null
        val samples = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
        val out = oneSidedDirection(samples) ?: return null
        val lifted = LinkedHashMap<Vertex, Vertex>()
        val rails = LinkedHashMap<Vertex, Edge?>()
        val topEdges = LinkedHashMap<Coedge, Coedge>()
        val wedge = buildWedgePanels(out, lifted, rails, topEdges)
            ?.let { assembleWedge(out, topEdges, it) }
            ?.takeIf { BodyCheck.findings(it, wedgeTolerance()).isEmpty() }
            ?: return null
        whileWanted(::wantedStill)
        return if (out) Booleans.union(body, wedge, fit).orNull() else Booleans.subtract(body, wedge, fit).orNull()
    }

    private fun oneSidedDirection(samples: List<Vec3>): Boolean? {
        val d1s = samples.map { signedOutward(target, targetForward, it) }
        val maxIn = d1s.max()
        val maxOut = -d1s.min()
        val neutralSlack = fit.linear * 2.0
        return when {
            maxOut > fit.linear && maxIn <= neutralSlack -> true
            maxIn > fit.linear && maxOut <= neutralSlack -> false
            else -> null
        }
    }

    private fun buildWedgePanels(
        out: Boolean,
        lifted: MutableMap<Vertex, Vertex>,
        rails: MutableMap<Vertex, Edge?>,
        topEdges: MutableMap<Coedge, Coedge>,
    ): List<Face>? {
        val neutralSlack = fit.linear * 2.0
        fun liftVertex(v: Vertex): Vertex = lifted.getOrPut(v) {
            val q = target.point(target.parameters(v.position))
            if (q.distanceTo(v.position) <= neutralSlack) v else Vertex(q)
        }
        fun railOf(v: Vertex): Edge? = rails.getOrPut(v) {
            val qv = liftVertex(v)
            if (qv === v) null else (qv.position - v.position).let { d -> Edge(Line(v.position, d.normalized()), 0.0, d.length, v, qv) }
        }
        val panels = mutableListOf<Face>()
        for (use in face.loops.flatMap { it.coedges }) {
            val e = use.edge
            val sTop = liftVertex(e.startVertex)
            val eTop = liftVertex(e.endVertex)
            val midQ = target.point(target.parameters(e.midpoint))
            val onNeutral = sTop === e.startVertex && eTop === e.endVertex && midQ.distanceTo(e.midpoint) <= neutralSlack
            if (onNeutral) {
                topEdges[use] = use
            } else {
                val (topUse, panel) = wedgePanel(use, sTop to eTop, out, panels.size, ::railOf) ?: return null
                topEdges[use] = topUse
                panels += panel
            }
        }
        return panels
    }

    private fun wedgePanel(
        use: Coedge,
        topVerts: Pair<Vertex, Vertex>,
        out: Boolean,
        panelIdx: Int,
        railOf: (Vertex) -> Edge?,
    ): Pair<Coedge, Face>? {
        val e = use.edge
        val proj = ContactCurve(e.curve, target)
        val topEdge = if (e.isClosed) {
            Vertex(proj.point(e.start)).let { v -> Edge(proj, e.start, e.end, v, v) }
        } else {
            Edge(proj, e.start, e.end, topVerts.first, topVerts.second)
        }
        val topUse = Coedge(topEdge, use.forward)
        val (sampleP, delta, wantOut) = panelOrientation(e, proj) ?: return null
        val panelSurf = ruledPanelSurface(e, proj, sampleP, wantOut)
        val half = 0.5
        val nPanel = panelSurf.normal(panelSurf.parameters(sampleP + delta * half))
        val panelFwd = ((nPanel dot wantOut) > 0.0) == use.forward
        val panelLoops = if (e.isClosed) {
            listOf(Loop(listOf(use)), Loop(listOf(topUse.reversed())))
        } else {
            listOf(Loop(openPanelCoedges(use, topUse, railOf)))
        }
        val fn = FaceName("${face.name.value}.draft.s$panelIdx")
        val finalLoops = if (out) panelLoops else panelLoops.map { it.reversed() }
        return topUse to Face(panelSurf, if (out) panelFwd else !panelFwd, finalLoops, fn, setOf(fn))
    }

    private fun openPanelCoedges(use: Coedge, topUse: Coedge, railOf: (Vertex) -> Edge?): List<Coedge> = buildList {
        add(use)
        railOf(use.endVertex)?.let { add(Coedge(it, true)) }
        add(topUse.reversed())
        railOf(use.startVertex)?.let { add(Coedge(it, false)) }
    }

    private fun panelOrientation(e: Edge, proj: ContactCurve): Triple<Vec3, Vec3, Vec3>? {
        val fractions = listOf(0.5, 0.25, 0.75)
        val (sampleT, sampleP, delta) = fractions.map { frac ->
            val t = e.start + (e.end - e.start) * frac
            val p = e.curve.point(t)
            Triple(t, p, proj.point(t) - p)
        }.maxBy { it.third.length }
        val tan = e.curve.derivative(sampleT)
        if (tan.length <= fit.linear || delta.length <= fit.linear) return null
        val rawOut = tan cross delta
        return if (rawOut.length <= fit.linear * fit.linear) null else Triple(sampleP, delta, rawOut.normalized())
    }

    private fun ruledPanelSurface(e: Edge, proj: ContactCurve, sampleP: Vec3, wantOut: Vec3): Surface {
        val low = min(e.start, e.end)
        val high = max(e.start, e.end)
        val steps = 4
        val checkPts = (0..steps).flatMap { i ->
            val t = low + (high - low) * i / steps.toDouble()
            listOf(e.curve.point(t), proj.point(t))
        }
        if (checkPts.all { abs((it - sampleP) dot wantOut) <= fit.linear }) return Plane(Frame.fromZ(sampleP, wantOut))
        val sp0 = e.curve.asSpline(low, high, fit.linear)
        val sp1 = proj.asSpline(low, high, fit.linear)
        val compatible = sp0.degree == sp1.degree && sp0.knots == sp1.knots && sp0.weights == null && sp1.weights == null
        if (compatible) {
            return BSplineSurface(sp0.degree, 1, sp0.knots, listOf(0.0, 0.0, 1.0, 1.0), sp0.points.zip(sp1.points) { a, b -> listOf(a, b) })
        }
        val (c0, c1) = hermitesThrough(
            listOf(
                { t: Double -> e.curve.point(t) } to { t: Double -> e.curve.derivative(t) },
                { t: Double -> proj.point(t) } to { t: Double -> proj.derivative(t) },
            ),
            low,
            high,
            fit.linear,
        )
        val cubicDegree = 3
        return BSplineSurface(cubicDegree, 1, c0.knots, listOf(0.0, 0.0, 1.0, 1.0), c0.points.zip(c1.points) { a, b -> listOf(a, b) })
    }

    private fun assembleWedge(out: Boolean, topEdges: Map<Coedge, Coedge>, panels: List<Face>): Body {
        val topLoops = face.loops.map { loop -> Loop(loop.coedges.map { topEdges.getValue(it) }) }
        val baseName = FaceName("${face.name.value}.draft.base")
        val bottomFace = if (out) {
            Face(face.surface, !face.forward, face.loops.map { it.reversed() }, baseName)
        } else {
            Face(face.surface, face.forward, face.loops, baseName)
        }
        val topFace = if (out) {
            Face(target, targetForward, topLoops, face.name, face.origins)
        } else {
            Face(target, !targetForward, topLoops.map { it.reversed() }, face.name, face.origins)
        }
        return Body(listOf(bottomFace, topFace) + panels)
    }

    private fun wedgeTolerance(): Tolerance {
        val faceErr = face.edges.maxOf { e ->
            max(
                abs(face.surface.signedDistance(e.midpoint)),
                max(abs(face.surface.signedDistance(e.startVertex.position)), abs(face.surface.signedDistance(e.endVertex.position))),
            )
        }
        return if (faceErr > fit.linear) Tolerance(linear = max(fit.linear, faceErr * 2.0), angular = fit.angular) else fit
    }

    /**
     * Whether [face] has an adjacent convex planar wall that leans relative to [ruled]'s normal, so orthogonal edge
     * projection in [draftGeneralWedge] would leave a crease along that wall instead of lying in its plane.
     */
    fun hasLeaningConvexPlane(ruled: BSplineSurface): Boolean {
        val samples = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
        val d1s = samples.map { signedOutward(ruled, targetForward, it) }
        if (-d1s.min() <= fit.linear || d1s.max() > fit.linear * 2.0) return false
        return face.edges.any { e -> isLeaningConvexWallEdge(e, ruled, samples) }
    }

    private fun isLeaningConvexWallEdge(e: Edge, ruled: BSplineSurface, samples: List<Vec3>): Boolean {
        val dStart = abs(signedOutward(ruled, targetForward, e.startVertex.position))
        val dEnd = abs(signedOutward(ruled, targetForward, e.endVertex.position))
        val edgeMoved = max(abs(signedOutward(ruled, targetForward, e.midpoint)), max(dStart, dEnd)) > fit.linear
        val wall = if (edgeMoved) body.facesOn(e).firstOrNull { it !== face } else null
        val plane = wall?.surface as? Plane ?: return false
        if (!samples.all { signedOutward(plane, wall.forward, it) <= fit.linear }) return false
        val tn = ruled.normal(ruled.parameters(e.midpoint)).let { if (targetForward) it else -it }
        val lean = abs(wall.normalAtMiddleOf(e) dot tn)
        return lean > fit.angular && lean < 1.0 - fit.angular
    }

    /**
     * One-sided draft slab for a ruled [BSplineSurface] target: extrudes the UV patch covering [face] across [face]
     * and clips by convex adjacent planar walls before uniting or subtracting from [body].
     */
    fun draftRuledSlab(ruled: BSplineSurface): Body? {
        if (ruled.degreeV != 1 || ruled.weights != null || ruled.net.first().size != 2) return null
        val steps = 4
        val samples = face.edges.flatMap { e ->
            (0..steps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / steps.toDouble()) }
        }
        val out = oneSidedDirection(samples) ?: return null
        val d1s = samples.map { signedOutward(ruled, targetForward, it) }
        val maxDist = if (out) -d1s.min() else d1s.max()
        val clipped = ruledPatchAndDepth(ruled, samples, maxDist, out)?.let { (patch, dir, depth) ->
            buildRuledSlabBody(ruled, patch, dir, depth)?.let { clipRuledSlab(it, samples, face.bounds.size.length + depth) }
        } ?: return null
        whileWanted(::wantedStill)
        return if (out) Booleans.union(body, clipped, fit).orNull() else Booleans.subtract(body, clipped, fit).orNull()
    }

    private data class UvPatch(val u0: Double, val u1: Double, val v0: Double, val v1: Double, val vMinDom: Double, val vMaxDom: Double)

    private fun ruledPatchAndDepth(
        ruled: BSplineSurface,
        samples: List<Vec3>,
        maxDist: Double,
        out: Boolean,
    ): Triple<UvPatch, Vec3, Double>? {
        val uvs = samples.map { ruled.parameters(it) }
        val uMinDom = ruled.knotsU[ruled.degreeU]
        val uMaxDom = ruled.knotsU[ruled.knotsU.size - ruled.degreeU - 1]
        val vMinDom = ruled.knotsV[ruled.degreeV]
        val vMaxDom = ruled.knotsV[ruled.knotsV.size - ruled.degreeV - 1]
        val padShare = 0.15
        val uSpan = (uvs.maxOf { it.x } - uvs.minOf { it.x }).coerceAtLeast(fit.linear)
        val vSpan = (uvs.maxOf { it.y } - uvs.minOf { it.y }).coerceAtLeast(fit.linear)
        val u0 = (uvs.minOf { it.x } - uSpan * padShare).coerceIn(uMinDom, uMaxDom)
        val u1 = (uvs.maxOf { it.x } + uSpan * padShare).coerceIn(uMinDom, uMaxDom)
        val v0 = (uvs.minOf { it.y } - vSpan * padShare).coerceIn(vMinDom, vMaxDom)
        val v1 = (uvs.maxOf { it.y } + vSpan * padShare).coerceIn(vMinDom, vMaxDom)
        val avgN = uvs.map { uv -> ruled.normal(uv).let { if (targetForward) it else -it } }.fold(Vec3.ZERO) { a, b -> a + b }
        if (u1 - u0 <= fit.linear || v1 - v0 <= fit.linear || avgN.length <= fit.angular) return null
        val outDir = avgN.normalized()
        val minCosLimit = 0.2
        val minCos = uvs.minOf { uv -> ruled.normal(uv).let { if (targetForward) it else -it } dot outDir }
        val depthPadShare = 0.2
        return if (minCos <= minCosLimit) {
            null
        } else {
            val depth = maxDist / minCos + max(maxDist * depthPadShare, fit.linear * 10.0)
            Triple(UvPatch(u0, u1, v0, v1, vMinDom, vMaxDom), if (out) -outDir else outDir, depth)
        }
    }

    private fun buildRuledSlabBody(ruled: BSplineSurface, patch: UvPatch, dir: Vec3, depth: Double): Body? {
        val delta = dir * depth
        val shift = Transform.translation(delta)
        fun isoV(v: Double): BSplineCurve {
            val t = (v - patch.vMinDom) / (patch.vMaxDom - patch.vMinDom)
            return BSplineCurve(ruled.degreeU, ruled.knotsU, ruled.net.map { (a, b) -> a + (b - a) * t })
        }
        val p00 = ruled.point(Vec2(patch.u0, patch.v0))
        val p10 = ruled.point(Vec2(patch.u1, patch.v0))
        val p11 = ruled.point(Vec2(patch.u1, patch.v1))
        val p01 = ruled.point(Vec2(patch.u0, patch.v1))
        val dU0 = p01 - p00
        val dU1 = p11 - p10
        if (dU0.length <= fit.linear || dU1.length <= fit.linear) return null
        val cV0 = isoV(patch.v0)
        val cV1 = isoV(patch.v1)
        val cU0 = Line(p00, dU0.normalized())
        val cU1 = Line(p10, dU1.normalized())
        val botVerts = listOf(Vertex(p00), Vertex(p10), Vertex(p11), Vertex(p01))
        val topVerts = listOf(Vertex(p00 + delta), Vertex(p10 + delta), Vertex(p11 + delta), Vertex(p01 + delta))
        val bEdges = listOf(
            Edge(cV0, patch.u0, patch.u1, botVerts[0], botVerts[1]),
            Edge(cU1, 0.0, dU1.length, botVerts[1], botVerts[2]),
            Edge(cV1, patch.u0, patch.u1, botVerts[3], botVerts[2]),
            Edge(cU0, 0.0, dU0.length, botVerts[0], botVerts[3]),
        )
        val tEdges = listOf(
            Edge(cV0.transformed(shift), patch.u0, patch.u1, topVerts[0], topVerts[1]),
            Edge(cU1.transformed(shift), 0.0, dU1.length, topVerts[1], topVerts[2]),
            Edge(cV1.transformed(shift), patch.u0, patch.u1, topVerts[3], topVerts[2]),
            Edge(cU0.transformed(shift), 0.0, dU0.length, topVerts[0], topVerts[3]),
        )
        val rails = botVerts.zip(topVerts) { a, b -> Edge(Line(a.position, dir), 0.0, depth, a, b) }
        val half = 0.5
        val botFwd = (ruled.normal(Vec2((patch.u0 + patch.u1) * half, (patch.v0 + patch.v1) * half)) dot (-dir)) > 0.0
        val slab = assembleRuledSlab(ruled, shift, bEdges to tEdges, rails, Triple(dir, delta, botFwd))
        return slab.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun assembleRuledSlab(
        ruled: BSplineSurface,
        shift: Transform,
        edgePairs: Pair<List<Edge>, List<Edge>>,
        rails: List<Edge>,
        orientation: Triple<Vec3, Vec3, Boolean>,
    ): Body {
        val (bEdges, tEdges) = edgePairs
        val (dir, delta, botFwd) = orientation
        val third = 3
        val botLoopRaw = Loop(
            listOf(Coedge(bEdges[0], true), Coedge(bEdges[1], true), Coedge(bEdges[2], false), Coedge(bEdges[third], false)),
        )
        val topLoopRaw = Loop(
            listOf(Coedge(tEdges[0], true), Coedge(tEdges[1], true), Coedge(tEdges[2], false), Coedge(tEdges[third], false)),
        )
        val botFace = Face(ruled, botFwd, listOf(if (botFwd) botLoopRaw else botLoopRaw.reversed()), face.name, face.origins)
        val topFwd = !botFwd
        val topFace = Face(
            ruled.transformed(shift),
            topFwd,
            listOf(if (topFwd) topLoopRaw else topLoopRaw.reversed()),
            FaceName("${face.name.value}.draft.ctop"),
        )
        fun pairFor(i: Int, j: Int) = if (!botFwd) rails[i] to rails[j] else rails[j] to rails[i]
        val sides = listOf(
            ruledExtSide(bEdges[0] to tEdges[0], !botFwd, pairFor(0, 1), dir to delta, 0),
            ruledExtSide(bEdges[1] to tEdges[1], !botFwd, pairFor(1, 2), dir to delta, 1),
            ruledExtSide(bEdges[2] to tEdges[2], botFwd, pairFor(2, third), dir to delta, 2),
            ruledExtSide(bEdges[third] to tEdges[third], botFwd, pairFor(third, 0), dir to delta, third),
        )
        return Body(listOf(botFace, topFace) + sides)
    }

    private fun ruledExtSide(
        edges: Pair<Edge, Edge>,
        fwd: Boolean,
        railPair: Pair<Edge, Edge>,
        extrude: Pair<Vec3, Vec3>,
        idx: Int,
    ): Face {
        val (bEdge, tEdge) = edges
        val (dir, delta) = extrude
        val half = 0.5
        val midT = (bEdge.start + bEdge.end) * half
        val midP = bEdge.curve.point(midT)
        val tan = bEdge.curve.derivative(midT).let { if (fwd) it else -it }.normalized()
        val wantOut = (tan cross dir).normalized()
        val (surf, sFwd) = if (bEdge.curve is Line) {
            Plane(Frame.fromZ(midP, wantOut)) to true
        } else {
            val sp = bEdge.curve.asSpline(bEdge.start, bEdge.end, fit.linear)
            val net = sp.points.map { listOf(it, it + delta) }
            val weights = sp.weights?.map { listOf(it, it) }
            val s = BSplineSurface(sp.degree, 1, sp.knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
            s to ((s.normal(s.parameters(midP + delta * half)) dot wantOut) > 0.0)
        }
        val loop = Loop(listOf(Coedge(bEdge, fwd), Coedge(railPair.second, true), Coedge(tEdge, !fwd), Coedge(railPair.first, false)))
        val fn = FaceName("${face.name.value}.draft.c$idx")
        return Face(surf, sFwd, listOf(loop), fn, setOf(fn))
    }

    private fun clipRuledSlab(rawSlab: Body, samples: List<Vec3>, span: Double): Body? {
        val beside = face.edges.mapNotNull { e -> body.facesOn(e).firstOrNull { it !== face } }.distinct()
        val convexPlanes = distinctPlanes(
            beside.filter { w -> w.surface is Plane && samples.all { signedOutward(w.surface, w.forward, it) <= fit.linear } },
            fit,
        )
        var slab = rawSlab
        for (wall in convexPlanes) {
            whileWanted(::wantedStill)
            val hs = halfSpaceBox(wall.surface as Plane, !wall.forward, slab.bounds to span, "${wall.name.value}.clip", fit) ?: continue
            val clipped = Booleans.intersect(slab, hs, fit).orNull() ?: continue
            if (clipped.faces.isEmpty()) return null
            slab = clipped
        }
        return slab
    }
}

/**
 * Closed prism sweeping planar [face] (normal [n0]) along [sweepDir] between offsets along [n0]. Coaxial cylindrical
 * and closed conical walls keep their exact analytic surfaces.
 */
private class SweptPrismBuilder(
    private val face: Face,
    private val n0: Vec3,
    private val sweepDir: Vec3,
    private val besideMap: Map<Edge, Face>,
    private val fit: Tolerance,
) {
    private data class SweepFrame(
        val t0: Double,
        val t1: Double,
        val railLength: Double,
        val shift0: Transform,
        val shift1: Transform,
        val delta: Vec3,
    )

    private class SideAccumulator {
        val bottomVertices = LinkedHashMap<Vertex, Vertex>()
        val topVertices = LinkedHashMap<Vertex, Vertex>()
        val vertical = LinkedHashMap<Vertex, Edge>()
        val sideFaces = mutableListOf<Face>()
        val sideWalls = LinkedHashMap<FaceName, Pair<Edge, Face>>()
        var sideIndex = 0
    }

    fun build(startOffset: Double, endOffset: Double, fitCones: Boolean): Pair<Body, Map<FaceName, Pair<Edge, Face>>>? {
        val height = endOffset - startOffset
        val cosNormal = sweepDir dot n0
        if (height <= fit.linear || cosNormal <= fit.angular) return null
        val t0 = startOffset / cosNormal
        val t1 = endOffset / cosNormal
        val railLength = height / cosNormal
        val sf = SweepFrame(
            t0,
            t1,
            railLength,
            Transform.translation(sweepDir * t0),
            Transform.translation(sweepDir * t1),
            sweepDir * railLength,
        )
        val acc = SideAccumulator()
        val bottomLoops = mutableListOf<Loop>()
        val topLoops = mutableListOf<Loop>()
        for (loop in face.loops) {
            val (bCoedges, tCoedges) = buildLoop(loop, sf, fitCones, acc) ?: return null
            bottomLoops += Loop(bCoedges).reversed()
            topLoops += Loop(tCoedges)
        }
        val facePlane = face.surface as Plane
        val bottomPlane = Plane(Frame.fromZ(facePlane.frame.origin + n0 * startOffset, -n0, facePlane.frame.x))
        val topPlane = Plane(Frame.fromZ(facePlane.frame.origin + n0 * endOffset, n0, facePlane.frame.x))
        val faces = listOf(
            Face(bottomPlane, true, bottomLoops, FaceName("${face.name.value}.prism.bottom"), setOf(face.name)),
            Face(topPlane, true, topLoops, FaceName("${face.name.value}.prism.top"), setOf(face.name)),
        ) + acc.sideFaces
        return Body(faces).takeIf { BodyCheck.findings(it, fit).isEmpty() }?.let { it to acc.sideWalls }
    }

    private fun buildLoop(loop: Loop, sf: SweepFrame, fitCones: Boolean, acc: SideAccumulator): Pair<List<Coedge>, List<Coedge>>? {
        if (fitCones && loop.coedges.size == 1 && loop.coedges.first().edge.isClosed) {
            closedConeLoop(loop.coedges.first(), sf, acc)?.let { return it }
        }
        val bCoedges = mutableListOf<Coedge>()
        val tCoedges = mutableListOf<Coedge>()
        for (use in loop.coedges) {
            val e = use.edge
            val wall = besideMap[e]
            val s0 = acc.bottomVertices.getOrPut(e.startVertex) { Vertex(e.startVertex.position + sweepDir * sf.t0) }
            val e0 = acc.bottomVertices.getOrPut(e.endVertex) { Vertex(e.endVertex.position + sweepDir * sf.t0) }
            val s1 = acc.topVertices.getOrPut(e.startVertex) { Vertex(e.startVertex.position + sweepDir * sf.t1) }
            val e1 = acc.topVertices.getOrPut(e.endVertex) { Vertex(e.endVertex.position + sweepDir * sf.t1) }
            val bEdge = Edge(e.curve.transformed(sf.shift0), e.start, e.end, s0, e0)
            val tEdge = Edge(e.curve.transformed(sf.shift1), e.start, e.end, s1, e1)
            bCoedges += Coedge(bEdge, use.forward)
            tCoedges += Coedge(tEdge, use.forward)
            val sideFace = sweptSide(use, bEdge to tEdge, wall, sf, acc) ?: return null
            acc.sideFaces += sideFace
            if (wall != null) acc.sideWalls[sideFace.name] = e to wall
        }
        return bCoedges to tCoedges
    }

    private fun closedConeLoop(use: Coedge, sf: SweepFrame, acc: SideAccumulator): Pair<List<Coedge>, List<Coedge>>? {
        val e = use.edge
        val circle = e.curve as? Circle
        val cone = besideMap[e]?.surface as? Cone
        if (circle == null || cone == null) return null
        val coaxial = (cone.frame.z cross sweepDir).length <= fit.angular &&
            (circle.frame.z cross n0).length <= fit.angular &&
            cone.frame.offAxis(circle.frame.origin) <= fit.linear
        val rFace = cone.radius + cone.slope * ((circle.frame.origin - cone.frame.origin) dot cone.frame.z)
        val c0 = circle.frame.origin + sweepDir * sf.t0
        val c1 = circle.frame.origin + sweepDir * sf.t1
        val r0 = cone.radius + cone.slope * ((c0 - cone.frame.origin) dot cone.frame.z)
        val r1 = cone.radius + cone.slope * ((c1 - cone.frame.origin) dot cone.frame.z)
        val sameSide = r0 * rFace > 0.0 && r1 * rFace > 0.0
        val radiiValid = abs(abs(rFace) - circle.radius) <= fit.linear && abs(r0) > fit.linear && abs(r1) > fit.linear
        if (!coaxial || !sameSide || !radiiValid) return null
        val bCircle = Circle(circle.frame.copy(origin = c0), abs(r0))
        val tCircle = Circle(circle.frame.copy(origin = c1), abs(r1))
        val bEdge = Vertex(bCircle.point(e.start)).let { v -> Edge(bCircle, e.start, e.end, v, v) }
        val tEdge = Vertex(tCircle.point(e.start)).let { v -> Edge(tCircle, e.start, e.end, v, v) }
        val half = 0.5
        val rawTan = bEdge.curve.derivative((bEdge.start + bEdge.end) * half)
        val wantOut = ((if (use.forward) rawTan else -rawTan).normalized() cross sweepDir).normalized()
        val coneOut = cone.normal(cone.parameters(bEdge.midpoint))
        val name = FaceName("${face.name.value}.prism.side${acc.sideIndex++}")
        val loops = listOf(Loop(listOf(Coedge(bEdge, use.forward))), Loop(listOf(Coedge(tEdge, !use.forward))))
        acc.sideFaces += Face(cone, (coneOut dot wantOut) > 0.0, loops, name, setOf(name))
        return listOf(Coedge(bEdge, use.forward)) to listOf(Coedge(tEdge, use.forward))
    }

    private fun sweptSide(use: Coedge, edges: Pair<Edge, Edge>, wall: Face?, sf: SweepFrame, acc: SideAccumulator): Face? {
        val (bEdge, tEdge) = edges
        val half = 0.5
        val rawTan = bEdge.curve.derivative((bEdge.start + bEdge.end) * half)
        val rawOut = if (rawTan.length > fit.linear) (if (use.forward) rawTan else -rawTan).normalized() cross sweepDir else Vec3.ZERO
        if (rawOut.length <= fit.angular) return null
        val (surface, surfForward) = sweptSideSurface(bEdge, wall, rawOut.normalized(), sf.delta)
        val name = FaceName("${face.name.value}.prism.side${acc.sideIndex++}")
        if (bEdge.isClosed) {
            val loops = listOf(Loop(listOf(Coedge(bEdge, use.forward))), Loop(listOf(Coedge(tEdge, !use.forward))))
            return Face(surface, surfForward, loops, name, setOf(name))
        }
        fun rail(v: Vertex) = acc.vertical.getOrPut(v) {
            val a = acc.bottomVertices.getOrPut(v) { Vertex(v.position + sweepDir * sf.t0) }
            val b = acc.topVertices.getOrPut(v) { Vertex(v.position + sweepDir * sf.t1) }
            Edge(Line(a.position, sweepDir), 0.0, sf.railLength, a, b)
        }
        val origStart = use.edge.startVertex
        val origEnd = use.edge.endVertex
        val rLeft = rail(if (use.forward) origStart else origEnd)
        val rRight = rail(if (use.forward) origEnd else origStart)
        val loop = Loop(listOf(Coedge(bEdge, use.forward), Coedge(rRight, true), Coedge(tEdge, !use.forward), Coedge(rLeft, false)))
        return Face(surface, surfForward, listOf(loop), name, setOf(name))
    }

    private fun sweptSideSurface(bEdge: Edge, wall: Face?, wantOut: Vec3, delta: Vec3): Pair<Surface, Boolean> {
        val mid = bEdge.midpoint
        val wallCyl = (wall?.surface as? Cylinder)?.takeIf { (it.frame.z cross sweepDir).length <= fit.angular }
        if (wallCyl != null) return wallCyl to ((wallCyl.normal(wallCyl.parameters(mid)) dot wantOut) > 0.0)
        return when (val curve = bEdge.curve) {
            is Line -> Plane(Frame.fromZ(mid, wantOut)) to true
            is Circle -> if ((curve.frame.z cross sweepDir).length <= fit.angular) {
                val cyl = Cylinder(curve.frame, curve.radius)
                cyl to ((cyl.normal(cyl.parameters(mid)) dot wantOut) > 0.0)
            } else {
                extrudedSplineSurface(bEdge, mid, wantOut, delta)
            }
            else -> extrudedSplineSurface(bEdge, mid, wantOut, delta)
        }
    }

    private fun extrudedSplineSurface(bEdge: Edge, mid: Vec3, wantOut: Vec3, delta: Vec3): Pair<Surface, Boolean> {
        val spline = bEdge.curve.asSpline(bEdge.start, bEdge.end, fit.linear)
        val net = spline.points.map { listOf(it, it + delta) }
        val weights = spline.weights?.map { listOf(it, it) }
        val surf = BSplineSurface(spline.degree, 1, spline.knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
        return surf to ((surf.normal(surf.parameters(mid)) dot wantOut) > 0.0)
    }
}

private fun signedOutward(surface: Surface, forward: Boolean, p: Vec3): Double = surface.signedDistance(p) * if (forward) 1.0 else -1.0

/**
 * Picks the unit sweep direction (aligned with [n0] and crossing [n1]) along which the most adjacent walls of the
 * planar face run, so swept prism sides stay coincident with leaning planar and cylindrical walls.
 */
private fun sweepDirection(n0: Vec3, n1: Vec3, beside: List<Pair<Edge, Face>>, fit: Tolerance): Vec3 {
    val candidates = sweepCandidates(n0, n1, beside, fit)
    if (candidates.size == 1) return n0
    fun matches(d: Vec3, wall: Face): Boolean = when (val surf = wall.surface) {
        is Plane -> abs(surf.frame.z dot d) <= fit.angular
        is Cylinder -> (surf.frame.z cross d).length <= fit.angular
        else -> false
    }
    return candidates.maxBy { cand -> beside.count { (_, w) -> matches(cand, w) } }
}

private fun sweepCandidates(n0: Vec3, n1: Vec3, beside: List<Pair<Edge, Face>>, fit: Tolerance): List<Vec3> {
    val minAlign = (n0 dot n1) * 0.5
    val candidates = mutableListOf(n0)
    fun addCandidate(raw: Vec3) {
        val u = raw.takeIf { it.length > fit.angular }?.normalized()?.let { if ((it dot n0) < 0.0) -it else it } ?: return
        if ((u dot n0) > minAlign && (u dot n1) > minAlign && candidates.none { (it dot u) > 1.0 - fit.angular }) candidates += u
    }
    beside.mapNotNull { (_, wall) -> (wall.surface as? Cylinder)?.frame?.z }.forEach(::addCandidate)
    val planeNormals = distinctPlaneNormals(beside, fit)
    for (i in planeNormals.indices) {
        for (j in i + 1 until planeNormals.size) addCandidate(planeNormals[i] cross planeNormals[j])
    }
    return candidates
}

private fun distinctPlaneNormals(beside: List<Pair<Edge, Face>>, fit: Tolerance): List<Vec3> {
    val normals = mutableListOf<Vec3>()
    for ((_, wall) in beside) {
        val plane = wall.surface as? Plane ?: continue
        val wn = if (wall.forward) plane.frame.z else -plane.frame.z
        if (normals.none { abs(it dot wn) > 1.0 - fit.angular }) normals += wn
    }
    return normals
}

private fun distinctPlanes(walls: List<Face>, fit: Tolerance): List<Face> {
    val unique = mutableListOf<Face>()
    for (wall in walls) {
        val plane = wall.surface as Plane
        val normal = if (wall.forward) plane.frame.z else -plane.frame.z
        val offset = plane.frame.origin dot normal
        val seen = unique.any { other ->
            val op = other.surface as Plane
            val on = if (other.forward) op.frame.z else -op.frame.z
            (normal dot on) > 1.0 - fit.angular && abs((op.frame.origin dot on) - offset) <= fit.linear
        }
        if (!seen) unique += wall
    }
    return unique
}

/** Smallest contiguous angular interval [start, sweep] in [0, 2*PI] covering all [points] about [frame]'s z axis. */
private fun angularSpan(points: List<Vec3>, frame: Frame, fit: Tolerance): Pair<Double, Double>? {
    val fullSweep = 2.0 * PI
    val angles = points.mapNotNull { p ->
        val v = p - frame.origin
        val x = v dot frame.x
        val y = v dot frame.y
        if (x * x + y * y <= fit.linear * fit.linear) null else atan2(y, x).let { if (it < 0.0) it + fullSweep else it }
    }.sorted()
    if (angles.size < 2) return null
    var maxGap = -1.0
    var gapEnd = angles.first()
    for (i in angles.indices) {
        val next = angles[(i + 1) % angles.size]
        val gap = if (i == angles.lastIndex) (next + fullSweep - angles[i]) else (next - angles[i])
        if (gap > maxGap) {
            maxGap = gap
            gapEnd = next
        }
    }
    return gapEnd to (fullSweep - maxGap)
}

private fun grown(box: Aabb, by: Double) =
    Aabb(Vec3(box.min.x - by, box.min.y - by, box.min.z - by), Vec3(box.max.x + by, box.max.y + by, box.max.z + by))

private fun boxCorners(box: Aabb): List<Vec3> = listOf(
    Vec3(box.min.x, box.min.y, box.min.z),
    Vec3(box.max.x, box.min.y, box.min.z),
    Vec3(box.min.x, box.max.y, box.min.z),
    Vec3(box.max.x, box.max.y, box.min.z),
    Vec3(box.min.x, box.min.y, box.max.z),
    Vec3(box.max.x, box.min.y, box.max.z),
    Vec3(box.min.x, box.max.y, box.max.z),
    Vec3(box.max.x, box.max.y, box.max.z),
)

/** A box covering the positive side of ([plane], [positive]) over [bounds] (box and margin). */
private fun halfSpaceBox(plane: Plane, positive: Boolean, bounds: Pair<Aabb, Double>, name: String, fit: Tolerance): Body? {
    val (box, margin) = bounds
    val normal = if (positive) plane.frame.z else -plane.frame.z
    val frame = Frame.fromZ(plane.frame.origin, normal, plane.frame.x)
    val corners = boxCorners(box).map(frame::toLocal)
    val low = Vec2(corners.minOf { it.x } - margin, corners.minOf { it.y } - margin)
    val high = Vec2(corners.maxOf { it.x } + margin, corners.maxOf { it.y } + margin)
    val depth = (corners.maxOf { it.z } + margin).coerceAtLeast(margin)
    return Solids.extrude(Profile.rectangle(high.x - low.x, high.y - low.y, low), frame, depth, name, fit).orNull()
}

/** Solid frustum/cone covering [cone]'s interior over [box] expanded by [margin]. */
private fun coneSolid(cone: Cone, box: Aabb, margin: Double, name: String, fit: Tolerance): Body? {
    val zs = boxCorners(box).map { (it - cone.frame.origin) dot cone.frame.z }
    var z0 = zs.min() - margin
    var z1 = zs.max() + margin
    if (abs(cone.slope) > fit.angular) {
        val zApex = -cone.radius / cone.slope
        if (cone.slope > 0.0 && z0 < zApex) z0 = zApex
        if (cone.slope <= 0.0 && z1 > zApex) z1 = zApex
    }
    val r0 = max(0.0, cone.radius + cone.slope * z0)
    val r1 = max(0.0, cone.radius + cone.slope * z1)
    if (z1 <= z0 + fit.linear || max(r0, r1) <= fit.linear) return null
    val raw = listOf(Vec2(0.0, z0), Vec2(r0, z0), Vec2(r1, z1), Vec2(0.0, z1))
    val pts = raw.filterIndexed { i, p -> p.distanceTo(raw[(i + raw.size - 1) % raw.size]) > fit.linear }
    val minVerts = 3
    val frame = Frame(cone.frame.origin, cone.frame.x, cone.frame.z)
    return pts.takeIf { it.size >= minVerts }
        ?.let { Solids.revolve(Profile.polygon(it), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, name, fit).orNull() }
}
