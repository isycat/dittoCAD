package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.Finding
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.projection
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Moves a curved or flat face by [distance] along its outward normal when local corner resurfacing fails, by building
 * the exact closed offset slab between the face and its offset surface (with exact analytic or ruled side walls) and
 * uniting (outward) or subtracting (inward) it via Boolean operations, restoring the face's name on the landing surface.
 */
internal object CurvedOffsetSlab {
    fun moved(body: Body, name: FaceName, distance: Double, asked: Tolerance): Body? {
        val base = asked.over(body)
        return movedAt(body, name, distance, base)
            ?: heldTolerance(body, base)?.let { movedAt(body, name, distance, it) }
    }

    private fun heldTolerance(body: Body, base: Tolerance): Tolerance? =
        if (body.fit > LOOSEST_FIT && body.heldFit > base.linear && body.heldFit <= LOOSEST_FIT) {
            base.copy(linear = body.heldFit)
        } else {
            null
        }

    private fun movedAt(body: Body, name: FaceName, distance: Double, fit: Tolerance): Body? {
        val seed = validSeed(body, name, distance, fit) ?: return null
        // Move coincident or tube-chained pieces of a split curved surface together so no internal seam stays inside.
        val pieces = if (seed.loops.isEmpty() || seed.surface is Plane) {
            listOf(seed)
        } else {
            body.facesCalledAny(FaceMoves.piecesOf(body, seed, fit))
        }
        if (hasSmoothSplineSeam(body, pieces, fit)) return null
        return tryAnalyticMove(body, seed, pieces, distance, fit)
            ?: seed.takeIf { it.loops.isNotEmpty() }?.let { moveDirectly(body, it, pieces, distance, fit) }
    }

    private fun validSeed(body: Body, name: FaceName, distance: Double, fit: Tolerance): Face? {
        if (!distance.isFinite() || abs(distance) <= fit.linear) return null
        val seed = body.faceCalled(name) ?: return null
        val blocked = (distance > 0.0 && body.knifeEdgeRefusal(name) != null) ||
            (seed.surface is Plane && clearsParallelCylinder(body, seed, distance, fit))
        return seed.takeIf { !blocked }
    }

    private fun moveDirectly(body: Body, seed: Face, pieces: List<Face>, distance: Double, fit: Tolerance): Body? =
        tryDirectMove(body, pieces, distance, fit)
            ?: seed.takeIf { pieces.size == 1 && it.surface is BSplineSurface }
                ?.let { safe { BSplineExtrudedSlab(body, fit).movedExtrudedBSpline(it, distance) } }

    internal fun slabOf(body: Body, face: Face, distance: Double, fit: Tolerance): Body? =
        safe { SurfaceSlabBuilder(body, fit).buildSlab(face, distance)?.first }

    /**
     * Builds a closed slab between [face] offset by [fromDistance] and [face] offset by [toDistance] along [face]'s
     * outward normal (with [fromDistance] != [toDistance]). Shifting the non-cutting base surface strictly clear of
     * [face]'s own surface eliminates coincident curved-surface intersections in downstream Booleans.
     */
    internal fun slabBetween(body: Body, face: Face, fromDistance: Double, toDistance: Double, fit: Tolerance): Body? =
        safe { SurfaceSlabBuilder(body, fit).buildSlabBetween(face, fromDistance, toDistance)?.first }

    internal fun backShiftOf(face: Face, distance: Double, fit: Tolerance): Double? {
        val share = 0.25
        val raw = abs(distance) * share
        val limit = when (val s = face.surface) {
            is Cylinder -> s.radius * share
            is Sphere -> s.radius * share
            is Torus -> s.minor * share
            else -> raw
        }
        val mag = min(raw, limit)
        val minShift = fit.linear * 4.0
        return when {
            mag <= minShift -> null
            distance > 0.0 -> -mag
            else -> mag
        }
    }

    private fun tryAnalyticMove(body: Body, seed: Face, pieces: List<Face>, distance: Double, fit: Tolerance): Body? {
        val groups = groupCoincident(pieces, fit)
        val cylCone = AnalyticCylConeSlab(body, fit)
        val torusSphere = AnalyticTorusSphereSlab(body, fit)
        if (groups.size != 1) return safe { movedChain(body, pieces, groups, distance, fit) }
        return when (seed.surface) {
            is Cylinder -> safe { cylCone.movedFullCylinder(seed, pieces, distance) }
                ?: safe { cylCone.movedSectorCylinder(seed, pieces, distance) }
                ?: safe { cylCone.movedSlotCylinder(seed, pieces, distance) }
            is Cone -> safe { cylCone.movedCone(seed, pieces, distance) }
            is Torus -> safe { torusSphere.movedTorus(seed, pieces, distance) }
            is Sphere -> safe { torusSphere.movedSphere(seed, pieces, distance) }
            else -> null
        }
    }

    private fun movedChain(body: Body, allPieces: List<Face>, groups: List<List<Face>>, distance: Double, fit: Tolerance): Body? {
        val allPieceSet = allPieces.toSet()
        val cylCone = AnalyticCylConeSlab(body, fit)
        val torusSphere = AnalyticTorusSphereSlab(body, fit)
        val built = groups.map { group ->
            val seed = group.first()
            when (seed.surface) {
                is Cylinder -> cylCone.cylinderGroupTool(seed, group, allPieceSet, distance)
                is Torus -> torusSphere.torusGroupTool(seed, group, distance) { isSmoothPartialSector(body, seed, group, allPieceSet, fit) }
                else -> null
            } ?: return null
        }
        var current = body
        val targets = mutableListOf<Pair<Face, Surface>>()
        for ((tool, landing) in built) {
            current = applyTool(current, tool, distance, fit) ?: return null
            if (landing != null) targets += landing
        }
        return verifyMoved(body, current, targets, distance, fit)
    }

    private fun tryDirectMove(body: Body, pieces: List<Face>, distance: Double, fit: Tolerance): Body? = safe {
        var current = body
        val targets = mutableListOf<Pair<Face, Surface>>()
        for (piece in pieces) {
            val applied = applyPiece(body, current, piece, distance, fit) ?: return@safe null
            current = applied.first
            applied.second?.let { targets += piece to it }
        }
        verifyMoved(body, current, targets, distance, fit)
    }

    private fun hasSmoothSplineSeam(body: Body, pieces: List<Face>, fit: Tolerance): Boolean {
        val pieceSet = pieces.toSet()
        return pieces.any { piece ->
            piece.edges.any { edge ->
                edge.isClosed && edge.curve !is Circle && edge.curve !is Line &&
                    body.facesOn(edge).any { other ->
                        other !in pieceSet &&
                            (piece.surface is BSplineSurface || other.surface is BSplineSurface) &&
                            smoothAlong(edge, piece, other, fit)
                    }
            }
        }
    }

    private fun clearsParallelCylinder(body: Body, face: Face, distance: Double, fit: Tolerance): Boolean {
        val plane = face.surface as? Plane ?: return false
        val normal = face.normalAt(plane.frame.origin)
        val movedOrigin = plane.frame.origin + normal * distance
        return face.edges.any { edge ->
            if (edge.curve !is Line) return@any false
            val wall = body.facesOn(edge).singleOrNull { it !== face } ?: return@any false
            val cyl = wall.surface as? Cylinder ?: return@any false
            abs(cyl.frame.z dot normal) <= fit.angular &&
                abs(wall.normalAtMiddleOf(edge) dot normal) <= fit.angular &&
                abs((cyl.frame.origin - movedOrigin) dot normal) > cyl.radius + fit.linear
        }
    }

    private fun applyPiece(body: Body, current: Body, piece: Face, distance: Double, fit: Tolerance): Pair<Body, Surface?>? =
        when (piece.surface) {
            is BSplineSurface, is OffsetSurface -> applyBSplinePiece(body, current, piece, distance, fit)
            is Plane -> applyPlanePiece(body, current, piece, distance, fit)
            is Cone -> applyConePiece(body, current, piece, distance, fit) ?: applyGeneralPiece(body, current, piece, distance, fit)
            else -> applyGeneralPiece(body, current, piece, distance, fit)
        }

    private fun applyBSplinePiece(body: Body, current: Body, piece: Face, distance: Double, fit: Tolerance): Pair<Body, Surface?>? {
        val surface = piece.surface
        val base = if (surface is BSplineSurface) surface else (surface as OffsetSurface).base
        val baseOffset = if (surface is OffsetSurface) surface.distance else 0.0
        val slabber = SurfaceSlabBuilder(body, fit)
        val aligner = WallAligner(body, fit)
        val back = backShiftOf(piece, distance, fit)
        val shifted = back?.let { b -> safe { slabber.bsplineSlabBetween(piece, base, baseOffset, b to distance) } }
        // Its fitted sides are carried on past where they were fitted, and their misses add up where they meet the walls.
        val finer = SurfaceSlabBuilder(body, fit.copy(linear = fit.linear / 4))
        val laid = back?.let { b ->
            aligner.bsplineSlabsOntoWalls(piece, distance) { run ->
                safe { finer.bsplineSlabBetween(piece, base.runOnPastBorders(run, fit), baseOffset, b to distance) }
            }
        }
        return laid.orEmpty().firstNotNullOfOrNull { tryApplied(current, it, distance, fit) }
            ?: tryApplied(current, shifted, distance, fit)
            ?: tryApplied(current, safe { slabber.buildSlab(piece, distance) }, distance, fit)
            ?: tryApplied(current, safe { slabber.bsplineSlabBetween(piece, base, baseOffset, 0.0 to distance) }, distance, fit)
    }

    private fun applyPlanePiece(body: Body, current: Body, piece: Face, distance: Double, fit: Tolerance): Pair<Body, Surface?>? {
        val ctx = PlaneMoveContext(body, current, piece, distance, fit)
        val slabber = SurfaceSlabBuilder(body, fit)
        val aligner = WallAligner(body, fit)
        val walls = RoundWalls(body, piece, distance, fit)
        val failed = mutableListOf<List<Finding>>()
        fun tryAligned(built: Pair<Body, Surface>?, fromDistance: Double = 0.0): Pair<Body, Surface?>? {
            val (slab, landing) = built ?: return null
            val laid = aligner.layPlaneSlabOntoWalls(piece, slab, fromDistance) + slab
            val candidates = laid.flatMap { one -> sequenceOf({ safe { walls.trimmed(one) } }, { one }).mapNotNull { it() } }
            for (cand in candidates) {
                when (val checked = applyChecked(current, cand, distance, fit)) {
                    is CheckedApply.Clean -> return checked.body to landing
                    is CheckedApply.WithFindings -> failed += checked.findings
                    null -> Unit
                }
            }
            return null
        }
        val back = backShiftOf(piece, distance, fit)
        val direct = tryAligned(safe { slabber.buildSlab(piece, distance) })
            ?: tryAligned(safe { slabber.planeSlabBetween(piece, 0.0, distance) })
            ?: back?.let { b ->
                tryAligned(safe { slabber.buildSlabBetween(piece, b, distance) }, b)
                    ?: tryAligned(safe { slabber.planeSlabBetween(piece, b, distance) }, b)
            }
        return direct ?: tryOvershootSlidePlane(ctx, failed)
    }

    private class PlaneMoveContext(val body: Body, val current: Body, val piece: Face, val distance: Double, val fit: Tolerance)

    /**
     * Recovers an outward planar move whose union grazed a tangent fillet or cylinder within [PlaneMoveContext.body]'s
     * edge fit: unites a slightly deeper slab past the grazing sagitta so the intersection is transverse, then slides
     * the face back to [PlaneMoveContext.distance] via [Resurfacing].
     */
    private fun tryOvershootSlidePlane(ctx: PlaneMoveContext, failed: List<List<Finding>>): Pair<Body, Surface?>? {
        val dOver = if (ctx.distance > 0.0) tangentGrazeOvershoot(ctx, failed) else null
        val overshoot = dOver?.let { it - ctx.distance }?.takeIf { it > ctx.fit.linear }
        return overshoot?.let { over ->
            uniteAlignedPlaneAt(ctx, dOver)?.let { (overBody, overLanding) ->
                overLanding?.let { slideOvershotPlane(ctx, overBody, it, over) }
            }
        }
    }

    private fun slideOvershotPlane(ctx: PlaneMoveContext, overBody: Body, overLanding: Surface, overshoot: Double): Pair<Body, Surface?>? {
        val targetLanding = offsetSurface(ctx.piece, if (ctx.piece.forward) ctx.distance else -ctx.distance, ctx.fit) ?: return null
        val named = restoreNames(ctx.body, overBody, listOf(ctx.piece to overLanding), ctx.fit)
        val slid = safe {
            Resurfacing(named, OffsetMove({ if (it.name == ctx.piece.name) -overshoot else 0.0 }, ctx.fit), ctx.fit).result()
        } ?: return null
        val minVol = ctx.fit.linear * ctx.fit.linear * ctx.fit.linear
        val dv = volumeDelta(ctx.current, slid, listOf(ctx.piece to targetLanding))
        val ok = dv * ctx.distance > 0.0 && abs(dv) > minVol && BodyCheck.wholeSince(slid, listOf(ctx.current), ctx.fit)
        return if (ok) slid to targetLanding else null
    }

    private fun uniteAlignedPlaneAt(ctx: PlaneMoveContext, targetDist: Double): Pair<Body, Surface?>? {
        val slabber = SurfaceSlabBuilder(ctx.body, ctx.fit)
        val aligner = WallAligner(ctx.body, ctx.fit)
        fun tryOver(built: Pair<Body, Surface>?, fromDistance: Double = 0.0): Pair<Body, Surface?>? {
            val (slab, landing) = built ?: return null
            val candidates = aligner.layPlaneSlabOntoWalls(ctx.piece, slab, fromDistance) + slab
            return candidates.firstNotNullOfOrNull { tryApplied(ctx.current, it to landing, targetDist, ctx.fit) }
        }
        val back = backShiftOf(ctx.piece, targetDist, ctx.fit)
        return tryOver(safe { slabber.buildSlab(ctx.piece, targetDist) })
            ?: tryOver(safe { slabber.planeSlabBetween(ctx.piece, 0.0, targetDist) })
            ?: back?.let { b ->
                tryOver(safe { slabber.buildSlabBetween(ctx.piece, b, targetDist) }, b)
                    ?: tryOver(safe { slabber.planeSlabBetween(ctx.piece, b, targetDist) }, b)
            }
    }

    private fun tangentGrazeOvershoot(ctx: PlaneMoveContext, failed: List<List<Finding>>): Double? {
        val plane = ctx.piece.surface as? Plane ?: return null
        val normal = ctx.piece.normalAt(plane.frame.origin)
        val clear = max(ctx.body.fit, ctx.fit.linear) * FIT_MARGIN
        val points = failed.flatten().mapNotNull { it.at }
        if (points.isEmpty()) return null
        val planeAxis = plane.frame.origin to normal
        val depths = points.flatMap { p -> ctx.current.facesMeeting(Aabb(p, p), clear) }.distinct().mapNotNull { f ->
            grazeClearDepth(planeAxis, f.surface, ctx.distance, clear, ctx.fit.angular)
        }
        return depths.maxOrNull()?.takeIf { it > ctx.distance }
    }

    private fun grazeClearDepth(planeAxis: Pair<Vec3, Vec3>, surface: Surface, distance: Double, clear: Double, angular: Double): Double? {
        val (origin, normal) = planeAxis
        val (axisOrigin, radius) = when (surface) {
            is Cylinder -> if (abs(surface.frame.z dot normal) <= angular) surface.frame.origin to surface.radius else null
            is Torus -> if ((surface.frame.z cross normal).length <= angular) surface.frame.origin to surface.minor else null
            else -> null
        } ?: return null
        if (radius <= clear * FIT_MARGIN) return null
        val hAxis = (axisOrigin - origin) dot normal
        val past = distance - hAxis
        val sagitta = if (hAxis > 0.0 && past > 0.0 && past < radius) radius - sqrt(radius * radius - past * past) else null
        return sagitta?.takeIf { it <= clear }?.let { hAxis + sqrt(radius * radius - (radius - clear) * (radius - clear)) }
    }

    private fun applyConePiece(body: Body, current: Body, piece: Face, distance: Double, fit: Tolerance): Pair<Body, Surface?>? {
        val aligner = WallAligner(body, fit)
        val back = backShiftOf(piece, distance, fit)
        val fromBack = back?.let { tryApplied(current, safe { aligner.exactConeWallSlab(piece, it, distance) }, distance, fit) }
        return fromBack ?: tryApplied(current, safe { aligner.exactConeWallSlab(piece, 0.0, distance) }, distance, fit)
    }

    private fun applyGeneralPiece(body: Body, current: Body, piece: Face, distance: Double, fit: Tolerance): Pair<Body, Surface?>? {
        val slabber = SurfaceSlabBuilder(body, fit)
        val aligner = WallAligner(body, fit)
        fun tryPiece(target: Face): Pair<Body, Surface?>? {
            fun tryWithWalls(built: Pair<Body, Surface>?): Pair<Body, Surface?>? {
                val aligned = built?.let { (slab, landing) ->
                    aligner.layCurvedSlabOntoWalls(target, slab)?.let { tryApplied(current, it to landing, distance, fit) }
                }
                return aligned ?: tryApplied(current, built, distance, fit)
            }
            tryWithWalls(safe { slabber.buildSlab(target, distance) })?.let { return it }
            val back = backShiftOf(target, distance, fit) ?: return null
            return tryWithWalls(safe { slabber.buildSlabBetween(target, back, distance) })
        }
        return tryPiece(piece) ?: withoutAirInnerLoops(body, piece, distance, fit)?.let(::tryPiece)
    }

    /**
     * For an inward move of a multi-loop face, drops inner loops that bound an air opening or recess (outside the solid
     * on both sides of the face) so subtracting the un-punched slab cleanly removes material behind shallow recesses.
     */
    private fun withoutAirInnerLoops(body: Body, piece: Face, distance: Double, fit: Tolerance): Face? {
        if (distance >= 0.0 || piece.loops.size <= 1) return null
        val probe = max(body.fit, fit.linear) * FIT_MARGIN
        val kept = listOf(piece.loops.first()) + piece.loops.drop(1).filterNot { loop -> isAirInnerLoop(body, piece, loop, probe, fit) }
        return if (kept.size < piece.loops.size) Face(piece.surface, piece.forward, kept, piece.name, piece.origins) else null
    }

    private fun isAirInnerLoop(body: Body, piece: Face, loop: Loop, probe: Double, fit: Tolerance): Boolean {
        val pts = safe { Face(piece.surface, piece.forward, listOf(loop.reversed()), piece.name).interiorPoints() }.orEmpty()
        val p = pts.firstOrNull() ?: return false
        val normal = piece.normalAt(p)
        return body.locate(p + normal * probe, fit) == Containment.OUTSIDE &&
            body.locate(p - normal * probe, fit) == Containment.OUTSIDE
    }
}

private sealed interface CheckedApply {
    class Clean(val body: Body) : CheckedApply

    class WithFindings(val findings: List<Finding>) : CheckedApply
}

private inline fun <T> safe(block: () -> T?): T? = try {
    outcomeOf { block() }.orNull()
} catch (dropped: DroppedException) {
    throw dropped
} catch (_: RuntimeException) {
    null
}

private fun applyTool(body: Body, tool: Body, distance: Double, fit: Tolerance): Body? =
    if (distance > 0.0) Booleans.union(body, tool, fit).orNull() else Booleans.subtract(body, tool, fit).orNull()

private fun throughsOf(body: Body): Int {
    val euler = body.vertices.size - body.edges.size + body.faces.sumOf { 2 - it.loops.size }
    return body.shells.size - euler / 2
}

private fun keepsTopology(before: Body, after: Body): Boolean =
    after.shells.size == before.shells.size && throughsOf(after) <= throughsOf(before)

private fun applyChecked(current: Body, slab: Body, distance: Double, fit: Tolerance): CheckedApply? {
    val made = safe { applyTool(current, slab, distance, fit) }?.takeIf { !it.isEmpty && keepsTopology(current, it) } ?: return null
    val dv = -MassProperties.taken(current, made, slab.bounds)
    val minVol = fit.linear * fit.linear * fit.linear
    if (dv * distance <= 0.0 || abs(dv) <= minVol) return null
    val findings = BodyCheck.findingsSince(made, listOf(current), fit)
    return if (findings.isEmpty()) CheckedApply.Clean(made) else CheckedApply.WithFindings(findings)
}

private fun tryApplied(current: Body, built: Pair<Body, Surface?>?, distance: Double, fit: Tolerance): Pair<Body, Surface?>? {
    val (slab, landing) = built ?: return null
    val clean = applyChecked(current, slab, distance, fit) as? CheckedApply.Clean ?: return null
    return clean.body to landing
}

private fun targetsLanded(body: Body, made: Body, targets: List<Pair<Face, Surface>>, distance: Double, fit: Tolerance): Boolean {
    if (targets.isEmpty()) return true
    val unchanged = body.faces.toCollection(LinkedHashSet())
    val fresh = made.faces.filterNot(unchanged::contains)
    return targets.all { (orig, landing) ->
        fresh.any { matchesLanding(it, orig, landing, fit) } ||
            (distance < 0.0 && orig.surface !is Plane && made.faces.none { it === orig || it.name == orig.name })
    }
}

private fun verifyMoved(body: Body, made: Body?, targets: List<Pair<Face, Surface>>, distance: Double, fit: Tolerance): Body? {
    val candidate = made?.takeIf { !it.isEmpty && keepsTopology(body, it) && targetsLanded(body, it, targets, distance, fit) }
        ?: return null
    val result = if (targets.isEmpty()) candidate else restoreNames(body, candidate, targets, fit)
    val dv = volumeDelta(body, result, targets)
    val minVol = fit.linear * fit.linear * fit.linear
    val ok = dv * distance > 0.0 && abs(dv) > minVol && BodyCheck.wholeSince(result, listOf(body), fit)
    return result.takeIf { ok }
}

private fun volumeDelta(before: Body, after: Body, targets: List<Pair<Face, Surface>>): Double {
    val had = before.faces.toCollection(LinkedHashSet())
    val near = after.faces.filterNot(had::contains).map { it.bounds }.reduceOrNull(Aabb::union)
        ?: targets.map { it.first.bounds }.reduceOrNull(Aabb::union)
        ?: before.bounds
    return -MassProperties.taken(before, after, near)
}

private fun restoreNames(body: Body, made: Body, targets: List<Pair<Face, Surface>>, fit: Tolerance): Body {
    val unchanged = body.faces.toCollection(LinkedHashSet())
    val renamed = made.faces.map { f ->
        if (f in unchanged) return@map f
        val matched = targets.firstOrNull { (orig, landing) -> matchesLanding(f, orig, landing, fit) }?.first
        if (matched != null && f.name != matched.name) {
            Face(f.surface, f.forward, f.loops, matched.name, f.origins + matched.origins + matched.name)
        } else {
            f
        }
    }
    return Body(renamed)
}

private fun matchesLanding(face: Face, orig: Face, landing: Surface, fit: Tolerance): Boolean {
    if (face.surface == landing) return true
    val probe = face.takeIf { it.surface::class == landing::class }
        ?.let { it.edges.firstOrNull()?.midpoint ?: it.interiorPoints().firstOrNull() }
        ?: return false
    val expected = landing.normal(landing.parameters(probe)) * (if (orig.forward) 1.0 else -1.0)
    return face.surface.coincidesWith(landing, fit, probe) && (face.normalAt(probe) dot expected) > 0.0
}

private fun sameCoincidentSurface(a: Face, b: Face, fit: Tolerance): Boolean {
    if (a.forward != b.forward) return false
    return when (val sa = a.surface) {
        is Cylinder -> (b.surface as? Cylinder)?.let { sb -> sameCylinder(sa, sb, fit) } == true
        is Cone -> (b.surface as? Cone)?.let { sb -> sameCone(sa, sb, fit) } == true
        is Torus -> (b.surface as? Torus)?.let { sb -> sameTorus(sa, sb, fit) } == true
        is Sphere -> (b.surface as? Sphere)?.let { sb ->
            sa.frame.origin.distanceTo(sb.frame.origin) <= fit.linear && abs(sa.radius - sb.radius) <= fit.linear
        } == true
        else -> false
    }
}

private fun sameCylinder(a: Cylinder, b: Cylinder, fit: Tolerance): Boolean = (a.frame.z cross b.frame.z).length <= fit.angular &&
    a.frame.offAxis(b.frame.origin) <= fit.linear &&
    abs(a.radius - b.radius) <= fit.linear

private fun sameCone(a: Cone, b: Cone, fit: Tolerance): Boolean = (a.frame.z cross b.frame.z).length <= fit.angular &&
    a.frame.offAxis(b.frame.origin) <= fit.linear &&
    abs(a.slope - b.slope) <= fit.angular

