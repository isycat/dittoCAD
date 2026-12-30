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
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.hermiteThrough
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
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal fun draftToolName(face: Face): String = "${face.name.value}.draft"

internal fun draftPlaneOrigin(face: Face) = FaceName("${draftToolName(face)}.${ExtrusionRoles.BOTTOM}")

/**
 * Drafts a single face by Boolean union of its outward wedge and/or subtraction of its inward wedge when resurfacing
 * cannot preserve the old edge/vertex topology. Handles planar faces (using adjacent wall half-spaces where convex and
 * swept prisms otherwise) and coaxial cylindrical or conical faces (full revolution or angular sector).
 */
internal object DraftBooleanWork {
    @Volatile
    var wholeChecks = 0L
        internal set

    @Volatile
    var halfCacheHits = 0L
        internal set

    @Volatile
    var skippedPlaneClips = 0L
        internal set

    @Volatile
    var skippedCapRays = 0L
        internal set

    @Volatile
    var coneToolCacheHits = 0L
        internal set

    @Volatile
    var ruledSampleEvals = 0L
        internal set

    internal fun checkedWhole() {
        wholeChecks++
    }
}

internal object DraftBoolean {
    class End(val name: FaceName, val plane: Plane, val forward: Boolean, val ruling: Line)

    fun ends(body: Body, face: Face, ruled: BSplineSurface, forward: Boolean, fit: Tolerance): List<End>? =
        RuledDraft(body, face, ruled, forward, fit).ends(ruled)

