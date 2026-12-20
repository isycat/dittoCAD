package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hollows a solid to walls of [thickness] by De Morgan sequential subtraction when [FaceSlabs] / resurfacing fails:
 * starts from the body extended outward past each opened face, trims the cavity away from global bounding planes and
 * cylinders, subtracts G1-consistent smooth BSpline regions and spatially compact batches of local inward wall solids,
 * skips faces already clear of the shrinking cavity, and finally subtracts the cavity from the body.
 */
internal object DeMorganShell {
    fun hollow(body: Body, thickness: Double, open: Set<FaceName>, name: String, asked: Tolerance): Body? {
        val fit = workTolerance(body, asked)
        if (thickness <= fit.linear) return null
        return try {
            outcomeOf { hollowBody(body, thickness, open, name, fit) }.orNull()
        } catch (dropped: DroppedException) {
            throw dropped
        } catch (_: RuntimeException) {
            null
        }
    }

    internal fun collapsedRoundHollow(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        return if (slot.surface is Plane) null else outcomeOf { collapsedRoundOn(body, slot, thickness, name, tolerance) }.orNull()
    }

    private fun collapsedRoundOn(body: Body, slot: Face, wall: Double, name: String, tolerance: Tolerance): Body? {
        val faces = reachable(slot) { body.facesBeside(it).toList() }.toSet()
        val part = Body(faces.toList())
        val fit = tolerance.over(part)
        if (body.facesMeeting(part.bounds, fit.linear).any { it !in faces }) return null
        val move = OffsetMove({ -wall }, tolerance, true)
        val reduced = FoldedRounds(part, wall, faces, move, fit).reduced()?.takeIf { it.faceNamed(slot.name) == null }
        val core = reduced?.let { ShellChecks(wall, tolerance).hollow(it, emptyList(), RoundContacts(move, fit), name) }
        val walls = core?.takeIf { BodyCheck.findings(it, fit).isEmpty() }?.faces?.map {
            Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins)
        } ?: return null
        val stock = carriedBody(part, emptyMap(), walls)
        val ok = BodyCheck.soundSince(stock, listOf(part), fit) && stock.fit <= maxOf(part.fit, fit.linear)
        return if (ok) carriedBody(body, emptyMap(), walls).takeIf { BodyCheck.soundSince(it, listOf(body), fit) } else null
    }

    internal fun closedCoreOpening(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        return if (slot.forward && slot.surface is Torus && body.faces.none { it.surface is BSplineSurface }) {
            outcomeOf { closedCoreTorusOpened(body, slot, thickness, name, tolerance) }.orNull()
        } else {
            null
        }
    }

    private fun closedCoreTorusOpened(body: Body, slot: Face, wall: Double, name: String, tolerance: Tolerance): Body? {
        val fit = tolerance.over(body)
        val move = OffsetMove({ -wall }, tolerance, true)
        val core = VanishingFaces(wall, tolerance).hollow(body, emptySet()) { from ->
            ShellChecks(wall, tolerance).withCollars(from, emptyList(), move, name, wall, tolerance)
        }
        val inner = core.takeIf { BodyCheck.findings(it, fit).isEmpty() }?.faceNamed(FaceName("$name.${slot.name.value}"))
        val tool = inner?.let { torusOpeningSector(slot, it, wall, "$name.open", fit) } ?: return null
        val walls = core.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins) }
        val closed = carriedBody(body, emptyMap(), walls).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        val made = closed?.let { Booleans.subtract(it, tool, fit).orNull() }
        val half = 0.5
        val opened = made != null && !made.isEmpty && slot.interiorPoints().any { p ->
            made.locate(p - slot.normalAt(p) * (wall * half), fit) == Containment.OUTSIDE
        }
        return made?.takeIf { opened && BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun torusOpeningSector(slot: Face, inner: Face, wall: Double, name: String, fit: Tolerance): Body? {
        val torus = slot.surface as? Torus
        val innerTorus = inner.surface as? Torus
        if (torus == null || innerTorus == null || !coaxialTorusOffset(torus, innerTorus, wall, fit)) return null
        val samples = edgeSamples(listOf(inner)) + inner.interiorPoints()
        val phi = torusAngleSpan(samples, torus, fit)
        val lon = phi?.let { angularSpan(samples, torus.frame, fit) } ?: return null
        val quarter = 0.25
        val ext = wall * quarter
        val rIn = torus.minor - wall - ext
        val rOut = torus.minor + ext
        val radiiOk = rIn > fit.linear && torus.major - rOut > fit.linear
        val spansOk = phi.sweep > fit.angular && lon.sweep > fit.angular
        return if (radiiOk && spansOk) buildTorusSector(torus, rIn to rOut, phi to lon, name, fit) else null
    }

    private fun coaxialTorusOffset(outer: Torus, inner: Torus, wall: Double, fit: Tolerance): Boolean {
        val frameOk = (outer.frame.z cross inner.frame.z).length <= fit.angular &&
            outer.frame.origin.distanceTo(inner.frame.origin) <= fit.linear
        val sizeOk = abs(outer.major - inner.major) <= fit.linear && abs(outer.minor - inner.minor - wall) <= fit.linear
        return frameOk && sizeOk
    }

    private fun torusAngleSpan(samples: List<Vec3>, torus: Torus, fit: Tolerance): AngleSpan? {
        if (samples.size < 2) return null
        val origin = torus.frame.origin
        val axis = torus.frame.z
        val phis = samples.map { p ->
            val v = p - origin
            val z = v dot axis
            val r = (v - axis * z).length
            atan2(z, r - torus.major).let { if (it < 0.0) it + TWO_PI else it }
        }.sorted()
        return circularSpan(phis).takeIf { it.sweep > fit.angular }
    }

    private fun buildTorusSector(
        torus: Torus,
        radii: Pair<Double, Double>,
        spans: Pair<AngleSpan, AngleSpan>,
        name: String,
        fit: Tolerance,
    ): Body? {
        val (rIn, rOut) = radii
        val (phi, lon) = spans
        val center = Vec2(torus.major, 0.0)
        val pIn0 = center + Vec2(cos(phi.start), sin(phi.start)) * rIn
        val pOut0 = center + Vec2(cos(phi.start), sin(phi.start)) * rOut
        val pOut1 = center + Vec2(cos(phi.start + phi.sweep), sin(phi.start + phi.sweep)) * rOut
        val pIn1 = center + Vec2(cos(phi.start + phi.sweep), sin(phi.start + phi.sweep)) * rIn
        val profile = Profile(
            ProfileLoop.Path(
                pIn0,
                listOf(
                    Segment.LineTo(pOut0),
                    Segment.ArcTo(pOut1, center, true),
                    Segment.LineTo(pIn1),
                    Segment.ArcTo(pIn0, center, false),
                ),
            ),
        )
        val rad = torus.frame.x * cos(lon.start) + torus.frame.y * sin(lon.start)
        val half = Frame(torus.frame.origin, rad, torus.frame.z)
        return Solids.revolve(profile, half, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), lon.sweep, name, fit).orNull()
    }

    private fun workTolerance(body: Body, asked: Tolerance): Tolerance {
        val base = asked.over(body)
        // A file with one stray loose edge beyond LOOSEST_FIT still holds to heldFit on the rest of its faces.
        val inherited = body.fit > LOOSEST_FIT && body.heldFit > base.linear && body.heldFit <= LOOSEST_FIT
        return if (inherited) base.copy(linear = body.heldFit) else base
    }

    private fun hollowBody(fullBody: Body, thickness: Double, open: Set<FaceName>, name: String, fit: Tolerance): Body? {
        val (target, untouched) = isolateOpenedShell(fullBody, open, fit) ?: return null
        val made = Session(target, thickness, open, name, fit).build() ?: return null
        if (untouched.isEmpty()) return made
        val combined = Body(made.faces + untouched)
        return combined.takeIf { BodyCheck.findingsSince(it, listOf(fullBody), fit).isEmpty() }
    }

    private fun isolateOpenedShell(body: Body, open: Set<FaceName>, fit: Tolerance): Pair<Body, List<Face>>? {
        if (body.shells.size <= 1) return body to emptyList()
        val opened = body.facesCalledAny(open)
        if (opened.isEmpty()) return null
        val targetFaces = opened.flatMap { seed -> reachable(seed) { body.facesBeside(it).toList() } }.toSet()
        val rest = body.faces.filter { it !in targetFaces }
        if (rest.isEmpty()) return null
        val sub = Body(targetFaces.toList())
        val minVol = fit.linear * fit.linear * fit.linear
        return if (sub.shells.size == 1 && MassProperties.of(sub).volume > minVol) sub to rest else null
    }
}