private fun sameTorus(a: Torus, b: Torus, fit: Tolerance): Boolean {
    val coaxial = (a.frame.z cross b.frame.z).length <= fit.angular && a.frame.offAxis(b.frame.origin) <= fit.linear
    return coaxial && abs(a.major - b.major) <= fit.linear && abs(a.minor - b.minor) <= fit.linear
}

private fun groupCoincident(pieces: List<Face>, fit: Tolerance): List<List<Face>> {
    val groups = mutableListOf<MutableList<Face>>()
    for (piece in pieces) {
        val existing = groups.firstOrNull { sameCoincidentSurface(it.first(), piece, fit) }
        if (existing != null) existing += piece else groups += mutableListOf(piece)
    }
    return groups
}

private fun isSmoothPartialSector(body: Body, seed: Face, group: List<Face>, pieceSet: Set<Face>, fit: Tolerance): Boolean =
    Rounds.roundOf(body, seed.name, fit) != null ||
        group.any { piece ->
            piece.edges.any { edge ->
                body.facesOn(edge).any { other -> other !in pieceSet && smoothAlong(edge, piece, other, fit) }
            }
        }

private fun sampledPoints(pieces: List<Face>, allEdges: List<Edge>): List<Vec3> {
    val curveSamples = 64
    return allEdges.flatMap { e ->
        if (e.curve is Line) {
            listOf(e.startVertex.position, e.midpoint, e.endVertex.position)
        } else {
            (0..curveSamples).map { i -> e.curve.point(e.start + (e.end - e.start) * i / curveSamples.toDouble()) }
        }
    } + pieces.flatMap { it.interiorPoints() }
}

private fun signedOut(face: Face, point: Vec3): Double =
    if (face.forward) face.surface.signedDistance(point) else -face.surface.signedDistance(point)

private fun isAnalyticCap(surface: Surface, fit: Tolerance): Boolean = when (surface) {
    is Cone, is Cylinder, is Sphere -> true
    is Torus -> surface.major > surface.minor + fit.linear * 2.0
    else -> false
}

private fun dedupePolygon(points: List<Vec2>, tol: Double): List<Vec2>? {
    val clean = mutableListOf<Vec2>()
    for (p in points) {
        if (clean.isEmpty() || clean.last().distanceTo(p) > tol) clean += p
    }
    while (clean.size > 1 && clean.first().distanceTo(clean.last()) <= tol) clean.removeAt(clean.lastIndex)
    val minVerts = 3
    val area = if (clean.size >= minVerts) signedArea2(clean) else 0.0
    return when {
        abs(area) <= tol * tol -> null
        area > 0.0 -> clean
        else -> clean.asReversed()
    }
}

private fun torusArcClearsAxis(major: Double, radius: Double, a0: Double, sweep: Double, fit: Tolerance): Boolean {
    if (major - radius > fit.linear * 2.0) return true
    val fullMargin = 0.15
    if (sweep >= TWO_PI - fullMargin) return false
    val rel = wrapped(PI - a0, 0.0, TWO_PI)
    val minCos = if (rel <= sweep) -1.0 else min(cos(a0), cos(a0 + sweep))
    return major + radius * minCos > fit.linear * 2.0
}

private fun largestComplementSpan(sortedAngles: List<Double>): Pair<Double, Double>? {
    if (sortedAngles.size < 2) return null
    var maxGap = -1.0
    var gapEnd = sortedAngles.first()
    for (i in sortedAngles.indices) {
        val next = sortedAngles[(i + 1) % sortedAngles.size]
        val gap = if (i == sortedAngles.lastIndex) (next + TWO_PI - sortedAngles[i]) else (next - sortedAngles[i])
        if (gap > maxGap) {
            maxGap = gap
            gapEnd = next
        }
    }
    return gapEnd to (TWO_PI - maxGap)
}

private fun angularSpan(points: List<Vec3>, frame: Frame, fit: Tolerance): Pair<Double, Double>? {
    val angles = points.mapNotNull { p ->
        val v = p - frame.origin
        val x = v dot frame.x
        val y = v dot frame.y
        if (x * x + y * y <= fit.linear * fit.linear) null else atan2(y, x).let { if (it < 0.0) it + TWO_PI else it }
    }.sorted()
    return largestComplementSpan(angles)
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

private fun aabbCorners(b: Aabb): List<Vec3> = listOf(
    Vec3(b.min.x, b.min.y, b.min.z),
    Vec3(b.max.x, b.min.y, b.min.z),
    Vec3(b.min.x, b.max.y, b.min.z),
    Vec3(b.max.x, b.max.y, b.min.z),
    Vec3(b.min.x, b.min.y, b.max.z),
    Vec3(b.max.x, b.min.y, b.max.z),
    Vec3(b.min.x, b.max.y, b.max.z),
    Vec3(b.max.x, b.max.y, b.max.z),
)

private fun offsetSurface(face: Face, advance: Double, fit: Tolerance): Surface? = when (val s = face.surface) {
    is Plane -> Plane(Frame(s.frame.origin + s.frame.z * advance, s.frame.x, s.frame.y))
    is Sphere -> s.copy(radius = s.radius + advance).takeIf { it.radius > fit.linear }
    is Cylinder -> s.copy(radius = s.radius + advance).takeIf { it.radius > fit.linear }
    is Cone -> offsetConeSurface(face, s, advance, fit)
    is Torus -> offsetTorusSurface(face, s, advance, fit)
    is BSplineSurface -> OffsetSurface(s, advance)
    is OffsetSurface -> (s.distance + advance).let { next -> if (abs(next) <= fit.linear) s.base else OffsetSurface(s.base, next) }
    else -> null
}

private fun offsetConeSurface(face: Face, s: Cone, advance: Double, fit: Tolerance): Cone? {
    val rise = advance * hypot(1.0, s.slope)
    val axis = s.frame.z
    val half = 0.5
    val clear = face.edges.all { e ->
        listOf(e.start, (e.start + e.end) * half, e.end).all { t ->
            s.radius + ((e.curve.point(t) - s.frame.origin) dot axis) * s.slope + rise > fit.linear
        }
    }
    return if (clear) s.copy(radius = s.radius + rise) else null
}

private fun offsetTorusSurface(face: Face, s: Torus, advance: Double, fit: Tolerance): Torus? {
    val next = s.copy(minor = s.minor + advance)
    if (next.minor <= fit.linear) return null
    val half = 0.5
    val clear = next.major - max(next.minor, s.minor) > fit.linear || (
        face.edges.isNotEmpty() && face.edges.all { e ->
            listOf(e.start, (e.start + e.end) * half, e.end).all { t ->
                val p = e.curve.point(t)
                s.frame.offAxis(p + s.normal(s.parameters(p)) * advance) > fit.linear * 2.0
            }
        }
        )
    return next.takeIf { clear }
}

private data class Capping(val faces: List<Face>, val padLowEnd: Boolean, val padHighEnd: Boolean, val padAngle: Boolean = false) {
    companion object {
        val NONE = Capping(emptyList(), padLowEnd = false, padHighEnd = false, padAngle = false)
    }
}

private data class AxialGroup(
    val pieces: List<Face>,
    val allEdges: List<Edge>,
    val samples: List<Vec3>,
    val frame: Frame,
    val zRange: Pair<Double, Double>,
)

private class AnalyticCylConeSlab(private val body: Body, private val fit: Tolerance) {
    private val trimmer = CapTrimmer(body, fit)

    fun cylinderGroupTool(
        seed: Face,
        group: List<Face>,
        allPieceSet: Set<Face>,
        distance: Double,
    ): Pair<Body, List<Pair<Face, Surface>>?>? {
        val cyl = seed.surface as Cylinder
        val axial = axialGroup(group, cyl.frame) ?: return null
        val capping = if (distance > 0.0) {
            trimmer.cappingPlanesForChain(allPieceSet, axial)?.let { Capping(it, padLowEnd = false, padHighEnd = false) }
        } else {
            Capping.NONE
        } ?: return null
        val advance = if (seed.forward) distance else -distance
        val newR = cyl.radius + advance
        val backShare = 0.25
        val back = min(abs(distance) * backShare, cyl.radius * backShare)
        val zSpan = trimmer.paddedAxialSpan(axial.zRange, capping, cyl.frame.z, max(abs(advance), back) + abs(distance))
        val tool = zSpan.takeIf { it.second - it.first > fit.linear }
            ?.let { buildCylinderGroupTool(seed, group, allPieceSet, axial, Triple(advance, back, it)) }
            ?.let { trimmer.trimByCappingFaces(it, capping.faces, seed.name.value) }
        val targets = if (newR <= fit.linear) null else group.map { it to cyl.copy(radius = newR) }
        return tool?.let { it to targets }
    }

    private fun buildCylinderGroupTool(
        seed: Face,
        group: List<Face>,
        allPieceSet: Set<Face>,
        axial: AxialGroup,
        params: Triple<Double, Double, Pair<Double, Double>>,
    ): Body? {
        val cyl = seed.surface as Cylinder
        val (advance, back, zSpan) = params
        val closedCircle = hasClosedCoaxialCircle(axial.allEdges, cyl.frame, fit)
        val span = angularSpan(axial.samples, cyl.frame, fit)
        val fullMargin = 0.15
        val fullSpan = closedCircle || (span?.second ?: 0.0) >= TWO_PI - fullMargin
        return if (fullSpan) {
            extrudedCylinderTool(seed, cyl, advance, back, zSpan)
        } else {
            revolvedCylinderSectorTool(seed, cyl, span, Triple(advance, back, zSpan)) {
                isSmoothPartialSector(body, seed, group, allPieceSet, fit)
            }
        }
    }

    /** Moves or closes a full-360° coaxial cylinder (1 or more split pieces) as a single annular or solid cylinder. */
    fun movedFullCylinder(seed: Face, pieces: List<Face>, distance: Double): Body? {
        val cyl = seed.surface as Cylinder
        val axial = if (pieces.all { sameCoincidentSurface(seed, it, fit) }) axialGroup(pieces, cyl.frame) else null
        val fullMargin = 0.15
        val fullSpan = axial != null && (
            hasClosedCoaxialCircle(axial.allEdges, cyl.frame, fit) ||
                (angularSpan(axial.samples, cyl.frame, fit)?.second ?: 0.0) >= TWO_PI - fullMargin
            )
        if (!fullSpan) return null
        val advance = if (seed.forward) distance else -distance
        val newR = cyl.radius + advance
        val backShare = 0.25
        val back = min(abs(distance) * backShare, cyl.radius * backShare)
        val targets = if (newR <= fit.linear) emptyList() else listOf(seed to cyl.copy(radius = newR))
        val primary = fullCylinderCapping(seed, axial, distance, newR <= fit.linear && distance > 0.0)?.let { capping ->
            val zSpan = trimmer.paddedAxialSpan(axial.zRange, capping, cyl.frame.z, max(abs(advance), back) + abs(distance))
            extrudedCylinderTool(seed, cyl, advance, back, zSpan)
                ?.let { trimmer.trimByCappingFaces(it, capping.faces, seed.name.value) }
                ?.let { verifyMoved(body, applyTool(body, it, distance, fit), targets, distance, fit) }
        }
        return primary ?: chamferExtendedFullCylinder(seed, cyl, axial, Triple(distance, advance, back), targets)
    }

    private fun chamferExtendedFullCylinder(
        seed: Face,
        cyl: Cylinder,
        axial: AxialGroup,
        steps: Triple<Double, Double, Double>,
        targets: List<Pair<Face, Surface>>,
    ): Body? {
        val (distance, advance, back) = steps
        if (distance >= 0.0) return null
        val extended = coaxialConeEndSpan(axial, cyl, advance) ?: return null
        return extrudedCylinderTool(seed, cyl, advance, back, extended)
            ?.let { verifyMoved(body, applyTool(body, it, distance, fit), targets, distance, fit) }
    }

    private fun coaxialConeEndSpan(axial: AxialGroup, cyl: Cylinder, advance: Double): Pair<Double, Double>? {
        val pieceSet = axial.pieces.toSet()
        val tol4 = fit.linear * 4.0
        val pad = fit.linear * 8.0
        val hits = axial.allEdges.mapNotNull { coaxialConeEndHit(it, pieceSet, cyl, advance) }
        val low = hits.filter { abs(it.first - axial.zRange.first) <= tol4 && it.second < axial.zRange.first }
            .minOfOrNull { it.second - pad } ?: axial.zRange.first
        val high = hits.filter { abs(it.first - axial.zRange.second) <= tol4 && it.second > axial.zRange.second }
            .maxOfOrNull { it.second + pad } ?: axial.zRange.second
        return (low to high).takeIf { low < axial.zRange.first || high > axial.zRange.second }
    }

    private fun coaxialConeEndHit(edge: Edge, pieceSet: Set<Face>, cyl: Cylinder, advance: Double): Pair<Double, Double>? {
        val tol4 = fit.linear * 4.0
        val circle = (edge.curve as? Circle)?.takeIf { edge.isClosed && isCoaxial(it.frame, cyl.frame, tol4) } ?: return null
        val cone = (body.facesOn(edge).firstOrNull { it !in pieceSet }?.surface as? Cone)
            ?.takeIf { abs(it.slope) > fit.angular && isCoaxial(it.frame, cyl.frame, tol4) } ?: return null
        val zEnd = (circle.frame.origin - cyl.frame.origin) dot cyl.frame.z
        val align = if ((cone.frame.z dot cyl.frame.z) > 0.0) 1.0 else -1.0
        return zEnd to (zEnd + align * advance / cone.slope)
    }

    private fun isCoaxial(a: Frame, b: Frame, tol: Double): Boolean = (a.z cross b.z).length <= fit.angular && b.offAxis(a.origin) <= tol

    private fun fullCylinderCapping(seed: Face, axial: AxialGroup, distance: Double, closingBore: Boolean): Capping? {
        if (distance <= 0.0) return Capping.NONE
        return trimmer.cappingFacesFor(axial, needEnds = true to true)
            ?: if (closingBore && !isSmoothPartialSector(body, seed, axial.pieces, axial.pieces.toSet(), fit)) {
                trimmer.closingBoreCapping(axial)
            } else {
                null
            }
    }

    /** Moves or closes a partial-sector coaxial cylinder as an exact revolved rectangular section. */
    fun movedSectorCylinder(seed: Face, pieces: List<Face>, distance: Double): Body? {
        val cyl = seed.surface as Cylinder
        val axial = (if (pieces.all { sameCoincidentSurface(seed, it, fit) }) axialGroup(pieces, cyl.frame) else null) ?: return null
        val span = angularSpan(axial.samples, cyl.frame, fit) ?: return null
        val minSweep = fit.angular * 10.0
        val fullMargin = 0.15
        val advance = if (seed.forward) distance else -distance
        val newR = cyl.radius + advance
        val closing = newR <= fit.linear
        val valid = span.second > minSweep && span.second < TWO_PI - fullMargin &&
            (!closing || !isSmoothPartialSector(body, seed, pieces, pieces.toSet(), fit))
        val targets = if (closing) emptyList() else listOf(seed to cyl.copy(radius = newR))
        return if (!valid) {
            null
        } else {
            applySectorMove(seed, axial, span, distance to advance, closing to targets)
        }
    }

    private fun applySectorMove(
        seed: Face,
        axial: AxialGroup,
        span: Pair<Double, Double>,
        steps: Pair<Double, Double>,
        meta: Pair<Boolean, List<Pair<Face, Surface>>>,
    ): Body? {
        val (distance, advance) = steps
        val (closing, targets) = meta
        val trimmed = if (!closing && distance < 0.0) {
            buildPlaneTrimmedSectorTool(seed, axial, span, distance, advance)
                ?.let { verifyMoved(body, applyTool(body, it, distance, fit), targets, distance, fit) }
        } else {
            null
        }
        return trimmed ?: buildSectorCylinderTool(seed, axial, span, distance, advance)
            ?.let { verifyMoved(body, applyTool(body, it, distance, fit), targets, distance, fit) }
            ?: if (!closing && distance < 0.0 && !seed.forward) {
                expandedConcaveSectorMove(seed, axial, span, distance to advance, targets)
            } else {
                null
            }
    }

    /**
     * Expands a concave partial-sector cylinder into its open angular gap (as a bore opening into a parallel-walled
     * slot whose side planes' half-spaces do not intersect): pads the sector into the gap where both radial ends lie in
     * empty air and checks that no artificial planar cap of the tool survives into the subtracted result.
     */
    private fun expandedConcaveSectorMove(
        seed: Face,
        axial: AxialGroup,
        span: Pair<Double, Double>,
        steps: Pair<Double, Double>,
        targets: List<Pair<Face, Surface>>,
    ): Body? {
        val (distance, advance) = steps
        val cyl = seed.surface as Cylinder
        val newR = cyl.radius + advance
        val quarter = 0.25
        val pad = min(acos(cyl.radius / newR), (TWO_PI - span.second) * quarter)
        val useStart = span.first - pad
        val useSweep = span.second + pad * 2.0
        val midZ = (axial.zRange.first + axial.zRange.second) * 0.5
        val inAir = pad > fit.angular && listOf(useStart, useStart + useSweep).all { angle ->
            val radial = cyl.frame.x * cos(angle) + cyl.frame.y * sin(angle)
            body.locate(cyl.frame.origin + cyl.frame.z * midZ + radial * newR, fit) == Containment.OUTSIDE
        }
        val back = min(abs(distance) * quarter, cyl.radius * quarter)
        val axialPad = max(abs(advance), back) + abs(distance)
        val midAngle = span.first + span.second * 0.5
        val midRadial = cyl.frame.x * cos(midAngle) + cyl.frame.y * sin(midAngle)
        val padLow = body.locate(cyl.frame.origin + cyl.frame.z * (axial.zRange.first - axialPad) + midRadial * newR, fit) ==
            Containment.OUTSIDE
        val padHigh = body.locate(cyl.frame.origin + cyl.frame.z * (axial.zRange.second + axialPad) + midRadial * newR, fit) ==
            Containment.OUTSIDE
        val zSpan = (axial.zRange.first - if (padLow) axialPad else 0.0) to (axial.zRange.second + if (padHigh) axialPad else 0.0)
        return if (inAir) {
            revolvedCylinderSectorTool(seed, cyl, useStart to useSweep, Triple(advance, back, zSpan)) { false }
                ?.let { tool ->
                    applyTool(body, tool, distance, fit)
                        ?.takeIf { applied -> tool.faces.all { f -> f.surface !is Plane || applied.facesAnswering(f.name).isEmpty() } }
                        ?.let { verifyMoved(body, it, targets, distance, fit) }
                }
        } else {
            null
        }
    }

    /**
     * Pushes a convex 180° cylindrical slot end inward past its radius by translating the semicircular end along its
     * two parallel tangent walls, subtracting the swept crescent between its original and shifted positions.
     */
    fun movedSlotCylinder(seed: Face, pieces: List<Face>, distance: Double): Body? {
        val cyl = seed.surface as Cylinder
        val inwardConvex = pieces.size == 1 && seed.forward && distance < 0.0
        val geometry = if (inwardConvex && cyl.radius + distance <= fit.linear) slotEndGeometry(seed, cyl) else null
        val (radial, zRange) = geometry ?: return null
        val uDir = (radial cross cyl.frame.z).normalized()
        val r = cyl.radius
        val depth = -distance
        val half = 0.5
        val pad = r * half + fit.linear * 10.0
        val center = Vec2(0.0, -depth)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(-r, -depth),
                listOf(
                    Segment.ArcTo(Vec2(0.0, r - depth), center, false),
                    Segment.ArcTo(Vec2(r, -depth), center, false),
                    Segment.LineTo(Vec2(r, r + pad)),
                    Segment.LineTo(Vec2(-r, r + pad)),
                    Segment.LineTo(Vec2(-r, -depth)),
                ),
            ),
        )
        val frame = Frame(cyl.frame.origin + cyl.frame.z * (zRange.first - pad), uDir, radial)
        val height = (zRange.second - zRange.first) + pad * 2.0
        val landing = cyl.copy(frame = cyl.frame.copy(origin = cyl.frame.origin + radial * distance))
        return Solids.extrude(profile, frame, height, "${seed.name.value}~slot", fit).orNull()
            ?.let { verifyMoved(body, applyTool(body, it, distance, fit), listOf(seed to landing), distance, fit) }
    }

    private fun slotEndGeometry(seed: Face, cyl: Cylinder): Pair<Vec3, Pair<Double, Double>>? {
        val lineEdges = seed.edges.filter { it.curve is Line }
        val endEdges = seed.edges.filterNot { it.curve is Line }
        val walls = lineEdges.mapNotNull { e ->
            body.facesOn(e).singleOrNull { it !== seed && it.surface is Plane && smoothAlong(e, seed, it, fit) }
        }.distinct()
        val normals = if (walls.size == 2 && endEdges.isNotEmpty()) {
            walls.map { w -> (w.surface as Plane).frame.z.let { if (w.forward) it else -it } }
        } else {
            return null
        }
        val parallelWalls = (normals[0] dot normals[1]) <= -1.0 + fit.angular &&
            normals.all { abs(it dot cyl.frame.z) <= fit.angular }
        val axial = if (parallelWalls) axialGroup(listOf(seed), cyl.frame) else null
        val flatEnds = axial != null && endEdges.all { isFlatSlotEnd(it, cyl, axial.zRange) }
        val midRaw = if (flatEnds) endEdges.first().midpoint - cyl.frame.origin else return null
        val radial = (midRaw - cyl.frame.z * (midRaw dot cyl.frame.z)).takeIf { it.length > fit.linear }?.normalized()
        return radial?.takeIf { abs(it dot normals[0]) <= fit.angular }?.let { it to axial.zRange }
    }

    private fun isFlatSlotEnd(edge: Edge, cyl: Cylinder, zRange: Pair<Double, Double>): Boolean {
        val c = edge.curve as? Circle ?: return false
        val tol4 = fit.linear * 4.0
        val z = (c.frame.origin - cyl.frame.origin) dot cyl.frame.z
        val coaxial = (c.frame.z cross cyl.frame.z).length <= fit.angular && cyl.frame.offAxis(c.frame.origin) <= tol4
        return coaxial && (abs(z - zRange.first) <= tol4 || abs(z - zRange.second) <= tol4)
    }

    private fun buildPlaneTrimmedSectorTool(
        seed: Face,
        axial: AxialGroup,
        angSpan: Pair<Double, Double>,
        distance: Double,
        advance: Double,
    ): Body? {
        val cyl = seed.surface as Cylinder
        val (planes, padStart, padEnd) = trimmer.sectorPlaneSideCaps(axial.pieces.toSet(), axial, cyl, angSpan)
        val fullMargin = 0.15
        val maxPad = 0.25
        val endsCount = (if (padStart) 1 else 0) + (if (padEnd) 1 else 0)
        val pad = if (planes.isEmpty() || endsCount == 0) {
            0.0
        } else {
            min(maxPad, (TWO_PI - fullMargin - angSpan.second) / (endsCount * 2.0)).coerceAtLeast(0.0)
        }
        if (pad <= fit.angular) return null
        val useStart = angSpan.first - if (padStart) pad else 0.0
        val useSweep = angSpan.second + pad * endsCount
        val backShare = 0.25
        val back = min(abs(distance) * backShare, cyl.radius * backShare)
        val zSpan = trimmer.paddedAxialSpan(axial.zRange, Capping.NONE, cyl.frame.z, max(abs(advance), back) + abs(distance))
        val raw = revolvedCylinderSectorTool(seed, cyl, useStart to useSweep, Triple(advance, back, zSpan)) { false } ?: return null
        return planes.foldIndexed(raw as Body?) { index, acc, cap ->
            acc?.let { trimmer.trimByPlaneHalfSpace(it, cap.first, cap.second, "${seed.name.value}~pside$index") }
                ?.takeIf { !it.isEmpty }
        }
    }

    private fun buildSectorCylinderTool(
        seed: Face,
        axial: AxialGroup,
        angSpan: Pair<Double, Double>,
        distance: Double,
        advance: Double,
    ): Body? {
        val cyl = seed.surface as Cylinder
        val pieceSet = axial.pieces.toSet()
        val closing = cyl.radius + advance <= fit.linear
        val closingSides = if (closing && distance > 0.0) trimmer.sectorClosingSideCaps(pieceSet, axial, cyl) else emptyList()
        val bossFillet = if (closingSides.size == 1 && closingSides.first().surface is Cylinder) {
            trimmer.coaxialBossFillet(pieceSet, axial.allEdges, closingSides.first())
        } else {
            null
        }
        val capping = if (distance > 0.0) {
            trimmer.cappingFacesFor(axial, true to true, setOfNotNull(bossFillet?.first))
        } else {
            Capping.NONE
        } ?: return null
        val backShare = 0.25
        val back = min(abs(distance) * backShare, cyl.radius * backShare)
        val zSpan = sectorAxialSpan(axial.zRange, capping, cyl, Triple(advance, back, distance), bossFillet)
        val (useStart, useSweep) = paddedSectorAngles(angSpan, capping.padAngle || closingSides.isNotEmpty())
        return revolvedCylinderSectorTool(seed, cyl, useStart to useSweep, Triple(advance, back, zSpan)) { false }
            ?.let { trimmer.trimByCappingFaces(it, capping.faces, seed.name.value) }
            ?.let { finishSectorBossTrim(it, seed, closingSides, bossFillet) }
    }

    private fun sectorAxialSpan(
        zRange: Pair<Double, Double>,
        capping: Capping,
        cyl: Cylinder,
        steps: Triple<Double, Double, Double>,
        bossFillet: Pair<Face, Boolean>?,
    ): Pair<Double, Double> {
        val (advance, back, distance) = steps
        var (zLow, zHigh) = trimmer.paddedAxialSpan(zRange, capping, cyl.frame.z, max(abs(advance), back) + abs(distance))
        if (bossFillet != null) {
            val pad = max(abs(advance), back)
            val torusOrigin = (bossFillet.first.surface as Torus).frame.origin
            val midZ = (zRange.first + zRange.second) * 0.5
            if (((torusOrigin - cyl.frame.origin) dot cyl.frame.z) < midZ) {
                zLow = min(zLow, zRange.first - pad)
            } else {
                zHigh = max(zHigh, zRange.second + pad)
            }
        }
        return zLow to zHigh
    }

    private fun finishSectorBossTrim(trimmed: Body, seed: Face, closingSides: List<Face>, bossFillet: Pair<Face, Boolean>?): Body? = when {
        bossFillet != null -> trimmer.bossCapSolid(
            closingSides.first(),
            bossFillet.first,
            bossFillet.second,
            trimmed.bounds,
            "${seed.name.value}~bcap",
        )
            ?.let { Booleans.intersect(trimmed, it, fit).orNull() }
            ?.takeIf { !it.isEmpty }
        closingSides.isNotEmpty() -> trimmer.trimByCappingFaces(trimmed, closingSides, "${seed.name.value}~side")
        else -> trimmed
    }

    /** Moves or closes a full-360° or partial-sector coaxial cone as an exact revolved section. */
    fun movedCone(seed: Face, pieces: List<Face>, distance: Double): Body? {
        val cone = seed.surface as Cone
        val axial = (if (pieces.all { sameCoincidentSurface(seed, it, fit) }) axialGroup(pieces, cone.frame) else null) ?: return null
        val (zMin, zMax) = axial.zRange
        val rMin0 = cone.radius + zMin * cone.slope
        val rMax0 = cone.radius + zMax * cone.slope
        val capping = when {
            max(rMin0, rMax0) <= fit.linear -> null
            distance > 0.0 -> trimmer.cappingFacesFor(axial, (rMin0 > fit.linear) to (rMax0 > fit.linear))
            else -> Capping.NONE
        } ?: return null
        return revolveConeMove(seed, cone, axial, capping, distance)
    }

    private fun revolveConeMove(seed: Face, cone: Cone, axial: AxialGroup, capping: Capping, distance: Double): Body? {
        val advance = if (seed.forward) distance else -distance
        val rise = advance * hypot(1.0, cone.slope)
        val span = coneAngleSpan(axial, cone) ?: return null
        val (zLow, zHigh, poly) = coneSection(cone, axial.zRange, capping, distance, rise) ?: return null
        val tool = revolveConeTool(seed, cone, span, capping, poly)
        val collapsed = (cone.radius + zLow * cone.slope + rise) <= fit.linear && (cone.radius + zHigh * cone.slope + rise) <= fit.linear
        val targets = if (collapsed) emptyList() else listOf(seed to cone.copy(radius = cone.radius + rise))
        return tool?.let { verifyMoved(body, applyTool(body, it, distance, fit), targets, distance, fit) }
    }

    private fun coneAngleSpan(axial: AxialGroup, cone: Cone): Pair<Double, Double>? {
        val fullMargin = 0.15
        val minSweep = fit.angular * 5.0
        val span = if (hasClosedCoaxialCircle(axial.allEdges, cone.frame, fit)) {
            0.0 to TWO_PI
        } else {
            angularSpan(axial.samples, cone.frame, fit)?.let { if (it.second >= TWO_PI - fullMargin) 0.0 to TWO_PI else it }
        }
        return span?.takeIf { it.second > minSweep }
    }

    private fun coneSection(
        cone: Cone,
        zRange: Pair<Double, Double>,
        capping: Capping,
        distance: Double,
        rise: Double,
    ): Triple<Double, Double, List<Vec2>>? {
        val (zMin, zMax) = zRange
        val rMin0 = cone.radius + zMin * cone.slope
        val rMax0 = cone.radius + zMax * cone.slope
        val refR = if (min(rMin0, rMax0) > fit.linear) min(rMin0, rMax0) else max(rMin0, rMax0)
        val backShare = 0.25
        val back = min(abs(rise) * backShare, refR * backShare)
        var (zLow, zHigh) = trimmer.paddedAxialSpan(zRange, capping, cone.frame.z, max(abs(rise), back) + abs(distance))
        if (abs(cone.slope) > fit.angular) {
            val zApexOrig = -cone.radius / cone.slope
            if (cone.slope > 0.0) zLow = max(zLow, min(zMin, zApexOrig))
            if (cone.slope < 0.0) zHigh = min(zHigh, max(zMax, zApexOrig))
        }
        val poly = if (zHigh - zLow > fit.linear) conePolygon(cone, zLow to zHigh, rise, back) else null
        return poly?.let { Triple(zLow, zHigh, it) }
    }

    private fun revolveConeTool(seed: Face, cone: Cone, span: Pair<Double, Double>, capping: Capping, poly: List<Vec2>): Body? {
        val fullMargin = 0.15
        val (useStart, useSweep) = paddedSectorAngles(span, capping.padAngle && span.second < TWO_PI - fullMargin)
        val startX = cone.frame.x * cos(useStart) + cone.frame.y * sin(useStart)
        val revFrame = Frame(cone.frame.origin, startX, cone.frame.z)
        val rawTool = Solids.revolve(
            Profile.polygon(poly),
            revFrame,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            useSweep,
            "${seed.name.value}~cone",
            fit,
        ).orNull() ?: return null
        return trimmer.trimByCappingFaces(rawTool, capping.faces, seed.name.value)
    }

    private fun conePolygon(cone: Cone, zSpan: Pair<Double, Double>, rise: Double, back: Double): List<Vec2>? {
        val (zLow, zHigh) = zSpan
        val r0 = cone.radius + zLow * cone.slope
        val r1 = cone.radius + zHigh * cone.slope
        val new0 = r0 + rise
        val new1 = r1 + rise
        val raw = when {
            new0 <= fit.linear && new1 <= fit.linear ->
                listOf(Vec2(0.0, zLow), Vec2(max(0.0, r0) + back, zLow), Vec2(max(0.0, r1) + back, zHigh), Vec2(0.0, zHigh))
            rise < 0.0 -> inwardConePolygon(cone, zSpan, r0 to r1, rise, back)
            else -> outwardConePolygon(cone, zSpan, r0 to r1, rise, back)
        } ?: return null
        return dedupePolygon(raw, fit.linear)
    }

    private fun inwardConePolygon(
        cone: Cone,
        zSpan: Pair<Double, Double>,
        rs: Pair<Double, Double>,
        rise: Double,
        back: Double,
    ): List<Vec2>? {
        val (zLow, zHigh) = zSpan
        val (r0, r1) = rs
        val new0 = r0 + rise
        val new1 = r1 + rise
        val b0 = max(0.0, r0) + back
        val b1 = max(0.0, r1) + back
        return when {
            new0 <= fit.linear -> coneApex(cone, rise, zSpan)?.let { zApex ->
                listOf(Vec2(0.0, zLow), Vec2(b0, zLow), Vec2(b1, zHigh), Vec2(new1, zHigh), Vec2(0.0, zApex))
            }
            new1 <= fit.linear -> coneApex(cone, rise, zSpan)?.let { zApex ->
                listOf(Vec2(new0, zLow), Vec2(b0, zLow), Vec2(b1, zHigh), Vec2(0.0, zHigh), Vec2(0.0, zApex))
            }
            else -> listOf(Vec2(new0, zLow), Vec2(b0, zLow), Vec2(b1, zHigh), Vec2(new1, zHigh))
        }
    }

    private fun outwardConePolygon(
        cone: Cone,
        zSpan: Pair<Double, Double>,
        rs: Pair<Double, Double>,
        rise: Double,
        back: Double,
    ): List<Vec2>? {
        val (zLow, zHigh) = zSpan
        val (r0, r1) = rs
        val rawB0 = r0 - back
        val rawB1 = r1 - back
        val c0 = max(0.0, r0 + rise)
        val c1 = max(0.0, r1 + rise)
        return when {
            rawB0 <= fit.linear && rawB1 <= fit.linear -> listOf(Vec2(0.0, zLow), Vec2(c0, zLow), Vec2(c1, zHigh), Vec2(0.0, zHigh))
            rawB0 <= fit.linear -> coneApex(cone, -back, zSpan)?.let { zApex ->
                listOf(Vec2(0.0, zLow), Vec2(c0, zLow), Vec2(c1, zHigh), Vec2(rawB1, zHigh), Vec2(0.0, zApex))
            }
            rawB1 <= fit.linear -> coneApex(cone, -back, zSpan)?.let { zApex ->
                listOf(Vec2(rawB0, zLow), Vec2(c0, zLow), Vec2(c1, zHigh), Vec2(0.0, zHigh), Vec2(0.0, zApex))
            }
            else -> listOf(Vec2(rawB0, zLow), Vec2(c0, zLow), Vec2(c1, zHigh), Vec2(rawB1, zHigh))
        }
    }

    private fun coneApex(cone: Cone, shift: Double, zSpan: Pair<Double, Double>): Double? =
        if (abs(cone.slope) <= fit.angular) null else (-(cone.radius + shift) / cone.slope).coerceIn(zSpan.first, zSpan.second)

    private fun extrudedCylinderTool(seed: Face, cyl: Cylinder, advance: Double, back: Double, zSpan: Pair<Double, Double>): Body? {
        val height = zSpan.second - zSpan.first
        if (height <= fit.linear) return null
        val frame = Frame(cyl.frame.origin + cyl.frame.z * zSpan.first, cyl.frame.x, cyl.frame.y)
        val newR = cyl.radius + advance
        if (newR <= fit.linear) {
            return Solids.extrude(Profile.circle(cyl.radius + back), frame, height, "${seed.name.value}~close", fit).orNull()
        }
        val rBase = if (advance > 0.0) max(fit.linear * 2.0, cyl.radius - back) else cyl.radius + back
        val rOut = max(rBase, newR)
        val rIn = min(rBase, newR)
        val profile = Profile(ProfileLoop.Round(Vec2(0.0, 0.0), rOut, true), listOf(ProfileLoop.Round(Vec2(0.0, 0.0), rIn, false)))
        return if (rOut - rIn <= fit.linear) null else Solids.extrude(profile, frame, height, "${seed.name.value}~tube", fit).orNull()
    }

    private fun revolvedCylinderSectorTool(
        seed: Face,
        cyl: Cylinder,
        span: Pair<Double, Double>?,
        params: Triple<Double, Double, Pair<Double, Double>>,
        smoothPartial: () -> Boolean,
    ): Body? {
        val (startAngle, sweep) = span ?: return null
        val (advance, back, zSpan) = params
        val (zLow, zHigh) = zSpan
        val minSweep = fit.angular * 10.0
        val newR = cyl.radius + advance
        val poly = when {
            sweep <= minSweep || zHigh - zLow <= fit.linear -> null
            newR <= fit.linear -> if (smoothPartial()) {
                null
            } else {
                val rOut = cyl.radius + back
                listOf(Vec2(0.0, zLow), Vec2(rOut, zLow), Vec2(rOut, zHigh), Vec2(0.0, zHigh))
            }
            else -> {
                val rBase = if (advance > 0.0) max(fit.linear * 2.0, cyl.radius - back) else cyl.radius + back
                val rOut = max(rBase, newR)
                val rIn = min(rBase, newR)
                if (rOut - rIn <= fit.linear) null else listOf(Vec2(rIn, zLow), Vec2(rOut, zLow), Vec2(rOut, zHigh), Vec2(rIn, zHigh))
            }
        } ?: return null
        val startX = cyl.frame.x * cos(startAngle) + cyl.frame.y * sin(startAngle)
        val revFrame = Frame(cyl.frame.origin, startX, cyl.frame.z)
        return Solids.revolve(Profile.polygon(poly), revFrame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), sweep, "${seed.name.value}~csec", fit)
            .orNull()
    }

    private fun axialGroup(pieces: List<Face>, frame: Frame): AxialGroup? {
        val allEdges = pieces.flatMap { it.edges }
        if (allEdges.isEmpty()) return null
        val samples = sampledPoints(pieces, allEdges)
        val zMin = samples.minOf { (it - frame.origin) dot frame.z }
        val zMax = samples.maxOf { (it - frame.origin) dot frame.z }
        return AxialGroup(pieces, allEdges, samples, frame, zMin to zMax).takeIf { zMax - zMin > fit.linear }
    }

    private fun paddedSectorAngles(span: Pair<Double, Double>, needPad: Boolean): Pair<Double, Double> {
        val fullMargin = 0.15
        val maxPad = 0.25
        val pad = if (needPad) min(maxPad, (TWO_PI - fullMargin - span.second) * maxPad).coerceAtLeast(0.0) else 0.0
        return (span.first - pad) to (span.second + pad * 2.0)
    }
}