    /**
     * The draft of [body]'s face [name] alone, null where it is not made. Beside a face named in [rounds], which it runs
     * smoothly into and which is drafted with it, the wedge of a flat face ends square to it, as that one's does.
     */
    fun draftedOrNull(
        body: Body,
        name: FaceName,
        angle: Double,
        neutral: Frame,
        asked: Tolerance,
        rounds: Set<FaceName> = emptySet(),
        shapes: DraftShapes? = null,
    ): Body? = try {
        outcomeOf {
            val fit = asked.over(body)
            val face = body.faceCalled(name)?.takeIf { it.edges.isNotEmpty() } ?: return@outcomeOf null
            val move = DraftMove(setOf(name), angle, neutral, fit)
            val leaning = outcomeOf { move.surfaceOf(face) to move.forwardOf(face) }.orNull() ?: return@outcomeOf null
            val (target, targetForward) = leaning
            val result = dispatch(body, face, leaning, fit, rounds, shapes)
                ?: return@outcomeOf shapes?.takeIf { it.wallRejected }
                    ?.let { through(body, face, fit) { t -> t.withoutWalls(target, targetForward) } }
                    ?.calledAsBefore(body, face, target, fit)
            val dv = abs(MassProperties.taken(body, result, face.bounds))
            val relativeFloor = 1e-9
            val span = face.bounds.size.length
            val volScale = max(fit.linear * fit.linear * fit.linear, span * span * span * relativeFloor)
            result.takeIf { dv > volScale }
                ?.let { made -> through(body, face, fit) { it.further(made, target, targetForward) } ?: made }
                ?.takeIf { DraftPrism.sidesMeet(body, it, face, asked) }
                ?.calledAsBefore(body, face, target, fit)
        }.orNull()
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    /**
     * The draft [move] makes of the round face [name] with its cone run on past a face [made], the same draft, stopped
     * it at; null where [made] already takes all the cone cuts away.
     */
    fun ranOn(body: Body, name: FaceName, made: Body, move: DraftMove, fit: Tolerance): Body? {
        val face = body.faceCalled(name)?.takeIf { it.edges.isNotEmpty() } ?: return null
        val (target, targetForward) = outcomeOf { move.surfaceOf(face) to move.forwardOf(face) }.orNull() ?: return null
        return through(body, face, fit) { it.deeper(made, target, targetForward) }?.calledAsBefore(body, face, target, fit)
    }

    /**
     * The draft of the round face [name] with its surface carried on through the body along the face's own, until the
     * body's faces close the cut off, or what it fills in; null where they do not, or the face has no such surface.
     */
    fun carriedThrough(body: Body, name: FaceName, angle: Double, neutral: Frame, asked: Tolerance): Body? {
        val fit = asked.over(body)
        val face = body.faceCalled(name)?.takeIf { it.edges.isNotEmpty() } ?: return null
        val about = body.bounds.grown(face.bounds.size.length)
        val (target, forward) = outcomeOf { DraftMove(setOf(name), angle, neutral, fit).carriedOn(face, about) }.orNull() ?: return null
        val ruled = RuledDraft(body, face, target, forward, fit)
        return sequenceOf(ruled::draftThrough, ruled::draftFilled).firstNotNullOfOrNull { draft ->
            outcomeOf { draft() }.orNull()?.takeIf { BodyCheck.wholeSince(it, listOf(body), fit) }
        }?.calledAsBefore(body, face, target, fit)
    }

    /** The draft of the round hole's wall [name] about a plane slanting across the hole ([DraftHollow]); null where it is no such wall. */
    fun hollow(body: Body, name: FaceName, angle: Double, neutral: Frame, asked: Tolerance): Body? {
        val fit = asked.over(body)
        val face = body.faceCalled(name)?.takeIf { it.edges.isNotEmpty() && !it.forward } ?: return null
        val wall = outcomeOf { DraftMove(setOf(name), angle, neutral, fit).carriedRound(face, body.bounds) }.orNull() ?: return null
        return outcomeOf { DraftHollow(body, face, fit).drafted(wall) }.orNull()?.calledAsBefore(body, face, wall, fit)
    }

    /** What [draft] makes of the face's whole plane; null too where it stops on a fault, for the draft it betters is made. */
    private fun through(body: Body, face: Face, fit: Tolerance, draft: (DraftThrough) -> Body?): Body? = try {
        outcomeOf { draft(DraftThrough(body, face, fit)) }.orNull()
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    /** [body] with [face] on the surface it is [leaning] to, true with it where that one faces out as it stands. */
    private fun dispatch(
        body: Body,
        face: Face,
        leaning: Pair<Surface, Boolean>,
        fit: Tolerance,
        rounds: Set<FaceName>,
        shapes: DraftShapes? = null,
    ): Body? {
        val (target, targetForward) = leaning
        val checked = LinkedHashMap<Body, Boolean>()
        val wholeOk = { made: Body ->
            checked.getOrPut(made) {
                DraftBooleanWork.checkedWhole()
                BodyCheck.wholeSince(made, listOf(body), fit)
            }
        }
        val attempt = { build: () -> Body? -> tryDraft(wholeOk, build) }
        val wedge = WedgeDraft(body, face, target, targetForward, fit, shapes, wholeOk)
        return when {
            face.surface is Plane && target is Plane ->
                attempt { PlanarDraft(body, face, target, targetForward, fit, shapes, wholeOk).draft(rounds) }
                    ?: attempt { wedge.draftGeneralWedge() }
            (face.surface is Cylinder || face.surface is Cone) && target is Cone ->
                attempt { CoaxialDraft(body, face, target, targetForward, fit, shapes, wholeOk).draft() }
                    ?: if (shapes?.wallRejected == true) null else attempt { wedge.draftGeneralWedge() }
            face.surface !is Plane && target is Cone ->
                attempt { wedge.draftGeneralWedge() } ?: attempt { wedge.draftCurvedToCone(target) }
            face.surface !is Plane && target is Plane ->
                attempt { wedge.draftGeneralWedge() } ?: attempt { wedge.draftCurvedToPlane(target) }
            else -> dispatchGeneral(wedge, RuledDraft(body, face, target, targetForward, fit), target, attempt)
        }
    }

    private fun tryDraft(wholeOk: (Body) -> Boolean, build: () -> Body?): Body? = try {
        outcomeOf { build() }.orNull()?.takeIf(wholeOk)
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    private fun dispatchGeneral(wedge: WedgeDraft, ruledDraft: RuledDraft, target: Surface, attempt: (() -> Body?) -> Body?): Body? {
        val ruled = target as? BSplineSurface
        attempt { ruledDraft.draftThrough() }?.let { return it }
        return if (ruled != null && ruledDraft.hasLeaningConvexPlane(ruled)) {
            attempt { ruledDraft.draftRuledSlab(ruled) }
                ?: attempt { wedge.draftGeneralWedge() }
                ?: attempt { ruledDraft.draftRuledTwoSided(ruled) }
        } else {
            attempt { wedge.draftGeneralWedge() }
                ?: ruled?.let { attempt { ruledDraft.draftRuledSlab(it) } ?: attempt { ruledDraft.draftRuledTwoSided(it) } }
        }
    }
}

private data class WallClip(val face: Face, val keepPositive: Boolean)

private class PlanarDraft(
    private val body: Body,
    private val face: Face,
    private val target: Plane,
    private val targetForward: Boolean,
    private val fit: Tolerance,
    private val shapes: DraftShapes? = null,
    private val wholeOk: (Body) -> Boolean = { BodyCheck.wholeSince(it, listOf(body), fit) },
) {
    private data class DepthRange(val maxIn: Double, val maxOut: Double, val cosTilt: Double, val samples: List<Vec3>) {
        fun hasIn(fit: Tolerance) = maxIn > fit.linear
        fun hasOut(fit: Tolerance) = maxOut > fit.linear
    }

    private data class Leaning(val edge: Edge, val wall: Face, val sweepLean: Double, val keepPositive: Boolean)

    private data class PrismaticWalls(
        val outPlanes: List<WallClip>,
        val inPlanes: List<WallClip>,
        val outCones: List<Face>,
        val inCones: List<Face>,
        val outFlare: Set<Face>,
        val inFlare: Set<Face>,
    ) {
        val hasClips: Boolean
            get() = outPlanes.isNotEmpty() || inPlanes.isNotEmpty() || outCones.isNotEmpty() || inCones.isNotEmpty()
    }

    private data class DepthMetrics(val depth: Double, val span: Double, val scale: Double, val pad: Double)

    private data class HalfSpec(
        val outSide: Boolean,
        val sweepDir: Vec3,
        val metrics: DepthMetrics,
        val clipPlanes: List<WallClip>,
        val clipCones: List<Face>,
        val flareWalls: Set<Face>,
    )

    private val clearedPrisms = LinkedHashMap<Triple<Vec3, Boolean, Double>, Pair<Body, Map<FaceName, Pair<Edge, Face>>>?>()
    private val failedHalves = LinkedHashSet<Triple<Body, Body, Boolean>>()
    private val succeededHalves = LinkedHashMap<Triple<Body, Body, Boolean>, Body>()
    private val clippedTools = LinkedHashMap<Triple<Body, Vec3, Boolean>, Pair<Body, Body?>?>()
    private val classifiedWalls = LinkedHashMap<Vec3, PrismaticWalls>()

    fun draft(rounds: Set<FaceName>): Body? {
        val n0 = face.normalAt(face.edges.first().midpoint)
        val n1 = if (targetForward) target.frame.z else -target.frame.z
        val cosTilt = n0 dot n1
        val samples = faceEdgeSamples(face)
        val d1s = samples.map { signedOutward(target, targetForward, it) }
        val range = DepthRange(d1s.max(), -d1s.min(), cosTilt, samples)
        val around = face.edges.mapNotNull { edge -> body.facesOn(edge).firstOrNull { it !== face }?.let { edge to it } }
        val beside = squared(around, rounds)
        val hasDraft = range.hasIn(fit) || range.hasOut(fit)
        if (cosTilt <= fit.angular || !hasDraft || beside.isEmpty()) return null
        val walls = beside.map { it.second }.distinct()
        val bounded = boundedPlanarWalls(n0, samples, walls, range)
        val convex = if (bounded != null) {
            val (planarWalls, requireClosed) = bounded
            draftConvex(planarWalls, range, requireClosed)?.takeIf(wholeOk)
        } else {
            null
        }
        if (convex != null) return convex
        val sweepDir = sweepDirection(n0, n1, around, fit)
        val tilted = (sweepDir dot n0) < 1.0 - fit.angular
        val modes = if (range.hasIn(fit) && hasTangentCurvedWall(n0, beside)) listOf(false, true) else listOf(false)
        return modes.firstNotNullOfOrNull { clearTangent ->
            (if (tilted) draftPrismatic(n0, sweepDir, beside, range, clearTangent) else null)
                ?: draftPrismatic(n0, n0, beside, range, clearTangent)
        }
    }

    private fun hasTangentCurvedWall(n0: Vec3, beside: List<Pair<Edge, Face>>): Boolean = beside.any { (_, wall) ->
        when (val s = wall.surface) {
            is Torus -> true
            is Cylinder -> (s.frame.z cross n0).length > fit.angular
            else -> false
        }
    }

    /** The faces [around] this one, each of [rounds] among them with the wall square to the face in its place. */
    private fun squared(around: List<Pair<Edge, Face>>, rounds: Set<FaceName>): List<Pair<Edge, Face>> =
        around.map { (edge, wall) -> edge to if (wall.name in rounds) squareWall(edge, wall.name) else wall }

    /** The flat wall that stands square to the face along its straight [edge], where it runs on into [round]. */
    private fun squareWall(edge: Edge, round: FaceName): Face {
        val use = face.loops.flatMap(Loop::coedges).first { it.edge === edge }
        val runs = edge.curve.derivative(edge.start) * (if (use.forward) 1.0 else -1.0)
        return Face(Plane(Frame.fromZ(edge.midpoint, runs cross face.normalAt(edge.midpoint))), true, listOf(Loop(listOf(use))), round)
    }

    /**
     * Adjacent planar walls whose half-spaces bound [face] on one side (convex outer walls or concave pocket walls),
     * together with whether non-bounding hole or wholly consumed walls were skipped so the half-space intersection must
     * close on its own.
     */
    private fun boundedPlanarWalls(
        n0: Vec3,
        samples: List<Vec3>,
        walls: List<Face>,
        range: DepthRange,
    ): Pair<List<Pair<Face, Boolean>>, Boolean>? {
        if (face.loops.size != 1) return null
        val pureInward = !range.hasOut(fit) && range.hasIn(fit)
        val facePlane = face.surface as Plane
        val bounded = mutableListOf<Pair<Face, Boolean>>()
        var skipped = false
        for (wall in walls) {
            val clip = boundingPlaneSide(wall, n0, samples)
            if (clip != null) {
                bounded += clip
            } else if (pureInward && isSkippableInwardWall(wall, facePlane)) {
                skipped = true
            } else {
                return null
            }
        }
        return if (bounded.isEmpty()) null else bounded to skipped
    }

    private fun boundingPlaneSide(wall: Face, n0: Vec3, samples: List<Vec3>): Pair<Face, Boolean>? {
        val plane = wall.surface as? Plane ?: return null
        val wallNormal = if (wall.forward) plane.frame.z else -plane.frame.z
        val keepPositive = when {
            (wallNormal dot n0) >= 1.0 - fit.angular -> null
            samples.all { signedOutward(plane, wall.forward, it) <= fit.linear } -> !wall.forward
            samples.all { signedOutward(plane, wall.forward, it) >= -fit.linear } -> wall.forward
            else -> null
        }
        return keepPositive?.let { wall to it }
    }

    private fun isSkippableInwardWall(wall: Face, facePlane: Plane): Boolean =
        (!wall.forward && (wall.surface is Cylinder || wall.surface is Cone)) ||
            faceEdgeSamples(wall).all { p ->
                signedOutward(facePlane, face.forward, p) <= fit.linear &&
                    signedOutward(target, targetForward, p) >= -fit.linear
            }

    /** Exact polyhedral wedge bounded by the old face, the target plane, and the continued adjacent plane walls. */
    private fun draftConvex(walls: List<Pair<Face, Boolean>>, range: DepthRange, requireClosed: Boolean): Body? {
        val reach = max(range.maxIn, range.maxOut) / range.cosTilt
        val margin = reach + face.bounds.size.length
        val bounds = grown(body.bounds, margin) to margin
        val afterOut = if (range.hasOut(fit)) {
            convexVolume(walls, bounds, out = true, requireClosed)
                ?.takeUnless { shapes?.toolLeavesWall(it, body, target to targetForward, out = true) == true }
                ?.let { Booleans.union(body, it, fit).orNull() } ?: return null
        } else {
            body
        }
        return if (!range.hasIn(fit)) {
            afterOut
        } else {
            convexVolume(walls, bounds, out = false, requireClosed)
                ?.takeUnless { shapes?.toolLeavesWall(it, afterOut, target to targetForward, out = false) == true }
                ?.let { cutter ->
                    whileWanted(::wantedStill)
                    Booleans.subtract(afterOut, cutter, fit).orNull()
                }
        }
    }

    private fun convexVolume(walls: List<Pair<Face, Boolean>>, bounds: Pair<Aabb, Double>, out: Boolean, requireClosed: Boolean): Body? {
        val facePlane = face.surface as Plane
        whileWanted(::wantedStill)
        val faceTag = "${face.name.value}.${if (out) "out" else "in"}"
        val faceSide = halfSpaceBox(facePlane, if (out) face.forward else !face.forward, bounds, faceTag, fit)
        val targetSide = halfSpaceBox(target, if (out) !targetForward else targetForward, bounds, draftToolName(face), fit)
        var piece = if (faceSide != null && targetSide != null) {
            Booleans.intersect(faceSide, targetSide, fit).orNull()?.takeIf { it.faces.isNotEmpty() }
        } else {
            null
        } ?: return null
        val uniqueWalls = distinctPlanes(walls.map { (wall, keepPositive) -> WallClip(wall, keepPositive) }, fit)
        for (clip in uniqueWalls) {
            whileWanted(::wantedStill)
            val side = (clip.face.surface as Plane) to clip.keepPositive
            piece = clipSolidByPlane(piece, side, bounds, "${clip.face.name.value}.wall", fit) ?: return null
        }
        return piece.takeIf { !requireClosed || it.faces.all { f -> f.name.value.endsWith(".bottom") } }
    }

    private fun draftPrismatic(n0: Vec3, sweepDir: Vec3, beside: List<Pair<Edge, Face>>, range: DepthRange, clearTangent: Boolean): Body? {
        val n1 = if (targetForward) target.frame.z else -target.frame.z
        val cosNormal = sweepDir dot n0
        val cosSweep = sweepDir dot n1
        if (cosNormal <= fit.angular || cosSweep <= fit.angular) return null
        val besideMap = LinkedHashMap<Edge, Face>(beside.size).apply {
            for ((edge, wall) in beside) put(edge, wall)
        }
        val walls = classifiedWalls.getOrPut(sweepDir) { classifyWalls(n0, sweepDir, beside, range) }
        if (prismDoomedByWall(sweepDir, walls, range)) return null
        val padFactor = 0.15
        val overlapPadFactor = 0.05
        val maxSpan = max(range.maxIn, range.maxOut)
        val pad = maxSpan * padFactor + fit.linear * 4.0
        val overlapPad = maxSpan * overlapPadFactor + fit.linear * 4.0
        val scale = cosNormal / cosSweep
        val span = face.bounds.size.length + maxSpan * scale + pad
        val denseEdgeLimit = 16
        val preferOverlap = face.loops.size > 1 || walls.hasClips || face.edges.size > denseEdgeLimit
        val prismBuilder = SweptPrismBuilder(face, n0, sweepDir, besideMap, fit)
        val outMetrics = DepthMetrics(range.maxOut * scale + pad, span, scale, pad)
        val inMetrics = DepthMetrics(range.maxIn * scale + pad, span, scale, pad)
        val outSpec = HalfSpec(true, sweepDir, outMetrics, walls.outPlanes, walls.outCones, walls.outFlare)
        val inSpec = HalfSpec(false, sweepDir, inMetrics, walls.inPlanes, walls.inCones, walls.inFlare)
        val outOffsets = offsetsFor(range.maxOut, overlapPad, preferOverlap, negative = true)
        val inOffsets = offsetsFor(range.maxIn, overlapPad, preferOverlap, negative = false)
        val applyOut = { on: Body -> if (range.hasOut(fit)) applyHalf(on, prismBuilder, outSpec, outOffsets, clearTangent) else on }
        val applyIn = { on: Body -> if (range.hasIn(fit)) applyHalf(on, prismBuilder, inSpec, inOffsets, clearTangent) else on }
        val outThenIn = applyOut(body)?.let(applyIn)
        return if (outThenIn != null || !range.hasOut(fit) || !range.hasIn(fit)) outThenIn else applyIn(body)?.let(applyOut)
    }

    private fun offsetsFor(maxDist: Double, pad: Double, preferOverlap: Boolean, negative: Boolean): List<Double> {
        val overlapShare = 0.25
        val sign = if (negative) -1.0 else 1.0
        val overlap = sign * min(maxDist * overlapShare, pad)
        val alt = sign * min(maxDist, pad)
        val tinyFactor = 10.0
        val deep = if (maxDist < fit.linear * tinyFactor) {
            listOf(sign * min(face.bounds.size.length * overlapShare, fit.linear * tinyFactor))
        } else {
            emptyList()
        }
        return ((if (preferOverlap) listOf(overlap, 0.0, alt) else listOf(0.0, overlap, alt)) + deep).distinct()
    }

    private class MutableWallGroup {
        val planes = mutableListOf<WallClip>()
        val cones = mutableListOf<Face>()
        val flare = LinkedHashSet<Face>()
    }

    private fun classifyWalls(n0: Vec3, sweepDir: Vec3, beside: List<Pair<Edge, Face>>, range: DepthRange): PrismaticWalls {
        val samples = range.samples
        val vertices = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        val outGroup = MutableWallGroup()
        val inGroup = MutableWallGroup()
        val active = beside.mapNotNull { (edge, wall) -> leaningWall(edge, wall, n0, sweepDir, samples to vertices) }
        for (leaning in active) {
            if (range.hasOut(fit)) classifySideWall(leaning, outGroup, out = true)
            if (range.hasIn(fit)) classifySideWall(leaning, inGroup, out = false)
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

    private fun leaningWall(edge: Edge, wall: Face, n0: Vec3, sweepDir: Vec3, facePoints: Pair<List<Vec3>, List<Vec3>>): Leaning? {
        if (wall.surface !is Plane && wall.surface !is Cone) return null
        val wn = wall.normalAtMiddleOf(edge)
        val sweepLean = wn dot sweepDir
        if ((wn dot n0) >= 1.0 - fit.angular || abs(sweepLean) <= fit.angular) return null
        val pts = if (wall.surface is Cone && !wall.forward) facePoints.second else facePoints.first
        return when {
            pts.all { signedOutward(wall.surface, wall.forward, it) <= fit.linear } ->
                Leaning(edge, wall, sweepLean, !wall.forward)
            wall.surface is Plane && pts.all { signedOutward(wall.surface, wall.forward, it) >= -fit.linear } ->
                Leaning(edge, wall, -sweepLean, wall.forward)
            else -> null
        }
    }

    private fun classifySideWall(leaning: Leaning, group: MutableWallGroup, out: Boolean) {
        val edge = leaning.edge
        val wall = leaning.wall
        val dStart = signedOutward(target, targetForward, edge.startVertex.position)
        val dMid = signedOutward(target, targetForward, edge.midpoint)
        val dEnd = signedOutward(target, targetForward, edge.endVertex.position)
        val crosses = if (out) min(dStart, min(dMid, dEnd)) < -fit.linear else max(dStart, max(dMid, dEnd)) > fit.linear
        if (!crosses) return
        val signedLean = if (out) leaning.sweepLean else -leaning.sweepLean
        if (signedLean > fit.angular) {
            if (wall.surface is Plane) group.planes += WallClip(wall, leaning.keepPositive) else group.cones += wall
        } else if (wall.surface is Plane && signedLean < -fit.angular) {
            group.flare += wall
        }
    }

    private fun applyHalf(on: Body, builder: SweptPrismBuilder, spec: HalfSpec, offsets: List<Double>, clearTangent: Boolean): Body? {
        val prisms = mutableListOf<Pair<Body, Map<FaceName, Pair<Edge, Face>>>>()
        for (offset in offsets) {
            whileWanted(::wantedStill)
            val built = clearedPrisms.getOrPut(Triple(spec.sweepDir, spec.outSide, offset)) {
                buildClearedPrism(builder, offset, spec)
            } ?: continue
            val attemptKey = Triple(on, built.first, spec.outSide)
            succeededHalves[attemptKey]?.let {
                DraftBooleanWork.halfCacheHits++
                return it
            }
            if (attemptKey !in failedHalves) {
                finishPrismHalf(on, built.first, spec)?.let {
                    succeededHalves[attemptKey] = it
                    return it
                }
                failedHalves += attemptKey
            }
            if (clearTangent && !spec.outSide) prisms += built
        }
        return prisms.firstNotNullOfOrNull { (prism, sideWalls) ->
            clearTangentCurvedSides(prism, sideWalls, spec.metrics.depth)?.let { finishPrismHalf(on, it, spec) }
        }
    }

    private fun buildClearedPrism(
        builder: SweptPrismBuilder,
        offset: Double,
        spec: HalfSpec,
    ): Pair<Body, Map<FaceName, Pair<Edge, Face>>>? {
        val capName = FaceName("${face.name.value}.prism.${if (spec.outSide) "top" else "bottom"}")
        val maxGrow = 3
        tailrec fun grow(
            step: Int,
            depth: Double,
            prev: Pair<Body, Map<FaceName, Pair<Edge, Face>>>?,
        ): Pair<Body, Map<FaceName, Pair<Edge, Face>>>? {
            val next = if (step < maxGrow) {
                val startOff = if (spec.outSide) offset else -depth
                val endOff = if (spec.outSide) depth else offset
                buildFlaredPrismWithWalls(builder, startOff, endOff, spec.flareWalls)
            } else {
                null
            }
            val cap = next?.first?.faceNamed(capName) ?: return next ?: prev
            val capPts = faceEdgeSamples(cap)
            val overhang = if (spec.outSide) {
                -capPts.minOf { signedOutward(target, targetForward, it) }
            } else {
                capPts.maxOf { signedOutward(target, targetForward, it) }
            }
            return if (overhang <= -fit.linear) {
                next
            } else {
                grow(step + 1, depth + max(overhang * spec.metrics.scale * 2.0, spec.metrics.pad) + spec.metrics.pad, next)
            }
        }
        return grow(0, spec.metrics.depth, null)
    }

    private fun finishPrismHalf(on: Body, prism: Body, spec: HalfSpec): Body? {
        val key = Triple(prism, spec.sweepDir, spec.outSide)
        val tools = if (key in clippedTools) {
            DraftBooleanWork.halfCacheHits++
            clippedTools[key]
        } else {
            buildClippedTools(prism, spec).also { clippedTools[key] = it }
        } ?: return null
        val (piece, coneClipped) = tools
        fun finish(tool: Body): Body? {
            whileWanted(::wantedStill)
            if (shapes?.toolLeavesWall(tool, on, target to targetForward, spec.outSide) == true) return null
            val res = if (spec.outSide) Booleans.union(on, tool, fit) else Booleans.subtract(on, tool, fit)
            return res.orNull()?.takeIf(wholeOk)
        }
        return coneClipped?.let(::finish) ?: finish(piece)
    }

    private fun buildClippedTools(prism: Body, spec: HalfSpec): Pair<Body, Body?>? {
        val clipBox = buildClipBox(prism.bounds, spec) ?: return null
        whileWanted(::wantedStill)
        val localFit = Tolerance.DEFAULT.over(prism)
        val piece = Booleans.intersect(prism, clipBox, fit).orNull()?.takeIf { it.faces.isNotEmpty() }
            ?: if (localFit.linear < fit.linear) {
                Booleans.intersect(prism, clipBox, localFit).orNull()?.takeIf { it.faces.isNotEmpty() }
            } else {
                null
            } ?: return null
        val coneClipped = if (spec.clipCones.isNotEmpty()) clipByCones(piece, spec.clipCones, spec.metrics.span) else null
        return piece to coneClipped
    }

    private fun clearTangentCurvedSides(prism: Body, sideWalls: Map<FaceName, Pair<Edge, Face>>, depth: Double): Body? {
        val n0 = face.normalAt(face.edges.first().midpoint)
        val hasTangent = sideWalls.values.any { (_, wall) ->
            when (val s = wall.surface) {
                is Torus -> true
                is Cylinder -> (s.frame.z cross n0).length > fit.angular
                else -> false
            }
        }
        if (!hasTangent) return null
        val clearFrac = 0.01
        val maxClear = 0.02
        val minClearFactor = 10.0
        val minPad = 0.2
        val eps = min(depth * clearFrac, maxClear).coerceAtLeast(fit.linear * minClearFactor)
        val singleLoop = face.loops.size == 1
        val hasBsplineWall = sideWalls.values.any { (_, wall) -> wall.surface is BSplineSurface }
        val boxFirst = if (singleLoop && hasBsplineWall) localInBox(depth, max(depth, minPad)) else null
        val widened = boxFirst ?: run {
            val allSides = sideWalls.keys
            val move = OffsetMove({ f -> if (f.name in allSides) eps else 0.0 }, fit, closing = true)
            outcomeOf { Resurfacing(prism, move, fit, going = ::wantedStill).result() }.orNull()
                ?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
        }
        return widened ?: if (singleLoop) localInBox(depth, max(depth, minPad)) else null
    }

    private fun localInBox(depth: Double, pad: Double): Body? {
        val n0 = face.normalAt(face.edges.first().midpoint)
        val facePlane = face.surface as Plane
        val invFrame = Frame.fromZ(facePlane.frame.origin + n0 * pad, -n0, facePlane.frame.x)
        val pts = faceEdgeSamples(face).map(invFrame::toLocal)
        val minX = pts.minOf { it.x } - pad
        val maxX = pts.maxOf { it.x } + pad
        val minY = pts.minOf { it.y } - pad
        val maxY = pts.maxOf { it.y } + pad
        val profile = Profile.rectangle(maxX - minX, maxY - minY, Vec2(minX, minY))
        return Solids.extrude(profile, invFrame, depth + pad * 2.0, "inbx", fit).orNull()
    }

    private fun buildFlaredPrismWithWalls(
        builder: SweptPrismBuilder,
        startOff: Double,
        endOff: Double,
        flareWalls: Set<Face>,
    ): Pair<Body, Map<FaceName, Pair<Edge, Face>>>? {
        val built = builder.build(startOff, endOff, fitCones = true)
            ?: builder.build(startOff, endOff, fitCones = false)
            ?: return null
        val (rawPrism, sideWalls) = built
        if (flareWalls.isEmpty() || face.loops.size > 1) return rawPrism to sideWalls
        val onto = flareWallMap(rawPrism, sideWalls, flareWalls)
        if (onto.isEmpty()) return rawPrism to sideWalls
        val laid = outcomeOf { Resurfacing(rawPrism, OntoWalls(onto, fit), fit, going = ::wantedStill).result() }.orNull()
        val minVol = fit.linear * fit.linear * fit.linear
        val chosen = laid?.takeIf { BodyCheck.findings(it, fit).isEmpty() && MassProperties.of(it).volume > minVol } ?: rawPrism
        return chosen to sideWalls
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
        var clipBox = halfSpaceBox(target, targetKeep, prismBounds to spec.metrics.span, draftToolName(face), fit) ?: return null
        for (clip in spec.clipPlanes) {
            whileWanted(::wantedStill)
            val boundsSpan = clipBox.bounds to spec.metrics.span
            val side = (clip.face.surface as Plane) to clip.keepPositive
            clipBox = clipSolidByPlane(clipBox, side, boundsSpan, "${clip.face.name.value}.clip", fit) ?: return null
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

    private fun prismDoomedByWall(sweepDir: Vec3, walls: PrismaticWalls, range: DepthRange): Boolean {
        val check = shapes?.takeIf { it.sharp } ?: return false
        val outExempt = walls.outPlanes.mapTo(LinkedHashSet()) { it.face } + walls.outCones + walls.outFlare
        val inExempt = walls.inPlanes.mapTo(LinkedHashSet()) { it.face } + walls.inCones + walls.inFlare
        val outDoomed = range.hasOut(fit) && check.leavesWall(face, target to targetForward, true, { sweepDir }, outExempt)
        val inDoomed = range.hasIn(fit) && check.leavesWall(face, target to targetForward, false, { sweepDir }, inExempt)
        return outDoomed || inDoomed
    }
}

private class CoaxialDraft(
    private val body: Body,
    private val face: Face,
    private val target: Cone,
    private val targetForward: Boolean,
    private val fit: Tolerance,
    private val shapes: DraftShapes? = null,
    private val wholeOk: (Body) -> Boolean = { BodyCheck.wholeSince(it, listOf(body), fit) },
) {
    private val axis = target.frame.z
    private val origin = target.frame.origin
    private val hole = !targetForward
    private val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    // Where the face ends along the axis, and where a cut there goes on to.
    private var ends = 0.0 to 0.0
    private var past = 0.0 to 0.0

    fun draft(): Body? {
        val samples = faceEdgeSamples(face)
        val zs = samples.map { (it - origin) dot axis }
        val zMin = zs.min()
        val zMax = zs.max()
        val spanOk = zMax - zMin > fit.linear &&
            max(rOldAt(zMin), rOldAt(zMax)) > fit.linear &&
            max(rNewAt(zMin), rNewAt(zMax)) > fit.linear
        ends = zMin to zMax
        past = outrun(zMin, zMax)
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

    /**
     * The heights a cut goes on to past the face's ends. Where the face ends at an outer edge on a leaning face, as a
     * bore at the chamfer round its mouth, the drafted cone reaches that face further out than the old one did: a cut
     * stopped level with the old edge would leave a shelf there.
     */
    private fun outrun(zMin: Double, zMax: Double): Pair<Double, Double> {
        val half = 0.5
        val middle = (zMin + zMax) * half
        val span = doubleArrayOf(zMin, zMax)
        for (edge in face.edges) extendOutrun(edge, middle, span)
        return span[0] to span[1]
    }

    private fun extendOutrun(edge: Edge, middle: Double, span: DoubleArray) {
        val other = body.facesOn(edge).firstOrNull { it !== face } ?: return
        val top = ((edge.midpoint - origin) dot axis) > middle
        val outward = other.normalAt(edge.midpoint) dot axis
        if ((if (top) outward else -outward) <= fit.angular) return
        val flat = (other.surface as? Plane)?.takeIf { (it.frame.z cross axis).length <= fit.angular }
        if (flat != null) {
            DraftBooleanWork.skippedCapRays++
            recordOutrunZ((flat.frame.origin - origin) dot axis, span)
            return
        }
        for (at in listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)) {
            metAt(other.surface, at)?.let { recordOutrunZ(it, span) }
        }
    }

    private fun recordOutrunZ(z: Double, span: DoubleArray) {
        val past = fit.linear * 4.0
        if (z > span[1] + fit.linear) span[1] = z + past
        if (z < span[0] - fit.linear) span[0] = z - past
    }

    /** The height nearest [at] where the drafted cone's ruling beside it meets [surface], or null where it meets it nowhere near. */
    private fun metAt(surface: Surface, at: Vec3): Double? {
        val height = (at - origin) dot axis
        val out = (at - origin - axis * height).takeIf { it.length > fit.linear }?.normalized() ?: return null
        val along = axis + out * target.slope
        val ruling = Line(origin + axis * height + out * rNewAt(height), along.normalized())
        val reach = face.bounds.size.length
        return crossings(ruling, -reach, reach, surface).map { (it - origin) dot axis }.filter { rNewAt(it) > fit.linear }
            .minByOrNull { abs(it - height) }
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
        return current.takeIf(wholeOk)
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
            ?.let { Solids.revolve(Profile.polygon(it), frame, revAxis, sweepAngle, draftToolName(face), fit).orNull() }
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
        val run = (if (z0 == ends.first) past.first else z0) to (if (z1 == ends.second) past.second else z1)
        if (run != zs) makeSubtract(on, frame, sweepAngle, run, epsOut)?.let { return it }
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
        val tool = pts.takeIf { it.size >= minVerts }
            ?.let { Solids.revolve(Profile.polygon(it), frame, revAxis, sweepAngle, draftToolName(face), fit).orNull() }
            ?.takeUnless { shapes?.toolLeavesWall(it, on, target to targetForward, out = false) == true }
            ?: return null
        return Booleans.subtract(on, tool, fit).orNull()?.takeIf(wholeOk)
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
        val tool = pts.takeIf { it.size >= minVerts }
            ?.let { Solids.revolve(Profile.polygon(it), frame, revAxis, sweepAngle, draftToolName(face), fit).orNull() }
            ?.takeUnless { shapes?.toolLeavesWall(it, on, target to targetForward, out = true) == true }
            ?: return null
        return Booleans.union(on, tool, fit).orNull()?.takeIf(wholeOk)
    }
}

internal class PlaneDraftDepths(private val face: Face, plane: Plane, forward: Boolean, private val fit: Tolerance) {
    val samples = faceEdgeSamples(face)
    private val signed = samples.map { signedOutward(plane, forward, it) }
    val maxIn = signed.max()
    val maxOut = -signed.min()
    val pad = max(maxIn, maxOut) * 0.05 + fit.linear * 4.0

    private val cut = (maxIn + pad).takeIf { maxOut <= fit.linear && maxIn > fit.linear }

    fun inwardCylinder(): Body? {
        val cylinder = face.surface as? Cylinder ?: return null
        return cut?.let { analyticCylinderBound(face, cylinder, it, false, fit) }
    }

    fun inwardRadius(): Double? {
        val cylinder = face.surface as? Cylinder ?: return null
        return cut?.let { cylinderRadii(face, cylinder, it, false, fit).second }
    }
}

internal object WedgeDraftWork {
    @Volatile
    var droppedInnerLoops: Long = 0L
        internal set
}

internal class WedgeDraft(
    private val body: Body,
    private val face: Face,
    private val target: Surface,
    private val targetForward: Boolean,
    private val fit: Tolerance,
    private val shapes: DraftShapes? = null,
    private val wholeOk: (Body) -> Boolean = { BodyCheck.wholeSince(it, listOf(body), fit) },
) {
    /**
     * Drafts a curved face whose drafted target is a [Plane] across both outward and inward sides using non-coincident
     * offset slabs clipped by the target half-spaces.
     */
    fun draftCurvedToPlane(planeTarget: Plane): Body? {
        val depth = PlaneDraftDepths(face, planeTarget, targetForward, fit)
        val maxIn = depth.maxIn
        val maxOut = depth.maxOut
        if (maxIn <= fit.linear && maxOut <= fit.linear) return null
        val n1 = if (targetForward) planeTarget.frame.z else -planeTarget.frame.z
        val minCosFloor = 0.2
        val minCos = depth.samples.minOf { abs(face.normalAt(it) dot n1) }.coerceAtLeast(minCosFloor)
        val pad = depth.pad
        val span = face.bounds.size.length + max(maxIn, maxOut) / minCos + pad
        val afterOut = if (maxOut > fit.linear) {
            planeHalf(body, planeTarget, (maxOut / minCos + pad) to (maxOut + pad), span, out = true) ?: return null
        } else {
            body
        }
        return if (maxIn > fit.linear) {
            planeHalf(afterOut, planeTarget, (maxIn / minCos + pad) to (maxIn + pad), span, out = false)
        } else {
            afterOut
        }
    }

    private fun planeHalf(on: Body, planeTarget: Plane, dists: Pair<Double, Double>, span: Double, out: Boolean): Body? {
        if (shapes?.leavesWall(face, planeTarget to targetForward, out, face::normalAt) != true) {
            return curvedToPlaneHalf(on, planeTarget, dists, span, out)
        }
        val slab = analyticBoundSolid(body, face, dists.second, out, fit) ?: return null
        val keepPos = if (out) !targetForward else targetForward
        whileWanted(::wantedStill)
        val piece = clipSolidByPlane(slab, planeTarget to keepPos, slab.bounds to span, draftToolName(face), fit) ?: return null
        if (shapes.toolLeavesWall(piece, on, planeTarget to targetForward, out)) return null
        whileWanted(::wantedStill)
        val res = if (out) Booleans.union(on, piece, fit).orNull() else Booleans.subtract(on, piece, fit).orNull()
        return res?.takeIf { BodyCheck.wholeSince(it, listOf(body), fit) }
    }

    /**
     * Drafts a curved face whose drafted target is a [Cone] across outward and inward sides using a local domain clipped
     * by bounding adjacent planes and intersected/subtracted with the solid target cone.
     */
    fun draftCurvedToCone(coneTarget: Cone): Body? {
        val samples = faceEdgeSamples(face)
        val d1s = samples.map { signedOutward(coneTarget, targetForward, it) }
        val maxIn = d1s.max()
        val maxOut = -d1s.min()
        val hasOut = maxOut > fit.linear
        val hasIn = maxIn > fit.linear
        if (!hasOut && !hasIn) return null
        val tightPad = fit.linear * 4.0
        val sz = face.bounds.size
        val quarter = 0.25
        val boxPad = min(sz.x, min(sz.y, sz.z)).coerceAtLeast(tightPad) * quarter
        val outPad = max(maxOut * 0.1, boxPad) + tightPad
        val coneMargin = max(sz.length, max(maxIn, maxOut)) * 0.5 + tightPad
        val coneBody = coneSolid(coneTarget, grown(face.bounds, coneMargin), coneMargin, "${face.name.value}.cone", fit) ?: return null
        val outSlabs = if (hasOut) coneCandidateDomains(maxOut + outPad, samples, coneMargin, out = true) else emptyList()
        val inDomains = if (hasIn) {
            coneCandidateDomains(maxIn + tightPad, samples, coneMargin, out = false, boxPad = boxPad)
        } else {
            emptyList()
        }
        val cachedTools = LinkedHashMap<Pair<Boolean, Int>, Body?>()
        val applyOut = { on: Body -> if (!hasOut) on else applyConeHalf(on, coneBody, outSlabs, cachedTools, out = true) }
        val applyIn = { on: Body -> if (!hasIn) on else applyConeHalf(on, coneBody, inDomains, cachedTools, out = false) }
        val outThenIn = applyOut(body)?.let(applyIn)
        return if (outThenIn != null || !hasOut || !hasIn) outThenIn else applyIn(body)?.let(applyOut)
    }

    private fun coneCandidateDomains(
        dist: Double,
        samples: List<Vec3>,
        coneMargin: Double,
        out: Boolean,
        boxPad: Double = dist,
    ): List<Lazy<Body?>> = listOf(
        lazy { CurvedOffsetSlab.slabOf(body, face, if (out) dist else -dist, fit) },
        lazy { localClippedBox(grown(face.bounds, boxPad), samples, coneMargin) },
    )

    private fun applyConeHalf(
        on: Body,
        coneBody: Body,
        domains: List<Lazy<Body?>>,
        cachedTools: MutableMap<Pair<Boolean, Int>, Body?>,
        out: Boolean,
    ): Body? {
        for (i in domains.indices) {
            val dom = domains[i].value ?: continue
            val key = out to i
            val raw = if (key in cachedTools) {
                DraftBooleanWork.coneToolCacheHits++
                cachedTools[key]
            } else {
                val built = if (out == targetForward) {
                    Booleans.intersect(dom, coneBody, fit).orNull()
                } else {
                    Booleans.subtract(dom, coneBody, fit).orNull()
                }
                cachedTools[key] = built
                built
            }
            val tool = raw?.takeIf { it.faces.isNotEmpty() } ?: return on
            if (shapes?.toolLeavesWall(tool, on, target to targetForward, out) == true) continue
            whileWanted(::wantedStill)
            val res = if (out) Booleans.union(on, tool, fit).orNull() else Booleans.subtract(on, tool, fit).orNull()
            res?.takeIf(wholeOk)?.let { return it }
        }
        return null
    }

    private fun localClippedBox(box: Aabb, samples: List<Vec3>, span: Double): Body? {
        val frame = Frame(box.min, Vec3.X, Vec3.Y)
        val profile = Profile.rectangle(box.max.x - box.min.x, box.max.y - box.min.y)
        val start = Solids.extrude(profile, frame, box.max.z - box.min.z, "dom", fit).orNull() ?: return null
        val beside = face.edges.mapNotNull { e -> body.facesOn(e).firstOrNull { it !== face } }.distinct()
        return beside.fold(start) { solid, wall -> clipBoxByPlaneWall(solid, wall, samples, span) }
    }

    private fun clipBoxByPlaneWall(solid: Body, wall: Face, samples: List<Vec3>, span: Double): Body {
        val plane = wall.surface as? Plane ?: return solid
        val sMin = samples.minOf { signedOutward(plane, wall.forward, it) }
        val sMax = samples.maxOf { signedOutward(plane, wall.forward, it) }
        val keepPos = when {
            sMax <= fit.linear -> !wall.forward
            sMin >= -fit.linear -> wall.forward
            else -> null
        } ?: return solid
        return clipSolidByPlane(solid, plane to keepPos, solid.bounds to span, "${wall.name.value}.dom", fit) ?: solid
    }

    internal fun curvedToPlaneHalf(on: Body, planeTarget: Plane, dists: Pair<Double, Double>, span: Double, out: Boolean): Body? {
        val (slabDist, rawDist) = dists
        whileWanted(::wantedStill)
        val signedDist = if (out) slabDist else -slabDist
        val back = CurvedOffsetSlab.backShiftOf(face, signedDist, fit)
        val keepPos = if (out) !targetForward else targetForward
        val slabFace = clippedInnerLoops(planeTarget, keepPos, max(abs(signedDist), abs(back ?: 0.0)))
        val curvedSlab = back?.let { CurvedOffsetSlab.slabBetween(body, slabFace, it, signedDist, fit) }
            ?: CurvedOffsetSlab.slabOf(body, slabFace, signedDist, fit)
        fun applyWith(slab: Body): Body? {
            whileWanted(::wantedStill)
            val piece = clipSolidByPlane(slab, planeTarget to keepPos, slab.bounds to span, draftToolName(face), fit) ?: return null
            if (shapes?.toolLeavesWall(piece, on, planeTarget to targetForward, out) == true) return null
            whileWanted(::wantedStill)
            val res = if (out) Booleans.union(on, piece, fit).orNull() else Booleans.subtract(on, piece, fit).orNull()
            return res?.takeIf(wholeOk)
        }
        return curvedSlab?.let(::applyWith) ?: analyticBoundSolid(body, face, rawDist, out, fit)?.let(::applyWith)
    }

    /**
     * [face] without inner loops whose hole patch and offset wall stay strictly on the discarded side of [planeTarget]:
     * intersecting the offset slab with that half-space gives the identical piece with fewer slab faces.
     */
    private fun clippedInnerLoops(planeTarget: Plane, keepPos: Boolean, reach: Double): Face {
        if (face.loops.size <= 1) return face
        val normal = if (keepPos) planeTarget.frame.z else -planeTarget.frame.z
        val margin = reach + fit.linear * 2.0
        val kept = listOf(face.loops.first()) + face.loops.drop(1).filter { loop ->
            val box = outcomeOf { Face(face.surface, face.forward, listOf(loop.reversed()), face.name).bounds }.orNull()
            box == null || maxSignedToPlane(box, planeTarget.frame.origin, normal) >= -margin
        }
        val dropped = face.loops.size - kept.size
        if (dropped > 0) WedgeDraftWork.droppedInnerLoops += dropped
        return if (dropped == 0) face else Face(face.surface, face.forward, kept, face.name, face.origins)
    }

    private fun maxSignedToPlane(box: Aabb, origin: Vec3, normal: Vec3): Double {
        val corner = Vec3(
            if (normal.x >= 0.0) box.max.x else box.min.x,
            if (normal.y >= 0.0) box.max.y else box.min.y,
            if (normal.z >= 0.0) box.max.z else box.min.z,
        )
        return (corner - origin) dot normal
    }

    /**
     * General one-sided draft wedge between any smooth face and its drafted target surface: builds a closed wedge
     * sharing neutral edges directly and uniting (outward) or subtracting (inward).
     */
    fun draftGeneralWedge(): Body? = if (hasAlignedWalls()) {
        draftGeneralWedge(alignWalls = true) ?: draftGeneralWedge(alignWalls = false)
    } else {
        draftGeneralWedge(alignWalls = false)
    }

    private val edgeSamples by lazy { faceEdgeSamples(face) }
    private val oneSidedOut by lazy { oneSidedDirection(edgeSamples) }
    private val wallByEdge by lazy { face.edges.associateWith { e -> body.facesOn(e).firstOrNull { it !== face } } }
    private val wallPlanes by lazy { collectWallPlanes(wallByEdge) }

    private fun hasAlignedWalls(): Boolean {
        val ruled = (target as? BSplineSurface)?.takeIf { it.degreeV == 1 && it.weights == null && it.net.first().size == 2 }
            ?: return false
        return wallPlanes.isNotEmpty()
    }

    fun panels(alignWalls: Boolean = true): Pair<Boolean, Body>? {
        if (face.loops.isEmpty()) return null
        val out = oneSidedOut ?: return null
        val lifted = LinkedHashMap<Vertex, Vertex>()
        val rails = LinkedHashMap<Vertex, Edge?>()
        val topEdges = LinkedHashMap<Coedge, Coedge>()
        val wedge = buildWedgePanels(out, alignWalls, lifted, rails, topEdges)
            ?.let { assembleWedge(out, topEdges, it) }
            ?.takeIf { BodyCheck.findings(it, wedgeTolerance()).isEmpty() }
            ?: return null
        return out to wedge
    }

    private fun draftGeneralWedge(alignWalls: Boolean): Body? {
        val (out, wedge) = panels(alignWalls) ?: return null
        whileWanted(::wantedStill)
        if (shapes?.toolLeavesWall(wedge, body, target to targetForward, out) == true) return null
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

    private data class PanelSpec(val out: Boolean, val index: Int, val edgePlane: Plane?, val ruledTarget: BSplineSurface?)

    private fun buildWedgePanels(
        out: Boolean,
        alignWalls: Boolean,
        lifted: MutableMap<Vertex, Vertex>,
        rails: MutableMap<Vertex, Edge?>,
        topEdges: MutableMap<Coedge, Coedge>,
    ): List<Face>? {
        val ruledTarget = if (alignWalls) {
            (target as? BSplineSurface)?.takeIf { it.degreeV == 1 && it.weights == null && it.net.first().size == 2 }
        } else {
            null
        }
        val wallPlaneAt = if (ruledTarget != null) wallPlanes else emptyMap()
        val neutralSlack = fit.linear * 2.0
        val liftVertex = { v: Vertex ->
            lifted.getOrPut(v) {
                val q = projectPointOntoTarget(v.position, ruledTarget, wallPlaneAt[v])
                if (q.distanceTo(v.position) <= neutralSlack) v else Vertex(q)
            }
        }
        val railOf = { v: Vertex ->
            rails.getOrPut(v) {
                val qv = liftVertex(v)
                if (qv === v) null else (qv.position - v.position).let { d -> Edge(Line(v.position, d.normalized()), 0.0, d.length, v, qv) }
            }
        }
        val panels = mutableListOf<Face>()
        for (use in face.loops.flatMap { it.coedges }) {
            val added = appendCoedgePanel(use, out, panels, topEdges, Triple(ruledTarget, wallByEdge, liftVertex to railOf))
            if (!added) return null
        }
        return panels
    }

    private fun projectPointOntoTarget(p: Vec3, ruledTarget: BSplineSurface?, wallPlane: Plane?): Vec3 =
        if (ruledTarget != null && wallPlane != null) {
            projectOntoRuledInPlane(ruledTarget, p, wallPlane) ?: target.point(target.parameters(p))
        } else {
            target.point(target.parameters(p))
        }

    private fun appendCoedgePanel(
        use: Coedge,
        out: Boolean,
        panels: MutableList<Face>,
        topEdges: MutableMap<Coedge, Coedge>,
        ctx: Triple<BSplineSurface?, Map<Edge, Face?>, Pair<(Vertex) -> Vertex, (Vertex) -> Edge?>>,
    ): Boolean {
        val (ruledTarget, wallByEdge, vertexFns) = ctx
        val (liftVertex, railOf) = vertexFns
        val e = use.edge
        val sTop = liftVertex(e.startVertex)
        val eTop = liftVertex(e.endVertex)
        val edgePlane = if (ruledTarget != null) wallByEdge[e]?.surface as? Plane else null
        val neutralSlack = fit.linear * 2.0
        val onNeutral = sTop === e.startVertex &&
            eTop === e.endVertex &&
            projectPointOntoTarget(e.midpoint, ruledTarget, edgePlane).distanceTo(e.midpoint) <= neutralSlack
        if (onNeutral) {
            topEdges[use] = use
            return true
        }
        val spec = PanelSpec(out, panels.size, edgePlane, ruledTarget)
        val (topUse, panel) = wedgePanel(use, sTop to eTop, spec, railOf) ?: return false
        topEdges[use] = topUse
        panels += panel
        return true
    }

    private fun collectWallPlanes(wallByEdge: Map<Edge, Face?>): Map<Vertex, Plane> {
        val map = LinkedHashMap<Vertex, Plane>()
        for ((e, w) in wallByEdge) {
            val wp = w?.surface as? Plane
            if (wp != null && abs(signedOutward(target, targetForward, e.midpoint)) > fit.linear) {
                map.getOrPut(e.startVertex) { wp }
                map.getOrPut(e.endVertex) { wp }
            }
        }
        return map
    }

    private fun projectOntoRuledInPlane(ruled: BSplineSurface, p: Vec3, plane: Plane): Vec3? {
        val uv = ruled.parameters(p)
        val vMin = ruled.knotsV[ruled.degreeV]
        val vMax = ruled.knotsV[ruled.knotsV.size - ruled.degreeV - 1]
        val p0 = ruled.point(Vec2(uv.x, vMin))
        val p1 = ruled.point(Vec2(uv.x, vMax))
        val d0 = plane.signedDistance(p0)
        val d1 = plane.signedDistance(p1)
        val denom = d1 - d0
        if (abs(denom) <= fit.linear) return null
        val t = -d0 / denom
        val slack = 0.05
        if (t < -slack || t > 1.0 + slack) return null
        return p0 + (p1 - p0) * t.coerceIn(0.0, 1.0)
    }

    private fun wedgePanel(use: Coedge, topVerts: Pair<Vertex, Vertex>, spec: PanelSpec, railOf: (Vertex) -> Edge?): Pair<Coedge, Face>? {
        val e = use.edge
        val projCurve = projectedTopCurve(e, topVerts, spec) ?: projected(e) ?: return null
        val topEdge = if (e.isClosed) {
            Vertex(projCurve.point(e.start)).let { v -> Edge(projCurve, e.start, e.end, v, v) }
        } else {
            Edge(projCurve, e.start, e.end, topVerts.first, topVerts.second)
        }
        val topUse = Coedge(topEdge, use.forward)
        val (sampleP, delta, wantOut) = panelOrientation(e, projCurve) ?: return null
        val panelSurf = spec.edgePlane ?: ruledPanelSurface(e, projCurve, sampleP, wantOut)
        val half = 0.5
        val nPanel = panelSurf.normal(panelSurf.parameters(sampleP + delta * half))
        val panelFwd = ((nPanel dot wantOut) > 0.0) == use.forward
        val panelLoops = if (e.isClosed) {
            listOf(Loop(listOf(use)), Loop(listOf(topUse.reversed())))
        } else {
            listOf(Loop(openPanelCoedges(use, topUse, railOf)))
        }
        val fn = FaceName("${face.name.value}.draft.s${spec.index}")
        val finalLoops = if (spec.out) panelLoops else panelLoops.map { it.reversed() }
        return topUse to Face(panelSurf, if (spec.out) panelFwd else !panelFwd, finalLoops, fn, setOf(fn))
    }

    /** [e] carried onto the target: fitted on a spline one, where the turn of the exact curve far off it has no useful bound. */
    private fun projected(e: Edge): Curve? {
        val exact = ContactCurve(e.curve, target)
        if (target !is BSplineSurface || e.isClosed) return exact
        return outcomeOf { hermiteThrough(exact::point, exact::derivative, min(e.start, e.end), max(e.start, e.end), fit.linear) }.orNull()
    }

    private fun projectedTopCurve(e: Edge, topVerts: Pair<Vertex, Vertex>, spec: PanelSpec): BSplineCurve? {
        val ruledTarget = spec.ruledTarget
        if (ruledTarget == null || e.isClosed) return null
        val shiftedEnds =
            topVerts.first.position.distanceTo(ruledTarget.point(ruledTarget.parameters(e.startVertex.position))) > fit.linear ||
                topVerts.second.position.distanceTo(ruledTarget.point(ruledTarget.parameters(e.endVertex.position))) > fit.linear
        return when {
            spec.edgePlane != null -> planarRuledTopCurve(e, ruledTarget, spec.edgePlane)
            shiftedEnds -> blendedRuledTopCurve(e, ruledTarget, topVerts)
            else -> null
        }
    }

    private fun planarRuledTopCurve(e: Edge, ruled: BSplineSurface, plane: Plane): BSplineCurve? {
        val lo = min(e.start, e.end)
        val hi = max(e.start, e.end)
        if (hi - lo <= fit.linear) return null
        val fn: (Double) -> Vec3 = { t ->
            val p = e.curve.point(t)
            projectOntoRuledInPlane(ruled, p, plane) ?: ruled.point(ruled.parameters(p))
        }
        val step = (hi - lo) * 1e-4
        val dfn: (Double) -> Vec3 = { t ->
            val a = max(lo, t - step)
            val b = min(hi, t + step)
            (fn(b) - fn(a)) / (b - a)
        }
        return outcomeOf { hermiteThrough(fn, dfn, lo, hi, fit.linear) }.orNull()
    }

    private fun blendedRuledTopCurve(e: Edge, ruled: BSplineSurface, topVerts: Pair<Vertex, Vertex>): BSplineCurve? {
        val lo = min(e.start, e.end)
        val hi = max(e.start, e.end)
        val span = hi - lo
        if (span <= fit.linear) return null
        val vMin = ruled.knotsV[ruled.degreeV]
        val vMax = ruled.knotsV[ruled.knotsV.size - ruled.degreeV - 1]
        val startAtLo = e.start <= e.end
        val pLo = if (startAtLo) e.startVertex.position else e.endVertex.position
        val pHi = if (startAtLo) e.endVertex.position else e.startVertex.position
        val qLo = if (startAtLo) topVerts.first.position else topVerts.second.position
        val qHi = if (startAtLo) topVerts.second.position else topVerts.first.position
        val dvLo = ruled.parameters(qLo).y - ruled.parameters(pLo).y
        val dvHi = ruled.parameters(qHi).y - ruled.parameters(pHi).y
        val fn: (Double) -> Vec3 = { t ->
            val s = (t - lo) / span
            val uv = ruled.parameters(e.curve.point(t))
            ruled.point(Vec2(uv.x, (uv.y + dvLo * (1.0 - s) + dvHi * s).coerceIn(vMin, vMax)))
        }
        val step = span * 1e-4
        val dfn: (Double) -> Vec3 = { t ->
            val a = max(lo, t - step)
            val b = min(hi, t + step)
            (fn(b) - fn(a)) / (b - a)
        }
        return outcomeOf { hermiteThrough(fn, dfn, lo, hi, fit.linear) }.orNull()
    }

    private fun openPanelCoedges(use: Coedge, topUse: Coedge, railOf: (Vertex) -> Edge?): List<Coedge> = buildList {
        add(use)
        railOf(use.endVertex)?.let { add(Coedge(it, true)) }
        add(topUse.reversed())
        railOf(use.startVertex)?.let { add(Coedge(it, false)) }
    }

    private fun panelOrientation(e: Edge, proj: dittocad.kernel.geometry.Curve): Triple<Vec3, Vec3, Vec3>? {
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

    private fun ruledPanelSurface(e: Edge, proj: dittocad.kernel.geometry.Curve, sampleP: Vec3, wantOut: Vec3): Surface {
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
}

/** Ruled [BSplineSurface] slab and sector-split Boolean draft when single-piece wedge resurfacing cannot build cleanly. */
private class RuledDraft(
    private val body: Body,
    private val face: Face,
    private val target: Surface,
    private val targetForward: Boolean,
    private val fit: Tolerance,
) {
    private class RuledSamples(val points: List<Vec3>, val uvs: List<Vec2>, val dists: List<Double>, val normals: List<Vec3>)

    private val edgePoints by lazy {
        val steps = 4
        face.edges.flatMap { e ->
            (0..steps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / steps.toDouble()) }
        }
    }
    private val sampledRuled = LinkedHashMap<BSplineSurface, RuledSamples>()

    private fun ruledSamples(ruled: BSplineSurface): RuledSamples = sampledRuled.getOrPut(ruled) {
        val points = edgePoints
        val uvs = ArrayList<Vec2>(points.size)
        val dists = ArrayList<Double>(points.size)
        val normals = ArrayList<Vec3>(points.size)
        val sign = if (targetForward) 1.0 else -1.0
        for (p in points) {
            DraftBooleanWork.ruledSampleEvals++
            val uv = ruled.parameters(p)
            val q = ruled.point(uv)
            val n = ruled.normal(uv)
            uvs.add(uv)
            dists.add(((p - q) dot n) * sign)
            normals.add(if (targetForward) n else -n)
        }
        RuledSamples(points, uvs, dists, normals)
    }

    private fun oneSidedFromDists(d1s: List<Double>): Boolean? {
        val maxIn = d1s.max()
        val maxOut = -d1s.min()
        val neutralSlack = fit.linear * 2.0
        return when {
            maxOut > fit.linear && maxIn <= neutralSlack -> true
            maxIn > fit.linear && maxOut <= neutralSlack -> false
            else -> null
        }
    }

    /**
     * Whether [face] has an adjacent convex planar wall that leans relative to [ruled]'s normal, so orthogonal edge
     * projection in [WedgeDraft.draftGeneralWedge] would leave a crease along that wall instead of lying in its plane.
     */
    fun hasLeaningConvexPlane(ruled: BSplineSurface): Boolean {
        val samples = faceEdgeSamples(face)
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

    /** [body] cut along the whole ruled target, run on past the face until it comes out of the body; null where it does not close so. */
    fun draftThrough(): Body? = slabBeside(1.0, face.bounds.size.length)?.let { DraftThrough(body, face, fit).cutBy(it, target) }

    /** [body] filled behind the whole ruled target, run on past the face until it meets the body again; null where it does not close so. */
    fun draftFilled(): Body? = slabBeside(-1.0, body.bounds.size.length)?.let { DraftThrough(body, face, fit).fillBy(it, target) }

    /** The solid [depth] deep on the whole ruled target, outside it where [way] is 1 and inside where it is -1. */
    private fun slabBeside(way: Double, depth: Double): Body? {
        val ruled = (target as? BSplineSurface)?.takeIf { it.degreeV == 1 && it.weights == null && it.net.first().size == 2 } ?: return null
        val whole = { knots: List<Double>, degree: Int -> knots[degree] to knots[knots.size - degree - 1] }
        val (u0, u1) = whole(ruled.knotsU, ruled.degreeU)
        val (v0, v1) = whole(ruled.knotsV, ruled.degreeV)
        val patch = UvPatch(u0, u1, v0, v1, v0, v1)
        val (direction, leastCos) = sectorDirection(ruled, patch)?.second ?: return null
        return buildRuledSlabBody(ruled, patch, direction * way, depth / leastCos)
    }

    /**
     * One-sided draft slab for a ruled [BSplineSurface] target: extrudes the UV patch covering [face] across [face]
     * and clips by convex adjacent planar walls before uniting or subtracting from [body].
     */
    fun draftRuledSlab(ruled: BSplineSurface): Body? {
        val slab = oneSidedSlab(ruled) ?: return null
        val clipped = buildRuledSlabBody(ruled, slab.patch, slab.dir, slab.depth)?.let {
            clipRuledSlab(it, slab.samples, face.bounds.size.length + slab.depth)
        } ?: return null
        whileWanted(::wantedStill)
        val made = (if (slab.out) Booleans.union(body, clipped, fit) else Booleans.subtract(body, clipped, fit)).orNull()
        return made?.takeIf { clearOf(clipped, ruled, it) }
    }

    private data class Slab(val samples: List<Vec3>, val out: Boolean, val patch: UvPatch, val dir: Vec3, val depth: Double)

    private fun oneSidedSlab(ruled: BSplineSurface): Slab? {
        if (ruled.degreeV != 1 || ruled.weights != null || ruled.net.first().size != 2) return null
        val sampled = ruledSamples(ruled)
        val out = oneSidedFromDists(sampled.dists) ?: return null
        val maxDist = if (out) -sampled.dists.min() else sampled.dists.max()
        return ruledPatchAndDepth(ruled, sampled, maxDist, out)?.let { (patch, dir, depth) -> Slab(sampled.points, out, patch, dir, depth) }
    }

    // Only the two straight rulings bound flat ends. A trimmed spline uses a different fit.
    fun ends(ruled: BSplineSurface): List<DraftBoolean.End>? {
        val (_, out, patch, dir) = oneSidedSlab(ruled) ?: return null
        if (needsTrim(ruled, patch)) return null
        val bottom = facesOut(ruled, patch, dir)
        fun end(u: Double, forward: Boolean, index: Int): DraftBoolean.End? {
            val a = ruled.point(Vec2(u, patch.v0))
            val d = ruled.point(Vec2(u, patch.v1)) - a
            if (d.length <= fit.linear) return null
            val line = Line(a, d.normalized())
            val plane = endPlane(line, d.length, forward, dir)
            return DraftBoolean.End(panelName(index), plane, out, line)
        }
        val third = 3
        return listOfNotNull(end(patch.u0, bottom, third), end(patch.u1, !bottom, 1)).takeIf { it.size == 2 }
    }

    private fun panelName(index: Int) = FaceName("${draftToolName(face)}.c$index")

    private fun endPlane(line: Line, length: Double, forward: Boolean, dir: Vec3): Plane {
        val middle = length * 0.5
        val tangent = line.derivative(middle).let { if (forward) it else -it }.normalized()
        return Plane(Frame.fromZ(line.point(middle), (tangent cross dir).normalized()))
    }

    /** Whether [made] stands on no side of [slab] but [near], the surface it is laid on, and flat ends: a far side shows where the slab ran short. */
    private fun clearOf(slab: Body, near: Surface, made: Body): Boolean {
        val far = slab.faces.map { it.surface }.filterTo(LinkedHashSet()) { it != near && it::class == near::class }
        val added = made.facesSince(body).filter { it.surface in far }
        if (added.isEmpty()) return true
        val distant = added.filterNot { f -> body.anyFaceMeeting(f.bounds, fit.linear) { it.surface == f.surface } }
        return distant.isEmpty() || body.faces.mapTo(LinkedHashSet()) { it.surface }.containsAll(distant.map { it.surface })
    }

    /**
     * Two-sided and wrapping ruled [BSplineSurface] draft: intersects the outward and inward face offset slabs (or
     * analytic cylinder/cone bounds) with the inward/outward ruled slabs, splitting high-sweep patches into U-sectors.
     */
    fun draftRuledTwoSided(ruled: BSplineSurface): Body? {
        if (ruled.degreeV != 1 || ruled.weights != null || ruled.net.first().size != 2) return null
        val sampled = ruledSamples(ruled)
        val maxIn = sampled.dists.max()
        val maxOut = -sampled.dists.min()
        val sectors = if (maxIn > fit.linear || maxOut > fit.linear) ruledSectors(ruled, sampled.uvs) else emptyList()
        if (sectors.isEmpty()) return null
        val afterOut = if (maxOut > fit.linear) applyRuledHalf(body, ruled, sectors, maxOut, out = true) else body
        return afterOut?.let { cur -> if (maxIn > fit.linear) applyRuledHalf(cur, ruled, sectors, maxIn, out = false) else cur }
    }

    private fun applyRuledHalf(
        on: Body,
        ruled: BSplineSurface,
        sectors: List<Pair<UvPatch, Pair<Vec3, Double>>>,
        maxDist: Double,
        out: Boolean,
    ): Body? {
        val pad = max(maxDist * 0.2, fit.linear * 10.0)
        val faceSlab = CurvedOffsetSlab.slabOf(body, face, if (out) maxDist + pad else -(maxDist + pad), fit)
            ?: analyticBoundSolid(body, face, maxDist + pad, out, fit)
            ?: return null
        return sectors.fold(on as Body?) { cur, (patch, dirInfo) ->
            cur?.let { applyRuledSector(it, faceSlab, ruled, patch to dirInfo, Triple(maxDist, pad, out)) }
        }
    }

    private fun applyRuledSector(
        on: Body,
        faceSlab: Body,
        ruled: BSplineSurface,
        sector: Pair<UvPatch, Pair<Vec3, Double>>,
        spec: Triple<Double, Double, Boolean>,
    ): Body? {
        whileWanted(::wantedStill)
        val (patch, dirInfo) = sector
        val (outDir, minCos) = dirInfo
        val (maxDist, pad, out) = spec
        val depth = maxDist / minCos + pad
        val slabDir = if (out) -outDir else outDir
        val ruledSlab = buildRuledSlabBody(ruled, patch, slabDir, depth) ?: return null
        val piece = Booleans.intersect(faceSlab, ruledSlab, fit).orNull()?.takeIf { it.faces.isNotEmpty() } ?: return on
        val made = (if (out) Booleans.union(on, piece, fit) else Booleans.subtract(on, piece, fit)).orNull()
        return made?.takeIf { clearOf(ruledSlab, ruled, it) && clearOf(faceSlab, face.surface, it) }
    }

    private fun ruledSectors(ruled: BSplineSurface, uvs: List<Vec2>): List<Pair<UvPatch, Pair<Vec3, Double>>> {
        val uMinDom = ruled.knotsU[ruled.degreeU]
        val uMaxDom = ruled.knotsU[ruled.knotsU.size - ruled.degreeU - 1]
        val vMinDom = ruled.knotsV[ruled.degreeV]
        val vMaxDom = ruled.knotsV[ruled.knotsV.size - ruled.degreeV - 1]
        val padShare = 0.15
        val uSpan = (uvs.maxOf { it.x } - uvs.minOf { it.x }).coerceAtLeast(fit.linear)
        val u0 = (uvs.minOf { it.x } - uSpan * padShare).coerceIn(uMinDom, uMaxDom)
        val u1 = (uvs.maxOf { it.x } + uSpan * padShare).coerceIn(uMinDom, uMaxDom)
        val v0 = vMinDom
        val v1 = vMaxDom
        if (u1 - u0 <= fit.linear || v1 - v0 <= fit.linear) return emptyList()
        val sectorCounts = listOf(1, 2, 3, 4)
        val overlapShare = 0.0
        for (k in sectorCounts) {
            val step = (u1 - u0) / k
            val ov = if (k == 1) 0.0 else step * overlapShare
            val built = (0 until k).mapNotNull { i ->
                val a = (u0 + i * step - ov).coerceIn(uMinDom, uMaxDom)
                val b = (u0 + (i + 1) * step + ov).coerceIn(uMinDom, uMaxDom)
                sectorDirection(ruled, UvPatch(a, b, v0, v1, vMinDom, vMaxDom))
            }
            if (built.size == k) return built
        }
        return emptyList()
    }

    private fun sectorDirection(ruled: BSplineSurface, patch: UvPatch): Pair<UvPatch, Pair<Vec3, Double>>? {
        val sampleCount = 6
        val minCosReq = 0.22
        val vMid = (patch.v0 + patch.v1) * 0.5
        val ns = (0..sampleCount).map { i ->
            val u = patch.u0 + (patch.u1 - patch.u0) * i / sampleCount.toDouble()
            ruled.normal(Vec2(u, vMid)).let { if (targetForward) it else -it }
        }
        val avg = ns.fold(Vec3.ZERO) { a, b -> a + b }
        if (avg.length <= fit.angular) return null
        val outDir = avg.normalized()
        val minCos = ns.minOf { it dot outDir }
        return if (minCos > minCosReq) patch to (outDir to minCos) else null
    }

    private data class UvPatch(val u0: Double, val u1: Double, val v0: Double, val v1: Double, val vMinDom: Double, val vMaxDom: Double)

    private fun ruledPatchAndDepth(
        ruled: BSplineSurface,
        sampled: RuledSamples,
        maxDist: Double,
        out: Boolean,
    ): Triple<UvPatch, Vec3, Double>? {
        val uvs = sampled.uvs
        val uMinDom = ruled.knotsU[ruled.degreeU]
        val uMaxDom = ruled.knotsU[ruled.knotsU.size - ruled.degreeU - 1]
        val vMinDom = ruled.knotsV[ruled.degreeV]
        val vMaxDom = ruled.knotsV[ruled.knotsV.size - ruled.degreeV - 1]
        val padShare = 0.15
        val uSpan = (uvs.maxOf { it.x } - uvs.minOf { it.x }).coerceAtLeast(fit.linear)
        val u0 = (uvs.minOf { it.x } - uSpan * padShare).coerceIn(uMinDom, uMaxDom)
        val u1 = (uvs.maxOf { it.x } + uSpan * padShare).coerceIn(uMinDom, uMaxDom)
        val v0 = vMinDom
        val v1 = vMaxDom
        val avgN = sampled.normals.fold(Vec3.ZERO) { a, b -> a + b }
        if (u1 - u0 <= fit.linear || v1 - v0 <= fit.linear || avgN.length <= fit.angular) return null
        val outDir = avgN.normalized()
        val minCosLimit = 0.2
        val minCos = sampled.normals.minOf { it dot outDir }
        val depthPadShare = 0.2
        return if (minCos <= minCosLimit) {
            null
        } else {
            val depth = maxDist / minCos + max(maxDist * depthPadShare, fit.linear * 10.0)
            Triple(UvPatch(u0, u1, v0, v1, vMinDom, vMaxDom), if (out) -outDir else outDir, depth)
        }
    }

    private fun needsTrim(ruled: BSplineSurface, patch: UvPatch): Boolean {
        val uMinDom = ruled.knotsU[ruled.degreeU]
        val uMaxDom = ruled.knotsU[ruled.knotsU.size - ruled.degreeU - 1]
        val subRatio = 0.75
        return patch.u1 - patch.u0 < (uMaxDom - uMinDom) * subRatio
    }

    private fun facesOut(ruled: BSplineSurface, patch: UvPatch, dir: Vec3): Boolean {
        val half = 0.5
        val uMid = (patch.u0 + patch.u1) * half
        val vMid = (patch.v0 + patch.v1) * half
        return (ruled.normal(Vec2(uMid, vMid)) dot (-dir)) > 0.0
    }

    private fun buildRuledSlabBody(ruled: BSplineSurface, patch: UvPatch, dir: Vec3, depth: Double): Body? {
        val activeRuled = if (needsTrim(ruled, patch)) {
            trimRuledSurfaceU(ruled, patch.u0, patch.u1) ?: ruled
        } else {
            ruled
        }
        val activePatch = if (activeRuled === ruled) {
            patch
        } else {
            val vLo = activeRuled.knotsV[activeRuled.degreeV]
            val vHi = activeRuled.knotsV[activeRuled.knotsV.size - activeRuled.degreeV - 1]
            patch.copy(vMinDom = vLo, vMaxDom = vHi)
        }
        val delta = dir * depth
        val shift = Transform.translation(delta)
        fun isoV(v: Double): BSplineCurve {
            val t = (v - activePatch.vMinDom) / (activePatch.vMaxDom - activePatch.vMinDom)
            return BSplineCurve(activeRuled.degreeU, activeRuled.knotsU, activeRuled.net.map { (a, b) -> a + (b - a) * t })
        }
        val p00 = activeRuled.point(Vec2(activePatch.u0, activePatch.v0))
        val p10 = activeRuled.point(Vec2(activePatch.u1, activePatch.v0))
        val p11 = activeRuled.point(Vec2(activePatch.u1, activePatch.v1))
        val p01 = activeRuled.point(Vec2(activePatch.u0, activePatch.v1))
        val dU0 = p01 - p00
        val dU1 = p11 - p10
        if (dU0.length <= fit.linear || dU1.length <= fit.linear) return null
        val cV0 = isoV(activePatch.v0)
        val cV1 = isoV(activePatch.v1)
        val cU0 = Line(p00, dU0.normalized())
        val cU1 = Line(p10, dU1.normalized())
        val botVerts = listOf(Vertex(p00), Vertex(p10), Vertex(p11), Vertex(p01))
        val topVerts = listOf(Vertex(p00 + delta), Vertex(p10 + delta), Vertex(p11 + delta), Vertex(p01 + delta))
        val bEdges = listOf(
            Edge(cV0, activePatch.u0, activePatch.u1, botVerts[0], botVerts[1]),
            Edge(cU1, 0.0, dU1.length, botVerts[1], botVerts[2]),
            Edge(cV1, activePatch.u0, activePatch.u1, botVerts[3], botVerts[2]),
            Edge(cU0, 0.0, dU0.length, botVerts[0], botVerts[3]),
        )
        val tEdges = listOf(
            Edge(cV0.transformed(shift), activePatch.u0, activePatch.u1, topVerts[0], topVerts[1]),
            Edge(cU1.transformed(shift), 0.0, dU1.length, topVerts[1], topVerts[2]),
            Edge(cV1.transformed(shift), activePatch.u0, activePatch.u1, topVerts[3], topVerts[2]),
            Edge(cU0.transformed(shift), 0.0, dU0.length, topVerts[0], topVerts[3]),
        )
        val rails = botVerts.zip(topVerts) { a, b -> Edge(Line(a.position, dir), 0.0, depth, a, b) }
        val botFwd = facesOut(activeRuled, activePatch, dir)
        val slab = assembleRuledSlab(activeRuled, shift, bEdges to tEdges, rails, Triple(dir, delta, botFwd))
        return slab.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun trimRuledSurfaceU(ruled: BSplineSurface, u0: Double, u1: Double): BSplineSurface? {
        val vMin = ruled.knotsV[ruled.degreeV]
        val vMax = ruled.knotsV[ruled.knotsV.size - ruled.degreeV - 1]
        val c0Full = BSplineCurve(ruled.degreeU, ruled.knotsU, ruled.net.map { it[0] })
        val c1Full = BSplineCurve(ruled.degreeU, ruled.knotsU, ruled.net.map { it[1] })
        val (c0, c1) = outcomeOf {
            hermitesThrough(
                listOf(
                    { u: Double -> c0Full.point(u) } to { u: Double -> c0Full.derivative(u) },
                    { u: Double -> c1Full.point(u) } to { u: Double -> c1Full.derivative(u) },
                ),
                u0,
                u1,
                fit.linear,
            )
        }.orNull() ?: return null
        val degreeU = 3
        return BSplineSurface(degreeU, 1, c0.knots, listOf(vMin, vMin, vMax, vMax), c0.points.zip(c1.points) { a, b -> listOf(a, b) })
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
        val curve = bEdge.curve
        val (surf, sFwd) = if (curve is Line) {
            endPlane(curve, bEdge.end, fwd, dir) to true
        } else {
            val half = 0.5
            val midT = (bEdge.start + bEdge.end) * half
            val midP = bEdge.curve.point(midT)
            val tan = bEdge.curve.derivative(midT).let { if (fwd) it else -it }.normalized()
            val wantOut = (tan cross dir).normalized()
            val sp = bEdge.curve.asSpline(bEdge.start, bEdge.end, fit.linear)
            val net = sp.points.map { listOf(it, it + delta) }
            val weights = sp.weights?.map { listOf(it, it) }
            val s = BSplineSurface(sp.degree, 1, sp.knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
            s to ((s.normal(s.parameters(midP + delta * half)) dot wantOut) > 0.0)
        }
        val loop = Loop(listOf(Coedge(bEdge, fwd), Coedge(railPair.second, true), Coedge(tEdge, !fwd), Coedge(railPair.first, false)))
        val fn = panelName(idx)
        return Face(surf, sFwd, listOf(loop), fn, setOf(fn))
    }

    private fun clipRuledSlab(rawSlab: Body, samples: List<Vec3>, span: Double): Body? {
        val beside = face.edges.mapNotNull { e -> body.facesOn(e).firstOrNull { it !== face } }.distinct()
        val convexPlanes = distinctPlanes(
            beside.filter { w -> w.surface is Plane && samples.all { signedOutward(w.surface, w.forward, it) <= fit.linear } }
                .map { WallClip(it, !it.forward) },
            fit,
        )
        var slab = rawSlab
        for (clip in convexPlanes) {
            whileWanted(::wantedStill)
            slab = clipRuledByPlane(slab, clip, span) ?: return null
        }
        return slab
    }

    private fun clipRuledByPlane(slab: Body, clip: WallClip, span: Double): Body? {
        val plane = clip.face.surface as Plane
        val box = slab.bounds
        return when {
            boxMinSigned(box, plane, clip.keepPositive) > fit.linear -> slab.also { DraftBooleanWork.skippedPlaneClips++ }
            boxMaxSigned(box, plane, clip.keepPositive) < -fit.linear -> null.also { DraftBooleanWork.skippedPlaneClips++ }
            else -> {
                val hs = halfSpaceBox(plane, clip.keepPositive, box to span, "${clip.face.name.value}.clip", fit) ?: return slab
                val clipped = Booleans.intersect(slab, hs, fit).orNull() ?: return slab
                clipped.takeIf { it.faces.isNotEmpty() }
            }
        }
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
        val startOffset: Double,
        val endOffset: Double,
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
            startOffset,
            endOffset,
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
            val use = loop.coedges.first()
            (closedConeLoop(use, sf, acc) ?: closedCylinderLoop(use, sf, acc))?.let { return it }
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

    private fun closedCylinderLoop(use: Coedge, sf: SweepFrame, acc: SideAccumulator): Pair<List<Coedge>, List<Coedge>>? {
        val e = use.edge
        val circle = e.curve as? Circle
        val cyl = besideMap[e]?.surface as? Cylinder
        if (circle == null || cyl == null) return null
        val coaxial = (cyl.frame.z cross n0).length <= fit.angular &&
            (circle.frame.z cross n0).length <= fit.angular &&
            cyl.frame.offAxis(circle.frame.origin) <= fit.linear &&
            abs(cyl.radius - circle.radius) <= fit.linear
        if (!coaxial) return null
        val bCircle = Circle(circle.frame.copy(origin = circle.frame.origin + n0 * sf.startOffset), circle.radius)
        val tCircle = Circle(circle.frame.copy(origin = circle.frame.origin + n0 * sf.endOffset), circle.radius)
        val bEdge = Vertex(bCircle.point(e.start)).let { v -> Edge(bCircle, e.start, e.end, v, v) }
        val tEdge = Vertex(tCircle.point(e.start)).let { v -> Edge(tCircle, e.start, e.end, v, v) }
        val half = 0.5
        val rawTan = bEdge.curve.derivative((bEdge.start + bEdge.end) * half)
        val wantOut = ((if (use.forward) rawTan else -rawTan).normalized() cross n0).normalized()
        val cylOut = cyl.normal(cyl.parameters(bEdge.midpoint))
        val name = FaceName("${face.name.value}.prism.side${acc.sideIndex++}")
        val loops = listOf(Loop(listOf(Coedge(bEdge, use.forward))), Loop(listOf(Coedge(tEdge, !use.forward))))
        acc.sideFaces += Face(cyl, (cylOut dot wantOut) > 0.0, loops, name, setOf(name))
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

private fun analyticBoundSolid(body: Body, face: Face, dist: Double, out: Boolean, fit: Tolerance): Body? = when (val s = face.surface) {
    is Cylinder -> analyticCylinderBound(face, s, dist, out, fit)
    is Cone -> analyticConeBound(body, face, s, dist to out, fit)
    else -> null
}

private fun cylinderRadii(face: Face, cyl: Cylinder, dist: Double, out: Boolean, fit: Tolerance): Pair<Double, Double> {
    val backShare = 0.1
    val back = min(cyl.radius * backShare, dist * backShare).coerceAtLeast(fit.linear * 4.0)
    val rOut = if (out == face.forward) cyl.radius + dist else cyl.radius + back
    val rIn = if (face.forward && out) max(0.0, cyl.radius - back) else 0.0
    return rIn to rOut
}

private fun analyticCylinderBound(face: Face, cyl: Cylinder, dist: Double, out: Boolean, fit: Tolerance): Body? {
    val steps = 8
    val pts = face.edges.flatMap { e -> (0..steps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / steps.toDouble()) } }
    val zs = pts.map { (it - cyl.frame.origin) dot cyl.frame.z }
    val z0 = zs.min()
    val z1 = zs.max()
    if (z1 - z0 <= fit.linear) return null
    val (rIn, rOut) = cylinderRadii(face, cyl, dist, out, fit)
    val poly = listOf(Vec2(rIn, z0), Vec2(rOut, z0), Vec2(rOut, z1), Vec2(rIn, z1))
    val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    return Solids.revolve(Profile.polygon(poly), Frame(cyl.frame.origin, cyl.frame.x, cyl.frame.z), revAxis, 2.0 * PI, "ac", fit).orNull()
}

private fun analyticConeBound(body: Body, face: Face, cone: Cone, bound: Pair<Double, Boolean>, fit: Tolerance): Body? {
    val (dist, out) = bound
    val steps = 8
    val pts = face.edges.flatMap { e -> (0..steps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / steps.toDouble()) } }
    val zs = pts.map { (it - cone.frame.origin) dot cone.frame.z }
    val zPad = min(dist * 0.25, 0.5).coerceAtLeast(fit.linear * 4.0)
    val z0 = zs.min() - zPad
    val z1 = zs.max() + zPad
    if (z1 - z0 <= fit.linear) return null
    val rPad = min(dist * 0.1, 0.2).coerceAtLeast(fit.linear * 4.0)
    val r0 = max(fit.linear * 2.0, cone.radius + cone.slope * z0 + if (out == face.forward) dist else rPad)
    val r1 = max(fit.linear * 2.0, cone.radius + cone.slope * z1 + if (out == face.forward) dist else rPad)
    val poly = listOf(Vec2(0.0, z0), Vec2(r0, z0), Vec2(r1, z1), Vec2(0.0, z1))
    val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    val start = Solids.revolve(Profile.polygon(poly), Frame(cone.frame.origin, cone.frame.x, cone.frame.z), revAxis, 2.0 * PI, "ak", fit)
        .orNull() ?: return null
    val beside = face.edges.mapNotNull { e -> body.facesOn(e).firstOrNull { it !== face } }.distinct()
    val span = face.bounds.size.length + dist + zPad
    return beside.fold(start) { solid, wall ->
        val plane = wall.surface as? Plane
        if (plane != null && pts.all { signedOutward(plane, wall.forward, it) <= fit.linear }) {
            clipSolidByPlane(solid, plane to !wall.forward, solid.bounds to span, "${wall.name.value}.ak", fit) ?: solid
        } else {
            solid
        }
    }
}

private fun faceEdgeSamples(face: Face): List<Vec3> {
    val curvedSteps = 8
    return face.edges.flatMap { e ->
        if (e.curve is Line) {
            listOf(e.startVertex.position, e.midpoint, e.endVertex.position)
        } else {
            (0..curvedSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / curvedSteps.toDouble()) }
        }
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

private fun distinctPlanes(walls: List<WallClip>, fit: Tolerance): List<WallClip> {
    val unique = mutableListOf<WallClip>()
    for (clip in walls) {
        val plane = clip.face.surface as Plane
        val normal = if (clip.keepPositive) plane.frame.z else -plane.frame.z
        val offset = plane.frame.origin dot normal
        val seen = unique.any { other ->
            val op = other.face.surface as Plane
            val on = if (other.keepPositive) op.frame.z else -op.frame.z
            (normal dot on) > 1.0 - fit.angular && abs((op.frame.origin dot on) - offset) <= fit.linear
        }
        if (!seen) unique += clip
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

internal fun grown(box: Aabb, by: Double) =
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

/** Least signed distance of [box] onto the kept side of ([plane], [keepPositive]). */
internal fun boxMinSigned(box: Aabb, plane: Plane, keepPositive: Boolean): Double {
    val n = plane.frame.z
    val s = if (keepPositive) 1.0 else -1.0
    val nx = n.x * s
    val ny = n.y * s
    val nz = n.z * s
    val x = if (nx >= 0.0) box.minX else box.maxX
    val y = if (ny >= 0.0) box.minY else box.maxY
    val z = if (nz >= 0.0) box.minZ else box.maxZ
    return (x - plane.frame.origin.x) * nx + (y - plane.frame.origin.y) * ny + (z - plane.frame.origin.z) * nz
}

/** Greatest signed distance of [box] onto the kept side of ([plane], [keepPositive]). */
internal fun boxMaxSigned(box: Aabb, plane: Plane, keepPositive: Boolean): Double {
    val n = plane.frame.z
    val s = if (keepPositive) 1.0 else -1.0
    val nx = n.x * s
    val ny = n.y * s
    val nz = n.z * s
    val x = if (nx >= 0.0) box.maxX else box.minX
    val y = if (ny >= 0.0) box.maxY else box.minY
    val z = if (nz >= 0.0) box.maxZ else box.minZ
    return (x - plane.frame.origin.x) * nx + (y - plane.frame.origin.y) * ny + (z - plane.frame.origin.z) * nz
}

private fun clipSolidByPlane(solid: Body, side: Pair<Plane, Boolean>, bounds: Pair<Aabb, Double>, name: String, fit: Tolerance): Body? {
    val (plane, keepPositive) = side
    if (boxMinSigned(solid.bounds, plane, keepPositive) > fit.linear) {
        DraftBooleanWork.skippedPlaneClips++
        return solid
    }
    if (boxMaxSigned(solid.bounds, plane, keepPositive) < -fit.linear) {
        DraftBooleanWork.skippedPlaneClips++
        return null
    }
    return halfSpaceBox(plane, keepPositive, bounds, name, fit)
        ?.let { Booleans.intersect(solid, it, fit).orNull() }
        ?.takeIf { it.faces.isNotEmpty() }
}

/** A box covering the positive side of ([plane], [positive]) over [bounds] (box and margin). */
internal fun halfSpaceBox(plane: Plane, positive: Boolean, bounds: Pair<Aabb, Double>, name: String, fit: Tolerance): Body? {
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
internal fun coneSolid(cone: Cone, box: Aabb, margin: Double, name: String, fit: Tolerance): Body? {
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