private class Session(
    private val body: Body,
    private val thickness: Double,
    private val open: Set<FaceName>,
    private val name: String,
    private val fit: Tolerance,
) {
    private val slabs = FaceSlabs(thickness, fit)
    private val analytics = AnalyticWalls(thickness, fit)
    private val openedFaces = body.facesCalledAny(open)
    private val bodySize = body.bounds.size
    private val appliedPlanes = mutableListOf<Face>()
    private val appliedCyls = mutableListOf<Cylinder>()
    private val cachedTools = LinkedHashMap<Face, Pair<List<Face>, Body>>()
    private var nameId = 0

    fun build(): Body? {
        val kept = body.faces.filter { it.name !in open }
        if ((open.isNotEmpty() && openedFaces.isEmpty()) || kept.isEmpty()) return null
        val made = extendOpened(openedFaces)
            ?.let { clipGlobals(it, kept) }
            ?.let { (clipped, local) -> trimLocalFaces(clipped, local) }
            ?.takeIf { !it.isEmpty }
            ?.let(::finishCavity)
            ?.takeIf { !it.isEmpty }
            ?: return null
        val minVol = fit.linear * fit.linear * fit.linear
        val vb = MassProperties.of(body).volume
        val va = MassProperties.of(made).volume
        return made.takeIf { va < vb - minVol && va > minVol && BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
    }

    private fun finishCavity(cavity: Body): Body? {
        if (open.isEmpty()) {
            val clearOfSkin = cavity.faces.none { cf -> body.facesMeeting(cf.bounds, fit.linear).isNotEmpty() }
            val inside = clearOfSkin && cavity.shells.all { sh ->
                val sample = sh.first().interiorPoints().firstOrNull() ?: sh.first().edges.first().midpoint
                body.locate(sample, fit) == Containment.INSIDE
            }
            if (inside) {
                val voidFaces = cavity.faces.mapIndexed { i, face ->
                    Face(face.surface, !face.forward, face.loops.map(Loop::reversed), FaceName("$name.c$i"))
                }
                val direct = carriedBody(body, emptyMap(), voidFaces)
                if (BodyCheck.findingsSince(direct, listOf(body), fit).isEmpty()) return direct
            }
        }
        return safeSubtract(body, renameAll(cavity, "$name.c"), fit)
    }

    private fun compactNames(current: Body): Body {
        val deep = current.faces.any { face ->
            val first = face.name.value.indexOf('~')
            first >= 0 && face.name.value.indexOf('~', first + 1) >= 0
        }
        if (!deep) return current
        return Body(
            current.faces.map { face ->
                if ('~' in face.name.value || face.origins.isNotEmpty()) {
                    Face(face.surface, face.forward, face.loops, FaceName("h${nameId++}"))
                } else {
                    face
                }
            },
        )
    }

    private fun renameAll(current: Body, prefix: String): Body =
        Body(current.faces.mapIndexed { i, face -> Face(face.surface, face.forward, face.loops, FaceName("$prefix$i")) })

    private fun extendOpened(opened: List<Face>): Body? {
        var hollow = body
        // Extend the cavity outward past each opened face so subtracting it cleanly opens the wall there.
        for (o in opened) {
            val next = fastOutwardCap(o)?.let { safeUnion(hollow, it, fit) }
                ?: Shells.moveFace(hollow, o.name, thickness, fit).orNull()
                ?: openedCap(o)?.let { safeUnion(hollow, it, fit) }
                ?: return null
            hollow = compactNames(next)
        }
        return hollow
    }

    private fun fastOutwardCap(face: Face): Body? {
        val quarter = 0.25
        return when (val s = face.surface) {
            is Plane -> outwardPlaneCap(face, s)
            is Cylinder -> if (canUseCoaxialOutwardCap(face, s.frame, fit)) analytics.outwardCap(face) else null
            is Cone -> if (canUseCoaxialOutwardCap(face, s.frame, fit)) analytics.outwardCap(face) else null
            is Torus -> if (face.edges.none { it.curve is BSplineCurve }) analytics.outwardCap(face) else null
            is BSplineSurface -> buildSeamedClosedBsplineSlab(face, thickness, -thickness * quarter, fit)
                ?: buildSeamedClosedBsplineSlab(face, thickness, 0.0, fit)
            else -> null
        }
    }

    private fun outwardPlaneCap(face: Face, plane: Plane): Body? {
        val frame = if (face.forward) plane.frame else Frame(plane.frame.origin, plane.frame.x, -plane.frame.y)
        val loops = face.loops.mapNotNull { cleanProfileLoop(it, frame, fit) }
        if (loops.isEmpty()) return null
        val outer = loops.maxBy { abs(profileLoopArea(it)) }
        val profile = Profile(outer, loops.filter { it !== outer })
        val quarter = 0.25
        val back = thickness * quarter
        val tag = "$name.open.${face.name.value}"
        return Prisms.of(frame.copy(origin = frame.origin - frame.z * back), profile, thickness + back, tag, fit).orNull()
            ?: Prisms.of(face, thickness, tag, fit).orNull()
    }

    private fun openedCap(o: Face): Body? {
        val back = CurvedOffsetSlab.backShiftOf(o, thickness, fit)
        return back?.let { CurvedOffsetSlab.slabBetween(body, o, it, thickness, fit) }
            ?: if (o.surface is Plane) {
                Prisms.of(o, thickness, "$name.open.${o.name.value}", fit).orNull()
            } else {
                CurvedOffsetSlab.slabOf(body, o, thickness, fit)
            }
    }

    private fun clipGlobals(start: Body, kept: List<Face>): Pair<Body, List<Face>>? {
        val (planes, curved) = kept.partition { it.surface is Plane }
        val (globalPlanes, localPlanes) = planes.partition { isGlobalBoundingPlane(body, it, fit) }
        val afterPlanes = clipGlobalPlanes(start, globalPlanes) ?: return null
        val (globalCyls, localCurved) = curved.partition { isGlobalBoundingCylinder(body, it, thickness, fit) }
        val afterCyls = clipGlobalCylinders(afterPlanes, globalCyls) ?: return null
        return afterCyls to (localPlanes + localCurved)
    }

    private fun clipGlobalPlanes(start: Body, globalPlanes: List<Face>): Body? {
        val unique = mutableListOf<Face>()
        for (f in globalPlanes) {
            if (unique.none { samePlaneSide(it, f, fit) }) unique += f
        }
        if (unique.isEmpty()) return start
        val hb = safeBounds(start) ?: return null
        val batchClip = if (unique.size >= 2) {
            buildConvexClipSolid(unique, thickness, hb, fit)?.let { safeIntersect(start, it, fit) }
        } else {
            null
        }
        return if (batchClip != null) {
            appliedPlanes += unique
            compactNames(batchClip)
        } else {
            clipGlobalPlanesSequential(start, unique)
        }
    }

    private fun clipGlobalPlanesSequential(start: Body, unique: List<Face>): Body? = unique.fold(start as Body?) { acc, f ->
        acc?.takeIf { !it.isEmpty }
            ?.let { hollow -> inwardHalfSpace(f, thickness, hollow.bounds, fit)?.let { safeIntersect(hollow, it, fit) } }
            ?.let(::compactNames)
            ?.also { appliedPlanes += f }
    }

    private fun clipGlobalCylinders(start: Body, globalCyls: List<Face>): Body? = globalCyls.fold(start as Body?) { acc, f ->
        val hollow = acc?.takeIf { !it.isEmpty } ?: return@fold null
        val c = f.surface as Cylinder
        if (appliedCyls.any { it.coincidesWith(c, fit, c.frame.origin + c.frame.x * c.radius) }) {
            hollow
        } else {
            inwardCylinder(f, thickness, hollow.bounds, fit)
                ?.let { safeIntersect(hollow, it, fit) }
                ?.let(::compactNames)
                ?.also { appliedCyls += c }
        }
    }

    private fun trimLocalFaces(start: Body, local: List<Face>): Body? {
        val handled = LinkedHashSet<Face>()
        val afterSmooth = trimSmoothRegions(start, local, handled)
        if (afterSmooth.isEmpty) return null
        val remaining = local.filter { it !in handled }
        val preCleared = remaining.filter { it.surface !is Plane && isClearOfAppliedGlobals(it) }.toSet()
        handled += preCleared
        val active = remaining.filter { it !in preCleared }
        val index = CoaxialIndex(active)
        val deferred = mutableListOf<Face>()
        val state = TrimState(index, handled, deferred)
        val afterFirst = runFirstPass(afterSmooth, active, state) ?: return null
        return runRetryPasses(afterFirst, deferred, RetryContext(index, handled, LinkedHashSet()))
    }

    private fun trimSmoothRegions(start: Body, local: List<Face>, handled: MutableSet<Face>): Body =
        SmoothRegionTrimmer(body, thickness, fit, ::compactNames).trim(start, local, handled)

    private fun runFirstPass(start: Body, active: List<Face>, state: TrimState): Body? {
        val (bsps, anas) = active.partition { it.surface is BSplineSurface }
        val (localPlanes, localAnalytic) = anas.partition { it.surface is Plane }
        val planeCap = 12
        val analyticCap = 12
        val bsplineCap = 6
        val analyticSpan = 0.55
        val bsplineSpan = 0.45
        val afterPlanes = runCompactBatches(start, localPlanes.sortedBy(::spatialKey), BatchSpec(planeCap, analyticSpan), state)
            ?: return null
        val analyticSpec = BatchSpec(analyticCap, analyticSpan)
        val afterAnalytic = runCompactBatches(afterPlanes, localAnalytic.sortedBy(::spatialKey), analyticSpec, state)
            ?: return null
        return runCompactBatches(afterAnalytic, bsps.sortedBy(::spatialKey), BatchSpec(bsplineCap, bsplineSpan), state)
    }

    private fun spatialKey(face: Face): Double {
        val center = face.bounds.center
        return when {
            bodySize.x >= bodySize.y && bodySize.x >= bodySize.z -> center.x
            bodySize.y >= bodySize.z -> center.y
            else -> center.z
        }
    }

    private fun runCompactBatches(start: Body, ordered: List<Face>, spec: BatchSpec, state: TrimState): Body? {
        var hollow = start
        val queue = ordered.toMutableList()
        val maxSpan = bodySize.length * spec.spanFraction
        while (queue.isNotEmpty() && !hollow.isEmpty) {
            val hb = safeBounds(hollow) ?: return null
            val batch = packCompactBatch(hollow, queue, hb, BatchSpec(spec.cap, maxSpan), state)
            hollow = if (batch.isNotEmpty()) {
                applyBatchWithSplit(hollow, batch, state)
            } else {
                val f = queue.removeFirstOrNull() ?: break
                processSingleFirstPass(hollow, f, hb, state)
            }
        }
        return hollow.takeIf { !it.isEmpty }
    }

    private fun packCompactBatch(
        hollow: Body,
        queue: MutableList<Face>,
        hollowBounds: Aabb,
        limits: BatchSpec,
        state: TrimState,
    ): List<Pair<List<Face>, Body>> {
        val acc = BatchAccum(hollowBounds, limits.spanFraction)
        val iter = queue.iterator()
        while (iter.hasNext() && acc.batch.size < limits.cap) {
            val f = iter.next()
            if (handleBatchCandidate(hollow, f, state, acc)) {
                iter.remove()
            }
        }
        return acc.batch
    }

    private fun handleBatchCandidate(hollow: Body, f: Face, state: TrimState, acc: BatchAccum): Boolean = when {
        f in state.handled || f in acc.reserved -> true
        isClearFast(hollow, f, acc.hollowBounds) -> true.also { state.handled += f }
        fitsInBatch(f, acc.usedBoxes, acc.batchBox, acc.maxSpan) -> {
            val packed = buildBatchItem(f, acc.hollowBounds, acc.usedBoxes, state)
            if (packed != null) {
                acc.batch += packed.first
                acc.usedBoxes += packed.second
                acc.reserved += packed.first.first
                acc.batchBox = acc.batchBox?.let { unionAabb(it, packed.second) } ?: packed.second
                true
            } else {
                f in state.handled || f in state.deferred
            }
        }
        else -> false
    }

    private fun fitsInBatch(f: Face, usedBoxes: List<Aabb>, batchBox: Aabb?, maxSpan: Double): Boolean {
        val fb = f.bounds.grown(thickness + fit.linear)
        if (usedBoxes.any { it.overlaps(fb) }) return false
        return batchBox == null || unionAabb(batchBox, fb).size.length <= maxSpan
    }

    private fun buildBatchItem(f: Face, hollowBounds: Aabb, usedBoxes: List<Aabb>, state: TrimState): Pair<Pair<List<Face>, Body>, Aabb>? {
        val padFactor = 4.0
        val built = cachedTools[f] ?: primaryWallFor(f, state.index)?.also { item ->
            for (mf in item.first) cachedTools[mf] = item
        }
        val tb = built?.let { safeBounds(it.second) }
        return when {
            built == null -> null.also { state.deferred += f }
            tb == null -> null.also { state.deferred += built.first }
            !hollowBounds.overlaps(tb) -> null.also { state.handled += built.first }
            usedBoxes.none { it.overlaps(tb.grown(fit.linear * padFactor)) } -> built to tb
            else -> null
        }
    }

    private fun applyBatchWithSplit(start: Body, items: List<Pair<List<Face>, Body>>, state: TrimState): Body {
        if (items.isEmpty() || start.isEmpty) return start
        if (items.size == 1) return applySingleItem(start, items.single(), state)
        val compound = Body(items.flatMap { it.second.faces })
        val merged = subtractIfTouching(start, compound, fit)
        if (merged != null && !merged.isEmpty) {
            for ((fs, _) in items) state.handled += fs
            return compactNames(merged)
        }
        val mid = items.size / 2
        val afterLeft = applyBatchWithSplit(start, items.take(mid), state)
        return applyBatchWithSplit(afterLeft, items.drop(mid), state)
    }

    private fun applySingleItem(start: Body, item: Pair<List<Face>, Body>, state: TrimState): Body {
        val (fs, tool) = item
        val sub = subtractIfTouching(start, tool, fit)
        val ok = sub != null && (!sub.isEmpty || fs.any { isNarrowConvex(it, thickness, fit) })
        return if (ok) {
            state.handled += fs
            compactNames(sub)
        } else {
            state.deferred += fs
            start
        }
    }

    private fun processSingleFirstPass(hollow: Body, f: Face, hb: Aabb, state: TrimState): Body {
        if (f in state.handled) return hollow
        if (isClearFast(hollow, f, hb)) return hollow.also { state.handled += f }
        val built = cachedTools[f] ?: primaryWallFor(f, state.index)
        return if (built != null) applySingleItem(hollow, built, state) else hollow.also { state.deferred += f }
    }

    private fun runRetryPasses(start: Body, initialDeferred: List<Face>, ctx: RetryContext): Body? {
        var hollow = start
        var pending = initialDeferred.distinct().filter { it !in ctx.handled }
        val maxPasses = 3
        var passes = 0
        while (pending.isNotEmpty() && passes < maxPasses) {
            passes++
            val step = runRetryPass(hollow, pending, ctx) ?: return null
            hollow = step.first
            pending = step.second
        }
        return if (pending.isEmpty()) hollow else null
    }

    private fun runRetryPass(start: Body, pending: List<Face>, ctx: RetryContext): Pair<Body, List<Face>>? {
        var hollow = start
        val nextDeferred = mutableListOf<Face>()
        var progress = false
        for (f in pending) {
            val hb = hollow.takeIf { !it.isEmpty }?.let(::safeBounds) ?: return null
            if (f !in ctx.handled) {
                val next = retryFace(hollow, f, hb, ctx)
                if (next != null) {
                    hollow = compactNames(next)
                    ctx.handled += f
                    progress = true
                } else {
                    nextDeferred += f
                }
            }
        }
        return if (nextDeferred.isEmpty() || progress) hollow to nextDeferred else null
    }

    private fun retryFace(hollow: Body, f: Face, hb: Aabb, ctx: RetryContext): Body? {
        if (isClearFast(hollow, f, hb)) return hollow
        return if (f.surface is Plane) retryPlaneFace(hollow, f) else retryCurvedFace(hollow, f, ctx)
    }

    private fun retryPlaneFace(hollow: Body, f: Face): Body? = smartPlaneWall(f)?.let { subtractIfTouching(hollow, it, fit) }
        ?: Prisms.of(f, -thickness, "$name.wall.${f.name.value}", fit).orNull()
            ?.let { subtractIfTouching(hollow, it, fit) }

    private fun retryCurvedFace(hollow: Body, f: Face, ctx: RetryContext): Body? {
        val narrow = isNarrowConvex(f, thickness, fit)
        val fromAnalytic = analytics.wallSolid(f)?.let { subtractIfTouching(hollow, it, fit) }
            ?.takeIf { !it.isEmpty || narrow }
        return fromAnalytic
            ?: retryExtendedAnalytic(hollow, f, narrow, ctx)
            ?: if (ctx.triedHeavy.add(f)) retryHeavyCurved(hollow, f) else null
    }

    private fun retryExtendedAnalytic(hollow: Body, f: Face, narrow: Boolean, ctx: RetryContext): Body? = when (val s = f.surface) {
        is Cylinder -> analytics.zExtendedCylinderWall(f, s)
            ?.let { subtractIfTouching(hollow, it, fit) }
            ?.takeIf { !it.isEmpty || narrow }
        is Cone -> analytics.zExtendedConeWall(f, s)
            ?.let { subtractIfTouching(hollow, it, fit) }
            ?.takeIf { !it.isEmpty || narrow }
            ?: if (!f.forward) coaxialHoleConeFallback(hollow, f, s, ctx) else null
        else -> null
    }

    private fun coaxialHoleConeFallback(hollow: Body, f: Face, cone: Cone, ctx: RetryContext): Body? {
        val key = coneKey(cone, false)
        val mates = axialCluster(ctx.index.cones[key].orEmpty(), f, cone.frame, fit)
        val openedSameCone = openedFaces.any { o ->
            val os = o.surface as? Cone
            os != null && !o.forward && coneKey(os, false) == key
        }
        val tool = when {
            !openedSameCone -> fullHoleConeRing(body, mates, cone, thickness, fit)
            mates.size >= 2 -> analytics.mergedSectorConeWall(mates, cone)
            else -> null
        }
        return tool?.let { subtractIfTouching(hollow, it, fit) }?.takeIf { !it.isEmpty }?.also { ctx.handled += mates }
    }

    private fun retryHeavyCurved(hollow: Body, f: Face): Body? =
        buildSeamedClosedBsplineSlab(f, 0.0, -thickness, fit)?.let { subtractIfTouching(hollow, it, fit) }
            ?: CurvedOffsetSlab.backShiftOf(f, -thickness, fit)
                ?.let { CurvedOffsetSlab.slabBetween(body, f, it, -thickness, fit) }
                ?.let { subtractIfTouching(hollow, it, fit) }
            ?: CurvedOffsetSlab.slabBetween(body, f, 0.0, -thickness, fit)
                ?.let { subtractIfTouching(hollow, it, fit) }
            ?: fallbackCurvedWall(f)?.let { subtractIfTouching(hollow, it, fit) }

    private fun primaryWallFor(f: Face, index: CoaxialIndex): Pair<List<Face>, Body>? {
        coaxialWallFor(f, index)?.let { return it }
        val quarter = 0.25
        val tool = when (val s = f.surface) {
            is Plane -> primaryPlaneWall(f)
            is Cylinder, is Cone, is Torus, is Sphere -> analytics.wallSolid(f)
            is BSplineSurface -> if (s.foldsOffset(if (f.forward) -thickness else thickness)) {
                null
            } else {
                buildSeamedClosedBsplineSlab(f, thickness * quarter, -thickness, fit)
                    ?: buildSeamedClosedBsplineSlab(f, 0.0, -thickness, fit)
                    ?: CurvedOffsetSlab.backShiftOf(f, -thickness, fit)
                        ?.let { CurvedOffsetSlab.slabBetween(body, f, it, -thickness, fit) }
            }
            else -> CurvedOffsetSlab.backShiftOf(f, -thickness, fit)
                ?.let { CurvedOffsetSlab.slabBetween(body, f, it, -thickness, fit) }
        }
        return tool?.let { listOf(f) to it }
    }

    private fun primaryPlaneWall(f: Face): Body? {
        val tag = "$name.wall.${f.name.value}"
        return if (f.loops.size == 1) {
            Prisms.of(f, -thickness, tag, fit).orNull() ?: smartPlaneWall(f)
        } else {
            smartPlaneWall(f) ?: Prisms.of(f, -thickness, tag, fit).orNull()
        }
    }

    private fun coaxialWallFor(f: Face, index: CoaxialIndex): Pair<List<Face>, Body>? {
        if (hasOpenedCoaxial(f)) return null
        return when (val s = f.surface) {
            is Cylinder -> axialCluster(index.cyls[cylKey(s, f.forward)].orEmpty(), f, s.frame, fit)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.mergedCylinderWall(cl, s, f.forward)?.let { cl to it } }
            is Cone -> axialCluster(index.cones[coneKey(s, f.forward)].orEmpty(), f, s.frame, fit)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.coneWallSolid(cl, s, f.forward)?.let { cl to it } }
            is Torus -> connectedCluster(index.toruses[torusKey(s, f.forward)].orEmpty(), f)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.torusWallSolid(cl, s, f.forward)?.let { cl to it } }
            else -> null
        }
    }

    private fun hasOpenedCoaxial(f: Face): Boolean = when (val s = f.surface) {
        is Cylinder -> openedFaces.any { o ->
            val os = o.surface
            os is Cylinder && o.forward == f.forward && cylKey(os, o.forward) == cylKey(s, f.forward)
        }
        is Cone -> openedFaces.any { o ->
            val os = o.surface
            os is Cone && o.forward == f.forward && coneKey(os, o.forward) == coneKey(s, f.forward)
        }
        is Torus -> openedFaces.any { o ->
            val os = o.surface
            os is Torus && o.forward == f.forward && torusKey(os, o.forward) == torusKey(s, f.forward)
        }
        else -> false
    }

    private fun isClearFast(hollow: Body, f: Face, hollowBounds: Aabb): Boolean {
        val fb = f.bounds.grown(thickness + fit.linear)
        if (!hollowBounds.overlaps(fb) || isAlreadyClearOfHollow(f, hollowBounds, thickness, fit)) return true
        if (hollow.facesMeeting(fb, fit.linear).isEmpty()) {
            val probe = f.edges.firstOrNull()?.midpoint ?: fb.center
            if (hollow.locate(probe, fit) == Containment.OUTSIDE) return true
        }
        return false
    }

    private fun isClearOfAppliedGlobals(f: Face): Boolean {
        if (appliedPlanes.isEmpty()) return false
        val sampleSteps = 8
        val pts = f.edges.flatMap { e ->
            (0..sampleSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / sampleSteps) }
        } + f.interiorPoints()
        if (pts.isEmpty()) return false
        val marginFactor = 4.0
        val margin = thickness + fit.linear * marginFactor
        return clearOfPlaneCylPairs(pts, margin) || clearOfPlanePairs(pts, margin)
    }

    private fun clearOfPlaneCylPairs(pts: List<Vec3>, margin: Double): Boolean = appliedPlanes.any { gp ->
        appliedCyls.any { gc -> clearOfPlaneAndCyl(pts, margin, gp, gc) }
    }

    private fun clearOfPlaneAndCyl(pts: List<Vec3>, margin: Double, gp: Face, gc: Cylinder): Boolean {
        val p = gp.surface as Plane
        val c = (p.frame.z cross gc.frame.z).length
        if (c >= 1.0 - fit.angular) return false
        val sign = if (gp.forward) 1.0 else -1.0
        return pts.all { pt ->
            val u = max(0.0, p.signedDistance(pt) * sign + thickness)
            val v = max(0.0, gc.signedDistance(pt) + thickness)
            coupledExcessDistance(u, v, c) > margin
        }
    }

    private fun clearOfPlanePairs(pts: List<Vec3>, margin: Double): Boolean = appliedPlanes.indices.any { i ->
        (i + 1 until appliedPlanes.size).any { j -> clearOfTwoPlanes(pts, margin, appliedPlanes[i], appliedPlanes[j]) }
    }

    private fun clearOfTwoPlanes(pts: List<Vec3>, margin: Double, ga: Face, gb: Face): Boolean {
        val pa = ga.surface as Plane
        val pb = gb.surface as Plane
        val signA = if (ga.forward) 1.0 else -1.0
        val signB = if (gb.forward) 1.0 else -1.0
        val alpha = (pa.frame.z * signA) dot (pb.frame.z * signB)
        if (alpha >= 1.0 - fit.angular || alpha <= -1.0 + fit.angular) return false
        return pts.all { pt ->
            val u = max(0.0, pa.signedDistance(pt) * signA + thickness)
            val v = max(0.0, pb.signedDistance(pt) * signB + thickness)
            coupledExcessDistance(u, v, alpha) > margin
        }
    }

    private fun smartPlaneWall(face: Face): Body? {
        val plane = face.surface as Plane
        val frame = if (face.forward) plane.frame else Frame(plane.frame.origin, plane.frame.x, -plane.frame.y)
        val loopsWithRaw = face.loops.mapNotNull { loop -> cleanProfileLoop(loop, frame, fit)?.let { loop to it } }
        if (loopsWithRaw.isEmpty()) return null
        val outerPair = loopsWithRaw.maxBy { abs(profileLoopArea(it.second)) }
        val quarter = 0.25
        val back = thickness * quarter
        val keptHoles = loopsWithRaw.mapNotNull { (rawLoop, pl) ->
            if (rawLoop === outerPair.first) null else keptInnerLoop(face, rawLoop, pl, back)
        }
        val profile = Profile(outerPair.second, keptHoles)
        val start = frame.copy(origin = frame.origin + frame.z * (-thickness))
        val tag = "$name.wall.${face.name.value}"
        return Prisms.of(start, profile, thickness + back, tag, fit).orNull()
            ?: Prisms.of(start, profile, thickness, tag, fit).orNull()
    }

    private fun keptInnerLoop(face: Face, rawLoop: Loop, pl: ProfileLoop, back: Double): ProfileLoop? {
        val plane = face.surface as Plane
        val sign = if (face.forward) 1.0 else -1.0
        val adjFaces = rawLoop.coedges.mapNotNull { ce -> body.facesOn(ce.edge).firstOrNull { it !== face } }.distinct()
        val hasOpenedAdj = adjFaces.any { it.name in open }
        val allInward = !hasOpenedAdj && adjFaces.isNotEmpty() && adjFaces.all { adj ->
            adj.edges.all { e ->
                plane.signedDistance(e.startVertex.position) * sign <= fit.linear &&
                    plane.signedDistance(e.midpoint) * sign <= fit.linear &&
                    plane.signedDistance(e.endVertex.position) * sign <= fit.linear
            }
        }
        val quarter = 0.25
        return when {
            allInward -> null
            pl is ProfileLoop.Round && !hasOpenedAdj && pl.radius <= thickness + fit.linear -> null
            pl is ProfileLoop.Round && !hasOpenedAdj -> pl.copy(radius = pl.radius - min(back, pl.radius * quarter))
            else -> pl
        }
    }

    private fun fallbackCurvedWall(f: Face): Body? = outcomeOf { slabs.of(f, "$name.wall.${f.name.value}") }.orNull()
        ?: CurvedOffsetSlab.slabOf(body, f, -thickness, fit)
}