private fun hasClosedCoaxialCircle(allEdges: List<Edge>, frame: Frame, fit: Tolerance): Boolean = allEdges.any { e ->
    val c = e.curve as? Circle ?: return@any false
    e.isClosed && (c.frame.z cross frame.z).length <= fit.angular && frame.offAxis(c.frame.origin) <= fit.linear
}

private class AnalyticTorusSphereSlab(private val body: Body, private val fit: Tolerance) {
    private data class TorusAngles(val startTheta: Double, val sweepTheta: Double, val phiStart: Double, val phiSweep: Double)

    private data class SphereAngles(
        val axisFrame: Frame,
        val latMin: Double,
        val latMax: Double,
        val startLon: Double,
        val sweepLon: Double,
    )

    fun torusGroupTool(
        seed: Face,
        group: List<Face>,
        distance: Double,
        smoothPartial: () -> Boolean,
    ): Pair<Body, List<Pair<Face, Surface>>?>? {
        val torus = seed.surface as Torus
        val advance = if (seed.forward) distance else -distance
        val newMinor = torus.minor + advance
        val angles = torusAngles(torus, group) ?: return null
        val tool = torusProfile(torus, advance, newMinor, angles, smoothPartial)?.let { profile ->
            val startX = torus.frame.x * cos(angles.startTheta) + torus.frame.y * sin(angles.startTheta)
            val revFrame = Frame(torus.frame.origin, startX, torus.frame.z)
            Solids.revolve(profile, revFrame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), angles.sweepTheta, "${seed.name.value}~torus", fit)
                .orNull()
        }
        val targets = if (newMinor <= fit.linear) null else group.map { it to torus.copy(minor = newMinor) }
        return tool?.let { it to targets }
    }

    /** Moves or closes a full-360° or partial-sector coaxial torus as an exact revolved meridian section. */
    fun movedTorus(seed: Face, pieces: List<Face>, distance: Double): Body? {
        if (!pieces.all { sameCoincidentSurface(seed, it, fit) }) return null
        val built = torusGroupTool(seed, pieces, distance) { isSmoothPartialSector(body, seed, pieces, pieces.toSet(), fit) } ?: return null
        val targets = built.second?.let { listOf(seed to it.first().second) } ?: emptyList()
        return verifyMoved(body, applyTool(body, built.first, distance, fit), targets, distance, fit)
    }

    private fun torusAngles(torus: Torus, group: List<Face>): TorusAngles? {
        val allEdges = group.flatMap { it.edges }
        if (allEdges.isEmpty()) return TorusAngles(0.0, TWO_PI, 0.0, TWO_PI)
        val samples = sampledPoints(group, allEdges)
        val fullMargin = 0.15
        val theta = if (samples.size < 2) {
            null
        } else if (hasClosedCoaxialCircle(allEdges, torus.frame, fit)) {
            0.0 to TWO_PI
        } else {
            angularSpan(samples, torus.frame, fit)?.let { if (it.second >= TWO_PI - fullMargin) 0.0 to TWO_PI else it }
        }
        val phi = theta?.let { torusPhiSpan(torus, allEdges, samples) }
        val minSweep = fit.angular * 5.0
        val validTheta = theta != null && theta.second > minSweep
        val validPhi = phi != null && phi.second > minSweep
        return if (validTheta && validPhi) TorusAngles(theta.first, theta.second, phi.first, phi.second) else null
    }

    private fun torusPhiSpan(torus: Torus, allEdges: List<Edge>, samples: List<Vec3>): Pair<Double, Double>? {
        val axis = torus.frame.z
        val origin = torus.frame.origin
        val closedMeridian = allEdges.any { e ->
            val c = e.curve as? Circle ?: return@any false
            e.isClosed && abs(c.radius - torus.minor) <= fit.linear && abs(c.frame.z dot axis) <= fit.angular
        }
        if (closedMeridian) return 0.0 to TWO_PI
        val phis = samples.map { p ->
            val v = p - origin
            val z = v dot axis
            atan2(z, (v - axis * z).length - torus.major).let { if (it < 0.0) it + TWO_PI else it }
        }.sorted()
        return largestComplementSpan(phis)
    }

    private fun torusProfile(
        torus: Torus,
        advance: Double,
        newMinor: Double,
        angles: TorusAngles,
        smoothPartial: () -> Boolean,
    ): Profile? {
        val backShare = 0.25
        val back = min(abs(advance) * backShare, torus.minor * backShare)
        val fullMargin = 0.15
        val fullPhi = angles.phiSweep >= TWO_PI - fullMargin
        return if (newMinor <= fit.linear) {
            closingTorusProfile(torus, torus.minor + back, angles, fullPhi, smoothPartial)
        } else {
            annularTorusProfile(torus, advance, newMinor, back, angles to fullPhi)
        }
    }

    private fun closingTorusProfile(
        torus: Torus,
        rOut: Double,
        angles: TorusAngles,
        fullPhi: Boolean,
        smoothPartial: () -> Boolean,
    ): Profile? {
        val center = Vec2(torus.major, 0.0)
        if (fullPhi) return Profile(ProfileLoop.Round(center, rOut, true)).takeIf { torus.major - rOut > fit.linear * 2.0 }
        val blocked = smoothPartial() || torus.major <= fit.linear * 2.0 ||
            !torusArcClearsAxis(torus.major, rOut, angles.phiStart, angles.phiSweep, fit)
        if (blocked) return null
        val a0 = angles.phiStart
        val aMid = a0 + angles.phiSweep * 0.5
        val a1 = a0 + angles.phiSweep
        fun pt(a: Double) = Vec2(center.x + rOut * cos(a), center.y + rOut * sin(a))
        return Profile(
            ProfileLoop.Path(
                center,
                listOf(
                    Segment.LineTo(pt(a0)),
                    Segment.ArcTo(pt(aMid), center, true),
                    Segment.ArcTo(pt(a1), center, true),
                    Segment.LineTo(center),
                ),
            ),
        )
    }

    private fun annularTorusProfile(
        torus: Torus,
        advance: Double,
        newMinor: Double,
        back: Double,
        phiInfo: Pair<TorusAngles, Boolean>,
    ): Profile? {
        val (angles, fullPhi) = phiInfo
        val rBase = if (advance > 0.0) max(fit.linear * 2.0, torus.minor - back) else torus.minor + back
        val rOut = max(rBase, newMinor)
        val rIn = min(rBase, newMinor)
        val center = Vec2(torus.major, 0.0)
        if (rOut - rIn <= fit.linear) return null
        if (fullPhi) {
            val fullProfile = Profile(ProfileLoop.Round(center, rOut, true), listOf(ProfileLoop.Round(center, rIn, false)))
            return fullProfile.takeIf { torus.major - rOut > fit.linear * 2.0 }
        }
        val clears = torusArcClearsAxis(torus.major, rOut, angles.phiStart, angles.phiSweep, fit) &&
            torusArcClearsAxis(torus.major, rIn, angles.phiStart, angles.phiSweep, fit)
        val a0 = angles.phiStart
        val aMid = a0 + angles.phiSweep * 0.5
        val a1 = a0 + angles.phiSweep
        fun pt(r: Double, a: Double) = Vec2(center.x + r * cos(a), center.y + r * sin(a))
        val path = ProfileLoop.Path(
            pt(rIn, a0),
            listOf(
                Segment.LineTo(pt(rOut, a0)),
                Segment.ArcTo(pt(rOut, aMid), center, true),
                Segment.ArcTo(pt(rOut, a1), center, true),
                Segment.LineTo(pt(rIn, a1)),
                Segment.ArcTo(pt(rIn, aMid), center, false),
                Segment.ArcTo(pt(rIn, a0), center, false),
            ),
        )
        return if (clears) Profile(path) else null
    }

    /** Moves or closes a full or partial concentric sphere as an exact revolved spherical shell or sector. */
    fun movedSphere(seed: Face, pieces: List<Face>, distance: Double): Body? {
        val sphere = seed.surface as Sphere
        val advance = if (seed.forward) distance else -distance
        val newR = sphere.radius + advance
        val same = pieces.all { sameCoincidentSurface(seed, it, fit) }
        val angles = (if (same) sphereAngles(sphere, pieces, distance, newR) else null) ?: return null
        val tool = buildSphereProfile(seed, pieces, sphere, Triple(advance, newR, distance), angles)?.let { profile ->
            val startX = angles.axisFrame.x * cos(angles.startLon) + angles.axisFrame.y * sin(angles.startLon)
            val revFrame = Frame(sphere.frame.origin, startX, angles.axisFrame.z)
            val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
            Solids.revolve(profile, revFrame, revAxis, angles.sweepLon, "${seed.name.value}~sph", fit).orNull()
        } ?: return null
        val targets = if (newR <= fit.linear) emptyList() else listOf(seed to sphere.copy(radius = newR))
        return verifyMoved(body, applyTool(body, tool, distance, fit), targets, distance, fit)
    }

    private fun sphereAngles(sphere: Sphere, pieces: List<Face>, distance: Double, newR: Double): SphereAngles? {
        val allEdges = pieces.flatMap { it.edges }
        if (allEdges.isEmpty()) return SphereAngles(sphere.frame, -PI / 2.0, PI / 2.0, 0.0, TWO_PI)
        val origin = sphere.frame.origin
        val closedCircles = allEdges.filter { it.isClosed }.mapNotNull { it.curve as? Circle }
            .filter { it.frame.offAxis(origin) <= fit.linear }
        val axisFrame = if (closedCircles.isNotEmpty() &&
            closedCircles.all { (it.frame.z cross closedCircles.first().frame.z).length <= fit.angular }
        ) {
            Frame.fromZ(origin, closedCircles.first().frame.z)
        } else {
            sphere.frame
        }
        val samples = sampledPoints(pieces, allEdges)
        if (samples.isEmpty()) return null
        return computeSphereAngles(sphere, pieces, allEdges, axisFrame, Triple(samples, closedCircles, distance > 0.0 && newR > fit.linear))
    }

    private fun computeSphereAngles(
        sphere: Sphere,
        pieces: List<Face>,
        allEdges: List<Edge>,
        axisFrame: Frame,
        extra: Triple<List<Vec3>, List<Circle>, Boolean>,
    ): SphereAngles? {
        val (samples, closedCircles, requireAligned) = extra
        val origin = sphere.frame.origin
        val revAxis = axisFrame.z
        val northInside = pieces.any { it.locate(origin + revAxis * sphere.radius, fit) == Containment.INSIDE }
        val southInside = pieces.any { it.locate(origin - revAxis * sphere.radius, fit) == Containment.INSIDE }
        val lats = samples.map { p ->
            val v = p - origin
            val z = v dot revAxis
            atan2(z, (v - revAxis * z).length)
        }
        val latMin = if (southInside) -PI / 2.0 else lats.min()
        val latMax = if (northInside) PI / 2.0 else lats.max()
        val fullMargin = 0.15
        val fullLon = northInside || southInside || closedCircles.any { (it.frame.z cross revAxis).length <= fit.angular }
        val lonSpan = if (fullLon) {
            0.0 to TWO_PI
        } else {
            angularSpan(samples, axisFrame, fit)?.let { if (it.second >= TWO_PI - fullMargin) 0.0 to TWO_PI else it }
        }
        val minSweep = fit.angular * 5.0
        val ok = lonSpan != null && latMax - latMin > minSweep && lonSpan.second > minSweep &&
            (!requireAligned || edgesAlignedToSphereAxis(allEdges, origin, revAxis))
        return if (ok) SphereAngles(axisFrame, latMin, latMax, lonSpan.first, lonSpan.second) else null
    }

    private fun edgesAlignedToSphereAxis(allEdges: List<Edge>, origin: Vec3, revAxis: Vec3): Boolean = allEdges.all { e ->
        val c = e.curve as? Circle ?: return@all false
        val latCircle = (c.frame.z cross revAxis).length <= fit.angular && c.frame.offAxis(origin) <= fit.linear
        val lonCircle = c.frame.origin.distanceTo(origin) <= fit.linear && abs(c.frame.z dot revAxis) <= fit.angular
        latCircle || lonCircle
    }

    private fun buildSphereProfile(
        seed: Face,
        pieces: List<Face>,
        sphere: Sphere,
        steps: Triple<Double, Double, Double>,
        angles: SphereAngles,
    ): Profile? {
        val (advance, newR, distance) = steps
        val backShare = 0.25
        val back = min(abs(distance) * backShare, sphere.radius * backShare)
        if (newR <= fit.linear) {
            val halfPi = PI / 2.0
            val rOut = sphere.radius + back
            val a0 = if (angles.latMin < 0.0 && rOut * cos(angles.latMin) <= fit.linear * 2.0) -halfPi else angles.latMin
            val a1 = if (angles.latMax > 0.0 && rOut * cos(angles.latMax) <= fit.linear * 2.0) halfPi else angles.latMax
            val fullSphere = a0 <= -halfPi && a1 >= halfPi && angles.sweepLon >= TWO_PI - fit.angular
            if (!fullSphere && isSmoothPartialSector(body, seed, pieces, pieces.toSet(), fit)) return null
            return sphereProfile(0.0, rOut, angles.latMin, angles.latMax)
        }
        val rBase = if (advance > 0.0) max(fit.linear * 2.0, sphere.radius - back) else sphere.radius + back
        val rOut = max(rBase, newR)
        val rIn = min(rBase, newR)
        return if (rOut - rIn <= fit.linear) null else sphereProfile(rIn, rOut, angles.latMin, angles.latMax)
    }

    private fun sphereProfile(rIn: Double, rOut: Double, latMin: Double, latMax: Double): Profile? {
        val halfPi = PI / 2.0
        val a0 = if (latMin < 0.0 && rOut * cos(latMin) <= fit.linear * 2.0) -halfPi else latMin
        val a1 = if (latMax > 0.0 && rOut * cos(latMax) <= fit.linear * 2.0) halfPi else latMax
        val minSweep = fit.angular * 5.0
        if (a1 - a0 <= minSweep || rOut <= fit.linear) return null
        val o = Vec2(0.0, 0.0)
        fun pt(r: Double, a: Double): Vec2 = when {
            a <= -halfPi -> Vec2(0.0, -r)
            a >= halfPi -> Vec2(0.0, r)
            else -> Vec2(r * cos(a), r * sin(a))
        }
        return if (rIn <= fit.linear) {
            val p0 = pt(rOut, a0)
            val p1 = pt(rOut, a1)
            if (a0 <= -halfPi && a1 >= halfPi) {
                Profile(ProfileLoop.Path(p0, listOf(Segment.ArcTo(p1, o, true), Segment.LineTo(p0))))
            } else {
                Profile(ProfileLoop.Path(o, listOf(Segment.LineTo(p0), Segment.ArcTo(p1, o, true), Segment.LineTo(o))))
            }
        } else {
            val pIn0 = pt(rIn, a0)
            Profile(
                ProfileLoop.Path(
                    pIn0,
                    listOf(
                        Segment.LineTo(pt(rOut, a0)),
                        Segment.ArcTo(pt(rOut, a1), o, true),
                        Segment.LineTo(pt(rIn, a1)),
                        Segment.ArcTo(pIn0, o, false),
                    ),
                ),
            )
        }
    }
}