private fun canUseCoaxialOutwardCap(face: Face, frame: Frame, fit: Tolerance): Boolean {
    if (face.edges.none { it.curve is BSplineCurve }) return true
    val circles = face.edges.mapNotNull { e ->
        (e.curve as? Circle)?.takeIf { e.isClosed && (it.frame.z cross frame.z).length <= fit.angular }
    }
    if (circles.isEmpty()) return false
    val allZs = edgeSamples(listOf(face)).map { (it - frame.origin) dot frame.z }
    val circleZs = circles.map { (it.frame.origin - frame.origin) dot frame.z }
    return circleZs.min() <= allZs.min() + fit.linear && circleZs.max() >= allZs.max() - fit.linear
}

private class SmoothRegionTrimmer(
    private val body: Body,
    private val thickness: Double,
    private val fit: Tolerance,
    private val compact: (Body) -> Body,
) {
    fun trim(start: Body, local: List<Face>, handled: MutableSet<Face>): Body {
        val seeds = local.filter { it.surface is BSplineSurface && it !in handled }
        if (seeds.isEmpty()) return start
        val allowed = local.filter { it !in handled && canJoinSmoothRegion(it, thickness, fit) }.toSet()
        val visited = LinkedHashSet<Face>()
        var hollow = start
        for (seed in seeds) {
            if (seed !in handled && seed !in visited && seed in allowed) {
                hollow = applySeed(hollow, seed, allowed, visited, handled)
            }
        }
        return hollow
    }

    private fun applySeed(hollow: Body, seed: Face, allowed: Set<Face>, visited: MutableSet<Face>, handled: MutableSet<Face>): Body {
        val region = collectSmoothRegion(body, seed, allowed)
        visited += region
        if (region.size < 2) return hollow
        val sub = subtractRegion(hollow, region) ?: return hollow
        handled += region
        return compact(sub)
    }

    private fun subtractRegion(hollow: Body, region: List<Face>): Body? {
        val back = safeRegionBack(region, thickness, fit)
        val shifts = if (back > 0.0) listOf(0.0, back) else listOf(0.0)
        for (outDist in shifts) {
            val slab = buildSmoothRegionSlab(region, outDist, -thickness, fit)
            if (slab != null && BodyCheck.findings(slab, fit).isEmpty()) {
                val sub = safeSubtract(hollow, slab, fit)?.takeIf { !it.isEmpty }
                if (sub != null) return sub
            }
        }
        return null
    }
}

/** Builds clean analytic wall solids and outward caps for Cylinder, Cone, Torus, and Sphere faces. */
private class AnalyticWalls(private val thickness: Double, private val fit: Tolerance) {
    fun wallSolid(face: Face): Body? = when (val s = face.surface) {
        is Cylinder -> cylinderWallSolid(face, s)
        is Cone -> coneWallSolid(listOf(face), s, face.forward)
        is Torus -> torusWallSolid(listOf(face), s, face.forward)
        is Sphere -> sphereWallSolid(face, s)
        else -> null
    }

    fun outwardCap(face: Face): Body? = when (val s = face.surface) {
        is Cylinder -> outwardCylinderCap(face, s)
        is Cone -> coneWallSolid(listOf(face), s, !face.forward)
        is Torus -> torusWallSolid(listOf(face), s, !face.forward)
        else -> null
    }