private class CapTrimmer(private val body: Body, private val fit: Tolerance) {
    private class CapState {
        var hasMin = false
        var hasMax = false
        var hasFlatMin = false
        var hasFlatMax = false
        var padLow = false
        var padHigh = false
        var padAngle = false
        val caps = LinkedHashSet<Face>()
    }

    fun cappingPlanesForChain(allPieceSet: Set<Face>, axial: AxialGroup): List<Face>? {
        val extEndEdges = axial.allEdges.filter { e -> body.facesOn(e).any { it !in allPieceSet } }.filterNot { it.curve is Line }
        val slanted = LinkedHashSet<Face>()
        val tol4 = fit.linear * 4.0
        val minDot = 0.1
        for (edge in extEndEdges) {
            val edgePts = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
            val zs = edgePts.map { (it - axial.frame.origin) dot axial.frame.z }
            val onEnd = zs.all { abs(it - axial.zRange.first) <= tol4 } || zs.all { abs(it - axial.zRange.second) <= tol4 }
            if (onEnd) continue
            val adj = body.facesOn(edge).firstOrNull { it !in allPieceSet }
            val plane = adj?.surface as? Plane ?: return null
            val n = if (adj.forward) plane.frame.z else -plane.frame.z
            if (abs(n dot axial.frame.z) <= minDot || axial.samples.any { ((it - plane.frame.origin) dot n) > tol4 }) return null
            slanted += adj
        }
        return slanted.toList()
    }

    /**
     * Checks that all non-generator boundary edges of an outward-moving cylinder or cone either lie in the perpendicular
     * end planes at [axial].zRange or lie on analytic capping faces in [body] whose solid side contains [axial].pieces.
     */
    fun cappingFacesFor(axial: AxialGroup, needEnds: Pair<Boolean, Boolean>, skipEdgeFaces: Set<Face> = emptySet()): Capping? {
        val pieceSet = axial.pieces.toSet()
        val endEdges = axial.allEdges.filter { e -> body.facesOn(e).any { it !in pieceSet } }.filterNot { it.curve is Line }
        if (endEdges.isEmpty()) return null
        val state = CapState()
        val allClassified = endEdges.all { edge -> classifyCapEdge(edge, axial, pieceSet, skipEdgeFaces, state) }
        val minOk = !needEnds.first || state.hasMin
        val maxOk = !needEnds.second || state.hasMax
        return if (allClassified && minOk && maxOk) {
            Capping(state.caps.toList(), state.padLow && !state.hasFlatMin, state.padHigh && !state.hasFlatMax, state.padAngle)
        } else {
            null
        }
    }

    private fun classifyCapEdge(edge: Edge, axial: AxialGroup, pieceSet: Set<Face>, skipEdgeFaces: Set<Face>, state: CapState): Boolean {
        val tol4 = fit.linear * 4.0
        val edgePts = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
        val zs = edgePts.map { (it - axial.frame.origin) dot axial.frame.z }
        return when {
            zs.all { abs(it - axial.zRange.first) <= tol4 } -> {
                state.hasMin = true
                state.hasFlatMin = true
                true
            }
            zs.all { abs(it - axial.zRange.second) <= tol4 } -> {
                state.hasMax = true
                state.hasFlatMax = true
                true
            }
            else -> classifyNonFlatCapEdge(edge, zs[1], axial, pieceSet to skipEdgeFaces, state)
        }
    }

    private fun classifyNonFlatCapEdge(
        edge: Edge,
        zMid: Double,
        axial: AxialGroup,
        sets: Pair<Set<Face>, Set<Face>>,
        state: CapState,
    ): Boolean {
        val adj = body.facesOn(edge).firstOrNull { it !in sets.first } ?: return false
        val midZ = (axial.zRange.first + axial.zRange.second) * 0.5
        if (adj in sets.second) {
            if (zMid >= midZ) state.hasMax = true else state.hasMin = true
            return true
        }
        return when {
            adj.surface is Plane -> acceptPlaneCap(adj, axial, state)
            isAnalyticCap(adj.surface, fit) -> acceptAnalyticCap(edge, adj, zMid >= midZ, axial.samples, state)
            else -> false
        }
    }

    private fun acceptPlaneCap(adj: Face, axial: AxialGroup, state: CapState): Boolean {
        val surf = adj.surface as Plane
        val n = if (adj.forward) surf.frame.z else -surf.frame.z
        val tol4 = fit.linear * 4.0
        if (axial.samples.any { ((it - surf.frame.origin) dot n) > tol4 }) return false
        state.caps += adj
        val minDot = 0.1
        val dot = n dot axial.frame.z
        when {
            abs(dot) <= minDot -> state.padAngle = true
            dot > 0.0 -> state.hasMax = true
            else -> state.hasMin = true
        }
        return true
    }

    private fun acceptAnalyticCap(edge: Edge, adj: Face, atHigh: Boolean, samples: List<Vec3>, state: CapState): Boolean {
        val edgeSamples = 64
        val tol4 = fit.linear * 4.0
        val edgeTol = (0..edgeSamples).maxOf { i ->
            max(0.0, signedOut(adj, edge.curve.point(edge.start + (edge.end - edge.start) * i / edgeSamples.toDouble())))
        }
        if (samples.any { signedOut(adj, it) > edgeTol + tol4 }) return false
        state.caps += adj
        if (atHigh) {
            state.hasMax = true
            state.padHigh = true
        } else {
            state.hasMin = true
            state.padLow = true
        }
        return true
    }

    fun paddedAxialSpan(zRange: Pair<Double, Double>, capping: Capping, axis: Vec3, padAmount: Double): Pair<Double, Double> {
        var (low, high) = zRange
        val tolPad = fit.linear * 8.0
        val minDot = 0.1
        for (adj in capping.faces) {
            val plane = adj.surface as? Plane ?: continue
            val n = if (adj.forward) plane.frame.z else -plane.frame.z
            val nd = n dot axis
            if (abs(nd) <= minDot) continue
            val extra = padAmount * ((n cross axis).length / abs(nd)) + tolPad
            if (nd > 0.0) high = max(high, zRange.second + extra) else low = min(low, zRange.first - extra)
        }
        if (capping.padLowEnd || capping.padHighEnd) {
            val coneFactor = capping.faces.mapNotNull { it.surface as? Cone }
                .maxOfOrNull { c -> max(abs(c.slope), 1.0 / max(abs(c.slope), minDot)) } ?: 1.0
            val extra = padAmount * max(1.0, coneFactor) + tolPad
            if (capping.padLowEnd) low = min(low, zRange.first - extra)
            if (capping.padHighEnd) high = max(high, zRange.second + extra)
        }
        return low to high
    }

    /**
     * Non-smooth, non-radial axis-parallel [Plane] walls meeting a partial-sector cylinder along `Line` edges at its
     * start or end angle, each paired with the outward half-space direction away from [axial].samples.
     */
    fun sectorPlaneSideCaps(
        pieceSet: Set<Face>,
        axial: AxialGroup,
        cyl: Cylinder,
        angSpan: Pair<Double, Double>,
    ): Triple<List<Pair<Plane, Vec3>>, Boolean, Boolean> {
        val endAng = wrapped(angSpan.first + angSpan.second, 0.0, TWO_PI)
        val found = LinkedHashMap<Face, Pair<Plane, Vec3>>()
        var padStart = false
        var padEnd = false
        for (edge in axial.allEdges.filter { it.curve is Line }) {
            val match = planeSideCapFor(edge, pieceSet, axial, cyl, angSpan.first to endAng) ?: continue
            found[match.first] = match.second
            if (match.third.first) padStart = true
            if (match.third.second) padEnd = true
        }
        return Triple(found.values.toList(), padStart, padEnd)
    }

    private fun planeSideCapFor(
        edge: Edge,
        pieceSet: Set<Face>,
        axial: AxialGroup,
        cyl: Cylinder,
        endAngles: Pair<Double, Double>,
    ): Triple<Face, Pair<Plane, Vec3>, Pair<Boolean, Boolean>>? {
        val piece = body.facesOn(edge).firstOrNull { it in pieceSet }
        val adj = body.facesOn(edge).firstOrNull { it !in pieceSet }
        val plane = adj?.surface as? Plane ?: return null
        val rel = edge.midpoint - cyl.frame.origin
        val radial = rel - cyl.frame.z * (rel dot cyl.frame.z)
        if (piece == null || smoothAlong(edge, piece, adj, fit) || radial.length <= fit.linear) return null
        val n = if (adj.forward) plane.frame.z else -plane.frame.z
        val nonRadial = abs(n dot cyl.frame.z) <= fit.angular && abs(n dot radial.normalized()) > fit.angular
        val tol4 = fit.linear * 4.0
        val trimDir = if (!nonRadial) {
            null
        } else {
            val minS = axial.samples.minOf { (it - plane.frame.origin) dot n }
            val maxS = axial.samples.maxOf { (it - plane.frame.origin) dot n }
            when {
                maxS <= tol4 -> n
                minS >= -tol4 -> -n
                else -> null
            }
        }
        val ang = atan2(radial dot cyl.frame.y, radial dot cyl.frame.x).let { if (it < 0.0) it + TWO_PI else it }
        val angTol = fit.angular * 10.0
        val atStart = abs(wrapped(ang - endAngles.first + PI, 0.0, TWO_PI) - PI) <= angTol
        val atEnd = abs(wrapped(ang - endAngles.second + PI, 0.0, TWO_PI) - PI) <= angTol
        return trimDir?.takeIf { atStart || atEnd }?.let { Triple(adj, plane to it, atStart to atEnd) }
    }

    /** Convex non-radial generator walls (`Plane` or `Cylinder`) bounding a partial-sector cylinder along its `Line` edges. */
    fun sectorClosingSideCaps(pieceSet: Set<Face>, axial: AxialGroup, cyl: Cylinder): List<Face> {
        val tol4 = fit.linear * 4.0
        return axial.allEdges.asSequence()
            .filter { it.curve is Line }
            .mapNotNull { edge ->
                val adj = body.facesOn(edge).firstOrNull { it !in pieceSet } ?: return@mapNotNull null
                val validSurf = adj.surface is Plane || adj.surface is Cylinder
                val radial = (edge.midpoint - cyl.frame.origin).let { v -> v - cyl.frame.z * (v dot cyl.frame.z) }
                val ok = validSurf && radial.length > fit.linear &&
                    abs(adj.normalAtMiddleOf(edge) dot radial.normalized()) > fit.angular &&
                    axial.samples.none { signedOut(adj, it) > tol4 }
                adj.takeIf { ok }
            }
            .distinct()
            .toList()
    }

    /**
     * Finds a coaxial tangent fillet [Torus] on an end edge of [allEdges] belonging to the same revolved boss as
     * [cylFace], returning `(torusFace, atLowEnd)` where `atLowEnd` says whether the fillet lies on the `-z` end.
     */
    fun coaxialBossFillet(pieceSet: Set<Face>, allEdges: List<Edge>, cylFace: Face): Pair<Face, Boolean>? {
        val boss = cylFace.surface as? Cylinder ?: return null
        val endEdges = allEdges.filter { e -> e.curve !is Line && body.facesOn(e).any { it !in pieceSet } }
        val matches = endEdges.mapNotNull { edge ->
            body.facesOn(edge).firstOrNull { it !in pieceSet }?.takeIf { isCoaxialBossTorus(it, cylFace, boss) }
        }.distinct()
        val torusFace = matches.singleOrNull() ?: return null
        val torus = torusFace.surface as Torus
        val cylEdgeZ = allEdges.filter { it.curve is Line && body.facesOn(it).any { f -> f === cylFace } }
            .map { (it.midpoint - torus.frame.origin) dot torus.frame.z }
            .average()
        return torusFace to (0.0 < cylEdgeZ)
    }

    private fun isCoaxialBossTorus(adj: Face, cylFace: Face, boss: Cylinder): Boolean {
        val torus = adj.surface as? Torus ?: return false
        val tol4 = fit.linear * 4.0
        val aligned = adj.forward == cylFace.forward && (torus.frame.z cross boss.frame.z).length <= fit.angular
        return aligned && boss.frame.offAxis(torus.frame.origin) <= tol4 && abs((torus.major + torus.minor) - boss.radius) <= tol4
    }

    /** Revolved solid combining a convex [cylFace] with its coaxial tangent end-fillet [torusFace]. */
    fun bossCapSolid(cylFace: Face, torusFace: Face, atLowEnd: Boolean, bounds: Aabb, tag: String): Body? {
        val torus = torusFace.surface as? Torus
        val cyl = cylFace.surface as? Cylinder
        if (torus == null || cyl == null) return null
        val axis = torus.frame.z
        val origin = torus.frame.origin
        val span = bounds.size.length + fit.linear * 10.0
        val zs = aabbCorners(bounds).map { (it - origin) dot axis }
        val rMajor = torus.major
        val rMinor = torus.minor
        val rMax = cyl.radius
        val profile = if (atLowEnd) {
            val zHigh = max(zs.max() + span, rMinor)
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -rMinor),
                    listOf(
                        Segment.LineTo(Vec2(rMajor, -rMinor)),
                        Segment.ArcTo(Vec2(rMax, 0.0), Vec2(rMajor, 0.0), true),
                        Segment.LineTo(Vec2(rMax, zHigh)),
                        Segment.LineTo(Vec2(0.0, zHigh)),
                        Segment.LineTo(Vec2(0.0, -rMinor)),
                    ),
                ),
            )
        } else {
            val zLow = min(zs.min() - span, -rMinor)
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, zLow),
                    listOf(
                        Segment.LineTo(Vec2(rMax, zLow)),
                        Segment.LineTo(Vec2(rMax, 0.0)),
                        Segment.ArcTo(Vec2(rMajor, rMinor), Vec2(rMajor, 0.0), true),
                        Segment.LineTo(Vec2(0.0, rMinor)),
                        Segment.LineTo(Vec2(0.0, zLow)),
                    ),
                ),
            )
        }
        return Solids.revolve(profile, Frame(origin, torus.frame.x, axis), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, tag, fit).orNull()
    }

    /**
     * Capping faces for closing a full-360° non-smooth bore when one end breaks through a main analytic wall beside
     * local fillet tori that sit slightly past the main wall.
     */
    fun closingBoreCapping(axial: AxialGroup): Capping? {
        val pieceSet = axial.pieces.toSet()
        val endEdges = axial.allEdges.filter { e -> e.curve !is Line && body.facesOn(e).any { it !in pieceSet } }
        if (endEdges.isEmpty()) return null
        val midZ = (axial.zRange.first + axial.zRange.second) * 0.5
        val state = CapState()
        var hasTorusCollar = false
        val allOk = endEdges.all { edge ->
            classifyBoreEdge(edge, axial, pieceSet to midZ, state) { hasTorusCollar = true }
        }
        val ok = allOk && hasTorusCollar && state.hasMin && state.hasMax && state.caps.isNotEmpty()
        return Capping(state.caps.toList(), padLowEnd = true, padHighEnd = true).takeIf { ok }
    }

    private fun classifyBoreEdge(
        edge: Edge,
        axial: AxialGroup,
        context: Pair<Set<Face>, Double>,
        state: CapState,
        onCollar: () -> Unit,
    ): Boolean {
        val (pieceSet, midZ) = context
        val adj = body.facesOn(edge).firstOrNull { it !in pieceSet } ?: return false
        val atHigh = ((edge.midpoint - axial.frame.origin) dot axial.frame.z) >= midZ
        val surf = adj.surface
        val accepted = when {
            surf is Torus && !adj.forward -> acceptTorusCollar(edge, adj, axial.samples).also { if (it) onCollar() }
            surf is Cylinder || surf is Plane || surf is Cone -> {
                state.caps += adj
                true
            }
            else -> false
        }
        if (accepted) {
            if (atHigh) state.hasMax = true else state.hasMin = true
        }
        return accepted
    }

    private fun acceptTorusCollar(edge: Edge, adj: Face, samples: List<Vec3>): Boolean {
        val edgeSamples = 64
        val tol4 = fit.linear * 4.0
        val edgeTol = (0..edgeSamples).maxOf { i ->
            max(0.0, signedOut(adj, edge.curve.point(edge.start + (edge.end - edge.start) * i / edgeSamples.toDouble())))
        }
        return samples.none { signedOut(adj, it) > edgeTol + tol4 }
    }

    fun trimByCappingFaces(tool: Body, cappingFaces: List<Face>, prefix: String): Body? {
        var current = tool
        for ((index, adj) in cappingFaces.withIndex()) {
            current = trimByAnalyticFace(current, adj, "$prefix~trim$index")?.takeIf { !it.isEmpty } ?: return null
        }
        return current
    }

    private fun trimByAnalyticFace(tool: Body, adj: Face, tag: String): Body? {
        val span = tool.bounds.size.length * 2.0 + fit.linear * 10.0
        return when (val s = adj.surface) {
            is Plane -> trimByPlaneFace(tool, adj, s, tag, span)
            is Cone -> trimByConeFace(tool, adj, s, tag, span)
            is Cylinder -> trimByCylinderFace(tool, adj, s, tag, span)
            is Sphere -> trimBySphereFace(tool, adj, s, tag)
            is Torus -> trimByTorusFace(tool, adj, s, tag)
            else -> null
        }
    }

    fun trimByPlaneHalfSpace(tool: Body, plane: Plane, trimOut: Vec3, tag: String): Body? {
        val span = tool.bounds.size.length * 2.0 + fit.linear * 10.0
        return trimByPlane(tool, plane, trimOut, tag, span)
    }

    private fun trimByPlaneFace(tool: Body, adj: Face, plane: Plane, tag: String, span: Double): Body? =
        trimByPlane(tool, plane, if (adj.forward) plane.frame.z else -plane.frame.z, tag, span)

    private fun trimByPlane(tool: Body, plane: Plane, trimOut: Vec3, tag: String, span: Double): Body? {
        val boxFrame = Frame.fromZ(plane.frame.origin, trimOut)
        val center = tool.bounds.center
        val onPlane = center - trimOut * ((center - plane.frame.origin) dot trimOut)
        val corner = onPlane - boxFrame.x * span - boxFrame.y * span
        val size = span * 2.0
        val halfSpace = Solids.box(Vec3(size, size, size), tag, Frame(corner, boxFrame.x, boxFrame.y), fit).orNull() ?: return null
        return Booleans.subtract(tool, halfSpace, fit).orNull()
    }

    private fun trimByConeFace(tool: Body, adj: Face, cone: Cone, tag: String, span: Double): Body? {
        val zs = aabbCorners(tool.bounds).map { (it - cone.frame.origin) dot cone.frame.z }
        val halfSpan = span * 0.5
        var z0 = zs.min() - halfSpan
        var z1 = zs.max() + halfSpan
        if (abs(cone.slope) > fit.angular) {
            val zApex = -cone.radius / cone.slope
            if (cone.slope > 0.0) z0 = max(z0, zApex) else z1 = min(z1, zApex)
        }
        val r0 = max(0.0, cone.radius + z0 * cone.slope)
        val r1 = max(0.0, cone.radius + z1 * cone.slope)
        val rawPts = listOf(Vec2(0.0, z0), Vec2(r0, z0), Vec2(r1, z1), Vec2(0.0, z1))
        val pts = if (z1 - z0 > fit.linear) dedupePolygon(rawPts, fit.linear) else null
        val revFrame = Frame(cone.frame.origin, cone.frame.x, cone.frame.z)
        val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val solid = pts?.let { Solids.revolve(Profile.polygon(it), revFrame, revAxis, TWO_PI, tag, fit).orNull() }
        return solid?.let { if (adj.forward) Booleans.intersect(tool, it, fit).orNull() else Booleans.subtract(tool, it, fit).orNull() }
    }

    private fun trimByCylinderFace(tool: Body, adj: Face, cyl: Cylinder, tag: String, span: Double): Body? {
        val zs = aabbCorners(tool.bounds).map { (it - cyl.frame.origin) dot cyl.frame.z }
        val halfSpan = span * 0.5
        val z0 = zs.min() - halfSpan
        val z1 = zs.max() + halfSpan
        val frame = Frame(cyl.frame.origin + cyl.frame.z * z0, cyl.frame.x, cyl.frame.y)
        val solid = Solids.extrude(Profile.circle(cyl.radius), frame, z1 - z0, tag, fit).orNull() ?: return null
        return if (adj.forward) Booleans.intersect(tool, solid, fit).orNull() else Booleans.subtract(tool, solid, fit).orNull()
    }

    private fun trimBySphereFace(tool: Body, adj: Face, sphere: Sphere, tag: String): Body? {
        val r = sphere.radius
        val prof = Profile(
            ProfileLoop.Path(Vec2(0.0, -r), listOf(Segment.ArcTo(Vec2(0.0, r), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -r)))),
        )
        val solid = Solids.revolve(
            prof,
            Frame(sphere.frame.origin, sphere.frame.x, sphere.frame.z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            tag,
            fit,
        ).orNull() ?: return null
        return if (adj.forward) Booleans.intersect(tool, solid, fit).orNull() else Booleans.subtract(tool, solid, fit).orNull()
    }

    private fun trimByTorusFace(tool: Body, adj: Face, torus: Torus, tag: String): Body? {
        if (torus.major <= torus.minor + fit.linear * 2.0) return null
        val prof = Profile(ProfileLoop.Round(Vec2(torus.major, 0.0), torus.minor, true))
        val solid = Solids.revolve(
            prof,
            Frame(torus.frame.origin, torus.frame.x, torus.frame.z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            tag,
            fit,
        ).orNull() ?: return null
        return if (adj.forward) Booleans.intersect(tool, solid, fit).orNull() else Booleans.subtract(tool, solid, fit).orNull()
    }
}