    private fun outwardCylinderCap(face: Face, cyl: Cylinder): Body? {
        val samples = edgeSamples(listOf(face))
        val axial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cyl.frame, fit) }
        val lon = axial?.let { resolveLongitude(face.edges, samples, cyl.frame) }?.takeIf { it.sweep > fit.angular }
            ?: return null
        val quarter = 0.25
        val back = min(thickness * quarter, cyl.radius * quarter)
        val rawIn = if (face.forward) cyl.radius - back else cyl.radius - thickness
        val rIn = if (rawIn <= fit.linear) 0.0 else rawIn
        val rOut = if (face.forward) cyl.radius + thickness else cyl.radius + back
        return when {
            rOut - rIn <= fit.linear -> null
            lon.sweep >= TWO_PI - fit.angular -> {
                val frame = Frame(cyl.frame.origin + cyl.frame.z * axial.zMin, cyl.frame.x, cyl.frame.y)
                val profile = if (rIn <= fit.linear) {
                    Profile.circle(rOut)
                } else {
                    Profile(ProfileLoop.Round(Vec2(0.0, 0.0), rOut, true), listOf(ProfileLoop.Round(Vec2(0.0, 0.0), rIn, false)))
                }
                Solids.extrude(profile, frame, axial.zMax - axial.zMin, "shell.ocap", fit).orNull()
            }
            else -> {
                val poly = listOf(Vec2(rIn, axial.zMin), Vec2(rOut, axial.zMin), Vec2(rOut, axial.zMax), Vec2(rIn, axial.zMax))
                revolveWall(Profile.polygon(poly), cyl.frame, lon, "shell.ocsec")
            }
        }
    }

    fun mergedCylinderWall(mates: List<Face>, cyl: Cylinder, forward: Boolean): Body? {
        val samples = edgeSamples(mates)
        val minSamples = 4
        val fullMargin = 0.5
        val span = samples.takeIf { it.size >= minSamples }?.let { angularSpan(it, cyl.frame, fit) } ?: return null
        val axial = axialExtentOf(samples, cyl.frame, fit)?.takeIf { span.sweep >= TWO_PI - fullMargin } ?: return null
        val quarter = 0.25
        val back = min(thickness * quarter, cyl.radius * quarter)
        return fullCylinderWall(cyl, forward, axial, back, "shell.m")
    }

    private fun cylinderWallSolid(face: Face, cyl: Cylinder): Body? {
        val samples = edgeSamples(listOf(face))
        val axial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cyl.frame, fit) } ?: return null
        val lon = resolveLongitude(face.edges, samples, cyl.frame)?.takeIf { it.sweep > fit.angular } ?: return null
        val quarter = 0.25
        val back = min(thickness * quarter, cyl.radius * quarter)
        return if (lon.sweep >= TWO_PI - fit.angular) {
            fullCylinderWall(cyl, face.forward, axial, back, "shell.")
        } else {
            sectorCylinderWall(cyl, face.forward, axial, lon, back)
        }
    }

    fun zExtendedCylinderWall(face: Face, cyl: Cylinder): Body? {
        val samples = edgeSamples(listOf(face))
        val rawAxial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cyl.frame, fit) } ?: return null
        val lon = resolveLongitude(face.edges, samples, cyl.frame)?.takeIf { it.sweep > fit.angular } ?: return null
        val quarter = 0.25
        val back = min(thickness * quarter, cyl.radius * quarter)
        val axial = AxialSpan(rawAxial.zMin - back, rawAxial.zMax + back)
        return if (lon.sweep >= TWO_PI - fit.angular) {
            fullCylinderWall(cyl, face.forward, axial, back, "shell.z")
        } else {
            sectorCylinderWall(cyl, face.forward, axial, lon, back)
        }
    }

    private fun fullCylinderWall(cyl: Cylinder, forward: Boolean, axial: AxialSpan, back: Double, prefix: String): Body? {
        val axis = cyl.frame.z
        val origin = cyl.frame.origin
        val height = axial.zMax - axial.zMin
        if (!forward) {
            val frame = Frame(origin + axis * (axial.zMin - back), cyl.frame.x, cyl.frame.y)
            return Solids.extrude(Profile.circle(cyl.radius + thickness), frame, height + back * 2.0, "${prefix}hole", fit).orNull()
        }
        val rIn = cyl.radius - thickness
        val rOut = cyl.radius + back
        val frame = Frame(origin + axis * axial.zMin, cyl.frame.x, cyl.frame.y)
        val profile = if (rIn <= fit.linear) {
            Profile.circle(rOut)
        } else {
            Profile(ProfileLoop.Round(Vec2(0.0, 0.0), rOut, true), listOf(ProfileLoop.Round(Vec2(0.0, 0.0), rIn, false)))
        }
        return Solids.extrude(profile, frame, height, "${prefix}tube", fit).orNull()
    }

    private fun sectorCylinderWall(cyl: Cylinder, forward: Boolean, axial: AxialSpan, lon: AngleSpan, back: Double): Body? {
        val rawIn = if (forward) cyl.radius - thickness else cyl.radius - back
        val rIn = if (rawIn <= fit.linear) 0.0 else rawIn
        val rOut = if (forward) cyl.radius + back else cyl.radius + thickness
        if (rOut - rIn <= fit.linear) return null
        val poly = listOf(Vec2(rIn, axial.zMin), Vec2(rOut, axial.zMin), Vec2(rOut, axial.zMax), Vec2(rIn, axial.zMax))
        return revolveWall(Profile.polygon(poly), cyl.frame, lon, "shell.csec")
    }

    fun zExtendedConeWall(face: Face, cone: Cone): Body? {
        val quarter = 0.25
        return coneWallSolid(listOf(face), cone, face.forward, zExt = thickness * quarter)
    }

    fun mergedSectorConeWall(mates: List<Face>, cone: Cone): Body? {
        val samples = edgeSamples(mates) + mates.flatMap { it.interiorPoints() }
        val axial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cone.frame, fit) } ?: return null
        val lon = angularSpan(samples, cone.frame, fit)?.takeIf { it.sweep > fit.angular && it.sweep < TWO_PI - fit.angular }
            ?: return null
        val r0 = max(0.0, cone.radius + cone.slope * axial.zMin)
        val r1 = max(0.0, cone.radius + cone.slope * axial.zMax)
        val poly = if (max(r0, r1) > fit.linear) coneWallPolygon(cone.slope, false, axial, r0 to r1) else null
        return poly?.let { revolveWall(Profile.polygon(it), cone.frame, lon, "shell.conesec") }
    }

    fun coneWallSolid(faces: List<Face>, cone: Cone, forward: Boolean, zExt: Double = 0.0): Body? {
        val allEdges = faces.flatMap { it.edges }
        val samples = edgeSamples(faces) + faces.flatMap { it.interiorPoints() }
        val rawAxial = coneAxialSpan(samples, cone) ?: return null
        val quarter = 0.25
        val rRaw0 = max(0.0, cone.radius + cone.slope * rawAxial.zMin)
        val rRaw1 = max(0.0, cone.radius + cone.slope * rawAxial.zMax)
        val axExt = if (!forward) max(zExt, min(thickness * quarter, max(rRaw0, rRaw1) * quarter)) else zExt
        val axial = AxialSpan(rawAxial.zMin - axExt, rawAxial.zMax + axExt)
        val r0 = max(0.0, cone.radius + cone.slope * axial.zMin)
        val r1 = max(0.0, cone.radius + cone.slope * axial.zMax)
        val lon = resolveLongitude(allEdges, samples, cone.frame) ?: return null
        val valid = max(r0, r1) > fit.linear && lon.sweep > fit.angular
        val closed = faces.size < 2 || lon.sweep >= TWO_PI - fit.angular
        val poly = if (valid && closed) coneWallPolygon(cone.slope, forward, axial, r0 to r1) else null
        return poly?.let { revolveWall(Profile.polygon(it), cone.frame, lon, "shell.cone") }
    }

    private fun coneAxialSpan(samples: List<Vec3>, cone: Cone): AxialSpan? {
        samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cone.frame, fit) }?.let { return it }
        if (abs(cone.slope) <= fit.angular || samples.isEmpty()) return null
        val zEdge = (samples.first() - cone.frame.origin) dot cone.frame.z
        val zApex = -cone.radius / cone.slope
        return if (abs(zApex - zEdge) <= fit.linear) null else AxialSpan(min(zEdge, zApex), max(zEdge, zApex))
    }

    private fun coneWallPolygon(slope: Double, forward: Boolean, axial: AxialSpan, radii: Pair<Double, Double>): List<Vec2>? {
        val (r0, r1) = radii
        val quarter = 0.25
        val scale = hypot(1.0, slope)
        val drWall = thickness * scale
        val drBack = (if (forward) thickness * quarter else min(thickness * quarter, max(r0, r1) * quarter)) * scale
        val a0 = if (forward) r0 - drWall else r0 - drBack
        val a1 = if (forward) r1 - drWall else r1 - drBack
        val out0 = if (forward) r0 + drBack else r0 + drWall
        val out1 = if (forward) r1 + drBack else r1 + drWall
        val in0 = if (a0 <= fit.linear) 0.0 else a0
        val in1 = if (a1 <= fit.linear) 0.0 else a1
        if (out0 - in0 <= fit.linear || out1 - in1 <= fit.linear) return null
        val hit = coneAxisHit(a0 to a1, in0 to in1, axial)
        val quad = listOf(Vec2(in0, axial.zMin), Vec2(out0, axial.zMin), Vec2(out1, axial.zMax), Vec2(in1, axial.zMax))
        return if (hit == null) quad else quad + Vec2(0.0, hit)
    }

    private fun coneAxisHit(rawIn: Pair<Double, Double>, clampedIn: Pair<Double, Double>, axial: AxialSpan): Double? {
        val (a0, a1) = rawIn
        val (in0, in1) = clampedIn
        val zSpan = axial.zMax - axial.zMin
        val zHit = when {
            in0 == 0.0 && in1 > 0.0 && a0 < -fit.linear -> axial.zMin + zSpan * (-a0) / (a1 - a0)
            in0 > 0.0 && in1 == 0.0 && a1 < -fit.linear -> axial.zMin + zSpan * a0 / (a0 - a1)
            else -> null
        }
        return zHit?.takeIf { it > axial.zMin + fit.linear && it < axial.zMax - fit.linear }
    }

    fun torusWallSolid(faces: List<Face>, torus: Torus, forward: Boolean): Body? {
        val allEdges = faces.flatMap { it.edges }
        val wholeClosed = faces.size == 1 && faces.first().loops.isEmpty()
        val phi = if (wholeClosed) PhiSpan(0.0, TWO_PI, true) else torusPhiSpan(faces, allEdges, torus) ?: return null
        val lon = if (wholeClosed) {
            AngleSpan(0.0, TWO_PI)
        } else {
            resolveLongitude(allEdges, edgeSamples(faces) + faces.flatMap { it.interiorPoints() }, torus.frame)
        }?.takeIf { it.sweep > fit.angular && (faces.size < 2 || it.sweep >= TWO_PI - fit.angular) }
        return lon?.let { span -> torusWallProfile(torus, forward, phi)?.let { revolveWall(it, torus.frame, span, "shell.torus") } }
    }

    private fun torusPhiSpan(faces: List<Face>, allEdges: List<Edge>, torus: Torus): PhiSpan? {
        val axis = torus.frame.z
        val origin = torus.frame.origin
        val samples = edgeSamples(faces) + faces.flatMap { it.interiorPoints() }
        if (samples.size < 2) return null
        val phis = samples.map { p ->
            val v = p - origin
            val z = v dot axis
            val r = (v - axis * z).length
            atan2(z, r - torus.major).let { if (it < 0.0) it + TWO_PI else it }
        }.sorted()
        val span = circularSpan(phis)
        val hasMeridian = allEdges.any {
            it.isClosed && (it.curve as? Circle)?.let { c -> abs(c.frame.z dot axis) <= fit.angular } == true
        }
        val fullPhiMargin = 0.1
        val minPhiFactor = 5.0
        val full = hasMeridian || span.sweep >= TWO_PI - fullPhiMargin
        return if (!full && span.sweep <= fit.angular * minPhiFactor) null else PhiSpan(span.start, span.sweep, full)
    }

    private fun torusWallProfile(torus: Torus, forward: Boolean, phi: PhiSpan): Profile? {
        val quarter = 0.25
        val back = min(thickness * quarter, torus.minor * quarter)
        val center = Vec2(torus.major, 0.0)
        val rOut = if (forward) torus.minor + back else torus.minor + thickness
        val minX = if (phi.full) torus.major - rOut else arcMinX(torus.major, rOut, phi.start, phi.sweep)
        if (torus.major <= fit.linear || minX <= fit.linear) return null
        val rIn = if (forward) torus.minor - thickness else max(fit.linear * 2.0, torus.minor - back)
        return when {
            phi.full && (!forward || rIn <= fit.linear) -> Profile(ProfileLoop.Round(center, rOut, true))
            phi.full -> Profile(ProfileLoop.Round(center, rOut, true), listOf(ProfileLoop.Round(center, rIn, false)))
            forward && rIn <= fit.linear -> wedgeArcProfile(center, rOut, phi.start, phi.sweep)
            rOut - rIn <= fit.linear -> null
            else -> annularArcProfile(center, rIn, rOut, phi.start, phi.sweep)
        }
    }

    private fun sphereWallSolid(face: Face, sphere: Sphere): Body? {
        val span = sphereSpan(face, sphere) ?: return null
        val quarter = 0.25
        val back = min(thickness * quarter, sphere.radius * quarter)
        val rOut = if (face.forward) sphere.radius + back else sphere.radius + thickness
        val rawIn = if (face.forward) sphere.radius - thickness else sphere.radius - back
        val rIn = if (rawIn <= fit.linear) 0.0 else rawIn
        val valid = rOut - rIn > fit.linear && span.latMax - span.latMin > fit.angular && span.lon.sweep > fit.angular
        val profile = if (valid) sphereWallProfile(rIn, rOut, span) else null
        return profile?.let { revolveWall(it, span.frame, span.lon, "shell.sphere") }
    }

    private fun sphereSpan(face: Face, sphere: Sphere): SphereSpan? {
        val halfPi = PI / 2.0
        if (face.loops.isEmpty()) return SphereSpan(sphere.frame, -halfPi, halfPi, AngleSpan(0.0, TWO_PI))
        return coaxialCircleSphereSpan(face, sphere) ?: generalSphereSpan(face, sphere)
    }

    private fun generalSphereSpan(face: Face, sphere: Sphere): SphereSpan? {
        val samples = edgeSamples(listOf(face)) + face.interiorPoints()
        if (samples.size < 2) return null
        val origin = sphere.frame.origin
        val axis = sphere.frame.z
        val lats = samples.map { asin((((it - origin) dot axis) / sphere.radius).coerceIn(-1.0, 1.0)) }
        val fullMargin = 0.5
        val raw = angularSpan(samples, sphere.frame, fit) ?: return null
        val lon = if (raw.sweep >= TWO_PI - fullMargin) AngleSpan(0.0, TWO_PI) else raw
        return SphereSpan(sphere.frame, lats.min(), lats.max(), lon)
    }

    private fun coaxialCircleSphereSpan(face: Face, sphere: Sphere): SphereSpan? {
        val circles = face.edges.mapNotNull { e -> (e.curve as? Circle)?.takeIf { e.isClosed } }
        if (circles.isEmpty() || circles.size != face.edges.size || circles.size > 2) return null
        val origin = sphere.frame.origin
        val first = circles.first()
        val axis = first.frame.z
        val coaxial = circles.all { c ->
            (c.frame.z cross axis).length <= fit.angular && ((c.frame.origin - origin) cross axis).length <= fit.linear
        }
        if (!coaxial) return null
        val frame = Frame.fromZ(origin, axis, first.frame.x)
        val rimLats = circles.map { asin((((it.frame.origin - origin) dot axis) / sphere.radius).coerceIn(-1.0, 1.0)) }
        val fullLon = AngleSpan(0.0, TWO_PI)
        val halfPi = PI / 2.0
        return if (circles.size == 2) {
            SphereSpan(frame, rimLats.min(), rimLats.max(), fullLon)
        } else {
            val rim = rimLats.first()
            val intLats = face.interiorPoints().map { asin((((it - origin) dot axis) / sphere.radius).coerceIn(-1.0, 1.0)) }
            val upper = intLats.any { it > rim + fit.angular }
            val lower = intLats.any { it < rim - fit.angular }
            when {
                upper && !lower -> SphereSpan(frame, rim, halfPi, fullLon)
                lower && !upper -> SphereSpan(frame, -halfPi, rim, fullLon)
                else -> null
            }
        }
    }

    private fun sphereWallProfile(rIn: Double, rOut: Double, span: SphereSpan): Profile? {
        val halfPi = PI / 2.0
        val atSouth = span.latMin <= -halfPi + fit.angular
        val atNorth = span.latMax >= halfPi - fit.angular
        val origin = Vec2(0.0, 0.0)
        val pOut0 = spherePoint(rOut, span.latMin, fit)
        val pOut1 = spherePoint(rOut, span.latMax, fit)
        if (pOut0.distanceTo(pOut1) <= fit.linear) return null
        val fullShell = atSouth && atNorth && span.lon.sweep >= TWO_PI - fit.angular
        return when {
            fullShell && rIn > 0.0 -> null
            rIn == 0.0 && atSouth && atNorth -> Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -rOut),
                    listOf(Segment.ArcTo(Vec2(0.0, rOut), origin, true), Segment.LineTo(Vec2(0.0, -rOut))),
                ),
            )
            rIn == 0.0 -> Profile(
                ProfileLoop.Path(
                    origin,
                    listOf(Segment.LineTo(pOut0), Segment.ArcTo(pOut1, origin, true), Segment.LineTo(origin)),
                ),
            )
            else -> annularSphereProfile(rIn, pOut0, pOut1, span)
        }
    }

    private fun annularSphereProfile(rIn: Double, pOut0: Vec2, pOut1: Vec2, span: SphereSpan): Profile? {
        val origin = Vec2(0.0, 0.0)
        val pIn0 = spherePoint(rIn, span.latMin, fit)
        val pIn1 = spherePoint(rIn, span.latMax, fit)
        if (pIn0.distanceTo(pIn1) <= fit.linear) return null
        return Profile(
            ProfileLoop.Path(
                pIn0,
                listOf(
                    Segment.LineTo(pOut0),
                    Segment.ArcTo(pOut1, origin, true),
                    Segment.LineTo(pIn1),
                    Segment.ArcTo(pIn0, origin, false),
                ),
            ),
        )
    }

    private fun resolveLongitude(edges: List<Edge>, samples: List<Vec3>, frame: Frame): AngleSpan? {
        if (hasCoaxialCircle(edges, frame.z, fit)) return AngleSpan(0.0, TWO_PI)
        val fullMargin = 0.5
        val span = angularSpan(samples, frame, fit) ?: return null
        return if (span.sweep >= TWO_PI - fullMargin) AngleSpan(0.0, TWO_PI) else span
    }

    private fun revolveWall(profile: Profile, baseFrame: Frame, lon: AngleSpan, tag: String): Body? {
        val startX = baseFrame.x * cos(lon.start) + baseFrame.y * sin(lon.start)
        val revFrame = Frame(baseFrame.origin, startX, baseFrame.z)
        return Solids.revolve(profile, revFrame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), lon.sweep, tag, fit).orNull()
    }
}

private data class AngleSpan(val start: Double, val sweep: Double)

private data class PhiSpan(val start: Double, val sweep: Double, val full: Boolean)

private data class AxialSpan(val zMin: Double, val zMax: Double)

private data class SphereSpan(val frame: Frame, val latMin: Double, val latMax: Double, val lon: AngleSpan)

private data class BatchSpec(val cap: Int, val spanFraction: Double)

private class BatchAccum(val hollowBounds: Aabb, val maxSpan: Double) {
    val batch = mutableListOf<Pair<List<Face>, Body>>()
    val usedBoxes = mutableListOf<Aabb>()
    val reserved = LinkedHashSet<Face>()
    var batchBox: Aabb? = null
}

private class RetryContext(val index: CoaxialIndex, val handled: MutableSet<Face>, val triedHeavy: MutableSet<Face>)

private class PolyClipAccum {
    val out = mutableListOf<Pair<List<Vec3>, Vec3>>()
    val capPts = mutableListOf<Vec3>()
}

private data class RimHalf(val outer: Edge, val inner: Edge, val startRiser: Edge, val endRiser: Edge)

private data class SeamedOffsets(val outDist: Double, val inDist: Double, val outAdv: Double, val inAdv: Double)

private data class RimSpan(val lo: Double, val hi: Double, val outer: Pair<Vertex, Vertex>, val inner: Pair<Vertex, Vertex>)

private class TrimState(val index: CoaxialIndex, val handled: MutableSet<Face>, val deferred: MutableList<Face>)

private class CoaxialIndex(ordered: List<Face>) {
    val cyls: Map<String, List<Face>> =
        ordered.filter { it.surface is Cylinder }.groupBy { cylKey(it.surface as Cylinder, it.forward) }
    val cones: Map<String, List<Face>> =
        ordered.filter { it.surface is Cone }.groupBy { coneKey(it.surface as Cone, it.forward) }
    val toruses: Map<String, List<Face>> =
        ordered.filter { it.surface is Torus }.groupBy { torusKey(it.surface as Torus, it.forward) }
}

private fun unionAabb(a: Aabb, b: Aabb): Aabb = Aabb(
    Vec3(min(a.min.x, b.min.x), min(a.min.y, b.min.y), min(a.min.z, b.min.z)),
    Vec3(max(a.max.x, b.max.x), max(a.max.y, b.max.y), max(a.max.z, b.max.z)),
)

private fun axialExtentOf(samples: List<Vec3>, frame: Frame, fit: Tolerance): AxialSpan? {
    val zMin = samples.minOf { (it - frame.origin) dot frame.z }
    val zMax = samples.maxOf { (it - frame.origin) dot frame.z }
    return if (zMax - zMin <= fit.linear) null else AxialSpan(zMin, zMax)
}

private fun fullHoleConeRing(body: Body, mates: List<Face>, cone: Cone, thickness: Double, fit: Tolerance): Body? {
    val samples = edgeSamples(mates) + mates.flatMap { it.interiorPoints() }
    val axial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cone.frame, fit) } ?: return null
    val half = 0.5
    val zMid = (axial.zMin + axial.zMax) * half
    val rMid = cone.radius + cone.slope * zMid
    val poly = if (rMid > fit.linear && holeConeGapsOutside(body, samples, cone, zMid to rMid, fit)) {
        holeConeRingPolygon(cone, axial, thickness, fit)
    } else {
        null
    }
    val revFrame = Frame(cone.frame.origin, cone.frame.x, cone.frame.z)
    val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    return poly?.let { Solids.revolve(Profile.polygon(it), revFrame, axis, TWO_PI, "shell.conering", fit).orNull() }
}

private fun holeConeRingPolygon(cone: Cone, axial: AxialSpan, thickness: Double, fit: Tolerance): List<Vec2>? {
    val quarter = 0.25
    val scale = hypot(1.0, cone.slope)
    val drWall = thickness * scale
    val r0 = max(0.0, cone.radius + cone.slope * axial.zMin)
    val r1 = max(0.0, cone.radius + cone.slope * axial.zMax)
    if (max(r0, r1) <= fit.linear) return null
    val drBack = min(thickness * quarter, max(r0, r1) * quarter) * scale
    val in0 = (r0 - drBack).let { if (it <= fit.linear) 0.0 else it }
    val in1 = (r1 - drBack).let { if (it <= fit.linear) 0.0 else it }
    val out0 = r0 + drWall
    val out1 = r1 + drWall
    return if (out0 - in0 <= fit.linear || out1 - in1 <= fit.linear) {
        null
    } else {
        listOf(Vec2(in0, axial.zMin), Vec2(out0, axial.zMin), Vec2(out1, axial.zMax), Vec2(in1, axial.zMax))
    }
}

private fun holeConeGapsOutside(body: Body, samples: List<Vec3>, cone: Cone, mid: Pair<Double, Double>, fit: Tolerance): Boolean {
    val (zMid, rMid) = mid
    val steps = 24
    val stepAngle = TWO_PI / steps
    val mateAngles = samples.mapNotNull { p ->
        val v = p - cone.frame.origin
        val x = v dot cone.frame.x
        val y = v dot cone.frame.y
        if (x * x + y * y <= fit.linear * fit.linear) null else atan2(y, x).let { if (it < 0.0) it + TWO_PI else it }
    }
    return (0 until steps).all { i ->
        val angle = stepAngle * i
        val covered = mateAngles.any { ma ->
            val d = abs(ma - angle)
            min(d, TWO_PI - d) <= stepAngle
        }
        covered || body.locate(
            cone.frame.origin + cone.frame.z * zMid + (cone.frame.x * cos(angle) + cone.frame.y * sin(angle)) * rMid,
            fit,
        ) != Containment.INSIDE
    }
}

private fun buildConvexClipSolid(planes: List<Face>, thickness: Double, box: Aabb, fit: Tolerance): Body? = outcomeOf {
    val margin = box.size.length + thickness * 2.0
    val lo = box.min - Vec3(margin, margin, margin)
    val hi = box.max + Vec3(margin, margin, margin)
    var polys = initialBoxPolys(lo, hi)
    val quarter = 0.25
    val eps = fit.linear * quarter
    for (pf in planes) {
        polys = clipPolysByPlane(polys, pf, thickness, eps)
        val minPolyFaces = 4
        if (polys.size < minPolyFaces) return@outcomeOf null
    }
    buildPolyhedronBody(polys, fit)
}.orNull()

private fun initialBoxPolys(lo: Vec3, hi: Vec3): List<Pair<List<Vec3>, Vec3>> = listOf(
    listOf(Vec3(lo.x, lo.y, lo.z), Vec3(lo.x, hi.y, lo.z), Vec3(hi.x, hi.y, lo.z), Vec3(hi.x, lo.y, lo.z)) to Vec3(0.0, 0.0, -1.0),
    listOf(Vec3(lo.x, lo.y, hi.z), Vec3(hi.x, lo.y, hi.z), Vec3(hi.x, hi.y, hi.z), Vec3(lo.x, hi.y, hi.z)) to Vec3(0.0, 0.0, 1.0),
    listOf(Vec3(lo.x, lo.y, lo.z), Vec3(hi.x, lo.y, lo.z), Vec3(hi.x, lo.y, hi.z), Vec3(lo.x, lo.y, hi.z)) to Vec3(0.0, -1.0, 0.0),
    listOf(Vec3(lo.x, hi.y, lo.z), Vec3(lo.x, hi.y, hi.z), Vec3(hi.x, hi.y, hi.z), Vec3(hi.x, hi.y, lo.z)) to Vec3(0.0, 1.0, 0.0),
    listOf(Vec3(lo.x, lo.y, lo.z), Vec3(lo.x, lo.y, hi.z), Vec3(lo.x, hi.y, hi.z), Vec3(lo.x, hi.y, lo.z)) to Vec3(-1.0, 0.0, 0.0),
    listOf(Vec3(hi.x, lo.y, lo.z), Vec3(hi.x, hi.y, lo.z), Vec3(hi.x, hi.y, hi.z), Vec3(hi.x, lo.y, hi.z)) to Vec3(1.0, 0.0, 0.0),
)

private fun clipPolysByPlane(
    polys: List<Pair<List<Vec3>, Vec3>>,
    planeFace: Face,
    thickness: Double,
    eps: Double,
): List<Pair<List<Vec3>, Vec3>> {
    val pl = planeFace.surface as Plane
    val outN = if (planeFace.forward) pl.frame.z else -pl.frame.z
    val cutOrigin = pl.frame.origin - outN * thickness
    val acc = PolyClipAccum()
    for (polyFace in polys) {
        val ds = polyFace.first.map { (it - cutOrigin) dot outN }
        when {
            ds.all { it <= eps } -> acc.out += polyFace
            ds.all { it >= -eps } -> Unit
            else -> clipSinglePoly(polyFace, ds, eps, acc)
        }
    }
    buildCapPoly(acc.capPts, outN, eps)?.let { acc.out += it to outN }
    return acc.out
}

private fun clipSinglePoly(polyFace: Pair<List<Vec3>, Vec3>, ds: List<Double>, eps: Double, acc: PolyClipAccum) {
    val (poly, normal) = polyFace
    val clipped = mutableListOf<Vec3>()
    val onCut = mutableListOf<Vec3>()
    for (i in poly.indices) {
        val j = (i + 1) % poly.size
        val a = poly[i]
        val b = poly[j]
        val da = ds[i]
        val db = ds[j]
        val aIn = da <= eps
        val bIn = db <= eps
        if (aIn) clipped += a
        if (abs(da) <= eps) onCut += a
        if (aIn != bIn) {
            val p = a + (b - a) * (da / (da - db))
            clipped += p
            onCut += p
        }
    }
    val clean = dedupPolygon(clipped, eps)
    val minVerts = 3
    if (clean.size >= minVerts) acc.out += clean to normal
    val uniqueCut = mutableListOf<Vec3>()
    for (p in onCut) {
        if (uniqueCut.none { it.distanceTo(p) <= eps }) uniqueCut += p
    }
    if (uniqueCut.size == 2) {
        for (p in uniqueCut) {
            if (acc.capPts.none { it.distanceTo(p) <= eps }) acc.capPts += p
        }
    }
}

private fun dedupPolygon(pts: List<Vec3>, eps: Double): List<Vec3> {
    val clean = mutableListOf<Vec3>()
    for (p in pts) {
        if (clean.isEmpty() || clean.last().distanceTo(p) > eps) clean += p
    }
    if (clean.size >= 2 && clean.first().distanceTo(clean.last()) <= eps) clean.removeAt(clean.lastIndex)
    return clean
}

private fun buildCapPoly(capPts: List<Vec3>, outN: Vec3, eps: Double): List<Vec3>? {
    val minVerts = 3
    if (capPts.size < minVerts) return null
    val center = capPts.fold(Vec3(0.0, 0.0, 0.0)) { acc, p -> acc + p } * (1.0 / capPts.size)
    val frame = Frame.fromZ(center, outN)
    val sorted = capPts.sortedBy { p ->
        val local = frame.toLocal(p)
        atan2(local.y, local.x)
    }
    return dedupPolygon(sorted, eps).takeIf { it.size >= minVerts }
}