private class WallAligner(private val body: Body, private val fit: Tolerance) {
    private fun applyOntoWalls(slab: Body, onto: Map<FaceName, Pair<Surface, Boolean>>): Body? {
        if (onto.isEmpty()) return null
        val laid = safe { Resurfacing(slab, OntoWalls(onto, fit), fit, going = ::wantedStill).result() }
        val minVol = fit.linear * fit.linear * fit.linear
        return laid?.takeIf { BodyCheck.findings(it, fit).isEmpty() && MassProperties.of(it).volume > minVol }
    }

    private fun layGreedyOntoWalls(slab: Body, onto: Map<FaceName, Pair<Surface, Boolean>>): Body? {
        if (onto.size <= 1) return null
        var best: Body? = null
        val accepted = LinkedHashMap<FaceName, Pair<Surface, Boolean>>()
        for ((name, wall) in onto) {
            val candidate = LinkedHashMap(accepted).apply { put(name, wall) }
            val laid = applyOntoWalls(slab, candidate) ?: continue
            accepted[name] = wall
            best = laid
        }
        return best
    }

    private data class WallLimit(val maxLean: Double, val includeTorus: Boolean)

    /** Lays leaning analytic side walls of a [Plane] slab onto the body's adjacent walls via [OntoWalls]. */
    fun layPlaneSlabOntoWalls(face: Face, slab: Body, fromDistance: Double = 0.0): Sequence<Body> = sequence {
        val facePlane = face.surface as? Plane ?: return@sequence
        val shift = (if (face.forward) facePlane.frame.z else -facePlane.frame.z) * fromDistance
        val (allOnto, simpleOnto) = planeSlabWallMaps(face, slab, facePlane, shift)
        val full = applyOntoWalls(slab, allOnto)
        if (full != null) yield(full)
        if (simpleOnto.size < allOnto.size) applyOntoWalls(slab, simpleOnto)?.let { yield(it) }
        if (full == null) layGreedyOntoWalls(slab, allOnto)?.let { yield(it) }
    }

    private fun planeSlabWallMaps(
        face: Face,
        slab: Body,
        facePlane: Plane,
        shift: Vec3,
    ): Pair<Map<FaceName, Pair<Surface, Boolean>>, Map<FaceName, Pair<Surface, Boolean>>> {
        val slabSides = slab.faces.filter { sf ->
            (sf.surface as? Plane)?.let { (it.frame.z cross facePlane.frame.z).length > fit.angular } ?: true
        }
        val allOnto = LinkedHashMap<FaceName, Pair<Surface, Boolean>>()
        val simpleOnto = LinkedHashMap<FaceName, Pair<Surface, Boolean>>()
        for (edge in face.edges) {
            val match = planeSlabWallMatch(face, edge, slabSides, shift) ?: continue
            allOnto[match.first] = match.second
            if (edge.curve is Line || edge.curve is Circle) simpleOnto[match.first] = match.second
        }
        return allOnto to simpleOnto
    }

    private fun planeSlabWallMatch(face: Face, edge: Edge, slabSides: List<Face>, shift: Vec3): Pair<FaceName, Pair<Surface, Boolean>>? {
        val wall = body.facesOn(edge).firstOrNull { it !== face } ?: return null
        val analytic = wall.surface is Plane || wall.surface is Sphere || wall.surface is Cone || wall.surface is Cylinder
        if (!analytic || smoothAlong(edge, face, wall, fit)) return null
        val wn = wall.normalAtMiddleOf(edge)
        val lean = abs(face.normalAtMiddleOf(edge) dot wn)
        val tol4 = fit.linear * 4.0
        val refPt = edge.midpoint + shift
        val side = if (lean > fit.angular && lean < 1.0 - fit.angular) {
            slabSides.firstOrNull { sf -> matchesPlaneSlabSide(sf, edge, refPt, shift, tol4) }
        } else {
            null
        }
        return side?.let { it.name to (wall.surface to (wall.forward == ((wn dot it.normalAt(refPt)) > 0.0))) }
    }

    private fun matchesPlaneSlabSide(sf: Face, edge: Edge, refPt: Vec3, shift: Vec3, tol4: Double): Boolean {
        if (sf.edges.any { se -> se.midpoint.distanceTo(refPt) <= tol4 }) return true
        val c = edge.curve.takeIf { edge.isClosed } as? Circle ?: return false
        val origin = c.frame.origin + shift
        return abs(sf.surface.signedDistance(refPt)) <= tol4 && sf.edges.any { se ->
            val sc = se.curve.takeIf { se.isClosed } as? Circle ?: return@any false
            sc.frame.origin.distanceTo(origin) <= tol4 && abs(sc.radius - c.radius) <= tol4
        }
    }

    /**
     * The slabs of a [BSplineSurface] [face] moved by [distance], their sides on the analytic walls beside it that they
     * can be laid onto ([OntoWalls]), each with the surface it lands on. [slabOf] makes the slab on the face's surface
     * run on past its borders as far as asked: laid onto a wall that leans, it reaches past where the face ended.
     */
    fun bsplineSlabsOntoWalls(face: Face, distance: Double, slabOf: (Double) -> Pair<Body, Surface>?): Sequence<Pair<Body, Surface>> =
        sequence {
            val all = WallLimit(1.0 - fit.angular, includeTorus = true)
            val gentle = WallLimit(maxLean = 0.5, includeTorus = false)
            val (allSlab, allOnto) = bsplineSlabAndWalls(face, distance, all, slabOf)
            val full = allSlab?.let { (slab, landing) -> applyOntoWalls(slab, allOnto)?.to(landing) }
            if (full != null) yield(full)
            val (gentleSlab, gentleOnto) = bsplineSlabAndWalls(face, distance, gentle, slabOf)
            if (gentleOnto.size < allOnto.size || allSlab == null) {
                gentleSlab?.let { (slab, landing) -> applyOntoWalls(slab, gentleOnto)?.to(landing) }?.let { yield(it) }
            }
            if (full == null) allSlab?.let { (slab, landing) -> layGreedyOntoWalls(slab, allOnto)?.to(landing) }?.let { yield(it) }
        }

    private fun bsplineSlabAndWalls(
        face: Face,
        distance: Double,
        limit: WallLimit,
        slabOf: (Double) -> Pair<Body, Surface>?,
    ): Pair<Pair<Body, Surface>?, Map<FaceName, Pair<Surface, Boolean>>> {
        val edges = face.loops.flatMap { loop -> loop.coedges.map { it.edge } }
        val walls = edges.map { edge -> laidWall(face, edge, limit) }
        val lean = edges.zip(walls).maxOf { (edge, wall) -> wall?.let { leanAt(face, edge, it) } ?: 0.0 }
        val slab = if (walls.any { it != null }) slabOf(abs(distance) * (1.0 + lean)) else null
        val onto = LinkedHashMap<FaceName, Pair<Surface, Boolean>>()
        edges.forEachIndexed { index, edge ->
            walls[index]?.let { wall -> slab?.let { bsplineWallMatch(face, edge, index, it.first, wall) } }?.let {
                onto[it.first] =
                    it.second
            }
        }
        return slab to onto
    }

    /** How far [wall] beside [face] at [edge] leans along it for each length along its normal. */
    private fun leanAt(face: Face, edge: Edge, wall: Face): Double {
        val (own, other) = face.normalAtMiddleOf(edge) to wall.normalAtMiddleOf(edge)
        return abs(own dot other) / (own cross other).length
    }

    /** The analytic wall beside [face] at [edge] that a slab's side there is laid onto within [limit]. */
    private fun laidWall(face: Face, edge: Edge, limit: WallLimit): Face? {
        val wall = (if (edge.isClosed) null else body.facesOn(edge).firstOrNull { it !== face }) ?: return null
        val analytic = wall.surface is Plane || wall.surface is Cone || wall.surface is Cylinder || wall.surface is Sphere ||
            (limit.includeTorus && wall.surface is Torus)
        return wall.takeIf {
            analytic && !smoothAlong(edge, face, it, fit) && abs(face.normalAtMiddleOf(edge) dot it.normalAtMiddleOf(edge)) < limit.maxLean
        }
    }

    private fun bsplineWallMatch(face: Face, edge: Edge, index: Int, slab: Body, wall: Face): Pair<FaceName, Pair<Surface, Boolean>>? =
        slab.faceNamed(FaceName("${face.name.value}~bsw$index"))?.let {
            val sn = it.normalAt(it.edges.first().midpoint)
            it.name to (wall.surface to (wall.forward == ((wall.normalAtMiddleOf(edge) dot sn) > 0.0)))
        }

    /** Lays leaning coaxial [Cone] ends and leaning [Plane] walls of a curved slab onto adjacent walls via [OntoWalls]. */
    fun layCurvedSlabOntoWalls(face: Face, slab: Body): Body? {
        val axis = when (val s = face.surface) {
            is Cone -> s.frame
            is Cylinder -> s.frame
            else -> null
        }
        val onto = LinkedHashMap<FaceName, Pair<Surface, Boolean>>()
        for ((index, use) in face.loops.flatMap { it.coedges }.withIndex()) {
            val entry = axis?.let { coaxialConeWallMatch(face, use.edge, index, it, slab) }
                ?: leaningPlaneWallMatch(face, use.edge, index, slab)
                ?: continue
            onto[entry.first] = entry.second
        }
        return applyOntoWalls(slab, onto)
    }

    private fun leaningPlaneWallMatch(face: Face, edge: Edge, index: Int, slab: Body): Pair<FaceName, Pair<Surface, Boolean>>? {
        val wall = if (edge.isClosed) null else body.facesOn(edge).firstOrNull { it !== face }
        val wp = wall?.surface as? Plane ?: return null
        val wn = wall.normalAtMiddleOf(edge)
        val lean = abs(face.normalAtMiddleOf(edge) dot wn)
        val maxLean = 0.5
        val panel = if (!smoothAlong(edge, face, wall, fit) && lean > fit.angular && lean < maxLean) {
            slab.faceNamed(FaceName("${face.name.value}~bslab$index"))
        } else {
            null
        }
        return panel?.let {
            val sn = it.normalAt(it.edges.first().midpoint)
            if (abs(wn dot sn) > maxLean) it.name to (wp to (wall.forward == ((wn dot sn) > 0.0))) else null
        }
    }

    private fun coaxialConeWallMatch(
        face: Face,
        edge: Edge,
        index: Int,
        axis: Frame,
        slab: Body,
    ): Pair<FaceName, Pair<Surface, Boolean>>? {
        val wall = if (edge.curve is Circle) body.facesOn(edge).firstOrNull { it !== face } else null
        val wc = wall?.surface as? Cone ?: return null
        val tol4 = fit.linear * 4.0
        val coaxial = (wc.frame.z cross axis.z).length <= fit.angular && axis.offAxis(wc.frame.origin) <= tol4
        val wn = wall.normalAtMiddleOf(edge)
        val lean = abs(face.normalAtMiddleOf(edge) dot wn)
        val maxLean = 0.5
        val panel = if (coaxial && lean > fit.angular && lean < maxLean) {
            slab.faceNamed(FaceName("${face.name.value}~bslab$index"))
        } else {
            null
        }
        return panel?.let {
            val sn = it.normalAt(it.edges.first().midpoint)
            it.name to (wc to (wall.forward == ((wn dot sn) > 0.0)))
        }
    }

    private data class ConeWallSetup(
        val face: Face,
        val uses: List<Coedge>,
        val edgeWall: Map<Coedge, Face>,
        val baseSurf: Cone,
        val topSurf: Cone,
        val baseCircleOf: Map<Coedge, Circle>,
        val topCircleOf: Map<Coedge, Circle>,
    )

    private data class ConePinchSetup(
        val face: Face,
        val cone: Cone,
        val uses: List<Coedge>,
        val edgeWall: Map<Coedge, Face>,
        val baseSurf: Cone,
        val baseCircleOf: Map<Coedge, Circle>,
        val span: Pair<Double, Double>,
    )

    private data class ConePinchGeometry(
        val baseVerts: Map<Vertex, Vertex>,
        val pinchVertOfSide: Map<Coedge, Vertex>,
        val rails: Map<Vertex, Edge>,
        val cUse0: Coedge,
        val ePinch: Edge,
    )

    private data class ConeWallRails(val baseVerts: Map<Vertex, Vertex>, val topVerts: Map<Vertex, Vertex>, val rails: Map<Vertex, Edge>)

    fun exactConeWallSlab(face: Face, fromDistance: Double, toDistance: Double): Pair<Body, Surface?>? {
        val cone = (if (abs(toDistance - fromDistance) > fit.linear && face.loops.size == 1) face.surface as? Cone else null)
        val uses = cone?.let { face.loops.single().coedges }
        val minSides = 4
        val validLoop = uses != null && uses.size >= minSides && uses.size % 2 == 0 && uses.none { it.edge.isClosed }
        val edgeWall = if (validLoop) coneWallNeighbors(face, uses) else null
        return if (cone == null || uses == null || edgeWall == null) {
            null
        } else {
            buildExactConeWallSlab(face, cone, uses, edgeWall, fromDistance to toDistance)
        }
    }

    private fun coneWallNeighbors(face: Face, uses: List<Coedge>): Map<Coedge, Face>? {
        val map = LinkedHashMap<Coedge, Face>(uses.size)
        for (use in uses) {
            map[use] = body.facesOn(use.edge).firstOrNull { it !== face } ?: return null
        }
        return map
    }

    private fun buildExactConeWallSlab(
        face: Face,
        cone: Cone,
        uses: List<Coedge>,
        edgeWall: Map<Coedge, Face>,
        span: Pair<Double, Double>,
    ): Pair<Body, Surface?>? {
        val (fromDistance, toDistance) = span
        val fromAdv = if (face.forward) fromDistance else -fromDistance
        val toAdv = if (face.forward) toDistance else -toDistance
        val baseSurf = cone.copy(radius = cone.radius + fromAdv * hypot(1.0, cone.slope))
        val topSurf = cone.copy(radius = cone.radius + toAdv * hypot(1.0, cone.slope))
        val baseCircles = coaxialWallCircles(uses, edgeWall, cone.frame, baseSurf) ?: return null
        val topCircles = coaxialWallCircles(uses, edgeWall, cone.frame, topSurf)
        val regular = topCircles?.let { ConeWallSetup(face, uses, edgeWall, baseSurf, topSurf, baseCircles, it) }
            ?.takeIf { validConeWallSetup(it, cone.frame) }
        return if (regular != null) {
            coneWallVerticesAndRails(regular)?.let { assembleConeWallSlab(regular, it, toDistance > fromDistance) }
        } else {
            exactPinchedConeWedge(ConePinchSetup(face, cone, uses, edgeWall, baseSurf, baseCircles, span))
        }
    }

    private fun coaxialWallCircles(uses: List<Coedge>, edgeWall: Map<Coedge, Face>, axisFrame: Frame, surf: Cone): Map<Coedge, Circle>? {
        val circleOf = LinkedHashMap<Coedge, Circle>()
        val tol4 = fit.linear * 4.0
        for (use in uses) {
            val c = use.edge.curve as? Circle ?: continue
            if ((c.frame.z cross axisFrame.z).length > fit.angular || axisFrame.offAxis(c.frame.origin) > tol4) continue
            val wallSurf = edgeWall.getValue(use).surface
            circleOf[use] = coaxialCircleBetween(surf, wallSurf, axisFrame, c) ?: return null
        }
        return circleOf.takeIf { it.size == uses.size / 2 }
    }

    private fun validConeWalls(face: Face, uses: List<Coedge>, edgeWall: Map<Coedge, Face>, baseCircleOf: Map<Coedge, Circle>): Boolean {
        val sideUses = uses.filterNot { it in baseCircleOf }
        val smoothSide = sideUses.any { smoothAlong(it.edge, face, edgeWall.getValue(it), fit) }
        val hasCurvedSide = sideUses.any { edgeWall.getValue(it).surface is BSplineSurface }
        val hasLeaningEnd = baseCircleOf.keys.any {
            abs(face.normalAtMiddleOf(it.edge) dot edgeWall.getValue(it).normalAtMiddleOf(it.edge)) > fit.angular
        }
        return !smoothSide && (hasCurvedSide || hasLeaningEnd)
    }

    private fun validConeWallSetup(setup: ConeWallSetup, axisFrame: Frame): Boolean {
        if (!validConeWalls(setup.face, setup.uses, setup.edgeWall, setup.baseCircleOf)) return false
        val circUses = setup.baseCircleOf.keys.toList()
        if (circUses.size != 2) return true
        val axis = axisFrame.z
        val zb0 = (setup.baseCircleOf.getValue(circUses[0]).frame.origin - axisFrame.origin) dot axis
        val zb1 = (setup.baseCircleOf.getValue(circUses[1]).frame.origin - axisFrame.origin) dot axis
        val zt0 = (setup.topCircleOf.getValue(circUses[0]).frame.origin - axisFrame.origin) dot axis
        val zt1 = (setup.topCircleOf.getValue(circUses[1]).frame.origin - axisFrame.origin) dot axis
        return (zb1 - zb0) * (zt1 - zt0) > 0.0
    }

    /**
     * Builds the exact 5-face pinched wedge when a 4-sided cone moving between two coaxial end walls reaches or passes
     * the circle where those two end walls meet, eliminating the cone face into that sharp circle.
     */
    private fun exactPinchedConeWedge(pinch: ConePinchSetup): Pair<Body, Surface?>? {
        if (pinch.baseCircleOf.size != 2 || !validConeWalls(pinch.face, pinch.uses, pinch.edgeWall, pinch.baseCircleOf)) return null
        val (pinchCircle, pinchSurf) = pinchCircleAndSurface(pinch) ?: return null
        val geom = pinchGeometry(pinch, pinchCircle, pinchSurf) ?: return null
        return assemblePinchedConeWedge(pinch, geom)
    }

    private fun pinchCircleAndSurface(pinch: ConePinchSetup): Pair<Circle, Cone>? {
        val circUses = pinch.baseCircleOf.keys.toList()
        val (cUse0, cUse1) = circUses[0] to circUses[1]
        val wall0 = pinch.edgeWall.getValue(cUse0).surface
        val wall1 = pinch.edgeWall.getValue(cUse1).surface
        val axis = pinch.cone.frame.z
        val zb0 = (pinch.baseCircleOf.getValue(cUse0).frame.origin - pinch.cone.frame.origin) dot axis
        val zb1 = (pinch.baseCircleOf.getValue(cUse1).frame.origin - pinch.cone.frame.origin) dot axis
        val pinchCircle = if (abs(zb1 - zb0) > fit.linear) {
            coaxialCircleBetween(wall0, wall1, pinch.cone.frame, pinch.baseCircleOf.getValue(cUse0))
        } else {
            null
        } ?: return null
        val zPinch = (pinchCircle.frame.origin - pinch.cone.frame.origin) dot axis
        val sec = hypot(1.0, pinch.cone.slope)
        val advPinch = (pinchCircle.radius - (pinch.cone.radius + zPinch * pinch.cone.slope)) / sec
        val dPinch = if (pinch.face.forward) advPinch else -advPinch
        val (fromDist, toDist) = pinch.span
        val crosses = dPinch * toDist > 0.0 &&
            abs(dPinch) > fit.linear &&
            abs(dPinch) <= abs(toDist) + fit.linear &&
            (dPinch - fromDist) * (toDist - fromDist) > 0.0 &&
            abs(dPinch - fromDist) > fit.linear
        return if (crosses) pinchCircle to pinch.cone.copy(radius = pinch.cone.radius + advPinch * sec) else null
    }

    private fun pinchGeometry(pinch: ConePinchSetup, pinchCircle: Circle, pinchSurf: Cone): ConePinchGeometry? {
        val vertexUses = alternatingVertexUses(pinch.uses, pinch.baseCircleOf)
        val vertices = pinch.uses.map { it.startVertex }.distinct()
        val baseVerts = vertexUses?.let { solveLayerVertices(vertices, pinch.baseSurf, pinch.baseCircleOf, pinch.edgeWall, it) }
        val pinchVertOfSide = baseVerts?.let { solvePinchVertices(pinch, pinchCircle, pinchSurf) }
        if (vertexUses == null || baseVerts == null || pinchVertOfSide == null) return null
        val topVerts = vertices.associateWith { v -> pinchVertOfSide.getValue(vertexUses.second.getValue(v)) }
        val rails = solvePinchRails(pinch, vertices, vertexUses, baseVerts to topVerts) ?: return null
        val cUse0 = pinch.baseCircleOf.keys.first()
        val ends = topVerts.getValue(cUse0.edge.startVertex) to topVerts.getValue(cUse0.edge.endVertex)
        return if (ends.first.position.distanceTo(ends.second.position) <= fit.linear) {
            null
        } else {
            ConePinchGeometry(baseVerts, pinchVertOfSide, rails, cUse0, arcEdge(pinchCircle, ends, cUse0.edge))
        }
    }

    private fun solvePinchVertices(pinch: ConePinchSetup, pinchCircle: Circle, pinchSurf: Cone): Map<Coedge, Vertex>? {
        val circUses = pinch.baseCircleOf.keys.toList()
        val (wall0, wall1) = pinch.edgeWall.getValue(circUses[0]).surface to pinch.edgeWall.getValue(circUses[1]).surface
        val tol2 = fit.linear * FIT_MARGIN
        return pinch.uses.filterNot { it in pinch.baseCircleOf }.associateWith { sUse ->
            val sw = pinch.edgeWall.getValue(sUse).surface
            val pos = solveConeWallCorner(pinchSurf, pinchCircle, sw, pinch.cone.frame, sUse.edge.midpoint)
                ?.takeIf { abs(wall0.signedDistance(it)) <= tol2 && abs(wall1.signedDistance(it)) <= tol2 }
                ?: return null
            Vertex(pos)
        }
    }

    private fun solvePinchRails(
        pinch: ConePinchSetup,
        vertices: List<Vertex>,
        vertexUses: Pair<Map<Vertex, Coedge>, Map<Vertex, Coedge>>,
        verts: Pair<Map<Vertex, Vertex>, Map<Vertex, Vertex>>,
    ): Map<Vertex, Edge>? = vertices.associateWith { v ->
        val cw = pinch.edgeWall.getValue(vertexUses.first.getValue(v)).surface
        val sw = pinch.edgeWall.getValue(vertexUses.second.getValue(v)).surface
        hermiteMeetingRail(cw, sw, verts.first.getValue(v), verts.second.getValue(v)) ?: return null
    }

    private fun assemblePinchedConeWedge(pinch: ConePinchSetup, geom: ConePinchGeometry): Pair<Body, Surface?>? {
        val out = pinch.span.second > pinch.span.first
        val panels = mutableListOf<Face>()
        val baseCos = mutableListOf<Coedge>()
        for ((idx, use) in pinch.uses.withIndex()) {
            val (eBase, panel) = pinchedConePanel(pinch, geom, use, idx, out) ?: return null
            panels += panel
            baseCos += Coedge(eBase, use.forward)
        }
        val face = pinch.face
        val bottomFace = if (out) {
            Face(pinch.baseSurf, !face.forward, listOf(Loop(baseCos).reversed()), FaceName("${face.name.value}~base"))
        } else {
            Face(pinch.baseSurf, face.forward, listOf(Loop(baseCos)), FaceName("${face.name.value}~base"))
        }
        val wedge = Body(listOf(bottomFace) + panels)
        return if (BodyCheck.findings(wedge, fit).isEmpty()) wedge to null else null
    }

    private fun pinchedConePanel(pinch: ConePinchSetup, geom: ConePinchGeometry, use: Coedge, idx: Int, out: Boolean): Pair<Edge, Face>? {
        val edge = use.edge
        val wall = pinch.edgeWall.getValue(use)
        val vb = geom.baseVerts.getValue(edge.startVertex) to geom.baseVerts.getValue(edge.endVertex)
        val rStart = geom.rails.getValue(if (use.forward) edge.startVertex else edge.endVertex)
        val rEnd = geom.rails.getValue(if (use.forward) edge.endVertex else edge.startVertex)
        val (eBase, delta, pLoop) = if (use in pinch.baseCircleOf) {
            val eb = arcEdge(pinch.baseCircleOf.getValue(use), vb, edge)
            val pinchFwd = if (use === geom.cUse0) !geom.cUse0.forward else geom.cUse0.forward
            val loop = Loop(listOf(Coedge(eb, use.forward), Coedge(rEnd, true), Coedge(geom.ePinch, pinchFwd), Coedge(rStart, false)))
            Triple(eb, geom.ePinch.midpoint - eb.midpoint, loop)
        } else {
            val eb = coneSideMeetingEdge(edge, pinch.baseSurf, wall.surface, vb)
            val loop = Loop(listOf(Coedge(eb, use.forward), Coedge(rEnd, true), Coedge(rStart, false)))
            Triple(eb, geom.pinchVertOfSide.getValue(use).position - eb.midpoint, loop)
        }
        val half = 0.5
        val tangent = eBase.curve.derivative((eBase.start + eBase.end) * half) * (if (eBase.start <= eBase.end) 1.0 else -1.0)
        if (tangent.length <= fit.linear || delta.length <= fit.linear) return null
        val fwd = ((wall.surface.normal(wall.surface.parameters(eBase.midpoint)) dot (tangent cross delta)) > 0.0) == use.forward
        val panel = Face(
            wall.surface,
            if (out) fwd else !fwd,
            listOf(if (out) pLoop else pLoop.reversed()),
            FaceName("${pinch.face.name.value}~bslab$idx"),
        )
        return eBase to panel
    }