private fun buildPolyhedronBody(polys: List<Pair<List<Vec3>, Vec3>>, fit: Tolerance): Body? {
    val verts = mutableListOf<Vertex>()
    fun vertexOf(p: Vec3): Vertex = verts.firstOrNull { it.position.distanceTo(p) <= fit.linear } ?: Vertex(p).also { verts += it }
    val edges = LinkedHashMap<Pair<Vertex, Vertex>, Edge>()
    fun edgeOf(a: Vertex, b: Vertex): Pair<Edge, Boolean> {
        edges[a to b]?.let { return it to true }
        edges[b to a]?.let { return it to false }
        val d = b.position - a.position
        val e = Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
        edges[a to b] = e
        return e to true
    }
    val minVerts = 3
    val faces = polys.mapIndexed { idx, (poly, outN) ->
        val vs = poly.map(::vertexOf).let { l -> l.filterIndexed { i, v -> v !== l[(i + l.size - 1) % l.size] } }
        if (vs.size < minVerts) return null
        val frame = Frame.fromZ(vs.first().position, outN)
        val area = vs.indices.sumOf { i ->
            val a = frame.toLocal(vs[i].position)
            val b = frame.toLocal(vs[(i + 1) % vs.size].position)
            a.x * b.y - a.y * b.x
        }
        val ordered = if (area >= 0.0) vs else vs.reversed()
        val coedges = ordered.indices.map { i ->
            val (e, fwd) = edgeOf(ordered[i], ordered[(i + 1) % ordered.size])
            Coedge(e, fwd)
        }
        Face(Plane(frame), true, listOf(Loop(coedges)), FaceName("gc.p$idx"))
    }
    return Body(faces).takeIf { it.usesOf.values.all { u -> u.size == 2 && u[0].second.forward != u[1].second.forward } }
}

private fun canJoinSmoothRegion(face: Face, thickness: Double, fit: Tolerance): Boolean {
    if (isNarrowConvex(face, thickness, fit)) return false
    return when (val s = face.surface) {
        is Plane -> true
        is BSplineSurface -> !s.foldsOffset(if (face.forward) -thickness else thickness)
        is Cylinder -> !face.forward || s.radius > thickness + fit.linear
        is Sphere -> !face.forward || s.radius > thickness + fit.linear
        is Torus -> !face.forward || (s.minor > thickness + fit.linear && s.major > s.minor + thickness + fit.linear)
        is Cone -> true
        else -> false
    }
}

private fun safeRegionBack(region: List<Face>, thickness: Double, fit: Tolerance): Double {
    val quarter = 0.25
    val minFactor = 4.0
    var back = thickness * quarter
    for (f in region) {
        when (val s = f.surface) {
            is Cylinder -> if (!f.forward) back = min(back, s.radius * quarter)
            is Sphere -> if (!f.forward) back = min(back, s.radius * quarter)
            is Torus -> if (!f.forward) back = min(back, s.minor * quarter)
            is BSplineSurface -> if (s.foldsOffset(if (f.forward) back else -back)) back = 0.0
            else -> Unit
        }
    }
    return if (back > fit.linear * minFactor) back else 0.0
}

private fun collectSmoothRegion(body: Body, seed: Face, allowed: Set<Face>): List<Face> {
    val angLimit = 0.01
    val visited = LinkedHashSet<Face>()
    val vertOwner = LinkedHashMap<Vertex, Face>()
    val queue = ArrayDeque<Face>()
    recordFaceVertices(seed, vertOwner)
    visited += seed
    queue += seed
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        if (cur.surface !is Plane) {
            enqueueSmoothNeighbors(body, cur, SmoothWalk(allowed, visited, vertOwner, queue, angLimit))
        }
    }
    return visited.toList()
}

private class SmoothWalk(
    val allowed: Set<Face>,
    val visited: MutableSet<Face>,
    val vertOwner: MutableMap<Vertex, Face>,
    val queue: ArrayDeque<Face>,
    val angLimit: Double,
)

private fun enqueueSmoothNeighbors(body: Body, cur: Face, walk: SmoothWalk) {
    for (e in cur.edges) {
        val joining = body.facesOn(e).filter { nbr ->
            nbr !== cur && nbr in walk.allowed && nbr !in walk.visited &&
                facesMeetSmoothly(cur, nbr, e, walk.angLimit) &&
                candidateSmoothWithVisited(body, nbr, walk.visited, walk.vertOwner, walk.angLimit)
        }
        for (nbr in joining) {
            walk.visited += nbr
            recordFaceVertices(nbr, walk.vertOwner)
            if (nbr.surface !is Plane) walk.queue += nbr
        }
    }
}

private fun recordFaceVertices(face: Face, vertOwner: MutableMap<Vertex, Face>) {
    for (e in face.edges) {
        if (e.startVertex !in vertOwner) vertOwner[e.startVertex] = face
        if (e.endVertex !in vertOwner) vertOwner[e.endVertex] = face
    }
}

private fun facesMeetSmoothly(a: Face, b: Face, edge: Edge, angLimit: Double): Boolean {
    val samples = 4
    return (0..samples).all { i ->
        val p = edge.curve.point(edge.start + (edge.end - edge.start) * i / samples)
        val na = a.normalAt(p)
        val nb = b.normalAt(p)
        (na dot nb) > 0.0 && (na - nb).length <= angLimit
    }
}

private fun candidateSmoothWithVisited(
    body: Body,
    cand: Face,
    visited: Set<Face>,
    vertOwner: Map<Vertex, Face>,
    angLimit: Double,
): Boolean = cand.edges.all { e ->
    body.facesOn(e).none { other -> other in visited && !facesMeetSmoothly(cand, other, e, angLimit) } &&
        edgeVerticesSmooth(cand, e, vertOwner, angLimit)
}

private fun edgeVerticesSmooth(cand: Face, edge: Edge, vertOwner: Map<Vertex, Face>, angLimit: Double): Boolean =
    listOf(edge.startVertex, edge.endVertex).all { v ->
        val owner = vertOwner[v]
        if (owner == null) {
            true
        } else {
            val n1 = cand.normalAt(v.position)
            val n2 = owner.normalAt(v.position)
            (n1 dot n2) > 0.0 && (n1 - n2).length <= angLimit
        }
    }

private class SmoothSlabBuilder(
    private val region: List<Face>,
    private val outDist: Double,
    private val inDist: Double,
    private val fit: Tolerance,
) {
    private val outer = region.associateWith { f -> offsetFaceSurface(f, outDist, fit) }
    private val inner = region.associateWith { f -> offsetFaceSurface(f, inDist, fit) }
    private val vTop = LinkedHashMap<Vertex, Vertex>()
    private val vBot = LinkedHashMap<Vertex, Vertex>()
    private val vNorm = LinkedHashMap<Vertex, Vec3>()
    private val eTop = LinkedHashMap<Edge, Edge>()
    private val eBot = LinkedHashMap<Edge, Edge>()
    private val eRise = LinkedHashMap<Vertex, Edge>()
    private val rimWallSurf = LinkedHashMap<Edge, Surface>()

    fun build(): Body? {
        if (outDist - inDist <= fit.linear) return null
        val uses = region.flatMap { f -> f.loops.flatMap { l -> l.coedges.map { f to it } } }
        val counts = uses.groupingBy { it.second.edge }.eachCount()
        for ((f, use) in uses) {
            if (use.edge !in eTop && !buildEdgePair(f, use.edge, counts.getValue(use.edge) == 1)) return null
        }
        val faces = mutableListOf<Face>()
        for ((idx, f) in region.withIndex()) {
            faces += Face(outer.getValue(f), f.forward, remapLoops(f, eTop, false), FaceName("sr.t$idx"))
            faces += Face(inner.getValue(f), !f.forward, remapLoops(f, eBot, true), FaceName("sr.b$idx"))
        }
        appendRimWalls(uses, counts, faces)
        return Body(faces).takeIf { it.usesOf.values.all { u -> u.size == 2 && u[0].second.forward != u[1].second.forward } }
    }

    private fun remapLoops(face: Face, edgeMap: Map<Edge, Edge>, reverse: Boolean): List<Loop> = face.loops.map { loop ->
        val remapped = Loop(loop.coedges.map { Coedge(edgeMap.getValue(it.edge), it.forward) })
        if (reverse) remapped.reversed() else remapped
    }

    private fun normAt(v: Vertex, f: Face): Vec3 = vNorm.getOrPut(v) { f.normalAt(v.position) }

    private fun topVertex(v: Vertex, f: Face): Vertex = vTop.getOrPut(v) {
        if (abs(outDist) <= fit.linear) Vertex(v.position) else Vertex(v.position + normAt(v, f) * outDist)
    }

    private fun botVertex(v: Vertex, f: Face): Vertex = vBot.getOrPut(v) {
        if (abs(inDist) <= fit.linear) Vertex(v.position) else Vertex(v.position + normAt(v, f) * inDist)
    }

    private fun riseEdge(v: Vertex, f: Face): Edge = eRise.getOrPut(v) {
        val a = topVertex(v, f)
        val b = botVertex(v, f)
        val d = b.position - a.position
        Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
    }

    private fun buildEdgePair(f: Face, e: Edge, isRim: Boolean): Boolean {
        val topVerts = topVertex(e.startVertex, f) to topVertex(e.endVertex, f)
        val botVerts = botVertex(e.startVertex, f) to botVertex(e.endVertex, f)
        val analyticSurf = if (isRim) sweptSideSurface(f, e, outDist, fit) else null
        val minParamSpan = 1e-12
        val pairSpline = isRim && analyticSurf == null && !e.isClosed
        if (pairSpline && abs(e.end - e.start) > minParamSpan && tryPairedRimSpline(f, e, topVerts, botVerts)) {
            return true
        }
        val cT = offsetEdgeCurve(f, e, outDist, outer.getValue(f), topVerts)
        val cB = cT?.let { offsetEdgeCurve(f, e, inDist, inner.getValue(f), botVerts) }
        return if (cT != null && cB != null) {
            eTop[e] = Edge(cT, e.start, e.end, topVerts.first, topVerts.second)
            eBot[e] = Edge(cB, e.start, e.end, botVerts.first, botVerts.second)
            if (analyticSurf != null) rimWallSurf[e] = analyticSurf
            true
        } else {
            false
        }
    }

    private fun tryPairedRimSpline(f: Face, e: Edge, topVerts: Pair<Vertex, Vertex>, botVerts: Pair<Vertex, Vertex>): Boolean {
        val lo = min(e.start, e.end)
        val hi = max(e.start, e.end)
        val pT = clampedOffsetCurveFn(f, e, outDist, topVerts)
        val pB = clampedOffsetCurveFn(f, e, inDist, botVerts)
        val stepScale = 1e-4
        val h = (hi - lo) * stepScale
        val dT = finiteDiff(pT, lo, hi, h)
        val dB = finiteDiff(pB, lo, hi, h)
        val pair = outcomeOf { hermitesThrough(listOf(pT to dT, pB to dB), lo, hi, fit.linear) }.orNull() ?: return false
        val (cT, cB) = pair
        eTop[e] = Edge(cT, e.start, e.end, topVerts.first, topVerts.second)
        eBot[e] = Edge(cB, e.start, e.end, botVerts.first, botVerts.second)
        val linearKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val degreeU = 3
        rimWallSurf[e] = BSplineSurface(degreeU, 1, cT.knots, linearKnots, cT.points.zip(cB.points) { p, q -> listOf(p, q) })
        return true
    }

    private fun offsetEdgeCurve(f: Face, e: Edge, dist: Double, targetSurface: Surface, verts: Pair<Vertex, Vertex>): Curve? {
        directOffsetCurve(f, e, dist, verts, fit)?.let { return it }
        val lo = min(e.start, e.end)
        val hi = max(e.start, e.end)
        val minParamSpan = 1e-12
        if (hi - lo > minParamSpan) {
            val pFn = clampedOffsetCurveFn(f, e, dist, verts)
            val stepScale = 1e-4
            val dFn = finiteDiff(pFn, lo, hi, (hi - lo) * stepScale)
            outcomeOf { hermiteThrough(pFn, dFn, lo, hi, fit.linear) }.orNull()?.let { return it }
        }
        return if (targetSurface !is OffsetSurface) ContactCurve(e.curve, targetSurface) else null
    }

    private fun appendRimWalls(uses: List<Pair<Face, Coedge>>, counts: Map<Edge, Int>, faces: MutableList<Face>) {
        var idx = 0
        val half = 0.5
        for ((f, use) in uses) {
            if (counts.getValue(use.edge) == 1) {
                val e = use.edge
                val te = eTop.getValue(e)
                val be = eBot.getValue(e)
                val surf: Surface = rimWallSurf[e] ?: Ruled(te.curve, be.curve, min(e.start, e.end)..max(e.start, e.end))
                val loops = if (e.isClosed) {
                    listOf(Loop(listOf(Coedge(te, !use.forward))), Loop(listOf(Coedge(be, use.forward))))
                } else {
                    listOf(
                        Loop(
                            listOf(
                                Coedge(te, !use.forward),
                                Coedge(riseEdge(use.startVertex, f), true),
                                Coedge(be, use.forward),
                                Coedge(riseEdge(use.endVertex, f), false),
                            ),
                        ),
                    )
                }
                val t = (e.start + e.end) * half
                val p = te.curve.point(t)
                val out = (te.curve.derivative(t) * (if (use.forward) 1.0 else -1.0)) cross f.normalAt(e.curve.point(t))
                faces += Face(surf, (surf.normal(surf.parameters(p)) dot out) > 0.0, loops, FaceName("sr.s${idx++}"))
            }
        }
    }
}

private fun buildSmoothRegionSlab(region: List<Face>, outDist: Double, inDist: Double, fit: Tolerance): Body? =
    outcomeOf { SmoothSlabBuilder(region, outDist, inDist, fit).build() }.orNull()