    private fun coneWallVerticesAndRails(setup: ConeWallSetup): ConeWallRails? {
        val vertexUses = alternatingVertexUses(setup.uses, setup.baseCircleOf) ?: return null
        val vertices = setup.uses.map { it.startVertex }.distinct()
        val baseVerts = solveLayerVertices(vertices, setup.baseSurf, setup.baseCircleOf, setup.edgeWall, vertexUses)
        val topVerts = solveLayerVertices(vertices, setup.topSurf, setup.topCircleOf, setup.edgeWall, vertexUses)
        return if (baseVerts == null || topVerts == null) {
            null
        } else {
            val rails = vertices.associateWith { v ->
                val cw = setup.edgeWall.getValue(vertexUses.first.getValue(v)).surface
                val sw = setup.edgeWall.getValue(vertexUses.second.getValue(v)).surface
                hermiteMeetingRail(cw, sw, baseVerts.getValue(v), topVerts.getValue(v)) ?: return null
            }
            ConeWallRails(baseVerts, topVerts, rails)
        }
    }

    private fun alternatingVertexUses(
        uses: List<Coedge>,
        baseCircleOf: Map<Coedge, Circle>,
    ): Pair<Map<Vertex, Coedge>, Map<Vertex, Coedge>>? {
        val vCircUse = LinkedHashMap<Vertex, Coedge>()
        val vSideUse = LinkedHashMap<Vertex, Coedge>()
        for (i in uses.indices) {
            val prev = uses[(i + uses.lastIndex) % uses.size]
            val curr = uses[i]
            val pIsC = prev in baseCircleOf
            if (pIsC == (curr in baseCircleOf)) return null
            vCircUse[curr.startVertex] = if (pIsC) prev else curr
            vSideUse[curr.startVertex] = if (pIsC) curr else prev
        }
        return vCircUse to vSideUse
    }

    private fun solveLayerVertices(
        vertices: List<Vertex>,
        surf: Cone,
        circles: Map<Coedge, Circle>,
        edgeWall: Map<Coedge, Face>,
        vertexUses: Pair<Map<Vertex, Coedge>, Map<Vertex, Coedge>>,
    ): Map<Vertex, Vertex>? = vertices.associateWith { v ->
        val pos = solveConeWallCorner(
            surf,
            circles.getValue(vertexUses.first.getValue(v)),
            edgeWall.getValue(vertexUses.second.getValue(v)).surface,
            surf.frame,
            v.position,
        ) ?: return null
        Vertex(pos)
    }

    private fun assembleConeWallSlab(setup: ConeWallSetup, railInfo: ConeWallRails, out: Boolean): Pair<Body, Surface>? {
        val panels = mutableListOf<Face>()
        val baseCos = mutableListOf<Coedge>()
        val topCos = mutableListOf<Coedge>()
        for ((idx, use) in setup.uses.withIndex()) {
            val (eBase, eTop, panel) = coneWallPanel(setup, railInfo, use, idx, out) ?: return null
            panels += panel
            baseCos += Coedge(eBase, use.forward)
            topCos += Coedge(eTop, use.forward)
        }
        val face = setup.face
        val bottomFace = if (out) {
            Face(setup.baseSurf, !face.forward, listOf(Loop(baseCos).reversed()), FaceName("${face.name.value}~base"))
        } else {
            Face(setup.baseSurf, face.forward, listOf(Loop(baseCos)), FaceName("${face.name.value}~base"))
        }
        val topFace = if (out) {
            Face(setup.topSurf, face.forward, listOf(Loop(topCos)), face.name, face.origins)
        } else {
            Face(setup.topSurf, !face.forward, listOf(Loop(topCos).reversed()), face.name, face.origins)
        }
        val slab = Body(listOf(bottomFace, topFace) + panels)
        return if (BodyCheck.findings(slab, fit).isEmpty()) slab to setup.topSurf else null
    }

    private fun coneWallPanel(
        setup: ConeWallSetup,
        railInfo: ConeWallRails,
        use: Coedge,
        idx: Int,
        out: Boolean,
    ): Triple<Edge, Edge, Face>? {
        val edge = use.edge
        val wall = setup.edgeWall.getValue(use)
        val vb = railInfo.baseVerts.getValue(edge.startVertex) to railInfo.baseVerts.getValue(edge.endVertex)
        val vt = railInfo.topVerts.getValue(edge.startVertex) to railInfo.topVerts.getValue(edge.endVertex)
        val (eBase, eTop) = if (use in setup.baseCircleOf) {
            arcEdge(setup.baseCircleOf.getValue(use), vb, edge) to arcEdge(setup.topCircleOf.getValue(use), vt, edge)
        } else {
            coneSideMeetingEdge(edge, setup.baseSurf, wall.surface, vb) to coneSideMeetingEdge(edge, setup.topSurf, wall.surface, vt)
        }
        val half = 0.5
        val tangent = eBase.curve.derivative((eBase.start + eBase.end) * half) * (if (eBase.start <= eBase.end) 1.0 else -1.0)
        val delta = eTop.midpoint - eBase.midpoint
        if (tangent.length <= fit.linear || delta.length <= fit.linear) return null
        val fwd = ((wall.surface.normal(wall.surface.parameters(eBase.midpoint)) dot (tangent cross delta)) > 0.0) == use.forward
        val rStart = railInfo.rails.getValue(if (use.forward) edge.startVertex else edge.endVertex)
        val rEnd = railInfo.rails.getValue(if (use.forward) edge.endVertex else edge.startVertex)
        val pLoop = Loop(listOf(Coedge(eBase, use.forward), Coedge(rEnd, true), Coedge(eTop, !use.forward), Coedge(rStart, false)))
        val panel = Face(
            wall.surface,
            if (out) fwd else !fwd,
            listOf(if (out) pLoop else pLoop.reversed()),
            FaceName("${setup.face.name.value}~bslab$idx"),
        )
        return Triple(eBase, eTop, panel)
    }

    private fun arcEdge(circle: Circle, verts: Pair<Vertex, Vertex>, refEdge: Edge): Edge {
        val p0 = circle.parameter(verts.first.position)
        var p1 = circle.parameter(verts.second.position)
        val want = refEdge.end - refEdge.start
        while (p1 - p0 - want > PI) p1 -= TWO_PI
        while (p1 - p0 - want < -PI) p1 += TWO_PI
        return Edge(circle, p0, p1, verts.first, verts.second)
    }

    private fun coaxialCircleBetween(a: Surface, b: Surface, axisFrame: Frame, refCircle: Circle): Circle? {
        val (z, r) = when {
            a is Plane && b !is Plane -> planeCoaxialMeeting(a, b, axisFrame)
            b is Plane && a !is Plane -> planeCoaxialMeeting(b, a, axisFrame)
            else -> conePairCoaxialMeeting(a, b, axisFrame)
        } ?: return null
        return if (r <= fit.linear) null else Circle(Frame(axisFrame.origin + axisFrame.z * z, refCircle.frame.x, refCircle.frame.y), r)
    }

    private fun coneParamsOnAxis(s: Surface, axisFrame: Frame): Pair<Double, Double>? {
        val tol4 = fit.linear * 4.0
        return when (s) {
            is Cone -> {
                val aligned = (s.frame.z cross axisFrame.z).length <= fit.angular && axisFrame.offAxis(s.frame.origin) <= tol4
                if (!aligned) return null
                val zOff = (s.frame.origin - axisFrame.origin) dot axisFrame.z
                val slope = s.slope * if ((s.frame.z dot axisFrame.z) >= 0.0) 1.0 else -1.0
                (s.radius - zOff * slope) to slope
            }
            is Cylinder -> {
                val aligned = (s.frame.z cross axisFrame.z).length <= fit.angular && axisFrame.offAxis(s.frame.origin) <= tol4
                if (aligned) s.radius to 0.0 else null
            }
            else -> null
        }
    }

    private fun planeCoaxialMeeting(plane: Plane, other: Surface, axisFrame: Frame): Pair<Double, Double>? {
        val aligned = (plane.frame.z cross axisFrame.z).length <= fit.angular
        val (r0, slope) = (if (aligned) coneParamsOnAxis(other, axisFrame) else null) ?: return null
        val zP = (plane.frame.origin - axisFrame.origin) dot axisFrame.z
        return zP to (r0 + zP * slope)
    }

    private fun conePairCoaxialMeeting(a: Surface, b: Surface, axisFrame: Frame): Pair<Double, Double>? {
        val pA = coneParamsOnAxis(a, axisFrame)
        val pB = coneParamsOnAxis(b, axisFrame)
        if (pA == null || pB == null) return null
        val denom = pA.second - pB.second
        if (abs(denom) <= fit.angular) return null
        val zM = (pB.first - pA.first) / denom
        return zM to (pA.first + zM * pA.second)
    }

    private fun solveConeWallCorner(surf: Cone, circle: Circle, sideWall: Surface, axisFrame: Frame, seedPos: Vec3): Vec3? {
        val axis = axisFrame.z
        val vRel = seedPos - axisFrame.origin
        val rad = vRel - axis * (vRel dot axis)
        val p = rad.takeIf { it.length > fit.linear }
            ?.let { Meeting(surf, sideWall).projection(circle.frame.origin + it.normalized() * circle.radius, axis) }
            ?: return null
        val tol2 = fit.linear * 2.0
        val ok = abs(surf.signedDistance(p)) <= tol2 &&
            abs(sideWall.signedDistance(p)) <= tol2 &&
            abs((p - circle.frame.origin) dot axis) <= tol2
        return p.takeIf { ok }
    }

    private fun hermiteMeetingRail(a: Surface, b: Surface, v0: Vertex, v1: Vertex): Edge? {
        val delta = v1.position - v0.position
        val dist = delta.length
        if (dist <= fit.linear) return null
        val dir = delta / dist
        val meeting = Meeting(a, b)
        val minStep = 1e-6
        val maxStep = 1e-3
        val endSnap = 1e-12
        val fitScale = 0.125
        val h = sqrt(fit.linear / max(dist, 1.0)).coerceIn(minStep, maxStep)
        fun pAt(u: Double): Vec3 = when {
            u <= endSnap -> v0.position
            u >= 1.0 - endSnap -> v1.position
            else -> {
                val q = v0.position + delta * u
                meeting.projection(q, dir) ?: meeting.nearestOnSheets(q, null, null)?.point ?: q
            }
        }
        fun dAt(u: Double): Vec3 {
            val lo = max(0.0, u - h)
            val hi = min(1.0, u + h)
            return (pAt(hi) - pAt(lo)) / (hi - lo)
        }
        val curve = hermitesThrough(listOf(::pAt to ::dAt), 0.0, 1.0, fit.linear * fitScale).single()
        return Edge(curve, 0.0, 1.0, v0, v1)
    }

    private fun coneSideMeetingEdge(edge: Edge, surf: Cone, wall: Surface, verts: Pair<Vertex, Vertex>): Edge {
        val axis = surf.frame.z
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val span = hi - lo
        val pLo = if (edge.start <= edge.end) verts.first else verts.second
        val pHi = if (edge.start <= edge.end) verts.second else verts.first
        val meeting = Meeting(surf, wall)
        val minStep = 1e-6
        val maxStep = 1e-3
        val endEps = fit.linear * maxStep
        val fitScale = 0.125
        val h = span * sqrt(fit.linear / max(span, 1.0)).coerceIn(minStep, maxStep)
        val zLo = (pLo.position - surf.frame.origin) dot axis
        val zHi = (pHi.position - surf.frame.origin) dot axis
        fun pAt(t: Double): Vec3 = when {
            t <= lo + endEps -> pLo.position
            t >= hi - endEps -> pHi.position
            else -> {
                val z = zLo + (zHi - zLo) * ((t - lo) / span)
                val rad = (edge.curve.point(t) - surf.frame.origin).let { it - axis * (it dot axis) }
                val guess = surf.frame.origin + axis * z + rad.normalized() * (surf.radius + z * surf.slope)
                meeting.projection(guess, axis) ?: meeting.nearestOnSheets(guess, null, null)?.point ?: guess
            }
        }
        fun dAt(t: Double): Vec3 {
            val a = max(lo, t - h)
            val b = min(hi, t + h)
            return (pAt(b) - pAt(a)) / (b - a)
        }
        val curve = hermitesThrough(listOf(::pAt to ::dAt), lo, hi, fit.linear * fitScale).single()
        return if (edge.start <= edge.end) Edge(curve, lo, hi, pLo, pHi) else Edge(curve, hi, lo, pHi, pLo)
    }
}

private class SurfaceSlabBuilder(private val body: Body, private val fit: Tolerance) {
    private class SlabRig(
        val face: Face,
        val baseSurf: Surface,
        val topSurf: Surface,
        val fromAdv: Double,
        val toAdv: Double,
        val out: Boolean,
    ) {
        val baseVerts = LinkedHashMap<Vertex, Vertex>()
        val topVerts = LinkedHashMap<Vertex, Vertex>()
        val rails = LinkedHashMap<Vertex, Edge>()
        val baseEdges = LinkedHashMap<Edge, Edge>()
        val topEdges = LinkedHashMap<Edge, Edge>()
        val panels = mutableListOf<Face>()
        var panelIdx = 0
    }

    fun buildSlabBetween(face: Face, fromDistance: Double, toDistance: Double): Pair<Body, Surface>? {
        if (abs(toDistance - fromDistance) <= fit.linear) return null
        return when (val s = face.surface) {
            is Plane -> prismSlabBetween(face, fromDistance, toDistance)
            is BSplineSurface -> bsplineSlabBetween(face, s, 0.0, fromDistance to toDistance)
            is OffsetSurface -> bsplineSlabBetween(face, s.base, s.distance, fromDistance to toDistance)
            else -> curvedSlabBetween(face, fromDistance, toDistance)
        }
    }

    private fun prismSlabBetween(face: Face, fromDistance: Double, toDistance: Double): Pair<Body, Surface>? {
        val (frame, profile) = Prisms.outline(face, fit).orNull() ?: return null
        val low = min(fromDistance, toDistance)
        val high = max(fromDistance, toDistance)
        val start = frame.copy(origin = frame.origin + frame.z * low)
        val prism = Prisms.of(start, profile, high - low, "${face.name.value}~slab", fit).orNull()
            ?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            ?: return null
        val landing = offsetSurface(face, if (face.forward) toDistance else -toDistance, fit)
        return landing?.let { prism to it }
    }

    private fun curvedSlabBetween(face: Face, fromDistance: Double, toDistance: Double): Pair<Body, Surface>? {
        val fromAdv = if (face.forward) fromDistance else -fromDistance
        val toAdv = if (face.forward) toDistance else -toDistance
        val baseSurf = offsetSurface(face, fromAdv, fit)
        val topSurf = offsetSurface(face, toAdv, fit)
        val uses = face.loops.flatMap { it.coedges }
        if (baseSurf == null || topSurf == null || uses.isEmpty()) return null
        val rig = SlabRig(face, baseSurf, topSurf, fromAdv, toAdv, toDistance > fromDistance)
        return if (!populateRigRails(rig, uses)) {
            null
        } else {
            buildCurvedSlabLoops(rig)?.let { (baseLoops, topLoops) -> finishCurvedSlab(rig, baseLoops, topLoops) }
        }
    }

    private fun populateRigRails(rig: SlabRig, uses: List<Coedge>): Boolean {
        val vertices = uses.filterNot { it.edge.isClosed }.flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }.distinct()
        for (v in vertices) {
            val a = Vertex(rig.baseSurf.point(rig.baseSurf.parameters(v.position)))
            val b = Vertex(rig.topSurf.point(rig.topSurf.parameters(v.position)))
            val delta = b.position - a.position
            if (delta.length <= fit.linear) return false
            rig.baseVerts[v] = a
            rig.topVerts[v] = b
            rig.rails[v] = Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
        }
        return true
    }

    private fun buildCurvedSlabLoops(rig: SlabRig): Pair<List<Loop>, List<Loop>>? {
        val baseLoops = mutableListOf<Loop>()
        val topLoops = mutableListOf<Loop>()
        for (loop in rig.face.loops) {
            val baseCos = mutableListOf<Coedge>()
            val topCos = mutableListOf<Coedge>()
            for (use in loop.coedges) {
                if (!appendCurvedSlabEdge(rig, use, baseCos, topCos)) return null
            }
            baseLoops += Loop(baseCos)
            topLoops += Loop(topCos)
        }
        return baseLoops to topLoops
    }

    private fun appendCurvedSlabEdge(rig: SlabRig, use: Coedge, baseCos: MutableList<Coedge>, topCos: MutableList<Coedge>): Boolean {
        val edge = use.edge
        val analytic = analyticWallBetween(rig, edge)
        if (analytic == null && edge.isClosed) {
            val split = splitClosedHermiteEdge(rig, edge, use.forward) ?: return false
            rig.panels += split.first
            baseCos += split.second
            topCos += split.third
            rig.panelIdx += split.first.size
            return true
        }
        val (eBase, eTop, surf) = if (analytic != null) {
            Triple(rig.baseEdges.getOrPut(edge) { analytic.first }, rig.topEdges.getOrPut(edge) { analytic.second }, analytic.third)
        } else {
            projectedWallBetween(rig, edge)
        }
        val panel = buildSlabPanel(rig, use, Triple(eBase, eTop, surf))
        if (panel != null) {
            rig.panels += panel
            baseCos += Coedge(eBase, use.forward)
            topCos += Coedge(eTop, use.forward)
        }
        return panel != null
    }

    private fun projectedWallBetween(rig: SlabRig, edge: Edge): Triple<Edge, Edge, Surface> {
        val low = min(edge.start, edge.end)
        val high = max(edge.start, edge.end)
        val cBase = ContactCurve(edge.curve, rig.baseSurf)
        val cTop = ContactCurve(edge.curve, rig.topSurf)
        val vLoOrig = if (edge.start <= edge.end) edge.startVertex else edge.endVertex
        val vHiOrig = if (edge.start <= edge.end) edge.endVertex else edge.startVertex
        val bLo = rig.baseVerts.getValue(vLoOrig)
        val bHi = rig.baseVerts.getValue(vHiOrig)
        val tLo = rig.topVerts.getValue(vLoOrig)
        val tHi = rig.topVerts.getValue(vHiOrig)
        val errB = (bLo.position - cBase.point(low)) to (bHi.position - cBase.point(high))
        val errT = (tLo.position - cTop.point(low)) to (tHi.position - cTop.point(high))
        val maxErr = max(max(errB.first.length, errB.second.length), max(errT.first.length, errT.second.length))
        val halfTol = fit.linear * 0.5
        if (maxErr <= halfTol || high - low <= fit.linear) {
            val eb = rig.baseEdges.getOrPut(edge) {
                Edge(cBase, edge.start, edge.end, rig.baseVerts.getValue(edge.startVertex), rig.baseVerts.getValue(edge.endVertex))
            }
            val et = rig.topEdges.getOrPut(edge) {
                Edge(cTop, edge.start, edge.end, rig.topVerts.getValue(edge.startVertex), rig.topVerts.getValue(edge.endVertex))
            }
            return Triple(eb, et, Ruled(cBase, cTop, low..high))
        }
        return clampedHermiteWall(rig, edge, (bLo to bHi) to (tLo to tHi), errB to errT, cBase to cTop)
    }

    private fun clampedHermiteWall(
        rig: SlabRig,
        edge: Edge,
        endVerts: Pair<Pair<Vertex, Vertex>, Pair<Vertex, Vertex>>,
        errs: Pair<Pair<Vec3, Vec3>, Pair<Vec3, Vec3>>,
        contacts: Pair<ContactCurve, ContactCurve>,
    ): Triple<Edge, Edge, Surface> {
        val low = min(edge.start, edge.end)
        val high = max(edge.start, edge.end)
        val span = high - low
        val minStep = 1e-6
        val maxStep = 1e-3
        val fitScale = 0.125
        val cubic = 3
        val h = span * sqrt(fit.linear / max(span, 1.0)).coerceIn(minStep, maxStep)
        fun clamped(c: ContactCurve, s: Surface, err: Pair<Vec3, Vec3>, t: Double): Vec3 {
            val u = (t - low) / span
            val blend = u * u * (cubic.toDouble() - 2.0 * u)
            return s.point(s.parameters(c.point(t) + err.first * (1.0 - blend) + err.second * blend))
        }
        fun pB(t: Double) = clamped(contacts.first, rig.baseSurf, errs.first, t)
        fun pT(t: Double) = clamped(contacts.second, rig.topSurf, errs.second, t)
        fun deriv(fn: (Double) -> Vec3, t: Double): Vec3 {
            val a = max(low, t - h)
            val b = min(high, t + h)
            return (fn(b) - fn(a)) / (b - a)
        }
        val pairs = listOf(::pB to { t: Double -> deriv(::pB, t) }, ::pT to { t: Double -> deriv(::pT, t) })
        val (sB, sT) = hermitesThrough(pairs, low, high, fit.linear * fitScale)
        val (bVerts, tVerts) = endVerts
        val eb = rig.baseEdges.getOrPut(edge) {
            if (edge.start <= edge.end) {
                Edge(sB, low, high, bVerts.first, bVerts.second)
            } else {
                Edge(sB, high, low, bVerts.second, bVerts.first)
            }
        }
        val et = rig.topEdges.getOrPut(edge) {
            if (edge.start <= edge.end) {
                Edge(sT, low, high, tVerts.first, tVerts.second)
            } else {
                Edge(sT, high, low, tVerts.second, tVerts.first)
            }
        }
        val wallSurf = BSplineSurface(cubic, 1, sB.knots, listOf(0.0, 0.0, 1.0, 1.0), sB.points.zip(sT.points) { a, b -> listOf(a, b) })
        return Triple(eb, et, wallSurf)
    }

    private fun buildSlabPanel(rig: SlabRig, use: Coedge, parts: Triple<Edge, Edge, Surface>): Face? {
        val (eBase, eTop, surf) = parts
        val half = 0.5
        val dirSign = if (eBase.start <= eBase.end) 1.0 else -1.0
        val tangent = eBase.curve.derivative((eBase.start + eBase.end) * half) * dirSign
        val delta = eTop.midpoint - eBase.midpoint
        if (tangent.length <= fit.linear || delta.length <= fit.linear) return null
        val fwd = ((surf.normal(surf.parameters(eBase.midpoint)) dot (tangent cross delta)) > 0.0) == use.forward
        val panelLoops = if (use.edge.isClosed) {
            listOf(Loop(listOf(Coedge(eBase, use.forward))), Loop(listOf(Coedge(eTop, !use.forward))))
        } else {
            val rStart = rig.rails.getValue(if (use.forward) use.edge.startVertex else use.edge.endVertex)
            val rEnd = rig.rails.getValue(if (use.forward) use.edge.endVertex else use.edge.startVertex)
            listOf(Loop(listOf(Coedge(eBase, use.forward), Coedge(rEnd, true), Coedge(eTop, !use.forward), Coedge(rStart, false))))
        }
        val fn = FaceName("${rig.face.name.value}~bslab${rig.panelIdx++}")
        return Face(surf, if (rig.out) fwd else !fwd, if (rig.out) panelLoops else panelLoops.map { it.reversed() }, fn)
    }

    private fun finishCurvedSlab(rig: SlabRig, baseLoops: List<Loop>, topLoops: List<Loop>): Pair<Body, Surface>? {
        val face = rig.face
        val bottomFace = if (rig.out) {
            Face(rig.baseSurf, !face.forward, baseLoops.map { it.reversed() }, FaceName("${face.name.value}~base"))
        } else {
            Face(rig.baseSurf, face.forward, baseLoops, FaceName("${face.name.value}~base"))
        }
        val topFace = if (rig.out) {
            Face(rig.topSurf, face.forward, topLoops, face.name, face.origins)
        } else {
            Face(rig.topSurf, !face.forward, topLoops.map { it.reversed() }, face.name, face.origins)
        }
        val mergedPanels = if (rig.panels.none { it.surface is Ruled || it.surface is BSplineSurface }) {
            Simplifier(fit).mergeFaces(rig.panels)
        } else {
            rig.panels
        }
        val slab = Body(listOf(bottomFace, topFace) + mergedPanels)
        return if (BodyCheck.findings(slab, fit).isEmpty()) slab to rig.topSurf else null
    }

    /** Splits a closed non-analytic edge into two open halves with Hermite degree-(3, 1) B-spline side walls. */
    private fun splitClosedHermiteEdge(rig: SlabRig, edge: Edge, useForward: Boolean): Triple<List<Face>, List<Coedge>, List<Coedge>>? {
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val half = 0.5
        val mid = (lo + hi) * half
        fun pOn(s: Surface, t: Double) = s.point(s.parameters(edge.curve.point(t)))
        val v0B = Vertex(pOn(rig.baseSurf, lo))
        val vMB = Vertex(pOn(rig.baseSurf, mid))
        val v0T = Vertex(pOn(rig.topSurf, lo))
        val vMT = Vertex(pOn(rig.topSurf, mid))
        val d0 = v0T.position - v0B.position
        val dM = vMT.position - vMB.position
        if (hi - lo <= fit.linear || d0.length <= fit.linear || dM.length <= fit.linear) return null
        val r0 = Edge(Line(v0B.position, d0.normalized()), 0.0, d0.length, v0B, v0T)
        val rM = Edge(Line(vMB.position, dM.normalized()), 0.0, dM.length, vMB, vMT)
        val evals = { t: Double -> pOn(rig.baseSurf, t) } to { t: Double -> pOn(rig.topSurf, t) }
        val halfA = hermiteHalfPair(lo to mid, v0B to vMB, v0T to vMT, evals, fit)
        val halfB = hermiteHalfPair(mid to hi, vMB to v0B, vMT to v0T, evals, fit)
        if (halfA == null || halfB == null) return null
        val origInc = (edge.start <= edge.end) == useForward
        val items = if (origInc) {
            listOf(Triple(halfA.first, halfA.second, r0 to rM), Triple(halfB.first, halfB.second, rM to r0))
        } else {
            listOf(Triple(halfB.first, halfB.second, r0 to rM), Triple(halfA.first, halfA.second, rM to r0))
        }
        return buildSplitHermitePanels(items, origInc to rig.out, "${rig.face.name.value}~bslab", rig.panelIdx, fit)
    }

    private class PlaneSlabRig(
        val face: Face,
        val basePlane: Plane,
        val topPlane: Plane,
        val tBase: Transform,
        val tTop: Transform,
        val delta: Vec3,
    ) {
        val baseVerts = LinkedHashMap<Vertex, Vertex>()
        val topVerts = LinkedHashMap<Vertex, Vertex>()
        val rails = LinkedHashMap<Vertex, Edge>()
        val baseEdges = LinkedHashMap<Edge, Edge>()
        val topEdges = LinkedHashMap<Edge, Edge>()
    }

    /**
     * Builds an exact closed prism for a flat [Plane] face directly from its 3D edges, smoothly clamping any edge whose
     * curve endpoints lie outside [fit] of its vertices onto the plane so the resulting slab passes [BodyCheck].
     */
    fun planeSlabBetween(face: Face, fromDistance: Double, toDistance: Double): Pair<Body, Surface>? {
        val plane = (if (abs(toDistance - fromDistance) > fit.linear) face.surface as? Plane else null) ?: return null
        val n = if (face.forward) plane.frame.z else -plane.frame.z
        val tBase = Transform.translation(n * fromDistance)
        val tTop = Transform.translation(n * toDistance)
        val rig = PlaneSlabRig(face, plane.transformed(tBase), plane.transformed(tTop), tBase, tTop, n * (toDistance - fromDistance))
        val uses = face.loops.flatMap { it.coedges }
        if (uses.isEmpty() || !populatePlaneRig(rig, uses)) return null
        val out = toDistance > fromDistance
        val panels = uses.mapIndexed { i, use -> planeSlabPanel(rig, use, i, out) ?: return null }
        val baseLoops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(rig.baseEdges.getValue(it.edge), it.forward) }) }
        val topLoops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(rig.topEdges.getValue(it.edge), it.forward) }) }
        val bottomFace = if (out) {
            Face(rig.basePlane, !face.forward, baseLoops.map { it.reversed() }, FaceName("${face.name.value}~base"))
        } else {
            Face(rig.basePlane, face.forward, baseLoops, FaceName("${face.name.value}~base"))
        }
        val topFace = if (out) {
            Face(rig.topPlane, face.forward, topLoops, face.name, face.origins)
        } else {
            Face(rig.topPlane, !face.forward, topLoops.map { it.reversed() }, face.name, face.origins)
        }
        val slab = Body(listOf(bottomFace, topFace) + panels)
        return if (BodyCheck.findings(slab, fit).isEmpty()) slab to rig.topPlane else null
    }

    private fun populatePlaneRig(rig: PlaneSlabRig, uses: List<Coedge>): Boolean {
        val vertices = uses.filterNot { it.edge.isClosed }.flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }.distinct()
        for (v in vertices) {
            val a = Vertex(rig.basePlane.point(rig.basePlane.parameters(rig.tBase.point(v.position))))
            val b = Vertex(rig.topPlane.point(rig.topPlane.parameters(rig.tTop.point(v.position))))
            val d = b.position - a.position
            if (d.length <= fit.linear) return false
            rig.baseVerts[v] = a
            rig.topVerts[v] = b
            rig.rails[v] = Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
        }
        return true
    }

    private fun planeSlabPanel(rig: PlaneSlabRig, use: Coedge, i: Int, out: Boolean): Face? {
        val edge = use.edge
        val rawBase = edge.curve.transformed(rig.tBase)
        val rawTop = edge.curve.transformed(rig.tTop)
        val halfTol = fit.linear * 0.5
        val needClamp = !edge.isClosed && (
            rawBase.point(edge.start).distanceTo(rig.baseVerts.getValue(edge.startVertex).position) > halfTol ||
                rawBase.point(edge.end).distanceTo(rig.baseVerts.getValue(edge.endVertex).position) > halfTol
            )
        val (eb, et, surf) = if (!needClamp) {
            directPlaneEdgeWall(rig, edge, rawBase, rawTop)
        } else {
            clampedPlaneEdgeWall(rig, edge, rawBase)
        } ?: return null
        val half = 0.5
        val tangent = eb.curve.derivative((eb.start + eb.end) * half) * (if (eb.start <= eb.end) 1.0 else -1.0)
        if (tangent.length <= fit.linear) return null
        val fwd = ((surf.normal(surf.parameters(eb.midpoint)) dot (tangent cross rig.delta)) > 0.0) == use.forward
        val panelLoops = if (edge.isClosed) {
            listOf(Loop(listOf(Coedge(eb, use.forward))), Loop(listOf(Coedge(et, !use.forward))))
        } else {
            val rStart = rig.rails.getValue(if (use.forward) edge.startVertex else edge.endVertex)
            val rEnd = rig.rails.getValue(if (use.forward) edge.endVertex else edge.startVertex)
            listOf(Loop(listOf(Coedge(eb, use.forward), Coedge(rEnd, true), Coedge(et, !use.forward), Coedge(rStart, false))))
        }
        val finalLoops = if (out) panelLoops else panelLoops.map { it.reversed() }
        return Face(surf, if (out) fwd else !fwd, finalLoops, FaceName("${rig.face.name.value}~ps$i"))
    }

    private fun directPlaneEdgeWall(
        rig: PlaneSlabRig,
        edge: Edge,
        rawBase: dittocad.kernel.geometry.Curve,
        rawTop: dittocad.kernel.geometry.Curve,
    ): Triple<Edge, Edge, Surface>? {
        val eb0 = rig.baseEdges.getOrPut(edge) {
            if (edge.isClosed) {
                val p = rig.basePlane.point(rig.basePlane.parameters(rawBase.point(edge.start)))
                Vertex(p).let { Edge(rawBase, edge.start, edge.end, it, it) }
            } else {
                Edge(rawBase, edge.start, edge.end, rig.baseVerts.getValue(edge.startVertex), rig.baseVerts.getValue(edge.endVertex))
            }
        }
        val et0 = rig.topEdges.getOrPut(edge) {
            if (edge.isClosed) {
                val p = rig.topPlane.point(rig.topPlane.parameters(rawTop.point(edge.start)))
                Vertex(p).let { Edge(rawTop, edge.start, edge.end, it, it) }
            } else {
                Edge(rawTop, edge.start, edge.end, rig.topVerts.getValue(edge.startVertex), rig.topVerts.getValue(edge.endVertex))
            }
        }
        val surf: Surface = when (rawBase) {
            is Line -> (rawBase.direction cross rig.delta).takeIf { it.length > fit.angular * rig.delta.length }
                ?.let { Plane(Frame.fromZ(rawBase.origin, it.normalized())) } ?: return null
            is Circle -> Cylinder(rawBase.frame, rawBase.radius)
            is BSplineCurve -> {
                val tb = rawTop as BSplineCurve
                BSplineSurface(
                    rawBase.degree,
                    1,
                    rawBase.knots,
                    listOf(0.0, 0.0, 1.0, 1.0),
                    rawBase.points.zip(tb.points) { a, b -> listOf(a, b) },
                    rawBase.weights?.map { listOf(it, it) },
                )
            }
            else -> Ruled(rawBase, rawTop, min(edge.start, edge.end)..max(edge.start, edge.end))
        }
        return Triple(eb0, et0, surf)
    }

    private fun clampedPlaneEdgeWall(rig: PlaneSlabRig, edge: Edge, rawBase: dittocad.kernel.geometry.Curve): Triple<Edge, Edge, Surface>? {
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val span = hi - lo
        if (span <= fit.linear) return null
        val vLo = rig.baseVerts.getValue(if (edge.start <= edge.end) edge.startVertex else edge.endVertex)
        val vHi = rig.baseVerts.getValue(if (edge.start <= edge.end) edge.endVertex else edge.startVertex)
        val vLoT = rig.topVerts.getValue(if (edge.start <= edge.end) edge.startVertex else edge.endVertex)
        val vHiT = rig.topVerts.getValue(if (edge.start <= edge.end) edge.endVertex else edge.startVertex)
        fun snap(p: Vec3) = rig.basePlane.point(rig.basePlane.parameters(p))
        val errLo = vLo.position - snap(rawBase.point(lo))
        val errHi = vHi.position - snap(rawBase.point(hi))
        val minStep = 1e-6
        val maxStep = 1e-3
        val cubic = 3.0
        val h = span * sqrt(fit.linear / max(span, 1.0)).coerceIn(minStep, maxStep)
        fun pB(t: Double): Vec3 {
            val u = (t - lo) / span
            val s = u * u * (cubic - 2.0 * u)
            return snap(rawBase.point(t)) + errLo * (1.0 - s) + errHi * s
        }
        fun dB(t: Double): Vec3 {
            val a = max(lo, t - h)
            val b = min(hi, t + h)
            return (pB(b) - pB(a)) / (b - a)
        }
        val cB = hermitesThrough(listOf(::pB to ::dB), lo, hi, fit.linear).single()
        val cT = cB.transformed(Transform.translation(rig.delta))
        val eb0 = rig.baseEdges.getOrPut(edge) { if (edge.start <= edge.end) Edge(cB, lo, hi, vLo, vHi) else Edge(cB, hi, lo, vHi, vLo) }
        val et0 = rig.topEdges.getOrPut(edge) { if (edge.start <= edge.end) Edge(cT, lo, hi, vLoT, vHiT) else Edge(cT, hi, lo, vHiT, vLoT) }
        val surf = BSplineSurface(cB.degree, 1, cB.knots, listOf(0.0, 0.0, 1.0, 1.0), cB.points.zip(cT.points) { a, b -> listOf(a, b) })
        return Triple(eb0, et0, surf)
    }

    /** Exact analytic base/top edges and side surface for generator lines and coaxial/meridian circles between two offsets. */
    private fun analyticWallBetween(rig: SlabRig, edge: Edge): Triple<Edge, Edge, Surface>? = when (val curve = edge.curve) {
        is Line -> analyticLineWall(rig, edge)
        is Circle -> analyticCircleWall(rig, edge, curve)
        else -> null
    }

    private fun analyticLineWall(rig: SlabRig, edge: Edge): Triple<Edge, Edge, Surface>? {
        if (edge.isClosed || (rig.face.surface !is Cylinder && rig.face.surface !is Cone)) return null
        val aBase = rig.baseVerts.getValue(edge.startVertex)
        val bBase = rig.baseVerts.getValue(edge.endVertex)
        val aTop = rig.topVerts.getValue(edge.startVertex)
        val bTop = rig.topVerts.getValue(edge.endVertex)
        val shiftA = aTop.position - aBase.position
        val shiftB = bTop.position - bBase.position
        val baseVec = bBase.position - aBase.position
        val topVec = bTop.position - aTop.position
        val cross = baseVec cross shiftA
        val valid = shiftA.distanceTo(shiftB) <= fit.linear &&
            baseVec.length > fit.linear &&
            topVec.length > fit.linear &&
            cross.length > fit.angular * baseVec.length * shiftA.length
        return if (valid) {
            val eBase = Edge(Line(aBase.position, baseVec.normalized()), 0.0, baseVec.length, aBase, bBase)
            val eTop = Edge(Line(aTop.position, topVec.normalized()), 0.0, topVec.length, aTop, bTop)
            Triple(eBase, eTop, Plane(Frame.fromZ(aBase.position, cross.normalized())))
        } else {
            null
        }
    }

    private fun analyticCircleWall(rig: SlabRig, edge: Edge, curve: Circle): Triple<Edge, Edge, Surface>? {
        val (alongBase, acrossBase) = circleShift(rig.face.surface, curve, rig.fromAdv) ?: return null
        val (alongTop, acrossTop) = circleShift(rig.face.surface, curve, rig.toAdv) ?: return null
        val rBase = curve.radius + acrossBase
        val rTop = curve.radius + acrossTop
        if (rBase <= fit.linear || rTop <= fit.linear) return null
        val cBase = Circle(curve.frame.copy(origin = curve.frame.origin + curve.frame.z * alongBase), rBase)
        val cTop = Circle(curve.frame.copy(origin = curve.frame.origin + curve.frame.z * alongTop), rTop)
        val (eBase, eTop) = circleWallEdges(rig, edge, cBase, cTop) ?: return null
        val dAlong = alongTop - alongBase
        val dAcross = acrossTop - acrossBase
        val wallSurf = when {
            abs(dAlong) <= fit.linear -> Plane(cBase.frame)
            abs(dAcross) <= fit.linear -> Cylinder(cBase.frame, rBase)
            else -> Cone(cBase.frame, rBase, dAcross / dAlong)
        }
        return Triple(eBase, eTop, wallSurf)
    }

    private fun circleWallEdges(rig: SlabRig, edge: Edge, cBase: Circle, cTop: Circle): Pair<Edge, Edge>? {
        if (edge.isClosed) {
            val vb = Vertex(cBase.point(edge.start))
            val vt = Vertex(cTop.point(edge.start))
            return Edge(cBase, edge.start, edge.end, vb, vb) to Edge(cTop, edge.start, edge.end, vt, vt)
        }
        val aBase = rig.baseVerts.getValue(edge.startVertex)
        val bBase = rig.baseVerts.getValue(edge.endVertex)
        val aTop = rig.topVerts.getValue(edge.startVertex)
        val bTop = rig.topVerts.getValue(edge.endVertex)
        val tol4 = fit.linear * 4.0
        val okBase = cBase.point(edge.start).distanceTo(aBase.position) <= tol4 && cBase.point(edge.end).distanceTo(bBase.position) <= tol4
        val okTop = cTop.point(edge.start).distanceTo(aTop.position) <= tol4 && cTop.point(edge.end).distanceTo(bTop.position) <= tol4
        return if (okBase && okTop) {
            Edge(cBase, edge.start, edge.end, aBase, bBase) to Edge(cTop, edge.start, edge.end, aTop, bTop)
        } else {
            null
        }
    }

    private fun circleShift(surface: Surface, circle: Circle, advance: Double): Pair<Double, Double>? {
        val axis = circle.frame.z
        val centre = circle.frame.origin
        fun coaxial(frame: Frame) = (axis cross frame.z).length <= fit.angular && frame.offAxis(centre) <= fit.linear
        fun components(height: Double, radius: Double, size: Double): Pair<Double, Double> {
            fun scaled(value: Double) = if (abs(value) <= size * fit.angular) 0.0 else value * advance / size
            return scaled(height) to scaled(radius)
        }
        return when (surface) {
            is Cylinder -> (0.0 to advance).takeIf { coaxial(surface.frame) }
            is Cone -> if (coaxial(surface.frame)) {
                val across = advance / hypot(1.0, surface.slope)
                (-surface.slope * across * (axis dot surface.frame.z)) to across
            } else {
                null
            }
            is Sphere -> if (circle.frame.offAxis(surface.frame.origin) <= fit.linear) {
                components((centre - surface.frame.origin) dot axis, circle.radius, surface.radius)
            } else {
                null
            }
            is Torus -> torusCircleShift(surface, circle, advance, ::coaxial, ::components)
            else -> null
        }
    }

    private fun torusCircleShift(
        surface: Torus,
        circle: Circle,
        advance: Double,
        coaxial: (Frame) -> Boolean,
        components: (Double, Double, Double) -> Pair<Double, Double>,
    ): Pair<Double, Double>? {
        val frame = surface.frame
        val delta = circle.frame.origin - frame.origin
        val meridian = abs(delta.length - surface.major) <= fit.linear &&
            abs(delta dot frame.z) <= fit.linear &&
            abs(circle.frame.z dot frame.z) <= fit.angular &&
            abs(delta dot circle.frame.z) <= fit.linear
        return when {
            coaxial(frame) -> components(delta dot circle.frame.z, circle.radius - surface.major, surface.minor)
            meridian -> 0.0 to advance
            else -> null
        }
    }

    fun bsplineSlabBetween(face: Face, surf: BSplineSurface, baseOffset: Double, distances: Pair<Double, Double>): Pair<Body, Surface>? =
        BSplineSlabBuilder(body, fit).bsplineSlabBetween(face, surf, baseOffset, distances)

    fun buildSlab(face: Face, distance: Double): Pair<Body, Surface>? {
        val advance = if (face.forward) distance else -distance
        if (face.surface is Plane) {
            val prism = Prisms.of(face, distance, "${face.name.value}~slab", fit).orNull()
                ?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            return prism?.let { p -> offsetSurface(face, advance, fit)?.let { p to it } }
        }
        val landing = offsetSurface(face, advance, fit) ?: return null
        val sheets = (landing as? OffsetSurface)?.let { SplineSheets(it, fit) }?.takeIf { it.regular() }
        val uses = face.loops.flatMap { it.coedges }
        val ready = uses.isNotEmpty() && (landing !is OffsetSurface || sheets != null)
        return if (!ready) {
            null
        } else {
            slabRails(uses, landing)?.let { rails ->
                slabStrips(face, uses, rails, Triple(advance, landing, sheets))
                    ?.let { strips -> assembleDirectSlab(face, landing, Triple(uses, rails, strips), distance > 0.0, sheets == null) }
            }
        }
    }

    private fun slabStrips(
        face: Face,
        uses: List<Coedge>,
        rails: Map<Vertex, Edge>,
        params: Triple<Double, Surface, SplineSheets?>,
    ): Map<Coedge, NormalSteps.Strip>? {
        val (advance, landing, sheets) = params
        val steps = NormalSteps(body, face, fit)
        return uses.associateWith { use ->
            val fallback = if (landing is OffsetSurface) null else ruledStrip(use, rails, landing)
            steps.strip(use, rails, advance, sheets) ?: fallback ?: return null
        }
    }

    private fun slabRails(uses: List<Coedge>, landing: Surface): Map<Vertex, Edge>? =
        uses.filterNot { it.edge.isClosed }.flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }.distinct().associateWith { v ->
            val target = landing.point(landing.parameters(v.position))
            val delta = target - v.position
            if (delta.length <= fit.linear) return null
            Edge(Line(v.position, delta.normalized()), 0.0, delta.length, v, Vertex(target))
        }

    private fun assembleDirectSlab(
        face: Face,
        landing: Surface,
        parts: Triple<List<Coedge>, Map<Vertex, Edge>, Map<Coedge, NormalSteps.Strip>>,
        out: Boolean,
        mergeAnalytic: Boolean,
    ): Pair<Body, Surface>? {
        val (uses, rails, strips) = parts
        val topLoops = face.loops.map { loop -> Loop(loop.coedges.map { strips.getValue(it).top }) }
        val bottomFace = if (out) {
            Face(face.surface, !face.forward, face.loops.map { it.reversed() }, FaceName("${face.name.value}~base"))
        } else {
            Face(face.surface, face.forward, face.loops, FaceName("${face.name.value}~base"))
        }
        val topFace = if (out) {
            Face(landing, face.forward, topLoops, face.name, face.origins)
        } else {
            Face(landing, !face.forward, topLoops.map { it.reversed() }, face.name, face.origins)
        }
        val panels = uses.mapIndexed { i, use ->
            val panel = strips.getValue(use).panel(FaceName("${face.name.value}~slab$i"), rails)
            if (out) panel else Face(panel.surface, !panel.forward, panel.loops.map { it.reversed() }, panel.name, panel.origins)
        }
        val mergedPanels = if (mergeAnalytic && panels.none { it.surface is Ruled }) Simplifier(fit).mergeFaces(panels) else panels
        val slab = Body(listOf(bottomFace, topFace) + mergedPanels)
        return if (BodyCheck.findings(slab, fit).isEmpty()) slab to landing else null
    }

    private fun ruledStrip(use: Coedge, rails: Map<Vertex, Edge>, landing: Surface): NormalSteps.Strip? {
        val edge = use.edge
        val curve = edge.curve
        val projection = ContactCurve(curve, landing)
        val top = if (edge.isClosed) {
            Vertex(projection.point(edge.start)).let { Edge(projection, edge.start, edge.end, it, it) }
        } else {
            Edge(projection, edge.start, edge.end, rails.getValue(edge.startVertex).endVertex, rails.getValue(edge.endVertex).endVertex)
        }
        val panel = Ruled(curve, projection, min(edge.start, edge.end)..max(edge.start, edge.end))
        val half = 0.5
        val tangent = curve.derivative((edge.start + edge.end) * half) * (if (edge.start <= edge.end) 1.0 else -1.0)
        val delta = top.midpoint - edge.midpoint
        if (tangent.length <= fit.linear || delta.length <= fit.linear) return null
        val forward = ((panel.normal(panel.parameters(edge.midpoint)) dot (tangent cross delta)) > 0.0) == use.forward
        return NormalSteps.Strip(use, Coedge(top, use.forward), panel, forward)
    }
}

private fun hermiteHalfPair(
    range: Pair<Double, Double>,
    vBs: Pair<Vertex, Vertex>,
    vTs: Pair<Vertex, Vertex>,
    evals: Pair<(Double) -> Vec3, (Double) -> Vec3>,
    fit: Tolerance,
): Pair<Edge, Edge>? {
    val (sLo, sHi) = range
    val span = sHi - sLo
    if (span <= fit.linear) return null
    val minStep = 1e-6
    val maxStep = 1e-3
    val h = span * sqrt(fit.linear / max(span, 1.0)).coerceIn(minStep, maxStep)
    fun deriv(fn: (Double) -> Vec3, t: Double): Vec3 {
        val a = max(sLo, t - h)
        val b = min(sHi, t + h)
        return (fn(b) - fn(a)) / (b - a)
    }
    val (pB, pT) = evals
    val (cB, cT) = hermitesThrough(listOf(pB to { t -> deriv(pB, t) }, pT to { t -> deriv(pT, t) }), sLo, sHi, fit.linear)
    return Edge(cB, sLo, sHi, vBs.first, vBs.second) to Edge(cT, sLo, sHi, vTs.first, vTs.second)
}

private fun buildSplitHermitePanels(
    items: List<Triple<Edge, Edge, Pair<Edge, Edge>>>,
    flags: Pair<Boolean, Boolean>,
    prefix: String,
    startIndex: Int,
    fit: Tolerance,
): Triple<List<Face>, List<Coedge>, List<Coedge>>? {
    val (origInc, out) = flags
    val panels = mutableListOf<Face>()
    val bCos = mutableListOf<Coedge>()
    val tCos = mutableListOf<Coedge>()
    val cubic = 3
    val half = 0.5
    for ((k, item) in items.withIndex()) {
        val (eb, et, rPair) = item
        val cB = eb.curve as BSplineCurve
        val cT = et.curve as BSplineCurve
        val grid = cB.points.zip(cT.points) { p, q -> listOf(p, q) }
        val panelSurf = BSplineSurface(cubic, 1, cB.knots, listOf(0.0, 0.0, 1.0, 1.0), grid)
        val midU = (eb.start + eb.end) * half
        val tangent = cB.derivative(midU) * (if (origInc) 1.0 else -1.0)
        val delta = cT.point(midU) - cB.point(midU)
        if (tangent.length <= fit.linear || delta.length <= fit.linear) return null
        val fwd = (panelSurf.normal(Vec2(midU, half)) dot (tangent cross delta)) > 0.0
        val pl = Loop(listOf(Coedge(eb, origInc), Coedge(rPair.second, true), Coedge(et, !origInc), Coedge(rPair.first, false)))
        panels += Face(panelSurf, if (out) fwd else !fwd, listOf(if (out) pl else pl.reversed()), FaceName("$prefix${startIndex + k}"))
        bCos += Coedge(eb, origInc)
        tCos += Coedge(et, origInc)
    }
    return Triple(panels, bCos, tCos)
}