private fun offsetFaceSurface(face: Face, dist: Double, fit: Tolerance): Surface =
    if (abs(dist) <= fit.linear) face.surface else face.surface.offset(dist * (if (face.forward) 1.0 else -1.0))

private fun finiteDiff(fn: (Double) -> Vec3, lo: Double, hi: Double, h: Double): (Double) -> Vec3 = { t ->
    val a = max(lo, t - h)
    val b = min(hi, t + h)
    (fn(b) - fn(a)) / (b - a)
}

private fun clampedOffsetCurveFn(face: Face, edge: Edge, dist: Double, verts: Pair<Vertex, Vertex>): (Double) -> Vec3 {
    val lo = min(edge.start, edge.end)
    val hi = max(edge.start, edge.end)
    val span = hi - lo
    val vLo = if (edge.start <= edge.end) verts.first.position else verts.second.position
    val vHi = if (edge.start <= edge.end) verts.second.position else verts.first.position
    val raw: (Double) -> Vec3 = if (dist == 0.0) {
        { t -> edge.curve.point(t) }
    } else {
        { t -> edge.curve.point(t).let { it + face.normalAt(it) * dist } }
    }
    val errLo = vLo - raw(lo)
    val errHi = vHi - raw(hi)
    return { t ->
        val s = (t - lo) / span
        raw(t) + errLo * (1.0 - s) + errHi * s
    }
}

private fun directOffsetCurve(face: Face, edge: Edge, dist: Double, verts: Pair<Vertex, Vertex>, fit: Tolerance): Curve? {
    if (abs(dist) <= fit.linear) return edge.curve
    val steps = 8
    val ts = List(steps + 1) { edge.start + (edge.end - edge.start) * it / steps }
    val raw: (Double) -> Vec3 = { t -> edge.curve.point(t).let { it + face.normalAt(it) * dist } }
    val moved = when (val c = edge.curve) {
        is Line -> Line(c.origin + face.normalAt(c.point(edge.start)) * dist, c.direction)
        is Circle -> {
            val n = face.normalAt(c.point(edge.start))
            val radial = (c.point(edge.start) - c.frame.origin).normalized()
            val axial = c.frame.z * (n dot c.frame.z)
            val r = c.radius + (n dot radial) * dist
            if (r > fit.linear) Circle(c.frame.copy(origin = c.frame.origin + axial * dist), r) else null
        }
        else -> null
    }
    val marginFactor = 4.0
    return moved?.takeIf { m ->
        m.point(edge.start).distanceTo(verts.first.position) <= fit.linear &&
            m.point(edge.end).distanceTo(verts.second.position) <= fit.linear &&
            ts.all { t -> m.point(t).distanceTo(raw(t)) <= fit.linear * marginFactor }
    }
}

private fun sweptSideSurface(face: Face, edge: Edge, topOffset: Double, fit: Tolerance): Surface? {
    val steps = 8
    val ts = List(steps + 1) { edge.start + (edge.end - edge.start) * it / steps }
    return when (val curve = edge.curve) {
        is Line -> {
            val start = curve.point(edge.start)
            val n = face.normalAt(start)
            if (ts.all { t -> (face.normalAt(curve.point(t)) cross n).length <= fit.angular }) {
                Plane(Frame(start + n * topOffset, curve.direction.normalized(), n))
            } else {
                null
            }
        }
        is Circle -> sweptCircleSideSurface(face, curve, ts, topOffset, fit)
        else -> null
    }
}

private fun sweptCircleSideSurface(face: Face, curve: Circle, ts: List<Double>, topOffset: Double, fit: Tolerance): Surface? {
    val start = curve.point(ts.first())
    val normal = face.normalAt(start)
    val axis = curve.frame.z
    val radial = (start - curve.frame.origin).normalized()
    val across = normal dot radial
    val up = normal dot axis
    val steady = ts.all { t ->
        val p = curve.point(t)
        val m = face.normalAt(p)
        val r = (p - curve.frame.origin).normalized()
        abs((m dot r) - across) <= fit.angular && abs((m dot axis) - up) <= fit.angular
    }
    val rTop = curve.radius + across * topOffset
    val cTop = curve.frame.copy(origin = curve.frame.origin + axis * (up * topOffset))
    return when {
        !steady || rTop <= fit.linear -> null
        abs(up) <= fit.angular -> Plane(Frame(cTop.origin, cTop.x, cTop.y))
        abs(across) <= fit.angular -> Cylinder(cTop, rTop)
        else -> Cone(cTop, rTop, across / up)
    }
}

/** Builds an exact degree-(3,1) BSpline side-walled slab for a seamed BSpline face whose rim edges are closed loops. */
private fun buildSeamedClosedBsplineSlab(face: Face, outDist: Double, inDist: Double, fit: Tolerance): Body? = outcomeOf {
    val surf = face.surface as? BSplineSurface ?: return@outcomeOf null
    if (outDist - inDist <= fit.linear) return@outcomeOf null
    val uses = face.loops.flatMap { it.coedges }
    val counts = uses.groupingBy { it.edge }.eachCount()
    val nonSeam = uses.filter { counts.getValue(it.edge) == 1 }
    if (nonSeam.isEmpty() || !nonSeam.all { it.edge.isClosed }) return@outcomeOf null
    val offsets = SeamedOffsets(
        outDist = outDist,
        inDist = inDist,
        outAdv = if (face.forward) outDist else -outDist,
        inAdv = if (face.forward) inDist else -inDist,
    )
    val outerSurf: Surface = if (abs(offsets.outAdv) <= fit.linear) surf else OffsetSurface(surf, offsets.outAdv)
    val innerSurf: Surface = if (abs(offsets.inAdv) <= fit.linear) surf else OffsetSurface(surf, offsets.inAdv)
    val panels = mutableListOf<Face>()
    val outerLoops = mutableListOf<Loop>()
    val innerLoops = mutableListOf<Loop>()
    for (use in nonSeam) {
        val rimLoops = buildSeamedRimPanels(face, use, offsets, panels, fit) ?: return@outcomeOf null
        outerLoops += rimLoops.first
        innerLoops += rimLoops.second
    }
    val topFace = Face(outerSurf, face.forward, outerLoops, FaceName("sc.t"))
    val botFace = Face(innerSurf, !face.forward, innerLoops.map { it.reversed() }, FaceName("sc.b"))
    Body(listOf(topFace, botFace) + panels)
        .takeIf { it.usesOf.values.all { u -> u.size == 2 && u[0].second.forward != u[1].second.forward } }
}.orNull()

private fun buildSeamedRimPanels(
    face: Face,
    use: Coedge,
    offsets: SeamedOffsets,
    panels: MutableList<Face>,
    fit: Tolerance,
): Pair<Loop, Loop>? {
    val e = use.edge
    val lo = min(e.start, e.end)
    val hi = max(e.start, e.end)
    val minParamSpan = 1e-12
    if (hi - lo <= minParamSpan) return null
    val items = buildSeamedRimHalves(face, use, lo to hi, offsets, fit) ?: return null
    val origInc = (e.start <= e.end) == use.forward
    return assembleRimLoopPanels(items, origInc, panels, fit)
}

private fun buildSeamedRimHalves(
    face: Face,
    use: Coedge,
    bounds: Pair<Double, Double>,
    offsets: SeamedOffsets,
    fit: Tolerance,
): List<RimHalf>? {
    val surf = face.surface as BSplineSurface
    val e = use.edge
    val (lo, hi) = bounds
    val half = 0.5
    val mid = (lo + hi) * half
    val uv0 = clampBsplineUv(surf, surf.parameters(e.curve.point(lo)))
    val uvM = clampBsplineUv(surf, surf.parameters(e.curve.point(mid)))
    val v0O = Vertex(surf.point(uv0) + surf.normal(uv0) * offsets.outAdv)
    val vMO = Vertex(surf.point(uvM) + surf.normal(uvM) * offsets.outAdv)
    val v0I = Vertex(surf.point(uv0) + surf.normal(uv0) * offsets.inAdv)
    val vMI = Vertex(surf.point(uvM) + surf.normal(uvM) * offsets.inAdv)
    val r0 = riserLineEdge(v0O, v0I, fit) ?: return null
    val rM = riserLineEdge(vMO, vMI, fit) ?: return null
    val halfA = buildSeamedHalfEdges(face, e, RimSpan(lo, mid, v0O to vMO, v0I to vMI), offsets, fit)
    val halfB = halfA?.let { buildSeamedHalfEdges(face, e, RimSpan(mid, hi, vMO to v0O, vMI to v0I), offsets, fit) }
    val origInc = (e.start <= e.end) == use.forward
    return if (halfA != null && halfB != null) {
        val first = RimHalf(halfA.first, halfA.second, r0, rM)
        val second = RimHalf(halfB.first, halfB.second, rM, r0)
        if (origInc) listOf(first, second) else listOf(second, first)
    } else {
        null
    }
}

private fun clampBsplineUv(surf: BSplineSurface, uv: Vec2): Vec2 = Vec2(
    uv.x.coerceIn(surf.spanU.start, surf.spanU.endInclusive),
    uv.y.coerceIn(surf.spanV.start, surf.spanV.endInclusive),
)

private fun riserLineEdge(a: Vertex, b: Vertex, fit: Tolerance): Edge? {
    val d = b.position - a.position
    return if (d.length <= fit.linear) null else Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
}

private fun buildSeamedHalfEdges(face: Face, edge: Edge, rim: RimSpan, offsets: SeamedOffsets, fit: Tolerance): Pair<Edge, Edge>? {
    val span = rim.hi - rim.lo
    val minParamSpan = 1e-12
    if (span <= minParamSpan) return null
    val rawO: (Double) -> Vec3 = { t -> edge.curve.point(t).let { it + face.normalAt(it) * offsets.outDist } }
    val rawI: (Double) -> Vec3 = { t -> edge.curve.point(t).let { it + face.normalAt(it) * offsets.inDist } }
    val eOA = rim.outer.first.position - rawO(rim.lo)
    val eOB = rim.outer.second.position - rawO(rim.hi)
    val eIA = rim.inner.first.position - rawI(rim.lo)
    val eIB = rim.inner.second.position - rawI(rim.hi)
    val pO: (Double) -> Vec3 = { t ->
        val s = (t - rim.lo) / span
        rawO(t) + eOA * (1.0 - s) + eOB * s
    }
    val pI: (Double) -> Vec3 = { t ->
        val s = (t - rim.lo) / span
        rawI(t) + eIA * (1.0 - s) + eIB * s
    }
    val stepScale = 1e-4
    val h = span * stepScale
    val dO = finiteDiff(pO, rim.lo, rim.hi, h)
    val dI = finiteDiff(pI, rim.lo, rim.hi, h)
    val (cO, cI) = hermitesThrough(listOf(pO to dO, pI to dI), rim.lo, rim.hi, fit.linear)
    return Edge(cO, rim.lo, rim.hi, rim.outer.first, rim.outer.second) to
        Edge(cI, rim.lo, rim.hi, rim.inner.first, rim.inner.second)
}

private fun assembleRimLoopPanels(items: List<RimHalf>, origInc: Boolean, panels: MutableList<Face>, fit: Tolerance): Pair<Loop, Loop>? {
    val oCos = mutableListOf<Coedge>()
    val iCos = mutableListOf<Coedge>()
    val half = 0.5
    val degreeU = 3
    val linearKnots = listOf(0.0, 0.0, 1.0, 1.0)
    for (item in items) {
        val cO = item.outer.curve as BSplineCurve
        val cI = item.inner.curve as BSplineCurve
        val panelSurf = BSplineSurface(degreeU, 1, cO.knots, linearKnots, cO.points.zip(cI.points) { p, q -> listOf(p, q) })
        val midU = (item.outer.start + item.outer.end) * half
        val tangent = cO.derivative(midU) * (if (origInc) 1.0 else -1.0)
        val delta = cI.point(midU) - cO.point(midU)
        if (tangent.length <= fit.linear || delta.length <= fit.linear) return null
        // delta points from outer to inner (-face.normal), so delta cross tangent points outward from the slab.
        val fwd = (panelSurf.normal(Vec2(midU, half)) dot (delta cross tangent)) > 0.0
        val loop = if (origInc) {
            Loop(listOf(Coedge(item.outer, false), Coedge(item.startRiser, true), Coedge(item.inner, true), Coedge(item.endRiser, false)))
        } else {
            Loop(listOf(Coedge(item.outer, true), Coedge(item.endRiser, true), Coedge(item.inner, false), Coedge(item.startRiser, false)))
        }
        panels += Face(panelSurf, fwd, listOf(loop), FaceName("sc.s${panels.size}"))
        oCos += Coedge(item.outer, origInc)
        iCos += Coedge(item.inner, origInc)
    }
    return Loop(oCos) to Loop(iCos)
}

private fun coupledExcessDistance(u: Double, v: Double, coupling: Double): Double = if (u > coupling * v && v > coupling * u) {
    sqrt((u * u + v * v - 2.0 * coupling * u * v) / (1.0 - coupling * coupling))
} else {
    max(u, v)
}

private fun cleanProfileLoop(loop: Loop, frame: Frame, fit: Tolerance): ProfileLoop? {
    fun flat(p: Vec3) = frame.toLocal(p).let { Vec2(it.x, it.y) }
    val circle = loop.coedges.singleOrNull()?.takeIf { it.edge.isClosed }?.let { it to (it.edge.curve as? Circle) }
    if (circle != null) {
        val (use, curve) = circle
        if (curve != null) {
            val ccw = (curve.frame.z dot frame.z > 0.0) == use.forward
            return ProfileLoop.Round(flat(curve.frame.origin), curve.radius, ccw)
        }
    }
    var cur = flat(loop.coedges.first().startVertex.position)
    val startPt = cur
    val segs = mutableListOf<Segment>()
    for (use in loop.coedges) {
        val endPt = flat(use.endVertex.position)
        val seg = cleanSegment(use, cur, endPt, frame, fit)
        if (seg != null) {
            segs += seg
            cur = endPt
        }
    }
    return if (segs.isEmpty()) null else ProfileLoop.Path(startPt, segs)
}