private class BSplineSlabBuilder(private val body: Body, private val fit: Tolerance) {
    private class BSplineSlabRig(
        val face: Face,
        val surf: BSplineSurface,
        val baseOffset: Double,
        val fromAdv: Double,
        val toAdv: Double,
        val out: Boolean,
    ) {
        val vertUv = LinkedHashMap<Vertex, Vec2>()
        val baseVerts = LinkedHashMap<Vertex, Vertex>()
        val topVerts = LinkedHashMap<Vertex, Vertex>()
        val rails = LinkedHashMap<Vertex, Edge>()
        val baseEdges = LinkedHashMap<Edge, Edge>()
        val topEdges = LinkedHashMap<Edge, Edge>()
        val panels = mutableListOf<Face>()
        var panelIdx = 0

        fun atUv(uv: Vec2, adv: Double): Vec3 = surf.point(uv) + surf.normal(uv) * adv

        fun clampUv(uv: Vec2): Vec2 = Vec2(
            uv.x.coerceIn(surf.spanU.start, surf.spanU.endInclusive),
            uv.y.coerceIn(surf.spanV.start, surf.spanV.endInclusive),
        )

        fun surfaceUv(p: Vec3, fit: Tolerance): Vec2 = if (abs(baseOffset) <= fit.linear) surf.parameters(p) else face.surface.parameters(p)
    }

    /** Builds a closed offset slab for a [BSplineSurface] or [OffsetSurface] using UV-clamped Hermite 2-rail walls. */
    fun bsplineSlabBetween(face: Face, surf: BSplineSurface, baseOffset: Double, distances: Pair<Double, Double>): Pair<Body, Surface>? {
        val uses = face.loops.flatMap { it.coedges }
        if (uses.isEmpty()) return null
        val (fromDistance, toDistance) = distances
        val fromAdv = baseOffset + (if (face.forward) fromDistance else -fromDistance)
        val toAdv = baseOffset + (if (face.forward) toDistance else -toDistance)
        if (!regularOffset(surf, fromAdv) || !regularOffset(surf, toAdv)) return null
        val edgeCounts = uses.groupingBy { it.edge }.eachCount()
        val nonSeam = uses.filter { edgeCounts.getValue(it.edge) == 1 }
        val revolved = if (nonSeam.isNotEmpty() && nonSeam.all { it.edge.isClosed && it.edge.curve is Circle }) {
            BSplineExtrudedSlab(body, fit).bsplineRevolvedSlab(face, surf, baseOffset, distances, nonSeam)
        } else {
            null
        }
        return revolved ?: BSplineSlabRig(face, surf, baseOffset, fromAdv, toAdv, toDistance > fromDistance).takeIf {
            populateBSplineRig(it, uses)
        }?.let { rig -> buildBSplineLoops(rig)?.let { loops -> assembleBSplineSlab(rig, loops) } }
    }

    private fun regularOffset(surf: BSplineSurface, advance: Double): Boolean = abs(advance) <= fit.linear || !surf.foldsOffset(advance)

    private fun assembleBSplineSlab(rig: BSplineSlabRig, loops: Pair<List<Loop>, List<Loop>>): Pair<Body, Surface>? {
        val (baseLoops, topLoops) = loops
        val face = rig.face
        val baseSurf: Surface = if (abs(rig.fromAdv) <= fit.linear) rig.surf else OffsetSurface(rig.surf, rig.fromAdv)
        val topSurf: Surface = if (abs(rig.toAdv) <= fit.linear) rig.surf else OffsetSurface(rig.surf, rig.toAdv)
        val bottomFace = if (rig.out) {
            Face(baseSurf, !face.forward, baseLoops.map { it.reversed() }, FaceName("${face.name.value}~base"))
        } else {
            Face(baseSurf, face.forward, baseLoops, FaceName("${face.name.value}~base"))
        }
        val topFace = if (rig.out) {
            Face(topSurf, face.forward, topLoops, face.name, face.origins)
        } else {
            Face(topSurf, !face.forward, topLoops.map { it.reversed() }, face.name, face.origins)
        }
        val slab = Body(listOf(bottomFace, topFace) + rig.panels)
        return if (BodyCheck.findings(slab, fit).isEmpty()) slab to topSurf else null
    }

    private fun populateBSplineRig(rig: BSplineSlabRig, uses: List<Coedge>): Boolean {
        val vertices = uses.filterNot { it.edge.isClosed }.flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }.distinct()
        for (v in vertices) {
            val uv = rig.surfaceUv(v.position, fit)
            val a = Vertex(rig.atUv(uv, rig.fromAdv))
            val b = Vertex(rig.atUv(uv, rig.toAdv))
            val d = b.position - a.position
            if (d.length <= fit.linear) return false
            rig.vertUv[v] = uv
            rig.baseVerts[v] = a
            rig.topVerts[v] = b
            rig.rails[v] = Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
        }
        return true
    }

    private fun buildBSplineLoops(rig: BSplineSlabRig): Pair<List<Loop>, List<Loop>>? {
        val baseLoops = mutableListOf<Loop>()
        val topLoops = mutableListOf<Loop>()
        for (loop in rig.face.loops) {
            val bCos = mutableListOf<Coedge>()
            val tCos = mutableListOf<Coedge>()
            for (use in loop.coedges) {
                val ok = if (use.edge.isClosed) {
                    appendClosedBSplineEdge(rig, use, bCos, tCos)
                } else {
                    appendOpenBSplineEdge(rig, use, bCos, tCos)
                }
                if (!ok) return null
            }
            baseLoops += Loop(bCos)
            topLoops += Loop(tCos)
        }
        return baseLoops to topLoops
    }

    private fun appendClosedBSplineEdge(rig: BSplineSlabRig, use: Coedge, bCos: MutableList<Coedge>, tCos: MutableList<Coedge>): Boolean {
        val edge = use.edge
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val half = 0.5
        val mid = (lo + hi) * half
        val uv0 = rig.surfaceUv(edge.curve.point(lo), fit)
        val uvM = rig.surfaceUv(edge.curve.point(mid), fit)
        val v0B = Vertex(rig.atUv(uv0, rig.fromAdv))
        val vMB = Vertex(rig.atUv(uvM, rig.fromAdv))
        val v0T = Vertex(rig.atUv(uv0, rig.toAdv))
        val vMT = Vertex(rig.atUv(uvM, rig.toAdv))
        val d0 = v0T.position - v0B.position
        val dM = vMT.position - vMB.position
        if (hi - lo <= fit.linear || d0.length <= fit.linear || dM.length <= fit.linear) return false
        val r0 = Edge(Line(v0B.position, d0.normalized()), 0.0, d0.length, v0B, v0T)
        val rM = Edge(Line(vMB.position, dM.normalized()), 0.0, dM.length, vMB, vMT)
        val halfA = bsplineClampedHalf(rig, edge, lo to mid, uv0 to uvM, (v0B to vMB) to (v0T to vMT))
        val halfB = bsplineClampedHalf(rig, edge, mid to hi, uvM to uv0, (vMB to v0B) to (vMT to v0T))
        val origInc = (edge.start <= edge.end) == use.forward
        val split = if (halfA != null && halfB != null) {
            val items = if (origInc) {
                listOf(Triple(halfA.first, halfA.second, r0 to rM), Triple(halfB.first, halfB.second, rM to r0))
            } else {
                listOf(Triple(halfB.first, halfB.second, r0 to rM), Triple(halfA.first, halfA.second, rM to r0))
            }
            buildSplitHermitePanels(items, origInc to rig.out, "${rig.face.name.value}~bsw", rig.panelIdx, fit)
        } else {
            null
        }
        if (split != null) {
            rig.panels += split.first
            bCos += split.second
            tCos += split.third
            rig.panelIdx += split.first.size
        }
        return split != null
    }

    private fun bsplineClampedHalf(
        rig: BSplineSlabRig,
        edge: Edge,
        range: Pair<Double, Double>,
        endUvs: Pair<Vec2, Vec2>,
        endVerts: Pair<Pair<Vertex, Vertex>, Pair<Vertex, Vertex>>,
    ): Pair<Edge, Edge>? {
        val (sLo, sHi) = range
        val span = sHi - sLo
        if (span <= fit.linear) return null
        val dUvA = endUvs.first - rig.surfaceUv(edge.curve.point(sLo), fit)
        val dUvB = endUvs.second - rig.surfaceUv(edge.curve.point(sHi), fit)
        val cubic = 3.0
        fun uvAt(t: Double): Vec2 {
            val u = (t - sLo) / span
            val s = u * u * (cubic - 2.0 * u)
            return rig.clampUv(rig.surfaceUv(edge.curve.point(t), fit) + dUvA * (1.0 - s) + dUvB * s)
        }
        val evals = { t: Double -> rig.atUv(uvAt(t), rig.fromAdv) } to { t: Double -> rig.atUv(uvAt(t), rig.toAdv) }
        return hermiteHalfPair(range, endVerts.first, endVerts.second, evals, fit)
    }

    private fun appendOpenBSplineEdge(rig: BSplineSlabRig, use: Coedge, bCos: MutableList<Coedge>, tCos: MutableList<Coedge>): Boolean {
        val edge = use.edge
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val vLoOrig = if (edge.start <= edge.end) edge.startVertex else edge.endVertex
        val vHiOrig = if (edge.start <= edge.end) edge.endVertex else edge.startVertex
        val pair = bsplineClampedHalf(
            rig,
            edge,
            lo to hi,
            rig.vertUv.getValue(vLoOrig) to rig.vertUv.getValue(vHiOrig),
            (rig.baseVerts.getValue(vLoOrig) to rig.baseVerts.getValue(vHiOrig)) to
                (rig.topVerts.getValue(vLoOrig) to rig.topVerts.getValue(vHiOrig)),
        ) ?: return false
        val cBase = pair.first.curve as BSplineCurve
        val cTop = pair.second.curve as BSplineCurve
        val eBase = rig.baseEdges.getOrPut(edge) {
            if (edge.start <= edge.end) pair.first else Edge(cBase, hi, lo, pair.first.endVertex, pair.first.startVertex)
        }
        val eTop = rig.topEdges.getOrPut(edge) {
            if (edge.start <= edge.end) pair.second else Edge(cTop, hi, lo, pair.second.endVertex, pair.second.startVertex)
        }
        val panel = openBSplinePanel(rig, use, cBase to cTop, eBase to eTop) ?: return false
        rig.panels += panel
        bCos += Coedge(eBase, use.forward)
        tCos += Coedge(eTop, use.forward)
        return true
    }

    private fun openBSplinePanel(
        rig: BSplineSlabRig,
        use: Coedge,
        curves: Pair<BSplineCurve, BSplineCurve>,
        edges: Pair<Edge, Edge>,
    ): Face? {
        val (cBase, cTop) = curves
        val (eBase, eTop) = edges
        val cubic = 3
        val half = 0.5
        val grid = cBase.points.zip(cTop.points) { p, q -> listOf(p, q) }
        val panelSurf = BSplineSurface(cubic, 1, cBase.knots, listOf(0.0, 0.0, 1.0, 1.0), grid)
        val midU = (min(use.edge.start, use.edge.end) + max(use.edge.start, use.edge.end)) * half
        val tangent = cBase.derivative(midU) * (if ((use.edge.start <= use.edge.end) == use.forward) 1.0 else -1.0)
        val delta = cTop.point(midU) - cBase.point(midU)
        if (tangent.length <= fit.linear || delta.length <= fit.linear) return null
        val fwd = (panelSurf.normal(Vec2(midU, half)) dot (tangent cross delta)) > 0.0
        val rStart = rig.rails.getValue(if (use.forward) use.edge.startVertex else use.edge.endVertex)
        val rEnd = rig.rails.getValue(if (use.forward) use.edge.endVertex else use.edge.startVertex)
        val pl = Loop(listOf(Coedge(eBase, use.forward), Coedge(rEnd, true), Coedge(eTop, !use.forward), Coedge(rStart, false)))
        val fn = FaceName("${rig.face.name.value}~bsw${rig.panelIdx++}")
        return Face(panelSurf, if (rig.out) fwd else !fwd, listOf(if (rig.out) pl else pl.reversed()), fn)
    }
}

private class BSplineExtrudedSlab(private val body: Body, private val fit: Tolerance) {
    private data class RevolvedStep(val baseOffset: Double, val fromStep: Double, val toStep: Double, val out: Boolean)

    private data class ExtrudedStrip(
        val frame: Frame,
        val height: Double,
        val linearV: Boolean,
        val e0: Double,
        val fC0: Double,
        val fC1: Double,
    ) {
        fun uvOf(c: Double, e: Double = e0): Vec2 = if (linearV) Vec2(c, e) else Vec2(e, c)
    }

    private data class ExtrudedChord(val strip: ExtrudedStrip, val pA: Vec2, val pB: Vec2, val cNorm: Vec2)

    fun bsplineRevolvedSlab(
        face: Face,
        surf: BSplineSurface,
        baseOffset: Double,
        distances: Pair<Double, Double>,
        nonSeam: List<Coedge>,
    ): Pair<Body, Surface>? {
        val (fromDistance, toDistance) = distances
        val fromStep = if (face.forward) fromDistance else -fromDistance
        val toStep = if (face.forward) toDistance else -toDistance
        val fromAdv = baseOffset + fromStep
        val toAdv = baseOffset + toStep
        val baseSurf: Surface = if (abs(fromAdv) <= fit.linear) surf else OffsetSurface(surf, fromAdv)
        val topSurf: Surface = if (abs(toAdv) <= fit.linear) surf else OffsetSurface(surf, toAdv)
        val out = toDistance > fromDistance
        val step = RevolvedStep(baseOffset, fromStep, toStep, out)
        val built = nonSeam.mapIndexed { idx, use -> revolvedCircleWall(face, surf, step, use, idx) ?: return null }
        val bottomFace = if (out) {
            Face(baseSurf, !face.forward, built.map { it.second.reversed() }, FaceName("${face.name.value}~base"))
        } else {
            Face(baseSurf, face.forward, built.map { it.second }, FaceName("${face.name.value}~base"))
        }
        val topFace = if (out) {
            Face(topSurf, face.forward, built.map { it.third }, face.name, face.origins)
        } else {
            Face(topSurf, !face.forward, built.map { it.third.reversed() }, face.name, face.origins)
        }
        val slab = Body(listOf(bottomFace, topFace) + built.map { it.first })
        return if (BodyCheck.findings(slab, fit).isEmpty()) slab to topSurf else null
    }

    private fun revolvedCircleWall(face: Face, surf: BSplineSurface, step: RevolvedStep, use: Coedge, idx: Int): Triple<Face, Loop, Loop>? {
        val edge = use.edge
        val circle = edge.curve as? Circle
        val normals = circle?.let { revolvedCircleNormals(face, surf, step.baseOffset, it) } ?: return null
        val (nAxis, nRad) = normals
        val rBase = circle.radius + nRad * step.fromStep
        val rTop = circle.radius + nRad * step.toStep
        if (rBase <= fit.linear || rTop <= fit.linear) return null
        val axis = circle.frame.z
        val cBase = Circle(circle.frame.copy(origin = circle.frame.origin + axis * (nAxis * step.fromStep)), rBase)
        val cTop = Circle(circle.frame.copy(origin = circle.frame.origin + axis * (nAxis * step.toStep)), rTop)
        val eBase = Vertex(cBase.point(edge.start)).let { Edge(cBase, edge.start, edge.end, it, it) }
        val eTop = Vertex(cTop.point(edge.start)).let { Edge(cTop, edge.start, edge.end, it, it) }
        val dA = nAxis * (step.toStep - step.fromStep)
        val dR = nRad * (step.toStep - step.fromStep)
        val wallSurf: Surface = when {
            abs(dA) <= fit.linear -> Plane(cBase.frame)
            abs(dR) <= fit.linear -> Cylinder(cBase.frame, rBase)
            else -> Cone(cBase.frame, rBase, dR / dA)
        }
        val half = 0.5
        val tangent = cBase.derivative((eBase.start + eBase.end) * half) * (if (eBase.start <= eBase.end) 1.0 else -1.0)
        val delta = eTop.midpoint - eBase.midpoint
        return if (tangent.length <= fit.linear || delta.length <= fit.linear) {
            null
        } else {
            val fwd = ((wallSurf.normal(wallSurf.parameters(eBase.midpoint)) dot (tangent cross delta)) > 0.0) == use.forward
            val pLoops = listOf(Loop(listOf(Coedge(eBase, use.forward))), Loop(listOf(Coedge(eTop, !use.forward))))
            val finalLoops = if (step.out) pLoops else pLoops.map { it.reversed() }
            val panel = Face(wallSurf, if (step.out) fwd else !fwd, finalLoops, FaceName("${face.name.value}~bsr$idx"))
            Triple(panel, Loop(listOf(Coedge(eBase, use.forward))), Loop(listOf(Coedge(eTop, use.forward))))
        }
    }

    private fun revolvedCircleNormals(face: Face, surf: BSplineSurface, baseOffset: Double, circle: Circle): Pair<Double, Double>? {
        val axis = circle.frame.z
        val quarter = PI * 0.5
        val symTol = fit.angular * 10.0
        val samples = (0..3).map { k ->
            val p = circle.point(k * quarter)
            val uv = if (abs(baseOffset) <= fit.linear) surf.parameters(p) else face.surface.parameters(p)
            val n = surf.normal(uv)
            val radial = (p - circle.frame.origin) - axis * ((p - circle.frame.origin) dot axis)
            if (radial.length <= fit.linear) return null
            (n dot axis) to (n dot radial.normalized())
        }
        val (nAxis, nRad) = samples.first()
        return (nAxis to nRad).takeIf { samples.none { abs(it.first - nAxis) > symTol || abs(it.second - nRad) > symTol } }
    }

    private fun extrudedStripOf(face: Face, surf: BSplineSurface): ExtrudedStrip? {
        val linearV = surf.degreeV == 1
        if (linearV == (surf.degreeU == 1)) return null
        val cSpan = if (linearV) surf.spanU else surf.spanV
        val eSpan = if (linearV) surf.spanV else surf.spanU
        fun uv(c: Double, e: Double) = if (linearV) Vec2(c, e) else Vec2(e, c)
        val half = 0.5
        val d0 = surf.point(uv(cSpan.start, eSpan.endInclusive)) - surf.point(uv(cSpan.start, eSpan.start))
        val dMid = surf.point(uv((cSpan.start + cSpan.endInclusive) * half, eSpan.endInclusive)) -
            surf.point(uv((cSpan.start + cSpan.endInclusive) * half, eSpan.start))
        val d1 = surf.point(uv(cSpan.endInclusive, eSpan.endInclusive)) - surf.point(uv(cSpan.endInclusive, eSpan.start))
        val linTol = fit.linear * 10.0
        val edgePts = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }
        val parallel = d0.length > fit.linear && (d1 - d0).length <= linTol && (dMid - d0).length <= linTol
        if (!parallel || edgePts.isEmpty()) return null
        return extrudedStripSpan(surf, linearV, eSpan.start, d0.normalized(), surf.point(uv(cSpan.start, eSpan.start)) to edgePts)
    }

    private fun extrudedStripSpan(
        surf: BSplineSurface,
        linearV: Boolean,
        e0: Double,
        axis: Vec3,
        originAndPts: Pair<Vec3, List<Vec3>>,
    ): ExtrudedStrip? {
        val (refOrigin, edgePts) = originAndPts
        val zMin = edgePts.minOf { (it - refOrigin) dot axis }
        val height = edgePts.maxOf { (it - refOrigin) dot axis } - zMin
        val faceCs = edgePts.map { p -> surf.parameters(p).let { if (linearV) it.x else it.y } }
        val fC0 = faceCs.min()
        val fC1 = faceCs.max()
        val sampleCount = 16
        val linTol = fit.linear * 10.0
        fun uv(c: Double) = if (linearV) Vec2(c, e0) else Vec2(e0, c)
        val maxOffPlane = (0..sampleCount).maxOf { i ->
            abs((surf.point(uv(fC0 + (fC1 - fC0) * i / sampleCount.toDouble())) - refOrigin) dot axis)
        }
        val ok = height > fit.linear && fC1 - fC0 > fit.linear && maxOffPlane <= linTol
        return if (ok) ExtrudedStrip(Frame.fromZ(refOrigin + axis * zMin, axis), height, linearV, e0, fC0, fC1) else null
    }

    /**
     * Flattens a linearly extruded [BSplineSurface] strip along the chord between its two boundary generators when its
     * offset folds past its curvature centre (subtracting a convex arch inward, or filling a concave hollow outward).
     */
    fun movedExtrudedBSpline(face: Face, distance: Double): Body? {
        val surf = face.surface as? BSplineSurface ?: return null
        val strip = extrudedStripOf(face, surf) ?: return null
        val topSurf = OffsetSurface(surf, if (face.forward) distance else -distance)
        val checks = 8
        val folds = (0..checks).any { i ->
            val uv = strip.uvOf(strip.fC0 + (strip.fC1 - strip.fC0) * i / checks.toDouble())
            (surf.normal(uv) dot topSurf.normal(uv)) < 0.0
        }
        val chord = (if (folds) extrudedChord(face, surf, strip) else null) ?: return null
        val samples = 16
        val disps = (0..samples).map { i ->
            val v = surf.point(strip.uvOf(strip.fC0 + (strip.fC1 - strip.fC0) * i / samples.toDouble())) - strip.frame.origin
            (Vec2(v dot strip.frame.x, v dot strip.frame.y) - chord.pA) dot chord.cNorm
        }
        return if (distance < 0.0) {
            cutExtrudedArch(face, chord, disps.max(), distance)
        } else {
            fillExtrudedHollow(face, chord, -disps.min(), distance)
        }
    }

    private fun extrudedChord(face: Face, surf: BSplineSurface, strip: ExtrudedStrip): ExtrudedChord? {
        fun pt2(c: Double): Vec2 {
            val v = surf.point(strip.uvOf(c)) - strip.frame.origin
            return Vec2(v dot strip.frame.x, v dot strip.frame.y)
        }
        val pA = pt2(strip.fC0)
        val pB = pt2(strip.fC1)
        val cLen = pA.distanceTo(pB)
        val half = 0.5
        val nMid3 = surf.normal(strip.uvOf((strip.fC0 + strip.fC1) * half)) * (if (face.forward) 1.0 else -1.0)
        val nMid2 = Vec2(nMid3 dot strip.frame.x, nMid3 dot strip.frame.y)
        if (cLen <= fit.linear * 2.0 || nMid2.length <= fit.linear) return null
        val cDir = (pB - pA) * (1.0 / cLen)
        val cNormRaw = Vec2(-cDir.y, cDir.x)
        val cNorm = if ((cNormRaw dot nMid2) > 0.0) cNormRaw else Vec2(-cNormRaw.x, -cNormRaw.y)
        return ExtrudedChord(strip, pA, pB, cNorm)
    }

    private fun cutExtrudedArch(face: Face, chord: ExtrudedChord, maxBulge: Double, distance: Double): Body? {
        val minBulge = fit.linear * 4.0
        if (maxBulge <= minBulge || maxBulge > abs(distance)) return null
        val backShare = 0.25
        val back = max(maxBulge, abs(distance) * backShare)
        val halfBulge = maxBulge * 0.5
        return listOf(0.0, halfBulge).firstNotNullOfOrNull { lift ->
            val q0 = chord.pA + chord.cNorm * lift
            val q1 = chord.pB + chord.cNorm * lift
            dedupePolygon(listOf(q0, q1, q1 + chord.cNorm * back, q0 + chord.cNorm * back), fit.linear)
                ?.let { poly ->
                    Solids.extrude(Profile.polygon(poly), chord.strip.frame, chord.strip.height, "${face.name.value}~chord", fit).orNull()
                }
                ?.let { Booleans.subtract(body, it, fit).orNull() }
                ?.let { verifyMoved(body, it, emptyList(), distance, fit) }
        }
    }

    private fun fillExtrudedHollow(face: Face, chord: ExtrudedChord, concaveDepth: Double, distance: Double): Body? {
        val minDepth = fit.linear * 4.0
        if (concaveDepth <= minDepth || concaveDepth > abs(distance)) return null
        val padShare = 0.25
        val depth = concaveDepth + max(concaveDepth, abs(distance) * padShare)
        val poly = listOf(chord.pA, chord.pB, chord.pB - chord.cNorm * depth, chord.pA - chord.cNorm * depth)
        val tool = dedupePolygon(poly, fit.linear)
            ?.let { Solids.extrude(Profile.polygon(it), chord.strip.frame, chord.strip.height, "${face.name.value}~fill", fit).orNull() }
            ?: return null
        return verifyMoved(body, Booleans.union(body, tool, fit).orNull(), emptyList(), distance, fit)
    }
}