private fun cleanSegment(use: Coedge, cur: Vec2, endPt: Vec2, frame: Frame, fit: Tolerance): Segment? {
    if (cur.distanceTo(endPt) <= fit.linear) return null
    val half = 0.5
    return when (val curve = use.edge.curve) {
        is Line -> Segment.LineTo(endPt)
        is Circle -> {
            val rawC = frame.toLocal(curve.frame.origin).let { Vec2(it.x, it.y) }
            val ccw = (curve.frame.z dot frame.z > 0.0) == use.forward
            val centre = if (abs(cur.distanceTo(rawC) - endPt.distanceTo(rawC)) > fit.linear * half) {
                val mid = (cur + endPt) * half
                val d = endPt - cur
                val len = hypot(d.x, d.y)
                val chord = Vec2(d.x / len, d.y / len)
                rawC - chord * ((rawC - mid) dot chord)
            } else {
                rawC
            }
            Segment.ArcTo(endPt, centre, ccw)
        }
        else -> {
            val edge = use.edge
            val spline = edge.curve.asSpline(edge.start, edge.end, fit.linear).let { if (use.forward) it else it.reversed() }
            Segment.CurveTo(endPt, spline.copy(points = spline.points.map { frame.toLocal(it).copy(z = 0.0) }))
        }
    }
}

private fun profileLoopArea(loop: ProfileLoop): Double = when (loop) {
    is ProfileLoop.Path -> loop.signedArea()
    is ProfileLoop.Round -> loop.radius * loop.radius * PI
}

private fun spherePoint(r: Double, lat: Double, fit: Tolerance): Vec2 {
    val x = r * cos(lat)
    return if (x <= fit.linear) Vec2(0.0, if (lat >= 0.0) r else -r) else Vec2(x, r * sin(lat))
}

private fun safeBounds(body: Body): Aabb? = try {
    outcomeOf { body.bounds }.orNull()
} catch (dropped: DroppedException) {
    throw dropped
} catch (_: RuntimeException) {
    null
}

private fun safeSubtract(a: Body, b: Body, fit: Tolerance): Body? = try {
    Booleans.subtract(a, b, fit).orNull()
} catch (dropped: DroppedException) {
    throw dropped
} catch (_: RuntimeException) {
    null
}

private fun safeUnion(a: Body, b: Body, fit: Tolerance): Body? = try {
    Booleans.union(a, b, fit).orNull()
} catch (dropped: DroppedException) {
    throw dropped
} catch (_: RuntimeException) {
    null
}

private fun safeIntersect(a: Body, b: Body, fit: Tolerance): Body? = try {
    Booleans.intersect(a, b, fit).orNull()
} catch (dropped: DroppedException) {
    throw dropped
} catch (_: RuntimeException) {
    null
}

private fun subtractIfTouching(hollow: Body, tool: Body, fit: Tolerance): Body? {
    val hb = safeBounds(hollow) ?: return null
    val tb = safeBounds(tool) ?: return null
    return if (!hb.overlaps(tb)) hollow else safeSubtract(hollow, tool, fit)
}

private fun samePlaneSide(a: Face, b: Face, fit: Tolerance): Boolean {
    val pa = a.surface as Plane
    val pb = b.surface as Plane
    val na = if (a.forward) pa.frame.z else -pa.frame.z
    val nb = if (b.forward) pb.frame.z else -pb.frame.z
    return (na dot nb) > 0.0 && pa.coincidesWith(pb, fit, pb.frame.origin)
}

private fun isGlobalBoundingPlane(body: Body, face: Face, fit: Tolerance): Boolean {
    val plane = face.surface as? Plane ?: return false
    val sign = if (face.forward) 1.0 else -1.0
    return body.vertices.all { v -> plane.signedDistance(v.position) * sign <= fit.linear }
}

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

private fun inwardHalfSpace(face: Face, thickness: Double, box: Aabb, fit: Tolerance): Body? {
    val plane = face.surface as Plane
    val outward = if (face.forward) plane.frame.z else -plane.frame.z
    val inward = -outward
    val origin = plane.frame.origin + inward * thickness
    val frame = Frame.fromZ(origin, inward, plane.frame.x)
    val margin = box.size.length + thickness
    val corners = boxCorners(box).map(frame::toLocal)
    val low = Vec2(corners.minOf { it.x } - margin, corners.minOf { it.y } - margin)
    val high = Vec2(corners.maxOf { it.x } + margin, corners.maxOf { it.y } + margin)
    val depth = (corners.maxOf { it.z } + margin).coerceAtLeast(margin)
    return Solids.extrude(Profile.rectangle(high.x - low.x, high.y - low.y, low), frame, depth, "shell.clip", fit).orNull()
}

private fun isGlobalBoundingCylinder(body: Body, face: Face, thickness: Double, fit: Tolerance): Boolean {
    val cyl = face.surface as? Cylinder ?: return false
    if (!face.forward || cyl.radius <= thickness + fit.linear) return false
    return body.vertices.all { v -> cyl.signedDistance(v.position) <= fit.linear }
}

private fun inwardCylinder(face: Face, thickness: Double, box: Aabb, fit: Tolerance): Body? {
    val cyl = face.surface as Cylinder
    val r = cyl.radius - thickness
    if (r <= fit.linear) return null
    val axis = cyl.frame.z
    val origin = cyl.frame.origin
    val corners = boxCorners(box)
    val margin = box.size.length + thickness
    val zMin = corners.minOf { (it - origin) dot axis } - margin
    val zMax = corners.maxOf { (it - origin) dot axis } + margin
    val frame = Frame(origin + axis * zMin, cyl.frame.x, cyl.frame.y)
    return Solids.extrude(Profile.circle(r), frame, zMax - zMin, "shell.cyl", fit).orNull()
}

private fun isAlreadyClearOfHollow(face: Face, box: Aabb, thickness: Double, fit: Tolerance): Boolean {
    val corners = boxCorners(box)
    val deep = -(thickness + fit.linear)
    return when (val s = face.surface) {
        is Plane -> {
            val sign = if (face.forward) 1.0 else -1.0
            corners.all { s.signedDistance(it) * sign <= deep } || corners.all { s.signedDistance(it) * sign >= fit.linear }
        }
        is Cylinder -> face.forward && corners.all { s.signedDistance(it) <= deep }
        is Cone -> face.forward && corners.all { s.signedDistance(it) <= deep }
        is Sphere -> face.forward && corners.all { s.signedDistance(it) <= deep }
        else -> false
    }
}

private fun isNarrowConvex(face: Face, thickness: Double, fit: Tolerance): Boolean {
    if (!face.forward) return false
    return when (val s = face.surface) {
        is Cylinder -> s.radius - thickness <= fit.linear
        is Sphere -> s.radius - thickness <= fit.linear
        is Torus -> s.minor - thickness <= fit.linear
        is Cone -> {
            val axis = s.frame.z
            val origin = s.frame.origin
            val zs = face.edges.flatMap { listOf((it.startVertex.position - origin) dot axis, (it.midpoint - origin) dot axis) }
            val rMax = zs.maxOfOrNull { s.radius + s.slope * it } ?: return false
            rMax - thickness * hypot(1.0, s.slope) <= fit.linear
        }
        else -> false
    }
}

private fun canonicalAxis(a: Vec3): Vec3 {
    val eps = 1e-4
    val flip = when {
        abs(a.x) > eps -> a.x < 0.0
        abs(a.y) > eps -> a.y < 0.0
        else -> a.z < 0.0
    }
    return if (flip) -a else a
}

private fun quantize(v: Double): Long {
    val scale = 1e3
    return round(v * scale).toLong()
}

private fun cylKey(cyl: Cylinder, forward: Boolean): String {
    val a = canonicalAxis(cyl.frame.z)
    val p = cyl.frame.origin - a * (cyl.frame.origin dot a)
    return "${quantize(a.x)}:${quantize(a.y)}:${quantize(a.z)}:${quantize(p.x)}:${quantize(p.y)}:${quantize(p.z)}:" +
        "${quantize(cyl.radius)}:$forward"
}

private fun coneKey(cone: Cone, forward: Boolean): String {
    val a = canonicalAxis(cone.frame.z)
    val p = cone.frame.origin - a * (cone.frame.origin dot a)
    val effSlope = if ((a dot cone.frame.z) < 0.0) -cone.slope else cone.slope
    val rAtP = cone.radius + cone.slope * ((p - cone.frame.origin) dot cone.frame.z)
    return "${quantize(a.x)}:${quantize(a.y)}:${quantize(a.z)}:${quantize(p.x)}:${quantize(p.y)}:${quantize(p.z)}:" +
        "${quantize(rAtP)}:${quantize(effSlope)}:$forward"
}

private fun torusKey(torus: Torus, forward: Boolean): String {
    val a = canonicalAxis(torus.frame.z)
    val o = torus.frame.origin
    return "${quantize(a.x)}:${quantize(a.y)}:${quantize(a.z)}:${quantize(o.x)}:${quantize(o.y)}:${quantize(o.z)}:" +
        "${quantize(torus.major)}:${quantize(torus.minor)}:$forward"
}

private fun axialCluster(group: List<Face>, seed: Face, frame: Frame, fit: Tolerance): List<Face> {
    if (group.size < 2) return group
    val ranges = group.map { f ->
        val zs = f.edges.flatMap { e ->
            listOf(e.startVertex.position, e.midpoint, e.endVertex.position).map { (it - frame.origin) dot frame.z }
        }
        Triple(f, zs.minOrNull() ?: 0.0, zs.maxOrNull() ?: 0.0)
    }.sortedBy { it.second }
    val clusters = mutableListOf<MutableList<Face>>()
    var maxZ = Double.NEGATIVE_INFINITY
    for ((f, lo, hi) in ranges) {
        if (clusters.isEmpty() || lo > maxZ + fit.linear) {
            clusters += mutableListOf(f)
            maxZ = hi
        } else {
            clusters.last() += f
            maxZ = max(maxZ, hi)
        }
    }
    return clusters.firstOrNull { seed in it } ?: listOf(seed)
}

private fun connectedCluster(group: List<Face>, seed: Face): List<Face> {
    if (group.size < 2) return group
    val byEdge = LinkedHashMap<Edge, MutableList<Face>>()
    for (f in group) {
        for (e in f.edges) byEdge.getOrPut(e) { mutableListOf() } += f
    }
    val visited = LinkedHashSet<Face>()
    val queue = ArrayDeque<Face>()
    visited += seed
    queue += seed
    while (queue.isNotEmpty()) {
        val cur = queue.removeFirst()
        cur.edges.flatMap { byEdge[it].orEmpty() }.filter(visited::add).forEach(queue::addLast)
    }
    return visited.toList()
}

private fun edgeSamples(faces: List<Face>): List<Vec3> {
    val steps = 16
    return faces.flatMap { f ->
        f.edges.flatMap { e -> (0..steps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / steps) } }
    }
}

private fun hasCoaxialCircle(edges: List<Edge>, axis: Vec3, fit: Tolerance): Boolean = edges.any {
    it.isClosed && (it.curve as? Circle)?.let { c -> (c.frame.z cross axis).length <= fit.angular } == true
}

private fun arcMinX(major: Double, r: Double, a0: Double, sweep: Double): Double {
    val distToPi = ((PI - a0) % TWO_PI + TWO_PI) % TWO_PI
    return if (distToPi <= sweep) major - r else min(major + r * cos(a0), major + r * cos(a0 + sweep))
}

private fun wedgeArcProfile(center: Vec2, rOut: Double, a0: Double, sweep: Double): Profile {
    val half = 0.5
    val aMid = a0 + sweep * half
    val a1 = a0 + sweep
    val pOut0 = Vec2(center.x + rOut * cos(a0), center.y + rOut * sin(a0))
    val pOutM = Vec2(center.x + rOut * cos(aMid), center.y + rOut * sin(aMid))
    val pOut1 = Vec2(center.x + rOut * cos(a1), center.y + rOut * sin(a1))
    return Profile(
        ProfileLoop.Path(
            center,
            listOf(
                Segment.LineTo(pOut0),
                Segment.ArcTo(pOutM, center, true),
                Segment.ArcTo(pOut1, center, true),
                Segment.LineTo(center),
            ),
        ),
    )
}

private fun annularArcProfile(center: Vec2, rIn: Double, rOut: Double, a0: Double, sweep: Double): Profile {
    val half = 0.5
    val aMid = a0 + sweep * half
    val a1 = a0 + sweep
    fun pt(r: Double, a: Double) = Vec2(center.x + r * cos(a), center.y + r * sin(a))
    val pIn0 = pt(rIn, a0)
    val pOut0 = pt(rOut, a0)
    val pOutM = pt(rOut, aMid)
    val pOut1 = pt(rOut, a1)
    val pIn1 = pt(rIn, a1)
    val pInM = pt(rIn, aMid)
    return Profile(
        ProfileLoop.Path(
            pIn0,
            listOf(
                Segment.LineTo(pOut0),
                Segment.ArcTo(pOutM, center, true),
                Segment.ArcTo(pOut1, center, true),
                Segment.LineTo(pIn1),
                Segment.ArcTo(pInM, center, false),
                Segment.ArcTo(pIn0, center, false),
            ),
        ),
    )
}

private fun circularSpan(sortedAngles: List<Double>): AngleSpan {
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
    return AngleSpan(gapEnd, TWO_PI - maxGap)
}

private fun angularSpan(points: List<Vec3>, frame: Frame, fit: Tolerance): AngleSpan? {
    val angles = points.mapNotNull { p ->
        val v = p - frame.origin
        val x = v dot frame.x
        val y = v dot frame.y
        if (x * x + y * y <= fit.linear * fit.linear) null else atan2(y, x).let { if (it < 0.0) it + TWO_PI else it }
    }.sorted()
    return if (angles.size < 2) null else circularSpan(angles)
}
