package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.CompoundTool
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
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.bsplineBasisRow
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.grevilleAbscissae
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.solveCollocation
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.anyWhere
import dittocad.kernel.math.least
import dittocad.kernel.math.most
import dittocad.kernel.remembered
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
import dittocad.kernel.topology.anyFaceHoldingWhere
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.anyFaceWhere
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.spanAlong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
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
    /** The walls already cut, [handled], and which faces run smoothly into one of them. */
    internal class HandledWalls(private val handled: Set<Face>, private val fit: Tolerance, private val onEdge: (Edge) -> List<Face>) {
        val none: Boolean get() = handled.isEmpty()

        fun touches(face: Face): Boolean {
            val flat = face.surface is Plane
            if (!flat && face.surface !is Cylinder) return false
            return face.edges.any { edge ->
                onEdge(edge).any { other ->
                    other !== face && other in handled &&
                        (if (flat) other.surface is Cylinder else other.surface is Plane) &&
                        smoothAlong(edge, face, other, fit)
                }
            }
        }
    }

    // A tangent seam can force every unrelated wall in a compound to be cut again.
    internal fun cutApart(
        start: Body,
        items: List<Pair<List<Face>, Body>>,
        handled: HandledWalls,
        cut: (Body, List<Pair<List<Face>, Body>>) -> Body,
    ): Body {
        if (items.size < 2 || handled.none) return cut(start, items)
        val (joined, free) = items.partition { (faces, _) -> faces.any(handled::touches) }
        return if (joined.isEmpty() || free.isEmpty()) cut(start, items) else cut(cut(start, free), joined)
    }

    internal fun cutWallBatch(
        start: Body,
        items: List<Pair<List<Face>, Body>>,
        fits: BatchFits,
        joined: (Body) -> Body,
        single: (Body, Pair<List<Face>, Body>) -> Body,
    ): Body {
        if (items.isEmpty() || start.isEmpty) return start
        if (items.size > 1) {
            fits.cut(start, items) { fit -> cutBands(start, items, fit) }?.let { return joined(it) }
        }
        return items.fold(start) { core, item -> if (core.isEmpty) core else single(core, item) }
    }

    private fun cutBands(start: Body, items: List<Pair<List<Face>, Body>>, fit: Tolerance): Body? {
        val narrow = fit.forCavity()
        if (narrow === fit) return subtractIfTouching(start, CompoundTool(items.map { it.second }), fit)
        val bands = CavityBands(start, fit)
        val (seams, rest) = items.partition { (faces, wall) -> faces.any { it.surface is Cone } && bands.needsSourceFit(wall) }
        val core = if (seams.isEmpty()) start else subtractIfTouching(start, CompoundTool(seams.map { it.second }), fit)
        return when {
            core == null || core.isEmpty || rest.isEmpty() -> core
            else -> subtractIfTouching(core, CompoundTool(rest.map { it.second }), narrow)
        }
    }

    internal fun junctionBox(box: Aabb, sides: List<Pair<Vec3, Vec3>>, fit: Tolerance): Body? {
        val clipped = sides.fold(initialBoxPolys(box.min, box.max)) { polys, (point, normal) ->
            clipPolysByHalfSpace(polys, point, normal, fit.linear)
        }
        return clipped.takeIf { it.isNotEmpty() }?.let { buildPolyhedronBody(it, fit) }
    }

    fun shoulderWall(face: Face, floor: Face, thickness: Double, fit: Tolerance): Body? {
        val wall = AnalyticWalls(thickness, fit).wallSolid(face, floor = floor)
        return wall?.abovePlane(floor, thickness, fit)
    }

    fun hollow(body: Body, thickness: Double, open: Set<FaceName>, name: String, asked: Tolerance): Body? = withShellScope {
        try {
            outcomeOf { hollowBody(body, thickness, open, name, asked) }.orNull()
        } catch (dropped: DroppedException) {
            throw dropped
        } catch (_: RuntimeException) {
            null
        }
    }

    fun outward(body: Body, thickness: Double, open: Set<FaceName>, name: String, asked: Tolerance): Body? = withShellScope {
        val fit = workTolerance(body, asked)
        if (thickness <= fit.linear) return@withShellScope null
        val looseScale = 0.05
        val looseFit = body.fit.takeIf { it > fit.linear && it <= thickness * looseScale }?.let { fit.copy(linear = it) }
        runOutward(body, thickness, open, name, fit)
            ?: looseFit?.let { lf ->
                runOutward(body, thickness, open, name, lf)?.takeIf { BodyCheck.wholeSince(it, listOf(body), fit) }
            }
    }

    private fun runOutward(body: Body, thickness: Double, open: Set<FaceName>, name: String, fit: Tolerance): Body? = try {
        val session = OutwardSession(body, thickness, open, name, fit)
        val made = outcomeOf { session.build() }.orNull()
        if (made == null && session.joinedBevel) {
            outcomeOf { OutwardSession(body, thickness, open, name, fit, join = false).build() }.orNull()
        } else {
            made
        }
    } catch (dropped: DroppedException) {
        throw dropped
    } catch (_: RuntimeException) {
        null
    }

    fun openClosedOutside(bodies: Pair<Body, Body>, thickness: Double, open: Set<FaceName>, name: String, asked: Tolerance): Body? =
        withShellScope {
            val (body, outside) = bodies
            val fit = workTolerance(body, asked)
            if (thickness <= fit.linear || open.isEmpty()) return@withShellScope null
            try {
                outcomeOf { OutwardSession(body, thickness, open, name, fit).openExternalOutside(outside) }.orNull()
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
        if (body.anyFaceMeeting(part.bounds, fit.linear) { it !in faces }) return null
        val move = OffsetMove({ -wall }, tolerance, true)
        val folds = FoldedRounds(part, wall, faces, move, fit)
        val reduced = folds.reduced()?.takeIf { it.faceNamed(slot.name) == null }
        val core = reduced?.let { ShellChecks(wall, tolerance).hollow(it, emptyList(), RoundContacts(move, fit), name) }
        val walls = core?.takeIf { BodyCheck.findings(it, fit).isEmpty() }?.faces?.map {
            Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins)
        } ?: return null
        val stock = carriedBody(part, emptyMap(), walls)
        val ok = BodyCheck.soundSince(stock, listOf(part), fit) && stock.fit <= maxOf(part.fit, fit.linear)
        val made = if (ok) carriedBody(body, emptyMap(), walls).takeIf { BodyCheck.soundSince(it, listOf(body), fit) } else null
        return made?.let { folds.restored(it, name) }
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
        // A rim all the way round has no way to leave out between its samples: a strip of the face opened would stand there.
        val allRound = AngleSpan(0.0, TWO_PI).takeIf { hasCoaxialCircle(inner.edges, torus.frame.z, fit) }
        val lon = phi?.let { allRound ?: angularSpan(samples, torus.frame, fit) } ?: return null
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

    internal fun workTolerance(body: Body, asked: Tolerance): Tolerance {
        val base = asked.over(body)
        // A file with one stray loose edge beyond LOOSEST_FIT still holds to heldFit on the rest of its faces.
        val inherited = body.fit > LOOSEST_FIT && body.heldFit > base.linear && body.heldFit <= LOOSEST_FIT
        return if (inherited) base.copy(linear = body.heldFit) else base
    }

    private fun flushOpening(slot: Face, target: Body, fit: Tolerance) =
        PlaneOpening.flush(slot, fit, target::facesOn) || PlaneOpening.barrel(slot, fit, target::facesOn)

    private fun hollowBody(fullBody: Body, thickness: Double, selected: Set<FaceName>, name: String, asked: Tolerance): Body? {
        val fit = workTolerance(fullBody, asked)
        if (thickness <= fit.linear) return null
        val (target, untouched) = isolateOpenedShell(fullBody, selected, fit) ?: return null
        val open = BallEnd(target, thickness, fit).active(selected)
        val slot = target.facesCalledAny(open).singleOrNull()
        val opening = slot?.let { RimOpening.of(it, target::facesOn) }
        val flush = slot?.takeIf { flushOpening(it, target, fit) }
        val pick = slot.takeIf { open.size == 1 }
        val corner = pick?.let { target.coneOpening(thickness, it, name, fit, asked) }
        val joined = corner ?: if (flush != null || opening != null) {
            outcomeOf { Session(target, thickness, open, name, fit).build(opening, flush) }.orNull()
        } else {
            sealedTooth(target, thickness, pick, name, fit)
        }
        val hollow = joined ?: Session(target, thickness, open, name, fit).build(asked = asked)
        val made = hollow?.let { lipTrimmed(sectioned(target, it, open, fit, asked), pick, thickness, fit) }
        return if (untouched.isEmpty() || made == null) {
            made
        } else {
            Body(made.faces + untouched).takeIf { BodyCheck.wholeSince(it, listOf(fullBody), fit) }
        }
    }

    private fun sectioned(target: Body, hollow: Body, open: Set<FaceName>, fit: Tolerance, asked: Tolerance): Body? =
        if (fit.linear > asked.linear && open.isNotEmpty()) OpeningSections(target, hollow, fit, asked).trimmed(open) else hollow

    private fun lipTrimmed(opened: Body?, pick: Face?, thickness: Double, fit: Tolerance): Body? =
        if (opened == null || pick == null) opened else RecessLip(opened, thickness, fit).trimmed(pick) ?: opened

    private fun Body.coneOpening(thickness: Double, pick: Face, name: String, fit: Tolerance, asked: Tolerance): Body? {
        if (pick.forward || pick.surface !is Cone) return null
        val covered = CoveredChamfer(thickness, fit, ::facesOn).cut(pick, "$name.corner") {
            Session(this, thickness, emptySet(), name, fit).build(asked = asked)
        }
        return covered ?: outcomeOf {
            ToothPocket(this, thickness, fit).opened(pick) { crest ->
                Session(this, thickness, emptySet(), name, fit, crest).build()
            }
        }.orNull()
    }

    private fun sealedTooth(body: Body, thickness: Double, crest: Face?, name: String, fit: Tolerance): Body? {
        if (crest == null || !ToothPocket(body, thickness, fit).covered(crest)) return null
        return outcomeOf { Session(body, thickness, emptySet(), name, fit, crest).build() }.orNull()
    }

    private fun isolateOpenedShell(body: Body, open: Set<FaceName>, fit: Tolerance): Pair<Body, List<Face>>? {
        if (body.shelledHeld.value.count <= 1) return body to emptyList()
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

private fun FaceSlabs.joinCorners(start: Body, walls: Sequence<Face>, fit: Tolerance, body: Body, open: Set<FaceName>): Body? {
    val tubes = walls.distinct().toList()
    val steps = tubes.flatMap { stepEdges(it, body::edgesEnding) }.distinct().mapNotNull { stepJoin(it, body.usesOf.getValue(it), open) }
    val joins = steps + tubes.flatMap { wall ->
        cylinderJoins(wall) { edge -> body.facesOn(edge).singleOrNull { it !== wall && it.name !in open } }
    }
    return subtractJoins(start, joins, fit)
}

private fun subtractJoins(start: Body, joins: List<Body>, fit: Tolerance): Body? {
    if (joins.isEmpty()) return start
    return shellBatches(joins.map { it.bounds.grown(fit.linear) }).fold(start) { hollow, batch ->
        val tools = batch.map { joins[it] }
        val cut = if (tools.size == 1) {
            subtractIfTouching(hollow, tools.single(), fit)
        } else {
            subtractIfTouching(hollow, CompoundTool(tools), fit)
        }
        cut ?: return null
    }
}

/** [hollow] less [joins], the corner walls it still lacks, or as it is where one of them cannot be made. */
private fun withLastJoins(hollow: Body, joins: List<Body>?, fit: Tolerance): Body = joins?.let { subtractJoins(hollow, it, fit) } ?: hollow

private fun Vec3.spatialKey(face: Face): Double {
    val center = face.bounds.center
    return when {
        x >= y && x >= z -> center.x
        y >= z -> center.y
        else -> center.z
    }
}

// The standard wall under a face is fixed for one shell, even when the hollow it cuts has changed.
internal class FaceWalls(private val make: (Face) -> Body?) {
    private val byFace = mutableMapOf<Face, Body>()

    fun of(face: Face): Body? = byFace[face] ?: make(face)?.also { byFace[face] = it }
}

internal class ShellNames(private val prefix: String) {
    private var nameId = 0
    val used: Int get() = nameId

    fun reserve(count: Int) {
        nameId += count
    }

    fun compact(current: Body): Body {
        val deep = current.faces.any { face ->
            val first = face.name.value.indexOf('~')
            first >= 0 && face.name.value.indexOf('~', first + 1) >= 0
        }
        if (!deep) return current
        return Body(current.faces.map { face -> Face(face, FaceName("$prefix${nameId++}")) }).also {
            it.settledAt = current.settledAt
        }
    }
}

private class Session(
    private val body: Body,
    private val thickness: Double,
    private val open: Set<FaceName>,
    private val name: String,
    private val fit: Tolerance,
    private val covered: Face? = null,
) {
    private val pockets = FoldedPockets(open, fit, body::facesOn)
    private val grooves = GrooveWalls(open, fit, body::facesOn)
    private val sides = CylinderSides(open, fit, body::facesOn)
    private val seamEnds = WallsPastSeams(body, thickness, fit, open)
    private val slabs = FaceSlabs(thickness, fit)
    private val batchFits = BatchFits(fit)
    private val corners = SplineCorners(thickness, fit, body::facesOn)
    private val tapers = TaperedRims(open, fit, body::facesOn)
    private val groove = RoundGroove(open, thickness, fit, body::facesOn)
    private val shoulders = RoundedShoulders(open, fit, body::facesOn)
    private val stops = CylinderStops(open, fit, body::facesOn)
    private val clips = GlobalClipState(body, thickness, fit, ::compactNames, open)
    private val analytics = AnalyticWalls(thickness, fit, tapers, stops, CrossingCones(open, fit, body::facesOn), clips.rims)
    private val standardWalls = FaceWalls { analytics.wallSolid(it) }
    private val openedFaces = body.facesCalledAny(open)
    private val bore = openedFaces.singleOrNull()?.let { BoreOpening.from(it, fit, body::facesOn) }
    private val countersink = openedFaces.singleOrNull()?.let { CountersinkWall(thickness, fit, body::facesOn).wall(it) }
    private val bodySize = body.bounds.size
    private val cache = SessionWallCache(analytics, thickness, name, fit)
    private val cachedRegionSlabs = mutableListOf<Pair<Set<Face>, Body>>()
    private val finisher = CavityFinisher(body, thickness, open, openedFaces, name, fit)
    private val gapCarver = OpenedBsplineGapCarver(body, openedFaces, open, thickness, fit, ::compactNames)
    private val names = ShellNames("h")

    fun build(opening: RimOpening? = null, flush: Face? = null, asked: Tolerance = fit): Body? {
        val slot = openedFaces.singleOrNull()
        if (slot != null && bore == null) {
            outcomeOf {
                finisher.fromInset(slot, asked) { Session(body, thickness, emptySet(), name, fit).trimmed(body, body.faces, null) }
            }.orNull()?.let { return it }
        }
        val kept = body.faces.filter { it.name !in open }
        if ((open.isNotEmpty() && openedFaces.isEmpty()) || kept.isEmpty()) return null
        val deferred = if (opening == null && finisher.shouldDeferOpen()) buildDeferredOpen(kept) else null
        val made = deferred ?: buildStandard(kept, opening, flush)
        return finisher.verified(made, asked) { Session(body, thickness, open, name, fit).trimmed(body, kept, null) }
            ?.takeIf { bore == null || bore.opens(body, it, thickness, fit) }
    }

    private fun coveredSlot(slot: Face, kept: List<Face>): Body? {
        val wedge = CoveredWedge.of(slot, thickness, fit) ?: return null
        if (body.facesBeside(slot).count { it.surface is BSplineSurface } != 2) return null
        return outcomeOf {
            val core = Session(body, thickness, open, name, fit).trimmed(body, kept, null)
            core?.let { wedge.filled(it) }?.let { closed ->
                outcomeOf {
                    ContinuedFlanks(closed, thickness, fit).trimmed(slot)?.let(finisher::finishClosedCavity)
                }.orNull() ?: finisher.finishClosedCavity(closed)
            }
        }.orNull()
    }

    private fun buildStandard(kept: List<Face>, opening: RimOpening?, flush: Face?): Body? {
        val slot = openedFaces.singleOrNull()?.takeIf { bore == null }
        slot?.let { coveredSlot(it, kept) }?.let { return it }
        val start = if (flush != null || bore != null) body else extendOpened(openedFaces) ?: return null
        return trimmed(start, kept, opening)?.let { cavity ->
            val core = if (slot == null) cavity else RoundLips(thickness, fit, body::facesOn).trim(slot, cavity)
            core?.let { finisher.finishCavity(it, flush) }
                ?.takeIf { !it.isEmpty && (flush == null || PlaneOpening.opens(cavity, flush, it, fit)) }
        }
    }

    private fun trimmed(start: Body, kept: List<Face>, opening: RimOpening?): Body? = clipGlobals(start, kept)
        ?.let { (clipped, local) ->
            if (opening == null) {
                trimLocalFaces(gapCarver.subtract(clipped, gapCarver.walls()), local)
            } else {
                trimLocalFaces(clipped, local, opening)
            }
        }
        ?.takeUnless { it.isEmpty }

    private fun zExtendedConeWall(face: Face, cone: Cone): Body? {
        val quarter = 0.25
        return analytics.coneWallSolid(listOf(face), cone, face.forward, zExt = thickness * quarter)
    }

    private fun buildDeferredOpen(kept: List<Face>): Body? {
        val openFace = openedFaces.singleOrNull() ?: return null
        val gapWalls = gapCarver.walls()
        val cInner = clipGlobals(body, kept)
            ?.let { (clipped, local) -> trimLocalFaces(gapCarver.subtract(clipped, gapWalls), local) }
            ?.takeIf { !it.isEmpty }
        if (cInner == null) {
            resetSessionCaches()
            return null
        }
        val closed = analytics.coveredBevel(openFace, cInner, body)?.let(finisher::finishClosedCavity)
        return closed ?: openCap(cInner, openFace, gapWalls)
    }

    private fun openCap(cInner: Body, openFace: Face, gapWalls: List<Pair<Face, Body>>): Body? {
        val (cap, wIn) = finisher.deferredOpenTools(openFace, ::openedCap) ?: run {
            resetSessionCaches()
            return null
        }
        val trimmedCap = trimDeferredCap(cap, openFace, gapWalls)
        val result = finisher.finishDeferredOpen(cInner, trimmedCap, wIn)
        if (result == null) resetSessionCaches()
        return result
    }

    private fun resetSessionCaches() {
        clips.clear()
        cachedRegionSlabs.clear()
    }

    private fun trimDeferredCap(cap: Body, openFace: Face, gapWalls: List<Pair<Face, Body>>): Body {
        val (afterRegions, regionHandled) = trimCapByRegions(finisher.clipCapByGlobals(cap, clips.appliedPlanes, ::compactNames))
        val handled = LinkedHashSet(regionHandled)
        val afterGaps = gapCarver.subtract(afterRegions, gapWalls, handled)
        return trimCapByLocalWalls(afterGaps, openFace, handled)
    }

    private fun trimCapByRegions(start: Body): Pair<Body, Set<Face>> {
        val handled = LinkedHashSet<Face>()
        val trimmed = cachedRegionSlabs.fold(start) { cur, (regionFaces, slab) ->
            whileWanted(::wantedStill)
            subtractIfOverlaps(cur, slab)?.also { handled += regionFaces } ?: cur
        }
        return trimmed to handled
    }

    private fun trimCapByLocalWalls(start: Body, openFace: Face, handled: Set<Face>): Body {
        val cb = safeBounds(start) ?: return start
        val nearKept = body.facesMeeting(cb, fit.linear).filter {
            it !== openFace && it !in handled && it.bounds.overlaps(cb.grown(fit.linear))
        }
        val used = LinkedHashSet<Body>()
        val index = CoaxialIndex(nearKept)
        return nearKept.fold(start) { cur, nf ->
            whileWanted(::wantedStill)
            val tool = (cache.tools[nf]?.second ?: primaryWallFor(nf, index)?.second)?.takeIf(used::add)
            tool?.let { subtractIfOverlaps(cur, it) } ?: cur
        }
    }

    private fun subtractIfOverlaps(cur: Body, tool: Body): Body? {
        val tb = safeBounds(tool) ?: return null
        if (!cur.anyFaceMeeting(tb, fit.linear)) return null
        return safeSubtract(cur, tool, fit)?.takeIf { !it.isEmpty }?.let(::compactNames)
    }

    private fun compactNames(current: Body): Body = names.compact(current)

    private fun extendOpened(opened: List<Face>): Body? {
        var hollow = body
        // Extend the cavity outward past each opened face so subtracting it cleanly opens the wall there.
        for (o in opened) {
            whileWanted(::wantedStill)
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
            is Plane -> outwardPlaneCap(face, s, thickness, name, fit)
            is Cylinder -> if (canUseCoaxialOutwardCap(face, s.frame, fit)) analytics.outwardCap(face) else null
            is Cone -> if (canUseCoaxialOutwardCap(face, s.frame, fit)) analytics.outwardCap(face) else null
            is Torus -> if (face.edges.none { it.curve is BSplineCurve }) analytics.outwardCap(face) else null
            is BSplineSurface -> buildSeamedClosedBsplineSlab(face, thickness, -thickness * quarter, fit)
                ?: buildSeamedClosedBsplineSlab(face, thickness, 0.0, fit)
            else -> null
        }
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

    private fun clipGlobals(start: Body, kept: List<Face>): Pair<Body, List<Face>>? = clipGlobalFeatures(start, kept, clips, openedFaces)

    private fun trimLocalFaces(start: Body, local: List<Face>, opening: RimOpening? = null): Body? {
        val handled = LinkedHashSet<Face>()
        val trimmer = SmoothRegionTrimmer(body, thickness, fit, ::compactNames, opening) { reg, slab ->
            cachedRegionSlabs += reg.toSet() to slab
        }
        val regions = trimmer.findRegions(local, handled) ?: return null
        val smoothFaces = regions.flatten().toSet()
        val current = if (opening == null) {
            start
        } else {
            gapCarver.subtractRemaining(start, opening, smoothFaces) ?: return null
        }
        val otherOrder = shouldTrimNonSmoothFirst(body, regions, smoothFaces)
        val before = names.used
        val first = if (otherOrder) {
            trimNonSmoothFirst(current, local, regions, trimmer, handled)
        } else {
            trimSmoothFirst(current, local, regions, trimmer, handled)
        }
        val hollow = when {
            opening != null -> first?.takeIf { trimmer.covered(smoothFaces) }
            first != null -> first
            else -> local.filter { it !in handled && !isFoldingInwardBspline(it, thickness) }
                .takeIf { it.isNotEmpty() && it.size * 2 <= local.size }
                ?.let { trimWithPriorityFirst(start, it, local, trimmer, if (otherOrder) null else names.used - before) }
        }
        val joined = hollow?.let { inner -> slabs.joins(local, open, inner, body)?.let { subtractJoins(inner, it, fit) } }
        return joined?.let { InsetJunctions(body, thickness, fit, open).trim(it, local) }
            ?.let(seamEnds::trim)
            ?.let { withLastJoins(it, corners.left(local, open, it, slabs), fit) }
    }

    private fun trimWithPriorityFirst(
        start: Body,
        priority: List<Face>,
        local: List<Face>,
        trimmer: SmoothRegionTrimmer,
        previousNames: Int?,
    ): Body? {
        val handled = LinkedHashSet<Face>()
        val deferred = mutableListOf<Face>()
        val index = CoaxialIndex(local)
        val state = TrimState(index, handled, deferred)
        val afterPrio = runCompactBatches(start, priority, BatchSpec(priority.size, Double.POSITIVE_INFINITY), state)
            ?.takeIf { !it.isEmpty }
            ?: return null
        return cache.tools.retry(start, afterPrio, handled, names, previousNames) {
            val rest = local.filter { it !in handled }
            val regions = trimmer.findRegions(rest, handled) ?: return@retry null
            trimSmoothFirst(afterPrio, rest, regions, trimmer, handled)
        }
    }

    private fun trimSmoothFirst(
        start: Body,
        local: List<Face>,
        regions: List<List<Face>>,
        trimmer: SmoothRegionTrimmer,
        handled: MutableSet<Face>,
    ): Body? {
        val afterSmooth = trimmer.trimRegions(start, regions, handled)
        if (afterSmooth.isEmpty) return null
        val remaining = local.filter { it !in handled }
        val preCleared = remaining.filter { it.surface !is Plane && isClearOfAppliedGlobals(it) }.toSet()
        handled += preCleared
        val active = remaining.filter { it !in preCleared }
        // A clipped end arc can stop short of the adjoining plane when swept along the cylinder.
        val index = CoaxialIndex(active) { wall ->
            wall.forward && wall.edges.any { it.curve !is Line && it.curve !is Circle }
        }
        val deferred = mutableListOf<Face>()
        val state = TrimState(index, handled, deferred)
        val smooth = regions.asSequence().flatten().filter { it in handled && it.surface is Cylinder }
        val joined = slabs.joinCorners(afterSmooth, smooth + index.interrupted, fit, body, open) ?: return null
        return runFirstPass(joined, active, state)
            ?.let { runRetryPasses(it, deferred, RetryContext(index, handled, LinkedHashSet())) }
    }

    private fun trimNonSmoothFirst(
        start: Body,
        local: List<Face>,
        regions: List<List<Face>>,
        trimmer: SmoothRegionTrimmer,
        handled: MutableSet<Face>,
    ): Body? {
        val smoothFaces = regions.flatten().toSet()
        val preCleared = local.filter { it !in smoothFaces && it.surface !is Plane && isClearOfAppliedGlobals(it) }.toSet()
        handled += preCleared
        val nonSmooth = local.filter { it !in smoothFaces && it !in preCleared }
        val (nsBsps, nsAnas) = nonSmooth.partition { it.surface is BSplineSurface }
        val (nsPlanes, nsAnalytic) = nsAnas.partition { it.surface is Plane }
        val index = CoaxialIndex(local)
        val deferred = mutableListOf<Face>()
        val state = TrimState(index, handled, deferred)
        val wideCap = 64
        val wideSpan = 10.0
        val unifiedOrder = (nsAnalytic + nsPlanes + nsBsps).sortedBy(bodySize::spatialKey)
        val afterSmooth = runCompactBatches(start, unifiedOrder, BatchSpec(wideCap, wideSpan), state)
            ?.let { trimmer.trimRegions(it, regions, handled) }
            ?.takeIf { !it.isEmpty }
            ?: return null
        val rem = local.filter { it !in handled }
        val afterRem = if (rem.isEmpty()) afterSmooth else runFirstPass(afterSmooth, rem, state)
        return afterRem?.let { runRetryPasses(it, deferred, RetryContext(index, handled, LinkedHashSet())) }
    }

    private fun runFirstPass(start: Body, active: List<Face>, state: TrimState): Body? {
        val leads = state.index.cones.values.mapNotNull { longerSector(it, fit)?.takeIf { wall -> wall.roundedEnd(body) } }
        val ordered = if (leads.isEmpty()) {
            start
        } else {
            runCompactBatches(start, leads, BatchSpec(leads.size, Double.POSITIVE_INFINITY), state) ?: return null
        }
        val (bsps, anas) = active.partition { it.surface is BSplineSurface }
        val (localPlanes, localAnalytic) = anas.partition { it.surface is Plane }
        val planeCap = 12
        val bsplineCap = 6
        val bsplineSpan = 0.45
        val analyticsFirst = localAnalytic.size > localPlanes.size && localPlanes.size > planeCap * planeCap
        val analyticSpec = if (bsps.isEmpty() && !analyticsFirst && localPlanes.size > planeCap * planeCap) {
            BatchSpec(anas.size, Double.POSITIVE_INFINITY)
        } else {
            val analyticSpan = 0.55
            BatchSpec(planeCap, analyticSpan)
        }
        val afterAnaPl = if (analyticsFirst) {
            runCompactBatches(ordered, localAnalytic.sortedBy(bodySize::spatialKey), analyticSpec, state)
                ?.let { runCompactBatches(it, localPlanes.sortedBy(bodySize::spatialKey), analyticSpec, state) }
        } else {
            runCompactBatches(ordered, localPlanes.sortedBy(bodySize::spatialKey), analyticSpec, state)
                ?.let { runCompactBatches(it, localAnalytic.sortedBy(bodySize::spatialKey), analyticSpec, state) }
        } ?: return null
        return runCompactBatches(afterAnaPl, bsps.sortedBy(bodySize::spatialKey), BatchSpec(bsplineCap, bsplineSpan), state)
    }

    private fun runCompactBatches(start: Body, ordered: List<Face>, spec: BatchSpec, state: TrimState): Body? {
        var hollow = start
        val queue = ordered.toMutableList()
        val maxSpan = bodySize.length * spec.spanFraction
        while (queue.isNotEmpty() && !hollow.isEmpty) {
            whileWanted(::wantedStill)
            val hb = safeBounds(hollow) ?: return null
            val batch = packCompactBatch(hollow, queue, hb, BatchSpec(spec.cap, maxSpan), state)
            hollow = if (batch.isNotEmpty()) {
                applyWallBatch(hollow, batch, state)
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
        isClearFast(hollow, f, acc.hollowBounds, thickness, fit) -> true.also { state.handled += f }
        acc.takes(f.bounds.grown(thickness + fit.linear)) -> {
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

    private fun buildBatchItem(f: Face, hollowBounds: Aabb, usedBoxes: List<Aabb>, state: TrimState): Pair<Pair<List<Face>, Body>, Aabb>? {
        val padFactor = 4.0
        val built = cache.tools.forFace(f) { primaryWallFor(f, state.index) }
        val tb = built?.let { safeBounds(it.second) }
        return when {
            built == null -> null.also { state.deferred += f }
            tb == null -> null.also { state.deferred += built.first }
            !hollowBounds.overlaps(tb) -> null.also { state.handled += built.first }
            usedBoxes.none { it.overlaps(tb.grown(fit.linear * padFactor)) } -> built to tb
            else -> null
        }
    }

    private fun applyWallBatch(start: Body, items: List<Pair<List<Face>, Body>>, state: TrimState): Body =
        DeMorganShell.cutApart(start, items, DeMorganShell.HandledWalls(state.handled, fit, body::facesOn)) { core, walls ->
            cutTogether(core, walls, state)
        }

    private fun cutTogether(start: Body, items: List<Pair<List<Face>, Body>>, state: TrimState): Body = DeMorganShell.cutWallBatch(
        start,
        items,
        batchFits,
        joined = { merged ->
            for ((fs, _) in items) state.handled += fs
            compactNames(merged)
        },
        single = { core, item -> applySingleItem(core, item, state) },
    )

    private fun applySingleItem(start: Body, item: Pair<List<Face>, Body>, state: TrimState): Body {
        val (fs, tool) = item
        val sub = whenOverlapping(start, tool) { cache.cutCavity(start, tool, fit) }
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
        if (isClearFast(hollow, f, hb, thickness, fit)) return hollow.also { state.handled += f }
        val built = cache.tools.forFace(f) { primaryWallFor(f, state.index) }
        return if (built != null) applySingleItem(hollow, built, state) else hollow.also { state.deferred += f }
    }

    private fun runRetryPasses(start: Body, initialDeferred: List<Face>, ctx: RetryContext): Body? {
        var hollow = start
        val distinct = initialDeferred.distinct().filter { it !in ctx.handled }
        val (foldingBsps, regular) = distinct.partition { isFoldingInwardBspline(it, thickness) }
        var pending = regular
        val maxPasses = 3
        var passes = 0
        while (pending.isNotEmpty() && passes < maxPasses) {
            whileWanted(::wantedStill)
            passes++
            val step = runRetryPass(hollow, pending, ctx) ?: return null
            hollow = step.first
            pending = step.second
        }
        if (pending.isNotEmpty()) return null
        val core = if (foldingBsps.isEmpty()) {
            hollow
        } else {
            FoldingBsplineCarver(body, thickness, fit, ::compactNames).carve(hollow, foldingBsps, ctx.handled)
        }
        val groups = ctx.index.intactCones(openedFaces)
        val junction = BoreJunction(thickness, fit, open)
        val trimmed = core?.let { junction.trim(it, ctx.index.boreTips, body::facesOn, ::subtractIfOverlaps) }
        val joined = trimmed?.let { RoundCrossings(thickness, fit, open, body::facesOn).joined(it, groups) }
        val cut = joined?.let { ToothPocket(body, thickness, fit).replace(it, groups, open, covered) }
        return cut?.let { RecessCaps(body, thickness, fit).trim(it, ctx.index.recessedCaps) }
    }

    private fun runRetryPass(start: Body, pending: List<Face>, ctx: RetryContext): Pair<Body, List<Face>>? {
        var hollow = start
        val nextDeferred = mutableListOf<Face>()
        var progress = false
        for (f in pending) {
            whileWanted(::wantedStill)
            val hb = hollow.takeIf { !it.isEmpty }?.let(::safeBounds) ?: return null
            if (f !in ctx.handled) {
                val next = if (ctx.failedOn[f] === hollow) null else retryFace(hollow, f, hb, ctx)
                if (next != null) {
                    hollow = compactNames(next)
                    ctx.handled += f
                    progress = true
                } else {
                    ctx.failedOn[f] = hollow
                    nextDeferred += f
                }
            }
        }
        return if (nextDeferred.isEmpty() || progress) hollow to nextDeferred else null
    }

    private fun retryFace(hollow: Body, f: Face, hb: Aabb, ctx: RetryContext): Body? {
        if (isClearFast(hollow, f, hb, thickness, fit) || isNormalSlabClear(hollow, f, thickness, fit)) return hollow
        return if (f.surface is Plane) retryPlaneFace(hollow, f) else retryCurvedFace(hollow, f, ctx)
    }

    private fun retryPlaneFace(hollow: Body, f: Face): Body? =
        cache.smartPlane(f) { smartPlaneWall(f) }?.let { cache.subtractIfTouching(hollow, it, fit) }
            ?: cache.prism(f)?.let { cache.subtractIfTouching(hollow, it, fit) }

    private fun retryCurvedFace(hollow: Body, f: Face, ctx: RetryContext): Body? {
        val narrow = isNarrowConvex(f, thickness, fit)
        val allowEmpty = narrow || (!f.forward && f.surface is Cylinder)
        val fromAnalytic = standardWalls.of(f)?.let { cache.subtractIfTouching(hollow, it, fit) }
            ?.takeIf { !it.isEmpty || allowEmpty }
        return fromAnalytic
            ?: retryExtendedAnalytic(hollow, f, narrow, ctx)
            ?: if (ctx.triedHeavy.add(f)) cache.retryHeavyCurved(body, hollow, f, slabs) else null
    }

    private fun retryExtendedAnalytic(hollow: Body, f: Face, narrow: Boolean, ctx: RetryContext): Body? = when (val s = f.surface) {
        is Cylinder -> (
            cache.zExtCyl(f, s)
                ?.let { cache.subtractIfTouching(hollow, it, fit) }
                ?.takeIf { !it.isEmpty || narrow }
            ) ?: cache.zExtCyl(f, s, widenSector = true)
            ?.let { cache.subtractIfTouching(hollow, it, fit) }
            ?.takeIf { !it.isEmpty || narrow }
        is Cone -> cache.zExtCone(f) { zExtendedConeWall(f, s) }
            ?.let { cache.subtractIfTouching(hollow, it, fit) }
            ?.takeIf { !it.isEmpty || narrow }
            ?: if (!f.forward) coaxialHoleConeFallback(hollow, f, s, ctx) else null
        is Torus -> retryTorusWall(hollow, f, s, narrow)
        else -> null
    }

    private fun retryTorusWall(hollow: Body, f: Face, torus: Torus, narrow: Boolean): Body? =
        cache.torusRetry(f, torus, TorusWallOpts(widenLon = true))
            ?.let { cache.subtractIfTouching(hollow, it, fit) }
            ?.takeIf { !it.isEmpty || narrow }
            ?: cache.torusRetry(f, torus, TorusWallOpts(widenPhi = !f.forward))
                ?.takeIf { !f.forward }
                ?.let { cache.subtractIfTouching(hollow, it, fit) }
                ?.takeIf { !it.isEmpty || narrow }
            ?: cache.torusRetry(f, torus, TorusWallOpts(backScaleOverride = 0.0))
                ?.let { cache.subtractIfTouching(hollow, it, fit) }
                ?.takeIf { !it.isEmpty || narrow }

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

    private fun primaryWallFor(f: Face, index: CoaxialIndex): Pair<List<Face>, Body>? {
        if (bore != null && f === bore.side) return bore.tool(thickness, fit)?.let { listOf(f) to it }
        return tapers.slots.wall(body, f, thickness)
            ?: grooves.wall(body, f, thickness)
            ?: pockets.wall(body, f, thickness)
            ?: regularWall(f, index)?.let { (mates, tool) -> mates to seamEnds.clear(tool, mates) }
    }

    private fun regularWall(f: Face, index: CoaxialIndex): Pair<List<Face>, Body>? {
        val sector = sides.on(f)
        if (sector != null) return analytics.wallSolid(f, sector)?.let { listOf(f) to it }
        coaxialWallFor(f, index)?.let { return it }
        val tool = when (val s = f.surface) {
            is Plane -> primaryPlaneWall(f)
            is Cylinder -> primaryCylinderWall(f, s)
            is Cone, is Torus, is Sphere -> standardWalls.of(f)
            else -> curvedSlab(body, f, thickness, fit)
        }
        return tool?.let { listOf(f) to it }
    }

    private fun primaryCylinderWall(f: Face, cyl: Cylinder): Body? {
        tapers.bores.bottom(f, cyl, thickness)?.let { return it }
        if (!f.forward && tapers.followsCylinderSides(f)) return standardWalls.of(f)
        val concave = if (!f.forward && !hasOpenedCoaxial(openedFaces, f)) {
            shoulders.concaveHoleCylWall(body, f, tapers.bores, thickness, fit)
                ?: if (body.fit > LOOSEST_FIT) cache.zExtCyl(f, cyl, widenSector = true) else null
        } else {
            null
        }
        val floor = stops.shoulder(f, thickness)
        return concave ?: if (floor == null) standardWalls.of(f) else DeMorganShell.shoulderWall(f, floor, thickness, fit)
    }

    private fun primaryPlaneWall(f: Face): Body? {
        val tag = "$name.wall.${f.name.value}"
        if (countersink != null && f === countersink.original) {
            Prisms.of(countersink.extended, -thickness, tag, fit).orNull()?.let { return it }
        }
        return if (f.loops.size == 1) {
            ChannelEnd(body, open, thickness, fit).tool(f, tag)
                ?: CylinderSteps(open, thickness, fit, body::facesOn).tool(f, tag)
                ?: clips.rims.tool(f, tag)
                ?: OpeningPrisms(body, open, thickness, fit).extended(f, tag)
                ?: cache.prism(f)
                ?: cache.smartPlane(f) { smartPlaneWall(f) }
        } else {
            cache.smartPlane(f) { smartPlaneWall(f) } ?: cache.prism(f)
        }
    }

    private fun coaxialWallFor(f: Face, index: CoaxialIndex): Pair<List<Face>, Body>? {
        if (hasOpenedCoaxial(openedFaces, f)) return null
        return when (val s = f.surface) {
            is Cylinder -> axialCluster(index.cyls[cylKey(s, f.forward)].orEmpty(), f, s.frame, fit)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.mergedCylinderWall(cl, s, f.forward)?.let { cl to it } }
            is Cone -> axialCluster(index.cones[coneKey(s, f.forward)].orEmpty(), f, s.frame, fit)
                .let { cl -> tapers.coneWalls(cl, f, thickness, fit) { analytics.coneWallSolid(cl, s, f.forward) } }
            is Torus -> connectedCluster(index.toruses[torusKey(s, f.forward)].orEmpty(), f)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.torusWallSolid(cl, s, f.forward)?.let { cl to it } }
            else -> null
        }
    }

    private fun isClearOfAppliedGlobals(f: Face): Boolean = isFaceClearOfGlobals(f, clips.appliedPlanes, clips.appliedCyls, thickness, fit)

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
        val adjFaces = rawLoop.coedges.mapNotNull { ce -> body.facesOn(ce.edge).firstOrNull { it !== face } }.distinct()
        if (adjFaces.any { it.name in open }) return pl
        if (allInward(plane, face.forward, adjFaces, fit)) return null
        val quarter = 0.25
        return when (pl) {
            is ProfileLoop.Path -> ShaftFlats(thickness, fit, body::facesOn).inset(face, rawLoop, pl) ?: pl
            is ProfileLoop.Round -> when {
                pl.radius <= thickness + fit.linear -> null
                tapers.slots.followsRound(face, rawLoop) || shoulders.keepsRim(face, rawLoop) || groove.follows(face, rawLoop) -> pl
                else -> {
                    val follows = tapers.bores.follows(rawLoop, adjFaces.singleOrNull(), plane, pl.radius)
                    pl.copy(radius = pl.radius - if (follows) thickness else min(back, pl.radius * quarter))
                }
            }
        }
    }
}

internal class ShellTools {
    private val byFace = LinkedHashMap<Face, Pair<List<Face>, Body>?>()
    private var changed = false

    operator fun get(face: Face): Pair<List<Face>, Body>? = byFace[face]

    fun forFace(face: Face, build: () -> Pair<List<Face>, Body>?): Pair<List<Face>, Body>? {
        byFace[face]?.let { return it }
        val tool = build()
        if (tool == null) {
            byFace[face] = null
        } else {
            for (mate in tool.first) {
                // A new group can replace an earlier tool, including one that could not be made.
                if (mate in byFace) changed = true
                byFace[mate] = tool
            }
        }
        return tool
    }

    fun retry(start: Body, after: Body, handled: Set<Face>, names: ShellNames, previousNames: Int?, trim: () -> Body?): Body? {
        if (previousNames == null || start !== after || handled.isNotEmpty() || changed) return trim()
        names.reserve(previousNames)
        return null
    }
}

private class SessionWallCache(private val analytics: AnalyticWalls, val thickness: Double, val name: String, val fit: Tolerance) {
    val tools = ShellTools()
    private val smartPlanes = LinkedHashMap<Face, Body?>()
    private val prisms = LinkedHashMap<Face, Body?>()
    private val zExtCyls = LinkedHashMap<Pair<Face, Boolean>, Body?>()
    private val zExtCones = LinkedHashMap<Face, Body?>()
    private val torusRetries = LinkedHashMap<Pair<Face, TorusWallOpts>, Body?>()
    private val failedSubtracts = LinkedHashSet<Triple<Body, Body, Tolerance>>()

    fun subtract(hollow: Body, tool: Body, tol: Tolerance): Body? {
        val key = Triple(hollow, tool, tol)
        if (key in failedSubtracts) return null
        return safeSubtract(hollow, tool, tol).also { if (it == null) failedSubtracts += key }
    }

    fun subtractIfTouching(hollow: Body, tool: Body, tol: Tolerance): Body? = whenOverlapping(hollow, tool) { subtract(hollow, tool, tol) }

    fun cutCavity(hollow: Body, tool: Body, tol: Tolerance): Body? {
        if (tol.linear > LOOSEST_FIT) {
            subtract(hollow, tool, tol.forCavity())?.takeUnless { it.isEmpty }?.let { return it }
        }
        return subtract(hollow, tool, tol)
    }

    fun smartPlane(f: Face, build: () -> Body?): Body? = smartPlanes.remembered(f, build)

    fun prism(f: Face): Body? = prisms.remembered(f) { Prisms.of(f, -thickness, "$name.wall.${f.name.value}", fit).orNull() }

    fun zExtCyl(f: Face, s: Cylinder, widenSector: Boolean = false): Body? =
        zExtCyls.remembered(f to widenSector) { analytics.zExtendedCylinderWall(f, s, widenSector) }

    fun zExtCone(f: Face, build: () -> Body?): Body? = zExtCones.remembered(f, build)

    fun torusRetry(f: Face, torus: Torus, opts: TorusWallOpts): Body? =
        torusRetries.remembered(f to opts) { analytics.torusWallSolid(listOf(f), torus, f.forward, opts) }
}

private fun SessionWallCache.retryHeavyCurved(body: Body, hollow: Body, f: Face, slabs: FaceSlabs): Body? =
    buildSeamedClosedBsplineSlab(f, 0.0, -thickness, fit)?.let { subtractIfTouching(hollow, it, fit) }
        ?: CurvedOffsetSlab.backShiftOf(f, -thickness, fit)
            ?.let { CurvedOffsetSlab.slabBetween(body, f, it, -thickness, fit) }
            ?.let { subtractIfTouching(hollow, it, fit) }
        ?: CurvedOffsetSlab.slabBetween(body, f, 0.0, -thickness, fit)
            ?.let { subtractIfTouching(hollow, it, fit) }
        ?: (outcomeOf { slabs.of(f, "$name.wall.${f.name.value}") }.orNull() ?: CurvedOffsetSlab.slabOf(body, f, -thickness, fit))
            ?.let { subtractIfTouching(hollow, it, fit) }

private fun outwardPlaneCap(face: Face, plane: Plane, thickness: Double, name: String, fit: Tolerance): Body? {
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

/** Whether one of [openedFaces] lies on the same round surface as [f], turned the same way. */
private fun hasOpenedCoaxial(openedFaces: List<Face>, f: Face): Boolean = when (val s = f.surface) {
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

private fun curvedSlab(body: Body, face: Face, thickness: Double, fit: Tolerance): Body? {
    val surface = face.surface
    if (surface is BSplineSurface) {
        if (cachedFoldsOffset(surface, if (face.forward) -thickness else thickness)) return null
        val quarter = 0.25
        val slab = buildSeamedClosedBsplineSlab(face, thickness * quarter, -thickness, fit)
            ?: buildSeamedClosedBsplineSlab(face, 0.0, -thickness, fit)
            ?: singletonBsplineSlab(face, thickness, fit)
        if (slab != null) return slab
    }
    return CurvedOffsetSlab.backShiftOf(face, -thickness, fit)
        ?.let { CurvedOffsetSlab.slabBetween(body, face, it, -thickness, fit) }
}

internal fun cutCavity(body: Body, cavity: Body, fit: Tolerance): Body? {
    // The margin for locating a loose imported edge can span two distinct crossings of the cavity.
    if (fit.linear > LOOSEST_FIT) {
        safeSubtract(body, cavity, fit.forCavity())?.takeUnless { it.isEmpty }?.let { return it }
    }
    return safeSubtract(body, cavity, fit)
}

private fun Tolerance.forCavity(): Tolerance = if (linear > LOOSEST_FIT) copy(linear = LOOSEST_FIT) else this

internal class BatchFits(private val fit: Tolerance) {
    private val fine = Tolerance.DEFAULT

    fun cut(start: Body, items: List<Pair<List<Face>, Body>>, walls: (Tolerance) -> Body?): Body? {
        val stock = if (fit.linear > fine.linear) safeBounds(start) else null
        if (stock != null && isSheet(stock)) return walls(fine)?.takeUnless { it.isEmpty }
        val cut = walls(fit)
        return when {
            cut != null && !cut.isEmpty -> cut
            stock == null || items.none { (_, wall) -> mayLeaveSheet(stock, wall) } -> null
            // A wall's box can reach across the stock even where the wall itself stops short.
            else -> walls(fine)?.takeIf { !it.isEmpty && safeBounds(it)?.let(::isSheet) == true }
        }
    }

    private fun thin(width: Double): Boolean = width > fine.linear && width <= fit.linear

    private fun isSheet(box: Aabb): Boolean = (0..2).any { thin(box.most(it) - box.least(it)) }

    private fun mayLeaveSheet(stock: Aabb, wall: Body): Boolean {
        val cut = safeBounds(wall) ?: return false
        return stock.overlaps(cut) && (0..2).any { axis ->
            val low = cut.least(axis) - stock.least(axis)
            val high = stock.most(axis) - cut.most(axis)
            (thin(low) && high <= 0.0) || (thin(high) && low <= 0.0)
        }
    }
}

private class CavityFinisher(
    private val body: Body,
    private val thickness: Double,
    private val open: Set<FaceName>,
    private val openedFaces: List<Face>,
    private val name: String,
    private val fit: Tolerance,
) {
    fun fromInset(slot: Face, asked: Tolerance, hollow: () -> Body?): Body? = when {
        slot.surface is Cylinder && slot.forward -> openedBetweenEnds(slot, hollow)
        slot.surface is Plane && open.size == 1 -> throughBlend(slot, asked, hollow)
        else -> null
    }

    private fun openedBetweenEnds(slot: Face, hollow: () -> Body?): Body? {
        val passage = RoundOpening(body, thickness, fit).betweenEnds(slot, name, hollow) ?: return null
        val closed = finishClosedCavity(passage.core) ?: return null
        return cutCavity(closed, passage.tool, fit)?.takeIf(passage.opens)?.let { checked(it, fit) }
    }

    private fun throughBlend(slot: Face, asked: Tolerance, hollow: () -> Body?): Body? {
        val lip = InsetOpening(thickness, fit, body::facesOn)
        if (!lip.consumesBlend(slot)) return null
        val mouth = hollow()?.let { lip.extend(slot, it) } ?: return null
        return verified(finishCavity(mouth), asked) { null }?.takeIf { lip.opens(slot, mouth, it) }
    }

    fun verified(made: Body?, asked: Tolerance, onPlanes: () -> Body?): Body? {
        val valid = made?.let { cut ->
            val trimmed = OpeningCorners(body, cut, fit).trimmed(open)
            checked(trimmed, fit) ?: if (trimmed !== cut) checked(cut, fit) else null
        }
        val retry = open.size > 1 && openedFaces.size == open.size && openedFaces.all { it.surface is Plane }
        if (valid != null || !retry) return valid
        // Moving an opening can carry a round away from its original wall cut.
        val depth = OpeningDepth(body, thickness, fit)
        return onPlanes()?.let { cavity ->
            finishCavity(cavity)?.takeIf { !it.isEmpty && depth.through(cavity, it, openedFaces) }
        }?.let { checked(it, asked) }
    }

    fun checked(made: Body, precision: Tolerance): Body? {
        val cavityPrefix = "$name.c"
        val carved = made.faces.any { it.name.value.startsWith(cavityPrefix) && body.faceNamed(it.name) == null }
        val minVol = fit.linear * fit.linear * fit.linear
        val hollowed = MassProperties.taken(body, made, body.bounds) > minVol
        return made.takeIf { carved && hollowed && BodyCheck.soundSince(it, listOf(body), precision) }
    }

    fun shouldDeferOpen(): Boolean {
        val openFace = openedFaces.singleOrNull() ?: return false
        return when (val s = openFace.surface) {
            is BSplineSurface -> body.facesBeside(openFace).any { it.surface is BSplineSurface }
            is Cone -> !canUseCoaxialOutwardCap(openFace, s.frame, fit)
            is Cylinder -> !canUseCoaxialOutwardCap(openFace, s.frame, fit)
            is Torus -> openFace.edges.any { it.curve is BSplineCurve }
            else -> false
        }
    }

    fun deferredOpenTools(openFace: Face, openedCap: (Face) -> Body?): Pair<Body, Body>? {
        val quarter = 0.25
        val half = 0.5
        val back = thickness * quarter
        val innerCut = back * half
        val cap = if (openFace.surface is BSplineSurface) {
            openFace.openingSlab(thickness, -back, fit) ?: openedCap(openFace)
        } else {
            openedCap(openFace)
        }
        val wIn = if (openFace.surface is BSplineSurface) {
            openFace.openingSlab(back, -innerCut, fit)
        } else {
            CurvedOffsetSlab.slabBetween(body, openFace, -innerCut, back, fit)
        }
        return if (cap != null && wIn != null) cap to wIn else null
    }

    fun clipCapByGlobals(cap: Body, appliedPlanes: List<Face>, compact: (Body) -> Body): Body {
        var cur = cap
        for (gp in appliedPlanes) {
            val cb = safeBounds(cur) ?: break
            val hs = inwardHalfSpace(gp, thickness, cb, fit) ?: continue
            cur = safeIntersect(cur, hs, fit)?.takeIf { !it.isEmpty }?.let(compact) ?: cur
        }
        return cur
    }

    fun finishDeferredOpen(cInner: Body, trimmedCap: Body, wIn: Body): Body? {
        val core = safeSubtract(cInner, wIn, fit)?.takeIf { !it.isEmpty && isCoreStrictlyInsideBody(it, body, fit) }
        val direct = core?.let {
            val closed = carriedBody(body, emptyMap(), reversedVoidFaces(it, "$name.c"))
            safeSubtract(closed, renameAll(trimmedCap, "$name.co"), fit)
                ?.takeIf { made -> !made.isEmpty && BodyCheck.soundSince(made, listOf(body), fit) }
        }
        return direct ?: safeUnion(cInner, trimmedCap, fit)?.let(::finishCavity)
    }

    fun finishCavity(cavity: Body, flush: Face? = null): Body? {
        if (open.isEmpty()) {
            finishClosedCavity(cavity)?.let { return it }
        } else if (flush?.surface !is Cylinder && body.faces.any { it.surface is BSplineSurface }) {
            finishWithMouthSplit(cavity)?.let { return it }
        }
        return cutCavity(body, renameAll(cavity, "$name.c"), fit)
            ?: finishCavityShells(body, cavity, openedFaces, name, fit)
    }

    fun finishClosedCavity(cavity: Body): Body? {
        val clearOfSkin = cavity.faces.none { cf -> body.anyFaceMeeting(cf.bounds, fit.linear) }
        val inside = if (clearOfSkin) {
            cavity.shells.all { sh ->
                val sample = sh.first().interiorPoints().firstOrNull() ?: sh.first().edges.first().midpoint
                body.locate(sample, fit) == Containment.INSIDE
            }
        } else {
            isCoreStrictlyInsideBody(cavity, body, fit)
        }
        if (!inside) return null
        val direct = carriedBody(body, emptyMap(), reversedVoidFaces(cavity, "$name.c"))
        return direct.takeIf { BodyCheck.wholeSince(it, listOf(body), fit) }
    }

    private fun finishWithMouthSplit(cavity: Body): Body? {
        if (openedFaces.size != 1) return null
        val cutters = thinWallMouthCutters() ?: halfSpaceMouthCutters(cavity)
        cutters?.let { (inner, mouth) -> applyMouthSplit(cavity, inner, mouth) }?.let { return it }
        val local = localMouth(openedFaces.single(), thickness, name, fit) { cavity.anyFaceMeeting(it, fit.linear) }
        return local?.let { (inner, mouth) -> applyMouthSplit(cavity, inner, mouth) }
    }

    private fun thinWallMouthCutters(): Pair<Body, Body>? {
        val openFace = openedFaces.singleOrNull()?.takeIf { it.loops.size == 1 } ?: return null
        val outScale = 1.25
        val inShortScale = 0.35
        val inLongScale = 0.65
        val outCap = when (openFace.surface) {
            is Cylinder, is Cone, is Torus -> AnalyticWalls(thickness * outScale, fit).outwardCap(openFace)
            else -> null
        } ?: return null
        val wIn = AnalyticWalls(thickness * inShortScale, fit).wallSolid(openFace)?.let { safeUnion(outCap, it, fit) }
        val wMouth = AnalyticWalls(thickness * inLongScale, fit).wallSolid(openFace)?.let { safeUnion(outCap, it, fit) }
        return if (wIn != null && wMouth != null) wIn to wMouth else null
    }

    private fun halfSpaceMouthCutters(cavity: Body): Pair<Body, Body>? {
        val ob = openedFaces.map { it.bounds }.reduce(::unionAabb)
        val bb = body.bounds
        val eps = thickness + fit.linear
        val pad = thickness * 2.0
        val outer = bb.grown(pad)
        val inFactor = 0.16
        val half = 0.5
        val pads = eps to (thickness * inFactor to thickness * half)
        val maxShare = 0.6
        val best = listOf(0, 1, 2)
            .mapNotNull { axis -> axisSlabPair(outer, bb, ob, axis, pads) }
            .minByOrNull { (_, mouthBox) -> cavity.faces.count { it.bounds.overlaps(mouthBox) } }
            ?.takeIf { (_, mouthBox) -> cavity.faces.count { it.bounds.overlaps(mouthBox) } < cavity.faces.size * maxShare }
            ?: return null
        val wIn = boxFromAabb(best.first, "$name.hsin", fit)
        val wMouth = boxFromAabb(best.second, "$name.hsm", fit)
        return if (wIn != null && wMouth != null) wIn to wMouth else null
    }

    private fun axisSlabPair(outer: Aabb, bb: Aabb, ob: Aabb, axis: Int, pads: Pair<Double, Pair<Double, Double>>): Pair<Aabb, Aabb>? {
        val (eps, cutPads) = pads
        val (inPad, mouthPad) = cutPads
        val (oMin, oMax) = axisRange(ob, axis)
        val (bMin, bMax) = axisRange(bb, axis)
        val (xMin, xMax) = axisRange(outer, axis)
        val touchesLow = oMin <= bMin + eps
        val touchesHigh = oMax >= bMax - eps
        val maxAxisShare = 0.15
        if ((touchesLow && touchesHigh) || (oMax - oMin) > (bMax - bMin) * maxAxisShare) return null
        val inLo = if (touchesLow) xMin else max(xMin, oMin - inPad)
        val inHi = if (touchesHigh) xMax else min(xMax, oMax + inPad)
        val mLo = if (touchesLow) xMin else max(xMin, oMin - mouthPad)
        val mHi = if (touchesHigh) xMax else min(xMax, oMax + mouthPad)
        return replaceAxisRange(outer, axis, inLo, inHi) to replaceAxisRange(outer, axis, mLo, mHi)
    }

    private fun axisRange(box: Aabb, axis: Int): Pair<Double, Double> = when (axis) {
        0 -> box.min.x to box.max.x
        1 -> box.min.y to box.max.y
        else -> box.min.z to box.max.z
    }

    private fun replaceAxisRange(outer: Aabb, axis: Int, lo: Double, hi: Double): Aabb = when (axis) {
        0 -> Aabb(Vec3(lo, outer.min.y, outer.min.z), Vec3(hi, outer.max.y, outer.max.z))
        1 -> Aabb(Vec3(outer.min.x, lo, outer.min.z), Vec3(outer.max.x, hi, outer.max.z))
        else -> Aabb(Vec3(outer.min.x, outer.min.y, lo), Vec3(outer.max.x, outer.max.y, hi))
    }

    private fun applyMouthSplit(cavity: Body, wIn: Body, wMouth: Body): Body? {
        val core = safeSubtract(cavity, wIn, fit)?.takeIf { !it.isEmpty && isCoreStrictlyInsideBody(it, body, fit) } ?: return null
        val mouth = safeIntersect(cavity, wMouth, fit)?.takeIf { !it.isEmpty && it.faces.size < cavity.faces.size } ?: return null
        val closed = carriedBody(body, emptyMap(), reversedVoidFaces(core, "$name.c"))
        return cutCavity(closed, renameAll(mouth, "$name.cm"), fit)
            ?.takeIf { !it.isEmpty && BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun reversedVoidFaces(core: Body, prefix: String): List<Face> {
        val sections = VoidSections(fit, core::facesOn)
        val corners = CavityCorners(core::edgesEnding, core::facesOn)
        return core.faces.mapIndexedNotNull { i, face ->
            if (sections.collapsed(face)) return@mapIndexedNotNull null
            Face(face.surface, !face.forward, face.loops.map(corners::reversed), FaceName("$prefix$i"))
        }
    }

    private fun renameAll(current: Body, prefix: String): Body {
        val corners = CavityCorners(current::edgesEnding, current::facesOn)
        val faces = current.faces.mapIndexed { i, face ->
            Face(face.surface, face.forward, face.loops.map(corners::adjusted), FaceName("$prefix$i"))
        }
        return Body(faces)
    }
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

internal fun cutSmoothRegion(region: List<Face>, fit: Tolerance, back: Double, holds: (Face) -> Boolean, cut: (Double) -> Body?): Body? {
    if (back <= 0.0) return cut(0.0)
    // A surviving spline gives the wall an exact outer face even on a loose import.
    val flush = fit.linear > LOOSEST_FIT && region.any { it.surface is BSplineSurface && holds(it) }
    return if (flush) cut(0.0) ?: cut(back) else cut(back) ?: cut(0.0)
}

internal class RimSlabs(private val walls: Set<Face>, private val build: (List<Face>) -> Body?) {
    // Each spline seeds at most one region, so only regions touching the opening keep a tool.
    private val bySeed = mutableMapOf<Face, Body>()

    fun prepare(region: List<Face>): Boolean {
        if (walls.isEmpty() || region.none { it in walls }) return true
        bySeed[region.first()] = build(region) ?: return false
        return true
    }

    operator fun get(region: List<Face>): Body? = bySeed[region.first()]
}

private class SmoothRegionTrimmer(
    private val body: Body,
    private val thickness: Double,
    private val fit: Tolerance,
    private val compact: (Body) -> Body,
    private val opening: RimOpening?,
    private val onSlabBuilt: (List<Face>, Body) -> Unit = { _, _ -> },
) {
    private val rims = opening?.rims.orEmpty()
    private val byWall = rims.keys.groupBy(rims::getValue)
    private val extended = mutableSetOf<Face>()
    private val slabs = RimSlabs(byWall.keys, ::preferredSlab)

    fun covered(smooth: Set<Face>) = rims.values.all { it !in smooth || it in extended }

    private fun extension(region: List<Face>): Map<Edge, Face> {
        val face = opening?.face ?: return emptyMap()
        return region.flatMap { byWall[it].orEmpty() }.associateWith { face }
    }

    fun findRegions(local: List<Face>, handled: Set<Face>): List<List<Face>>? {
        val seeds = local.filter { it.surface is BSplineSurface && it !in handled }
            .sortedBy { it.bounds.size.length }
        if (seeds.isEmpty()) return emptyList()
        val allowed = local.filter { it !in handled && canJoinSmoothRegion(it, thickness, fit) }.toMutableSet()
        return collectRegions(seeds, allowed, handled)
    }

    fun trimRegions(start: Body, regions: List<List<Face>>, handled: MutableSet<Face>): Body {
        val active = regions.filter { reg -> reg.none { it in handled } }.sortedByDescending { it.size }
        if (active.isEmpty()) return start
        val joined = if (opening == null && active.size > 1) sharedWalls(active) else emptyList()
        val cut = mutableSetOf<Int>()
        val trimmed = joined.fold(start) { hollow, wall ->
            subtractSharedWall(hollow, wall)?.also {
                handled += wall.faces
                cut += wall.regions
            } ?: hollow
        }
        val remaining = if (cut.isEmpty()) active else active.filterIndexed { i, _ -> i !in cut }
        val result = trimSeparate(trimmed, remaining, handled)
        if (opening != null) extended += active.flatten().filter { it in byWall && it in handled }
        return result
    }

    private fun subtractSharedWall(hollow: Body, wall: SharedWall): Body? {
        whileWanted(::wantedStill)
        val slab = wall.slab(thickness, fit)?.takeIf { BodyCheck.findings(it, fit).isEmpty() } ?: return null
        val cut = safeSubtract(hollow, slab, fit)?.takeUnless { it.isEmpty } ?: return null
        onSlabBuilt(wall.faces, slab)
        return compact(cut)
    }

    private fun trimSeparate(start: Body, active: List<List<Face>>, handled: MutableSet<Face>): Body {
        val batchThreshold = 4
        return if (active.size >= batchThreshold) {
            subtractBatchedRegions(start, active, handled)
        } else {
            active.fold(start) { acc, region ->
                whileWanted(::wantedStill)
                subtractRegion(acc, region)?.let {
                    handled += region
                    compact(it)
                } ?: acc
            }
        }
    }

    private fun collectRegions(seeds: List<Face>, allowed: MutableSet<Face>, handled: Set<Face>): List<List<Face>>? {
        val visited = LinkedHashSet<Face>()
        val regions = mutableListOf<List<Face>>()
        for (seed in seeds) {
            whileWanted(::wantedStill)
            if (seed !in handled && seed !in visited && seed in allowed) {
                val region = collectSmoothRegion(body, seed, allowed)
                visited += region
                allowed -= region.filter { it.surface is BSplineSurface }.toSet()
                if (region.size < 2) continue
                if (!slabs.prepare(region)) return null
                regions += region
            }
        }
        return regions
    }

    private fun subtractBatchedRegions(start: Body, regions: List<List<Face>>, handled: MutableSet<Face>): Body =
        SmoothRegionBatcher(fit, ::buildPreferredSlab, ::subtractRegion, compact)
            .subtractAll(start, regions, handled)

    private fun buildPreferredSlab(region: List<Face>): Body? = (slabs[region] ?: preferredSlab(region))?.also { onSlabBuilt(region, it) }

    private fun preferredSlab(region: List<Face>): Body? {
        val back = safeRegionBack(region, thickness, fit)
        val outDist = if (back > 0.0) back else 0.0
        val edges = extension(region)
        return outcomeOf { SmoothSlabBuilder(region, outDist, -thickness, fit, true, edges).build() }.orNull()
            ?.takeIf { edges.isEmpty() || BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun subtractRegion(hollow: Body, region: List<Face>, triedPreferred: Boolean = false): Body? {
        if (extension(region).isNotEmpty()) {
            if (triedPreferred) return null
            return buildPreferredSlab(region)?.let { safeSubtract(hollow, it, fit) }?.takeUnless { it.isEmpty }
        }
        val back = safeRegionBack(region, thickness, fit)
        val preferredOut = if (back > 0.0) back else 0.0
        return cutSmoothRegion(region, fit, back, hollow::holds) { outDist ->
            whileWanted(::wantedStill)
            // Move the shared trim with the region before projecting each rim onto its fitted face.
            subtractSlab(hollow, region, buildSmoothRegionSlab(region, outDist, -thickness, fit))
                ?: if (triedPreferred && outDist == preferredOut) {
                    null
                } else {
                    subtractSlab(hollow, region, buildSmoothRegionSlab(region, outDist, -thickness, fit, exact = true))
                }
        }
    }

    private fun subtractSlab(hollow: Body, region: List<Face>, slab: Body?): Body? {
        if (slab == null || BodyCheck.findings(slab, fit).isNotEmpty()) return null
        onSlabBuilt(region, slab)
        return safeSubtract(hollow, slab, fit)?.takeUnless { it.isEmpty }
    }
}

private fun shouldTrimNonSmoothFirst(body: Body, regions: List<List<Face>>, smoothFaces: Set<Face>): Boolean {
    val multiRegionThreshold = 4
    val microFactor = 4.0
    return regions.size >= multiRegionThreshold &&
        body.fit > LOOSEST_FIT &&
        smoothFaces.any { sf -> sf.edges.any { e -> e.startVertex.position.distanceTo(e.endVertex.position) <= body.fit * microFactor } }
}

private fun singletonBsplineSlab(face: Face, thickness: Double, fit: Tolerance): Body? {
    val back = safeRegionBack(listOf(face), thickness, fit)
    return buildSmoothRegionSlab(listOf(face), if (back > 0.0) back else 0.0, -thickness, fit, exact = true)
        ?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
}

private fun isFaceClearOfGlobals(
    face: Face,
    appliedPlanes: List<Face>,
    appliedCyls: List<Cylinder>,
    thickness: Double,
    fit: Tolerance,
): Boolean {
    if (appliedPlanes.isEmpty()) return false
    val sampleSteps = 8
    val pts = face.edges.flatMap { e ->
        (0..sampleSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / sampleSteps) }
    } + face.interiorPoints()
    if (pts.isEmpty()) return false
    val marginFactor = 4.0
    val margin = thickness + fit.linear * marginFactor
    val limits = thickness to margin
    return appliedPlanes.any { gp -> appliedCyls.any { gc -> clearOfPlaneAndCyl(pts, limits, gp, gc, fit) } } ||
        appliedPlanes.indices.any { i ->
            (i + 1 until appliedPlanes.size).any { j ->
                clearOfTwoPlanes(pts, limits, appliedPlanes[i], appliedPlanes[j], fit)
            }
        }
}

private fun clearOfPlaneAndCyl(pts: List<Vec3>, limits: Pair<Double, Double>, gp: Face, gc: Cylinder, fit: Tolerance): Boolean {
    val (thickness, margin) = limits
    val p = gp.surface as Plane
    val c = (p.frame.z cross gc.frame.z).length
    if (c >= 1.0 - fit.angular) return false
    val sign = if (gp.forward) 1.0 else -1.0
    return pts.all { pt ->
        val u = p.signedDistance(pt) * sign + thickness
        val v = gc.signedDistance(pt) + thickness
        coupledExcessDistance(u, v, c) > margin
    }
}

private fun clearOfTwoPlanes(pts: List<Vec3>, limits: Pair<Double, Double>, ga: Face, gb: Face, fit: Tolerance): Boolean {
    val (thickness, margin) = limits
    val pa = ga.surface as Plane
    val pb = gb.surface as Plane
    val signA = if (ga.forward) 1.0 else -1.0
    val signB = if (gb.forward) 1.0 else -1.0
    val alpha = (pa.frame.z * signA) dot (pb.frame.z * signB)
    if (alpha >= 1.0 - fit.angular || alpha <= -1.0 + fit.angular) return false
    return pts.all { pt ->
        val u = pa.signedDistance(pt) * signA + thickness
        val v = pb.signedDistance(pt) * signB + thickness
        coupledExcessDistance(u, v, alpha) > margin
    }
}

private fun RoundedShoulders.concaveHoleCylWall(body: Body, face: Face, bores: BoreEnds, thickness: Double, fit: Tolerance): Body? {
    val cyl = face.surface as Cylinder
    val samples = edgeSamples(listOf(face))
    val rawAxial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cyl.frame, fit) }
    val lon = rawAxial?.let { angularSpan(samples, cyl.frame, fit) }?.takeIf { it.sweep > fit.angular }
    val fullMargin = 0.1
    val valid = rawAxial != null && lon != null && lon.sweep < TWO_PI - fullMargin &&
        concaveCylGapsFree(body, cyl, rawAxial to lon, thickness, fit)
    if (!valid) return null
    val quarter = 0.25
    val back = min(thickness * quarter, cyl.radius * quarter)
    val ends = stops(face, cyl)
    val below = if (ends.any { abs(it - rawAxial.zMin) <= fit.linear }) 0.0 else back
    val above = if (ends.any { abs(it - rawAxial.zMax) <= fit.linear }) 0.0 else back
    if (ends.isEmpty()) bores.recessed(face, cyl, (rawAxial.zMin - below)..(rawAxial.zMax + above), thickness)?.let { return it }
    val height = rawAxial.zMax - rawAxial.zMin + (below + above)
    val frame = Frame(cyl.frame.origin + cyl.frame.z * (rawAxial.zMin - below), cyl.frame.x, cyl.frame.y)
    return Solids.extrude(Profile.circle(cyl.radius + thickness), frame, height, "shell.ch", fit).orNull()
}

private fun concaveCylGapsFree(body: Body, cyl: Cylinder, spans: Pair<AxialSpan, AngleSpan>, thickness: Double, fit: Tolerance): Boolean {
    val (axial, lon) = spans
    val steps = 24
    val stepA = TWO_PI / steps
    val half = 0.5
    val zMid = (axial.zMin + axial.zMax) * half
    val rCheck = cyl.radius + thickness
    val zs = listOf(axial.zMin, zMid, axial.zMax)
    return (0 until steps).all { i ->
        val a = stepA * i
        val dStart = ((a - lon.start) % TWO_PI + TWO_PI) % TWO_PI
        if (dStart <= lon.sweep + stepA) {
            true
        } else {
            val radial = cyl.frame.x * cos(a) + cyl.frame.y * sin(a)
            zs.all { z -> body.locate(cyl.frame.origin + cyl.frame.z * z + radial * rCheck, fit) == Containment.OUTSIDE }
        }
    }
}

// First-fit coloring in input order gives exactly the batches obtained by repeatedly taking a disjoint subsequence.
internal fun shellBatches(boxes: List<Aabb>, conflict: (Int, Int) -> Boolean = { _, _ -> true }): List<List<Int>> {
    val index = BoxTree(boxes)
    val placed = IntArray(boxes.size)
    val blocked = IntArray(boxes.size) { -1 }
    val batches = mutableListOf<MutableList<Int>>()
    boxes.forEachIndexed { i, box ->
        whileWanted(::wantedStill)
        for (earlier in index.overlapping(box, 0.0)) {
            if (earlier >= i) break
            val group = placed[earlier]
            if (blocked[group] != i && conflict(i, earlier)) blocked[group] = i
        }
        var group = 0
        while (blocked[group] == i) group++
        if (group == batches.size) batches.add(mutableListOf())
        batches[group].add(i)
        placed[i] = group
    }
    return batches
}

internal class SmoothRegionBatcher(
    private val fit: Tolerance,
    private val buildPreferred: (List<Face>) -> Body?,
    private val subtractOne: (Body, List<Face>, Boolean) -> Body?,
    private val compact: (Body) -> Body,
) {
    fun subtractAll(start: Body, regions: List<List<Face>>, handled: MutableSet<Face>): Body {
        val built = regions.mapNotNull { reg ->
            whileWanted(::wantedStill)
            buildPreferred(reg)?.let { slab -> safeBounds(slab)?.let { Triple(reg, slab, it) } }
        }
        var hollow = start
        val padFactor = 4.0
        val padDist = fit.linear * padFactor
        val batches = shellBatches(built.map { it.third.grown(padDist) }) { index, earlier ->
            val previous = built[earlier].second
            built[index].second.faces.any { previous.anyFaceMeeting(it.bounds, padDist) }
        }
        for (batch in batches) {
            if (hollow.isEmpty) break
            whileWanted(::wantedStill)
            hollow = applyBatch(hollow, batch.map { built[it].first to built[it].second }, handled)
        }
        val builtRegions = built.map { it.first }.toSet()
        for (reg in regions) {
            whileWanted(::wantedStill)
            if (reg !in builtRegions && reg.none { it in handled }) {
                subtractOne(hollow, reg, false)?.let {
                    handled += reg
                    hollow = compact(it)
                }
            }
        }
        return hollow
    }

    private fun applyBatch(start: Body, items: List<Pair<List<Face>, Body>>, handled: MutableSet<Face>): Body {
        if (items.isEmpty() || start.isEmpty) return start
        if (items.size == 1) {
            val (reg, slab) = items.single()
            val direct = if (BodyCheck.findings(slab, fit).isEmpty()) safeSubtract(start, slab, fit)?.takeIf { !it.isEmpty } else null
            return (direct ?: subtractOne(start, reg, true))?.let {
                handled += reg
                compact(it)
            } ?: start
        }
        val compound = CompoundTool(items.map { it.second })
        val merged = safeSubtract(start, compound, fit)?.takeIf { !it.isEmpty }
        if (merged != null) {
            for ((reg, _) in items) handled += reg
            return compact(merged)
        }
        val mid = items.size / 2
        val afterLeft = applyBatch(start, items.take(mid), handled)
        return applyBatch(afterLeft, items.drop(mid), handled)
    }
}

/**
 * Carves small convex BSpline fillets whose full `-thickness` offset folds by stepping to their maximal non-folding
 * inward offset in disjoint compound batches, accepting a face only once no inward normal ray reaches the cavity.
 */
private class FoldingBsplineCarver(
    private val body: Body,
    private val thickness: Double,
    private val fit: Tolerance,
    private val compact: (Body) -> Body,
) {
    fun carve(start: Body, faces: List<Face>, handled: MutableSet<Face>): Body? {
        var hollow = start
        val toCarve = mutableListOf<Pair<Face, Body>>()
        for (f in faces) {
            whileWanted(::wantedStill)
            if (f in handled) continue
            val cleared = clearPockets(hollow, f)
            hollow = cleared.first
            if (cleared.second) {
                handled += f
            } else {
                val slab = buildNonFoldingSlab(f) ?: return null
                toCarve += f to slab
            }
        }
        if (toCarve.isNotEmpty()) {
            hollow = subtractSteppedBatches(hollow, toCarve, handled)
        }
        return hollow.takeIf { faces.all { f -> f in handled } }
    }

    private fun clearPockets(hollow: Body, face: Face): Pair<Body, Boolean> {
        if (isNormalSlabClear(hollow, face, thickness, fit)) return hollow to true
        val cut = WallPockets(face, thickness, fit).removeFrom(hollow)
        return cut to (cut !== hollow && isNormalSlabClear(cut, face, thickness, fit))
    }

    private fun buildNonFoldingSlab(f: Face): Body? {
        val dSafe = safeNonFoldingDepth(f, thickness)
        val minFactor = 4.0
        if (dSafe <= fit.linear * minFactor) return fullDepthTrimmedSlab(f)
        val half = 0.5
        val quarter = 0.25
        val back = min(dSafe * half, thickness * quarter)
        return buildSmoothRegionSlab(listOf(f), back, -dSafe, fit, exact = true)?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            ?: CurvedOffsetSlab.slabBetween(body, f, back, -dSafe, fit)
            ?: buildSmoothRegionSlab(listOf(f), 0.0, -dSafe, fit, exact = true)?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            ?: CurvedOffsetSlab.slabOf(body, f, -dSafe, fit)
            ?: fullDepthTrimmedSlab(f)
    }

    private fun fullDepthTrimmedSlab(f: Face): Body? {
        val back = safeRegionBack(listOf(f), thickness, fit)
        val withBack = if (back > 0.0) buildSmoothRegionSlab(listOf(f), back, -thickness, fit, exact = true) else null
        return withBack?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            ?: buildSmoothRegionSlab(listOf(f), 0.0, -thickness, fit, exact = true)?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun subtractSteppedBatches(start: Body, items: List<Pair<Face, Body>>, handled: MutableSet<Face>): Body {
        var hollow = start
        val remaining = items.mapNotNull { item -> safeBounds(item.second)?.let { item to it } }.toMutableList()
        val batchCap = 8
        val padFactor = 4.0
        val padDist = fit.linear * padFactor
        while (remaining.isNotEmpty() && !hollow.isEmpty) {
            whileWanted(::wantedStill)
            val batch = packSteppedBatch(remaining, batchCap, padDist)
            if (batch.isEmpty()) break
            hollow = applySteppedBatch(hollow, batch, handled)
        }
        return hollow
    }

    private fun packSteppedBatch(remaining: MutableList<Pair<Pair<Face, Body>, Aabb>>, cap: Int, padDist: Double): List<Pair<Face, Body>> {
        val batch = mutableListOf<Pair<Face, Body>>()
        val used = mutableListOf<Aabb>()
        val iter = remaining.iterator()
        while (iter.hasNext() && batch.size < cap) {
            val (item, box) = iter.next()
            val padded = box.grown(padDist)
            if (used.none { it.overlaps(padded) }) {
                batch += item
                used += padded
                iter.remove()
            }
        }
        return batch
    }

    private fun applySteppedBatch(start: Body, batch: List<Pair<Face, Body>>, handled: MutableSet<Face>): Body {
        if (batch.size == 1) return applySteppedSingle(start, batch.single(), handled)
        val compound = CompoundTool(batch.map { it.second })
        val merged = safeSubtract(start, compound, fit)?.takeIf { !it.isEmpty }
        if (merged != null && batch.all { (f, _) -> !hasInwardRayInside(merged, f, thickness, fit) }) {
            for ((f, _) in batch) handled += f
            return compact(merged)
        }
        return batch.fold(start) { cur, item -> applySteppedSingle(cur, item, handled) }
    }

    private fun applySteppedSingle(start: Body, item: Pair<Face, Body>, handled: MutableSet<Face>): Body {
        val (f, slab) = item
        whileWanted(::wantedStill)
        val sub = safeSubtract(start, slab, fit)?.takeIf { !it.isEmpty }
            ?: fallbackZeroShiftSlab(f)?.let { safeSubtract(start, it, fit)?.takeIf { r -> !r.isEmpty } }
        val cleared = sub?.takeIf { !hasInwardRayInside(it, f, thickness, fit) }
            ?: fullDepthTrimmedSlab(f)?.let { safeSubtract(start, it, fit) }
                ?.takeIf { !it.isEmpty && !hasInwardRayInside(it, f, thickness, fit) }
        return if (cleared != null) {
            handled += f
            compact(cleared)
        } else {
            start
        }
    }

    private fun fallbackZeroShiftSlab(f: Face): Body? {
        val dSafe = safeNonFoldingDepth(f, thickness)
        val minFactor = 4.0
        if (dSafe <= fit.linear * minFactor) return null
        return buildSmoothRegionSlab(listOf(f), 0.0, -dSafe, fit, exact = true)?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            ?: CurvedOffsetSlab.slabOf(body, f, -dSafe, fit)
    }
}

private fun isFoldingInwardBspline(face: Face, thickness: Double): Boolean {
    val surf = face.surface as? BSplineSurface ?: return false
    return cachedFoldsOffset(surf, if (face.forward) -thickness else thickness)
}

private fun safeNonFoldingDepth(face: Face, thickness: Double): Double {
    val surf = face.surface as BSplineSurface
    val sign = if (face.forward) -1.0 else 1.0
    val steps = 8
    val half = 0.5
    val margin = 0.85
    var lo = 0.0
    var hi = thickness
    repeat(steps) {
        val mid = (lo + hi) * half
        if (cachedFoldsOffset(surf, sign * mid)) hi = mid else lo = mid
    }
    return lo * margin
}

private fun faceProbePoints(face: Face): List<Vec3> {
    val edgeSteps = 8
    val edgePts = face.edges.flatMap { e ->
        (0..edgeSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / edgeSteps) }
    }
    return face.interiorPoints() + edgePts
}

private fun hasRayInside(hollow: Body, face: Face, signedDepth: Double, fit: Tolerance): Boolean {
    val pts = face.interiorPoints() + face.edges.map { it.midpoint }
    if (pts.isEmpty()) return true
    val f0 = 0.05
    val f1 = 0.25
    val f2 = 0.50
    val f3 = 0.75
    val f4 = 0.90
    val fractions = listOf(f0, f1, f2, f3, f4)
    return pts.any { p ->
        val n = face.normalAt(p)
        fractions.any { frac -> hollow.locate(p + n * (signedDepth * frac), fit) == Containment.INSIDE }
    }
}

private fun hasInwardRayInside(hollow: Body, face: Face, thickness: Double, fit: Tolerance): Boolean =
    hasRayInside(hollow, face, -thickness, fit)

private fun isNormalSlabClear(hollow: Body, face: Face, thickness: Double, fit: Tolerance, sign: Double = -1.0): Boolean {
    val fb = face.bounds.grown(thickness + fit.linear)
    val near = hollow.facesMeeting(fb, fit.linear)
    if (near.isEmpty()) {
        val probe = face.edges.firstOrNull()?.midpoint ?: fb.center
        return hollow.locate(probe, fit) == Containment.OUTSIDE
    }
    val pts = faceProbePoints(face)
    if (pts.isEmpty() || hasRayInside(hollow, face, sign * thickness, fit)) return false
    val clearDist = thickness - fit.linear
    return !nearFacePenetrates(near, pts, face, Triple(clearDist, thickness + fit.linear, sign), fit) &&
        !nearEdgePenetrates(near, fb, face, clearDist to sign, fit)
}

private fun nearFacePenetrates(
    near: List<Face>,
    pts: List<Vec3>,
    face: Face,
    spec: Triple<Double, Double, Double>,
    fit: Tolerance,
): Boolean {
    val (clearDist, growDist, sign) = spec
    return pts.any { p ->
        val n = face.normalAt(p) * sign
        near.any { nf ->
            if (!nf.bounds.grown(growDist).contains(p)) {
                false
            } else {
                val proj = nf.surface.point(nf.surface.parameters(p))
                val v = proj - p
                v.length < clearDist && (v dot n) > fit.linear && nf.locate(proj, fit) != Containment.OUTSIDE
            }
        }
    }
}

private fun nearEdgePenetrates(near: List<Face>, fb: Aabb, face: Face, spec: Pair<Double, Double>, fit: Tolerance): Boolean {
    val (clearDist, sign) = spec
    val edgeSteps = 8
    val seen = LinkedHashSet<Edge>()
    for (nf in near) {
        for (e in nf.edges) {
            if (!seen.add(e) || !e.bounds.overlaps(fb)) continue
            val hits = (0..edgeSteps).any { i ->
                val q = e.curve.point(e.start + (e.end - e.start) * i / edgeSteps)
                val proj = face.surface.point(face.surface.parameters(q))
                val v = q - proj
                v.length < clearDist && face.locate(proj, fit) != Containment.OUTSIDE &&
                    (v dot (face.normalAt(proj) * sign)) > -fit.linear
            }
            if (hits) return true
        }
    }
    return false
}

private fun isCoreStrictlyInsideBody(inner: Body, outer: Body, fit: Tolerance): Boolean {
    val shellsInside = inner.shells.all { sh ->
        val sample = sh.first().interiorPoints().firstOrNull() ?: sh.first().edges.firstOrNull()?.midpoint ?: return@all false
        outer.locate(sample, fit) == Containment.INSIDE
    }
    if (!shellsInside) return false
    return inner.faces.none { cf ->
        val p = cf.interiorPoints().firstOrNull() ?: cf.edges.firstOrNull()?.midpoint ?: return@none false
        outer.facesMeeting(cf.bounds, fit.linear).any { of ->
            val proj = of.surface.point(of.surface.parameters(p))
            proj.distanceTo(p) <= fit.linear && of.locate(proj, fit) != Containment.OUTSIDE
        }
    }
}

internal object CavityShells {
    fun finish(body: Body, cavity: Body, openedFaces: List<Face>, name: String, fit: Tolerance): Body? =
        finishCavityShells(body, cavity, openedFaces, name, fit)
}

private fun finishCavityShells(body: Body, cavity: Body, openedFaces: List<Face>, name: String, fit: Tolerance): Body? {
    val shells = cavity.shells
    if (shells.size <= 1) return null
    val minVol = fit.linear * fit.linear * fit.linear
    val sliverShare = 1e-4
    val interiorFaces = mutableListOf<Face>()
    val touchingShells = mutableListOf<Pair<Body, Double>>()
    var totalVol = 0.0
    var faceIdx = 0
    for (sh in shells) {
        val shBody = Body(sh.map { f -> Face(f.surface, f.forward, f.loops, FaceName("$name.c${faceIdx++}")) })
        val shVol = MassProperties.of(shBody).volume
        totalVol += shVol
        if (shVol <= minVol) continue
        if (isShellStrictlyInsideBody(shBody, body, fit)) {
            interiorFaces += shBody.faces.map { f -> Face(f.surface, !f.forward, f.loops.map(Loop::reversed), f.name) }
        } else {
            touchingShells += shBody to shVol
        }
    }
    val afterTouching = subtractTouchingShells(body, touchingShells, openedFaces, totalVol * sliverShare, fit) ?: return null
    return if (interiorFaces.isEmpty()) afterTouching else carriedBody(afterTouching, emptyMap(), interiorFaces)
}

private fun isShellStrictlyInsideBody(shellBody: Body, body: Body, fit: Tolerance): Boolean {
    val first = shellBody.faces.firstOrNull() ?: return false
    val sample = first.interiorPoints().firstOrNull() ?: first.edges.firstOrNull()?.midpoint ?: return false
    if (body.locate(sample, fit) != Containment.INSIDE) return false
    return shellBody.edges.all { e ->
        val p = e.midpoint
        body.facesMeeting(e.bounds, fit.linear).none { bf ->
            val proj = bf.surface.point(bf.surface.parameters(p))
            proj.distanceTo(p) <= fit.linear && bf.locate(proj, fit) != Containment.OUTSIDE
        }
    }
}

private fun subtractTouchingShells(
    body: Body,
    shells: List<Pair<Body, Double>>,
    openedFaces: List<Face>,
    maxSliverVol: Double,
    fit: Tolerance,
): Body? {
    var cur = body
    for ((sh, shVol) in shells) {
        whileWanted(::wantedStill)
        val sub = (
            safeSubtract(cur, sh, fit)
                ?: if (body.fit > fit.linear) safeSubtract(cur, sh, fit.copy(linear = body.fit)) else null
            )?.takeIf { !it.isEmpty }
        if (sub != null) {
            cur = sub
        } else {
            val touchesOpen = sh.faces.any { cf -> openedFaces.any { of -> cf.bounds.overlaps(of.bounds.grown(fit.linear)) } }
            val isCornerSliver = !touchesOpen && shVol < maxSliverVol
            if (!isCornerSliver) return null
        }
    }
    return cur
}

/** Builds clean analytic wall solids and outward caps for Cylinder, Cone, Torus, and Sphere faces. */
private class AnalyticWalls(
    private val thickness: Double,
    private val fit: Tolerance,
    private val tapers: TaperedRims? = null,
    private val stops: CylinderStops? = null,
    private val crossings: CrossingCones? = null,
    private val rims: TorusStops? = null,
) {
    fun wallSolid(face: Face, sector: CylinderSides.Sector? = null, floor: Face? = null): Body? = when (val s = face.surface) {
        is Cylinder -> cylinderWallSolid(face, s, sector, floor)
        is Cone -> coneWallSolid(listOf(face), s, face.forward)
        is Torus -> torusWallSolid(listOf(face), s, face.forward)
        is Sphere -> sphereWallSolid(face, s)
        else -> null
    }

    fun outwardWallSolid(face: Face): Body? = when (val s = face.surface) {
        is Cylinder -> outwardCylinderWall(face, s)
        is Cone -> coneWallSolid(listOf(face), s, !face.forward, zExt = 0.0, allowAxExt = false)
        is Torus -> torusWallSolid(listOf(face), s, !face.forward)
        is Sphere -> sphereWallSolid(face, s, !face.forward)
        else -> null
    }

    fun outwardMergedCylinderWall(mates: List<Face>, cyl: Cylinder, forward: Boolean): Body? {
        val samples = edgeSamples(mates)
        val minSamples = 4
        val fullMargin = 0.5
        val span = samples.takeIf { it.size >= minSamples }?.let { angularSpan(it, cyl.frame, fit) } ?: return null
        val axial = axialExtentOf(samples, cyl.frame, fit)?.takeIf { span.sweep >= TWO_PI - fullMargin } ?: return null
        val backScale = 0.1
        val back = min(thickness * backScale, cyl.radius * backScale)
        return fullCylinderWallNoAxialExt(cyl, !forward, axial, back, "shell.om")
    }

    private fun outwardCylinderWall(face: Face, cyl: Cylinder): Body? {
        val samples = edgeSamples(listOf(face))
        val axial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cyl.frame, fit) } ?: return null
        val lon = resolveLongitude(face.edges, samples, cyl.frame)?.takeIf { it.sweep > fit.angular } ?: return null
        val backScale = 0.1
        val back = min(thickness * backScale, cyl.radius * backScale)
        return if (lon.sweep >= TWO_PI - fit.angular) {
            fullCylinderWallNoAxialExt(cyl, !face.forward, axial, back, "shell.o")
        } else {
            sectorCylinderWall(cyl, !face.forward, axial, lon, back)
        }
    }

    private fun fullCylinderWallNoAxialExt(cyl: Cylinder, forward: Boolean, axial: AxialSpan, back: Double, prefix: String): Body? {
        val axis = cyl.frame.z
        val origin = cyl.frame.origin
        val height = axial.zMax - axial.zMin
        val frame = Frame(origin + axis * axial.zMin, cyl.frame.x, cyl.frame.y)
        val (rIn, rOut) = if (!forward) {
            (cyl.radius - back) to (cyl.radius + thickness)
        } else {
            (cyl.radius - thickness) to (cyl.radius + back)
        }
        val profile = if (rIn <= fit.linear) {
            Profile.circle(rOut)
        } else {
            Profile(ProfileLoop.Round(Vec2(0.0, 0.0), rOut, true), listOf(ProfileLoop.Round(Vec2(0.0, 0.0), rIn, false)))
        }
        return Solids.extrude(profile, frame, height, "${prefix}cyl", fit).orNull()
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
        val floor = if (forward) null else tapers?.lands?.floor(mates, cyl, thickness)
        val reach = when {
            floor == null -> null
            abs(floor - axial.zMin) <= fit.linear -> AxialSpan(floor - thickness, axial.zMax + back)
            abs(floor - axial.zMax) <= fit.linear -> AxialSpan(axial.zMin - back, floor + thickness)
            else -> null
        }
        return fullCylinderWall(cyl, forward, reach ?: axial, if (reach == null) back else 0.0, "shell.m")
    }

    private fun cylinderWallSolid(face: Face, cyl: Cylinder, bounds: CylinderSides.Sector?, floor: Face?): Body? {
        val samples = edgeSamples(listOf(face))
        val axial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cyl.frame, fit) } ?: return null
        val crown = floor?.let { crownSpan(cyl.frame, axial, it) }
        val raw = crown ?: resolveLongitude(face.edges, samples, cyl.frame)?.takeIf { it.sweep > fit.angular } ?: return null
        val lon = bounds?.span(raw.start, raw.sweep, thickness)?.let { AngleSpan(it.first, it.second) } ?: raw
        val quarter = 0.25
        val back = min(thickness * quarter, cyl.radius * quarter)
        val cut = bounds?.opening(lon.start, lon.sweep, thickness, back)
        return if (cut != null) {
            val base = cyl.frame.copy(origin = cyl.frame.origin + cyl.frame.z * axial.zMin)
            Solids.extrude(cut, base, axial.zMax - axial.zMin, "shell.csec", fit).orNull()
        } else if (lon.sweep >= TWO_PI - fit.angular) {
            fullCylinderWall(cyl, face.forward, axial, back, "shell.")
        } else {
            val end = stops?.on(face, thickness, back)
            end?.wall { a, b -> sectorCylinderWall(cyl, true, AxialSpan(a, b), lon, back) }
                ?: sectorCylinderWall(cyl, face.forward, axial, lon, back)
        }
    }

    // When the whole axis is below the offset floor, the visible arc fits in the half turn facing the floor normal.
    private fun crownSpan(frame: Frame, axial: AxialSpan, floor: Face): AngleSpan? {
        val flat = floor.surface as Plane
        val out = if (floor.forward) flat.frame.z else -flat.frame.z
        val height = ((flat.frame.origin - frame.origin) dot out) - thickness
        val tilt = frame.z dot out
        if (maxOf(axial.zMin * tilt, axial.zMax * tilt) >= height - fit.linear) return null
        val angle = atan2(out dot frame.y, out dot frame.x)
        return AngleSpan(angle - PI / 2, PI)
    }

    fun zExtendedCylinderWall(face: Face, cyl: Cylinder, widenSector: Boolean = false): Body? {
        // A closed coaxial circle proves a full turn before sampling can put a gap between consecutive points.
        if (widenSector && hasCoaxialCircle(face.edges, cyl.frame.z, fit)) return null
        val samples = edgeSamples(listOf(face))
        val rawAxial = samples.takeIf { it.size >= 2 }?.let { axialExtentOf(it, cyl.frame, fit) } ?: return null
        val rawLon = if (widenSector) angularSpan(samples, cyl.frame, fit) else resolveLongitude(face.edges, samples, cyl.frame)
        val lon = rawLon?.takeIf { it.sweep > fit.angular } ?: return null
        val quarter = 0.25
        val back = min(thickness * quarter, cyl.radius * quarter)
        val axial = AxialSpan(rawAxial.zMin - back, rawAxial.zMax + back)
        val margin = 0.1
        val widen = 0.05
        return when {
            widenSector && lon.sweep >= TWO_PI - margin -> null
            widenSector -> {
                val dLon = min(widen, (TWO_PI - lon.sweep) * quarter)
                sectorCylinderWall(cyl, face.forward, axial, AngleSpan(lon.start - dLon, lon.sweep + dLon * 2.0), back)
            }
            lon.sweep >= TWO_PI - fit.angular -> fullCylinderWall(cyl, face.forward, axial, back, "shell.z")
            else -> sectorCylinderWall(cyl, face.forward, axial, lon, back)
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

    fun coveredBevel(face: Face, core: Body, body: Body): Body? = outcomeOf {
        val bevel = BoreBevel.of(face, body::facesOn)
        bevel?.trimmed(core, thickness, fit) { tube ->
            val controls = (face.surface as BSplineSurface).net.flatten()
            val span = angularSpan(controls, tube.frame, fit)?.takeIf { it.sweep < PI }
            val axial = axialExtentOf(controls, tube.frame, fit)
            if (span == null || axial == null) null else sectorCylinderWall(tube, false, axial, span, thickness)
        }
    }.orNull()

    private fun sectorCylinderWall(cyl: Cylinder, forward: Boolean, axial: AxialSpan, lon: AngleSpan, back: Double): Body? {
        val rawIn = if (forward) cyl.radius - thickness else cyl.radius - back
        val rIn = if (rawIn <= fit.linear) 0.0 else rawIn
        val rOut = if (forward) cyl.radius + back else cyl.radius + thickness
        if (rOut - rIn <= fit.linear) return null
        val poly = listOf(Vec2(rIn, axial.zMin), Vec2(rOut, axial.zMin), Vec2(rOut, axial.zMax), Vec2(rIn, axial.zMax))
        return revolveWall(Profile.polygon(poly), cyl.frame, lon, "shell.csec")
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

    fun coneWallSolid(faces: List<Face>, cone: Cone, forward: Boolean, zExt: Double = 0.0, allowAxExt: Boolean = true): Body? {
        val single = faces.singleOrNull()?.takeIf { it.forward == forward && zExt == 0.0 && allowAxExt }
        val point = single?.let { tapers?.bores?.point(it, cone, thickness) }
        if (point != null) return revolveWall(point, cone.frame, AngleSpan(0.0, TWO_PI), "shell.cone")
        val rim = if (!allowAxExt) null else faces.singleOrNull()?.let { tapers?.section(it, thickness) }
        val wall = if (rim != null) {
            revolveWall(rim.profile, cone.frame, AngleSpan(rim.start, rim.sweep), "shell.cone")
        } else {
            trimmedConeWall(faces, cone, forward, zExt, allowAxExt)
        }
        return if (wall == null || !forward || crossings == null) wall else crossings.clear(wall, faces, thickness)
    }

    private fun boreSpan(cone: Cone, span: AxialSpan, edges: List<Edge>, extension: Double): AxialSpan {
        val quarter = 0.25
        val r0 = max(0.0, cone.radius + cone.slope * span.zMin)
        val r1 = max(0.0, cone.radius + cone.slope * span.zMax)
        val back = max(extension, min(thickness * quarter, max(r0, r1) * quarter))
        val reach = if (edges.none { it.isClosed }) boreReach(cone, thickness) else 0.0
        return AxialSpan(span.zMin - max(back, reach), span.zMax + max(back, -reach))
    }

    private fun lipCorners(faces: List<Face>, cone: Cone, bore: Boolean): List<Vec3> {
        val lip = faces.singleOrNull()?.takeIf { bore && !it.forward } ?: return emptyList()
        return tapers?.underCorners(lip, cone, thickness).orEmpty()
    }

    private fun trimmedConeWall(faces: List<Face>, cone: Cone, forward: Boolean, zExt: Double, allowAxExt: Boolean): Body? {
        val allEdges = faces.flatMap { it.edges }
        val samples = edgeSamples(faces) + faces.flatMap { it.interiorPoints() }
        val rawAxial = coneAxialSpan(samples, cone) ?: return null
        val bore = !forward && allowAxExt
        val axial = if (bore) boreSpan(cone, rawAxial, allEdges, zExt) else AxialSpan(rawAxial.zMin - zExt, rawAxial.zMax + zExt)
        val r0 = max(0.0, cone.radius + cone.slope * axial.zMin)
        val r1 = max(0.0, cone.radius + cone.slope * axial.zMax)
        val corners = lipCorners(faces, cone, bore)
        val lon = resolveLongitude(allEdges, samples + corners, cone.frame) ?: return null
        val valid = max(r0, r1) > fit.linear && lon.sweep > fit.angular
        val closed = faces.size < 2 || lon.sweep >= TWO_PI - fit.angular
        val poly = if (valid && closed) coneWallPolygon(cone.slope, forward, axial, r0 to r1) else null
        val outline = if (allowAxExt && poly != null) coneProfile(faces, cone, forward, rawAxial, poly) else poly?.let(Profile::polygon)
        return outline?.let { coneBody(faces, cone, lon, it, forward && allowAxExt) }
    }

    private fun coneBody(faces: List<Face>, cone: Cone, lon: AngleSpan, profile: Profile, trim: Boolean): Body? {
        val shoulder = if (trim) tapers?.shoulders?.section(faces, cone, profile, thickness) else null
        val wall = revolveWall(shoulder?.outline ?: profile, cone.frame, lon, "shell.cone") ?: return null
        return if (shoulder == null) wall else wall.abovePlane(shoulder.plane, thickness, fit)
    }

    /** The outline of the wall under [faces]: as their tapered rims shape it, or [poly] where they have none. */
    private fun coneProfile(faces: List<Face>, cone: Cone, forward: Boolean, axial: AxialSpan, poly: List<Vec2>): Profile {
        if (forward && poly.last().y == axial.zMax) tapers?.normalSection(cone, poly, thickness)?.let { return it }
        val single = faces.singleOrNull()
        if (single == null) return joinedProfile(faces, cone, forward, axial, poly)
        val shaped = single.takeIf { it.forward == forward }?.let { tapers?.joined(it, axial.zMin..axial.zMax, poly, thickness) }
        val ends = tapers?.bores
        val root = shaped ?: if (single.forward) {
            ends?.shoulder(single, cone, thickness, poly)
        } else {
            ends?.taper(single, cone, thickness, poly)
        }
        return Profile.polygon(root ?: poly)
    }

    private fun joinedProfile(faces: List<Face>, cone: Cone, forward: Boolean, axial: AxialSpan, poly: List<Vec2>): Profile {
        tapers?.interrupted(faces, cone, thickness)?.let { return it }
        val roots = if (forward) tapers?.bores?.shoulders(faces, cone, thickness, poly) else null
        val neck = if (forward) null else tapers?.atBore(faces, cone, axial.zMin..axial.zMax, poly, thickness)
        val outline = roots ?: neck ?: tapers?.joined(faces, cone, axial.zMin..axial.zMax, poly) ?: poly
        val ended = if (forward) null else tapers?.atLip(faces, cone, axial.zMin..axial.zMax, outline, thickness)
        return Profile.polygon(ended ?: outline)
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

    fun torusWallSolid(faces: List<Face>, torus: Torus, forward: Boolean, opts: TorusWallOpts = TorusWallOpts()): Body? {
        val allEdges = faces.flatMap { it.edges }
        val wholeClosed = faces.size == 1 && faces.first().loops.isEmpty()
        val rawPhi = if (wholeClosed) PhiSpan(0.0, TWO_PI, true) else torusPhiSpan(faces, allEdges, torus) ?: return null
        val phi = if (opts.widenPhi && !rawPhi.full) widenPhiSpan(rawPhi) else rawPhi
        val rawLon = if (wholeClosed) {
            AngleSpan(0.0, TWO_PI)
        } else {
            resolveLongitude(allEdges, edgeSamples(faces) + faces.flatMap { it.interiorPoints() }, torus.frame)
        }?.takeIf { it.sweep > fit.angular && (faces.size < 2 || it.sweep >= TWO_PI - fit.angular) } ?: return null
        val lon = if (opts.widenLon) widenAngleSpan(rawLon) else ends(faces, rawLon)
        val profile = TorusProfiles(thickness, fit).wall(torus, forward, phi, opts.backScaleOverride)
        return profile?.let { revolveWall(it, torus.frame, lon, "shell.torus") }
    }

    private fun ends(faces: List<Face>, span: AngleSpan): AngleSpan {
        val face = faces.singleOrNull() ?: return span
        if (rims == null || span.sweep >= TWO_PI - fit.angular) return span
        val a = rims.turn(face, span.start)
        val b = rims.turn(face, span.start + span.sweep)
        val sweep = span.sweep + b - a
        return if (sweep > fit.angular && sweep < TWO_PI - fit.angular) AngleSpan(span.start + a, sweep) else span
    }

    private fun widenPhiSpan(phi: PhiSpan): PhiSpan {
        val margin = 0.1
        if (phi.sweep >= TWO_PI - margin) return PhiSpan(0.0, TWO_PI, true)
        val quarter = 0.25
        val widen = 0.05
        val dPhi = min(widen, (TWO_PI - phi.sweep) * quarter)
        val start = ((phi.start - dPhi) % TWO_PI + TWO_PI) % TWO_PI
        return PhiSpan(start, phi.sweep + dPhi * 2.0, false)
    }

    private fun widenAngleSpan(lon: AngleSpan): AngleSpan {
        val margin = 0.1
        if (lon.sweep >= TWO_PI - margin) return lon
        val quarter = 0.25
        val widen = 0.05
        val dLon = min(widen, (TWO_PI - lon.sweep) * quarter)
        return AngleSpan(lon.start - dLon, lon.sweep + dLon * 2.0)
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

    private fun sphereWallSolid(face: Face, sphere: Sphere, forward: Boolean = face.forward): Body? {
        val span = sphereSpan(face, sphere) ?: return null
        val quarter = 0.25
        val back = min(thickness * quarter, sphere.radius * quarter)
        val rOut = if (forward) sphere.radius + back else sphere.radius + thickness
        val rawIn = if (forward) sphere.radius - thickness else sphere.radius - back
        val rIn = if (rawIn <= fit.linear) 0.0 else rawIn
        val valid = rOut - rIn > fit.linear && span.latMax - span.latMin > fit.angular && span.lon.sweep > fit.angular
        if (!valid) return null
        val halfPi = PI / 2.0
        val fullShell = span.latMin <= -halfPi + fit.angular && span.latMax >= halfPi - fit.angular &&
            span.lon.sweep >= TWO_PI - fit.angular
        if (fullShell && rIn > 0.0) {
            return concentricSphereShell(rIn, rOut, span.frame)
        }
        val profile = sphereWallProfile(rIn, rOut, span)
        return profile?.let { revolveWall(it, span.frame, span.lon, "shell.sphere") }
    }

    private fun concentricSphereShell(rIn: Double, rOut: Double, frame: Frame): Body? {
        val origin = Vec2(0.0, 0.0)
        val full = AngleSpan(0.0, TWO_PI)
        val outerProf = Profile(
            ProfileLoop.Path(Vec2(0.0, -rOut), listOf(Segment.ArcTo(Vec2(0.0, rOut), origin, true), Segment.LineTo(Vec2(0.0, -rOut)))),
        )
        val innerProf = Profile(
            ProfileLoop.Path(Vec2(0.0, -rIn), listOf(Segment.ArcTo(Vec2(0.0, rIn), origin, true), Segment.LineTo(Vec2(0.0, -rIn)))),
        )
        val outer = revolveWall(outerProf, frame, full, "shell.so") ?: return null
        val inner = revolveWall(innerProf, frame, full, "shell.si") ?: return null
        val flippedInner = inner.faces.map { f -> Face(f.surface, !f.forward, f.loops.map(Loop::reversed), f.name, f.origins) }
        return Body(outer.faces + flippedInner)
    }

    private fun sphereSpan(face: Face, sphere: Sphere): SphereSpan? {
        val halfPi = PI / 2.0
        if (face.loops.isEmpty()) return SphereSpan(sphere.frame, -halfPi, halfPi, AngleSpan(0.0, TWO_PI))
        return coaxialCircleSphereSpan(face, sphere) ?: neckSpan(face, sphere) ?: generalSphereSpan(face, sphere)
    }

    private fun neckSpan(face: Face, sphere: Sphere): SphereSpan? {
        val halfPi = PI / 2.0
        val use = tapers?.slots?.neck(face) ?: return null
        val rim = use.edge.curve as Circle
        val axis = rim.frame.z
        val frame = Frame.fromZ(sphere.frame.origin, axis, rim.frame.x)
        val lat = asin((((rim.frame.origin - sphere.frame.origin) dot axis) / sphere.radius).coerceIn(-1.0, 1.0))
        val full = AngleSpan(0.0, TWO_PI)
        return if (use.forward == face.forward) SphereSpan(frame, lat, halfPi, full) else SphereSpan(frame, -halfPi, lat, full)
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

private class TorusProfiles(private val thickness: Double, private val fit: Tolerance) {
    fun wall(torus: Torus, forward: Boolean, phi: PhiSpan, backScaleOverride: Double? = null): Profile? {
        val quarter = 0.25
        val scale = backScaleOverride ?: quarter
        val back = min(thickness * scale, torus.minor * scale)
        val center = Vec2(torus.major, 0.0)
        val rOut = if (forward) torus.minor + back else torus.minor + thickness
        val minX = if (phi.full) torus.major - rOut else arcMinX(torus.major, rOut, phi.start, phi.sweep)
        if (torus.major <= fit.linear) return null
        val rIn = if (forward) torus.minor - thickness else max(fit.linear * 2.0, torus.minor - back)
        if (minX <= fit.linear) {
            return if (!forward) {
                clippedSpindleProfile(torus.major, rIn, rOut, phi) ?: hornTorusArcProfile(torus.major, rIn, rOut, phi)
            } else {
                null
            }
        }
        return when {
            phi.full && (!forward || rIn <= fit.linear) -> Profile(ProfileLoop.Round(center, rOut, true))
            phi.full -> Profile(ProfileLoop.Round(center, rOut, true), listOf(ProfileLoop.Round(center, rIn, false)))
            forward && rIn <= fit.linear -> wedgeArcProfile(center, rOut, phi.start, phi.sweep)
            rOut - rIn <= fit.linear -> null
            else -> annularArcProfile(center, rIn, rOut, phi.start, phi.sweep)
        }
    }

    private fun clippedSpindleProfile(major: Double, rIn: Double, rOut: Double, phi: PhiSpan): Profile? {
        if (phi.full || rIn >= major - fit.linear) return spindleTorusProfile(major, rOut)
        return clippedSpindleArcProfile(major, rIn, rOut, phi) ?: spindleTorusProfile(major, rOut)
    }

    private fun spindleTorusProfile(major: Double, rOut: Double): Profile? {
        val xClear = fit.linear * 4.0
        val dx = xClear - major
        val ySq = rOut * rOut - dx * dx
        if (ySq <= fit.linear * fit.linear) return null
        val y = sqrt(ySq)
        val center = Vec2(major, 0.0)
        val mid = Vec2(major + rOut, 0.0)
        return Profile(
            ProfileLoop.Path(
                Vec2(0.0, -y),
                listOf(
                    Segment.LineTo(Vec2(xClear, -y)),
                    Segment.ArcTo(mid, center, true),
                    Segment.ArcTo(Vec2(xClear, y), center, true),
                    Segment.LineTo(Vec2(0.0, y)),
                    Segment.LineTo(Vec2(0.0, -y)),
                ),
            ),
        )
    }

    private fun clippedSpindleArcProfile(major: Double, rIn: Double, rOut: Double, phi: PhiSpan): Profile? {
        val xClear = fit.linear * 4.0
        val dx = xClear - major
        val ySq = rOut * rOut - dx * dx
        if (ySq <= fit.linear * fit.linear || rOut - rIn <= fit.linear) return null
        val lim = acos((dx / rOut).coerceIn(-1.0, 1.0))
        val center = Vec2(major, 0.0)
        val a0 = phi.start
        val a1 = a0 + phi.sweep
        fun onOuter(a: Double): Vec2 = if (major + rOut * cos(a) >= xClear) {
            Vec2(major + rOut * cos(a), rOut * sin(a))
        } else {
            Vec2(0.0, -major * sin(a) / cos(a))
        }
        val pIn0 = Vec2(major + rIn * cos(a0), rIn * sin(a0))
        val pIn1 = Vec2(major + rIn * cos(a1), rIn * sin(a1))
        val segs = mutableListOf<Segment>()
        var cur = pIn0
        fun addLine(to: Vec2) {
            if (cur.distanceTo(to) > fit.linear) {
                segs += Segment.LineTo(to)
                cur = to
            }
        }
        fun addArc(fromA: Double, toA: Double, r: Double, ccw: Boolean) {
            val half = 0.5
            val midA = (fromA + toA) * half
            val pMid = Vec2(major + r * cos(midA), r * sin(midA))
            val pEnd = Vec2(major + r * cos(toA), r * sin(toA))
            if (abs(toA - fromA) >= PI - fit.angular) {
                segs += Segment.ArcTo(pMid, center, ccw)
            }
            segs += Segment.ArcTo(pEnd, center, ccw)
            cur = pEnd
        }
        addLine(onOuter(a0))
        val cuts = spindleAxisAngles(a0, a1, lim)
        val half = 0.5
        for (i in 0 until cuts.lastIndex) {
            val u = cuts[i]
            val v = cuts[i + 1]
            val mid = (u + v) * half
            if (major + rOut * cos(mid) >= xClear) {
                addLine(Vec2(major + rOut * cos(u), rOut * sin(u)))
                addArc(u, v, rOut, true)
            } else {
                val pEnd = onOuter(v)
                addLine(Vec2(0.0, cur.y))
                addLine(Vec2(0.0, pEnd.y))
                addLine(pEnd)
            }
        }
        addLine(pIn1)
        addArc(a1, a0, rIn, false)
        val minSegs = 3
        return if (segs.size >= minSegs) Profile(ProfileLoop.Path(pIn0, segs)) else null
    }

    private fun spindleAxisAngles(a0: Double, a1: Double, lim: Double): List<Double> {
        val raw = mutableListOf(a0, a1)
        for (k in -1..2) {
            val c1 = lim + k * TWO_PI
            val c2 = (TWO_PI - lim) + k * TWO_PI
            if (c1 > a0 + fit.angular && c1 < a1 - fit.angular) raw += c1
            if (c2 > a0 + fit.angular && c2 < a1 - fit.angular) raw += c2
        }
        return raw.sorted()
    }

    private fun hornTorusArcProfile(major: Double, rIn: Double, rOut: Double, phi: PhiSpan): Profile? {
        if (phi.full || rOut - rIn <= fit.linear) return null
        val xClear = fit.linear * 2.0
        val cosLim = ((xClear - major) / rOut).coerceIn(-1.0, 1.0)
        val lim = acos(cosLim)
        val lo = phi.start
        val hi = phi.start + phi.sweep
        val clipped = when {
            lo < lim && hi > lim && hi <= TWO_PI - lim -> lo to (lim - lo)
            lo >= lim && lo < TWO_PI - lim && hi > TWO_PI - lim -> (TWO_PI - lim) to (hi - (TWO_PI - lim))
            else -> return null
        }
        return if (clipped.second > fit.angular) annularArcProfile(Vec2(major, 0.0), rIn, rOut, clipped.first, clipped.second) else null
    }
}

private data class AngleSpan(val start: Double, val sweep: Double)

private data class PhiSpan(val start: Double, val sweep: Double, val full: Boolean)

private data class TorusWallOpts(val widenLon: Boolean = false, val widenPhi: Boolean = false, val backScaleOverride: Double? = null)

private data class AxialSpan(val zMin: Double, val zMax: Double)

private data class SphereSpan(val frame: Frame, val latMin: Double, val latMax: Double, val lon: AngleSpan)

private data class BatchSpec(val cap: Int, val spanFraction: Double)

private class BatchAccum(val hollowBounds: Aabb, val maxSpan: Double) {
    val batch = mutableListOf<Pair<List<Face>, Body>>()
    val usedBoxes = mutableListOf<Aabb>()
    val reserved = LinkedHashSet<Face>()
    var batchBox: Aabb? = null

    /** Whether a wall of [box] is clear of the batch's others and leaves it no wider than it may be. */
    fun takes(box: Aabb): Boolean = usedBoxes.none { it.overlaps(box) } &&
        (batchBox?.let { unionAabb(it, box).size.length <= maxSpan } ?: true)
}

private class RetryContext(
    val index: CoaxialIndex,
    val handled: MutableSet<Face>,
    val triedHeavy: MutableSet<Face>,
    val failedOn: MutableMap<Face, Body> = LinkedHashMap(),
)

private class PolyClipAccum {
    val out = mutableListOf<Pair<List<Vec3>, Vec3>>()
    val capPts = mutableListOf<Vec3>()
}

private data class RimHalf(val outer: Edge, val inner: Edge, val startRiser: Edge, val endRiser: Edge)

private data class SeamedOffsets(val outDist: Double, val inDist: Double, val outAdv: Double, val inAdv: Double)

private data class RimSpan(val lo: Double, val hi: Double, val outer: Pair<Vertex, Vertex>, val inner: Pair<Vertex, Vertex>)

private class TrimState(val index: CoaxialIndex, val handled: MutableSet<Face>, val deferred: MutableList<Face>)

// Keep both sectors in the index while cutting the long one, before its rounded end is split by the sides.
internal fun longerSector(pair: List<Face>, fit: Tolerance): Face? {
    if (pair.size != 2 || !pair.first().forward) return null
    val cone = pair.first().surface as? Cone ?: return null
    fun heights(face: Face): ClosedFloatingPointRange<Double> {
        val ends = face.edges.flatMap { edge ->
            listOf(edge.startVertex.position dot cone.frame.z, edge.endVertex.position dot cone.frame.z)
        }
        return ends.min()..ends.max()
    }
    if (pair.any { it.loops.size != 1 || it.edges.isEmpty() || it.edges.any(Edge::isClosed) }) return null
    val a = heights(pair.first())
    val b = heights(pair.last())
    if (min(a.endInclusive, b.endInclusive) <= max(a.start, b.start) + fit.linear) return null
    val sameBase = abs(a.start - b.start) <= fit.linear
    val sameTop = abs(a.endInclusive - b.endInclusive) <= fit.linear
    return when {
        sameBase == sameTop -> null
        sameBase -> if (a.endInclusive > b.endInclusive) pair.first() else pair.last()
        else -> if (a.start < b.start) pair.first() else pair.last()
    }
}

private fun Face.roundedEnd(body: Body): Boolean {
    val sides = 4
    return edges.size == sides && edges.count { it.curve is Circle } == 2 && edges.count { it.curve is BSplineCurve } == 2 &&
        body.facesBeside(this).any { it.surface is Torus }
}

internal fun TaperedRims.coneWalls(
    pieces: List<Face>,
    seed: Face,
    thickness: Double,
    fit: Tolerance,
    joined: () -> Body?,
): Pair<List<Face>, Body>? {
    if (pieces.size < 2) return null
    val cone = seed.surface as? Cone ?: return null
    if (!seed.forward || !unequalEnds(pieces, cone.frame.z, fit)) return joined()?.let { pieces to it }
    return if (fixedJunction(seed, thickness)) null else independentWall(seed, thickness, fit)
}

private fun independentWall(seed: Face, thickness: Double, fit: Tolerance): Pair<List<Face>, Body>? {
    val single = listOf(seed)
    val tool = seed.openingSlab(safeRegionBack(single, thickness, fit), -thickness, fit)
    return tool?.takeIf { BodyCheck.findings(it, fit).isEmpty() }?.let { single to it }
}

// A vertex outside another sector's axial bounds rules out using one height for the whole turn.
private fun unequalEnds(pieces: List<Face>, axis: Vec3, fit: Tolerance): Boolean {
    if (pieces.any { it.loops.size != 1 || it.edges.any { edge -> edge.isClosed } }) return false
    val direction = Vec3(abs(axis.x), abs(axis.y), abs(axis.z))
    val spans = pieces.map { piece ->
        val box = piece.bounds
        val centre = box.center dot axis
        val reach = (box.size dot direction) / 2.0 + fit.linear
        (centre - reach)..(centre + reach)
    }
    val common = spans.maxOf { it.start }..spans.minOf { it.endInclusive }
    return pieces.any { piece ->
        piece.edges.any { (it.startVertex.position dot axis) !in common || (it.endVertex.position dot axis) !in common }
    }
}

private class CoaxialIndex(ordered: List<Face>, interruptedTube: (Face) -> Boolean = { false }) {
    val cyls: Map<String, List<Face>>
    val cones: Map<String, List<Face>>
    val toruses: Map<String, List<Face>>
    val interrupted: List<Face>
    val boreTips: List<Face>
    val recessedCaps: List<Face>

    init {
        val cylinders = mutableMapOf<String, MutableList<Face>>()
        val tapers = mutableMapOf<String, MutableList<Face>>()
        val rings = mutableMapOf<String, MutableList<Face>>()
        val clipped = mutableListOf<Face>()
        val tips = mutableListOf<Face>()
        val caps = mutableListOf<Face>()
        for (face in ordered) {
            when (val surface = face.surface) {
                is Cylinder -> {
                    cylinders.getOrPut(cylKey(surface, face.forward)) { mutableListOf() } += face
                    if (interruptedTube(face)) clipped += face
                    if (BoreJunction.isTip(face)) tips += face
                }
                is Plane -> if (face.loops.size > 1) caps += face
                is Cone -> tapers.getOrPut(coneKey(surface, face.forward)) { mutableListOf() } += face
                is Torus -> rings.getOrPut(torusKey(surface, face.forward)) { mutableListOf() } += face
                else -> Unit
            }
        }
        cyls = cylinders
        cones = tapers
        toruses = rings
        interrupted = clipped
        boreTips = tips
        recessedCaps = caps
    }

    fun intactCones(opened: List<Face>): Collection<List<Face>> {
        val omitted = opened.mapNotNull { face -> (face.surface as? Cone)?.let { coneKey(it, face.forward) } }.toSet()
        return if (omitted.isEmpty()) cones.values else cones.filterKeys { it !in omitted }.values
    }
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
        val reach = boreReach(cone, thickness)
        val covered = AxialSpan(axial.zMin - max(0.0, reach), axial.zMax + max(0.0, -reach))
        holeConeRingPolygon(cone, covered, thickness, fit)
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
    return clipPolysByHalfSpace(polys, pl.frame.origin - outN * thickness, outN, eps)
}

private fun clipPolysByHalfSpace(
    polys: List<Pair<List<Vec3>, Vec3>>,
    cutOrigin: Vec3,
    outN: Vec3,
    eps: Double,
): List<Pair<List<Vec3>, Vec3>> {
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

internal fun buildPolyhedronBody(polys: List<Pair<List<Vec3>, Vec3>>, fit: Tolerance): Body? {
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
        is BSplineSurface -> !cachedFoldsOffset(s, if (face.forward) -thickness else thickness)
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
            is BSplineSurface -> if (cachedFoldsOffset(s, if (f.forward) back else -back)) back = 0.0
            else -> Unit
        }
    }
    return if (back > fit.linear * minFactor) back else 0.0
}

private fun collectSmoothRegion(body: Body, seed: Face, allowed: Set<Face>, tightGap: Pair<Double, Double>? = null): List<Face> {
    val angLimit = 0.01
    val visited = LinkedHashSet<Face>()
    val vertOwner = LinkedHashMap<Vertex, Face>()
    val frontier = LinkedHashSet<Face>()
    fun accept(f: Face) {
        visited += f
        recordFaceVertices(f, vertOwner)
        if (f.surface !is Plane) {
            enqueueSmoothNeighbors(body, f, allowed, visited to frontier, angLimit to tightGap)
        }
    }
    accept(seed)
    while (frontier.isNotEmpty()) {
        val next = frontier.minBy { it.bounds.size.length }
        frontier -= next
        if (next !in visited && candidateSmoothWithVisited(body, next, visited, vertOwner, angLimit to tightGap)) {
            accept(next)
        }
    }
    return visited.toList()
}

private fun enqueueSmoothNeighbors(
    body: Body,
    face: Face,
    allowed: Set<Face>,
    sets: Pair<Set<Face>, MutableSet<Face>>,
    limits: Pair<Double, Pair<Double, Double>?>,
) {
    val (visited, frontier) = sets
    for (e in face.edges) {
        for (nbr in body.facesOn(e)) {
            val fresh = nbr !== face && nbr in allowed && nbr !in visited
            if (fresh && facesMeetSmoothly(face, nbr, e, limits.first, limits.second)) frontier += nbr
        }
    }
}

private fun recordFaceVertices(face: Face, vertOwner: MutableMap<Vertex, Face>) {
    for (e in face.edges) {
        if (e.startVertex !in vertOwner) vertOwner[e.startVertex] = face
        if (e.endVertex !in vertOwner) vertOwner[e.endVertex] = face
    }
}

private fun facesMeetSmoothly(a: Face, b: Face, edge: Edge, angLimit: Double, tightGap: Pair<Double, Double>? = null): Boolean {
    val samples = 4
    return (0..samples).all { i ->
        val p = edge.curve.point(edge.start + (edge.end - edge.start) * i / samples)
        val na = a.normalAt(p)
        val nb = b.normalAt(p)
        val smooth = (na dot nb) > 0.0 && (na - nb).length <= angLimit
        smooth && (tightGap == null || offsetsAgreeAt(a, b, p, tightGap.first, tightGap.second))
    }
}

private fun offsetsAgreeAt(a: Face, b: Face, p: Vec3, signedThickness: Double, maxGap: Double): Boolean {
    val pa = a.surface.point(a.surface.parameters(p))
    val pb = b.surface.point(b.surface.parameters(p))
    if (pa.distanceTo(pb) > maxGap) return false
    val oa = pa + a.normalAt(pa) * signedThickness
    val ob = pb + b.normalAt(pb) * signedThickness
    return oa.distanceTo(ob) <= maxGap
}

private fun candidateSmoothWithVisited(
    body: Body,
    cand: Face,
    visited: Set<Face>,
    vertOwner: Map<Vertex, Face>,
    limits: Pair<Double, Pair<Double, Double>?>,
): Boolean = cand.edges.all { e ->
    body.facesOn(e).none { other -> other in visited && !facesMeetSmoothly(cand, other, e, limits.first, limits.second) } &&
        edgeVerticesSmooth(cand, e, vertOwner, limits.first, limits.second)
}

private fun edgeVerticesSmooth(
    cand: Face,
    edge: Edge,
    vertOwner: Map<Vertex, Face>,
    angLimit: Double,
    tightGap: Pair<Double, Double>? = null,
): Boolean = listOf(edge.startVertex, edge.endVertex).all { v ->
    val owner = vertOwner[v]
    if (owner == null) {
        true
    } else {
        val n1 = cand.normalAt(v.position)
        val n2 = owner.normalAt(v.position)
        val smooth = (n1 dot n2) > 0.0 && (n1 - n2).length <= angLimit
        smooth && (tightGap == null || offsetsAgreeAt(cand, owner, v.position, tightGap.first, tightGap.second))
    }
}

private class SmoothSlabBuilder(
    private val region: List<Face>,
    private val outDist: Double,
    private val inDist: Double,
    private val fit: Tolerance,
    private val exact: Boolean = false,
    private val openings: Map<Edge, Face> = emptyMap(),
) {
    private val curveFit = if (inDist < 0.0 && fit.linear > LOOSEST_FIT) LOOSEST_FIT / FIT_MARGIN else fit.linear
    private val outer = region.associateWith { f -> offsetFaceSurface(f, outDist, fit) }
    private val seams = region.associateWith { f -> offsetFaceSurface(f, inDist, fit) }.let { inner ->
        if (exact && region.size > 1) {
            offsetSeams(region.flatMap { f -> f.edges.map { f to it } }, inner, inDist, fit)
        } else {
            OffsetSeams(inner)
        }
    }
    private val inner = seams.surfaces
    private val corrected = seams.rails.keys.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
    private val soleOwner = LinkedHashMap<Vertex, Face?>()
    private val vTop = LinkedHashMap<Vertex, Vertex>()
    private val vBot = LinkedHashMap<Vertex, Vertex>()
    private val vNorm = LinkedHashMap<Vertex, Vec3>()
    private val eTop = LinkedHashMap<Edge, Edge>()
    private val eBot = LinkedHashMap<Edge, Edge>()
    private val eRise = LinkedHashMap<Vertex, Edge>()
    private val rimWallSurf = LinkedHashMap<Edge, Surface>()

    fun build(): Body? {
        if (outDist - inDist <= fit.linear) return null
        if (exact) indexSoleVertexOwners()
        for ((edge, rail) in seams.rails) {
            vBot[edge.startVertex] = Vertex(rail.points.first())
            vBot[edge.endVertex] = Vertex(rail.points.last())
        }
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
        if (!appendRimWalls(uses, counts, faces)) return null
        return Body(faces).takeIf { it.usesOf.values.all { u -> u.size == 2 && u[0].second.forward != u[1].second.forward } }
    }

    private fun indexSoleVertexOwners() {
        for (f in region) {
            val seen = LinkedHashSet<Vertex>()
            for (e in f.edges) {
                seen += e.startVertex
                seen += e.endVertex
            }
            for (v in seen) soleOwner[v] = if (v !in soleOwner) f else null
        }
    }

    private fun remapLoops(face: Face, edgeMap: Map<Edge, Edge>, reverse: Boolean): List<Loop> = face.loops.map { loop ->
        val remapped = Loop(loop.coedges.map { Coedge(edgeMap.getValue(it.edge), it.forward) })
        if (reverse) remapped.reversed() else remapped
    }

    private fun normAt(v: Vertex, f: Face): Vec3 = vNorm.getOrPut(v) { f.normalAt(v.position) }

    private fun topVertex(v: Vertex, f: Face): Vertex = vTop.getOrPut(v) { offsetVertexOn(v, f, outDist, outer.getValue(f)) }

    private fun botVertex(v: Vertex, f: Face): Vertex = vBot.getOrPut(v) { offsetVertexOn(v, f, inDist, inner.getValue(f)) }

    private fun offsetVertexOn(v: Vertex, f: Face, dist: Double, target: Surface): Vertex {
        val owner = if (exact) soleOwner[v] else null
        return if (owner != null) {
            Vertex(exactOffsetPoint(owner, v.position, dist, target))
        } else if (abs(dist) <= fit.linear) {
            Vertex(v.position)
        } else {
            Vertex(v.position + normAt(v, f) * dist)
        }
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
        if (e in openings) return false
        val cT = offsetEdgeCurve(f, e, outDist, outer.getValue(f), topVerts to isRim)
        val cB = seams.rails[e] ?: cT?.let { offsetEdgeCurve(f, e, inDist, inner.getValue(f), botVerts to isRim) }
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
        val pT = clampedOffsetCurveFn(f, e, outDist, topVerts, if (exact) outer.getValue(f) else null)
        val target = inner.getValue(f)
        val projected = projectedTrim(f, e, target, botVerts)
        val pB = projected ?: clampedOffsetCurveFn(f, e, inDist, botVerts, if (exact) target else null)
        val precision = if (projected == null) curveFit else min(fit.linear, Tolerance.DEFAULT.linear)
        val stepScale = 1e-4
        val h = (hi - lo) * stepScale
        val dT = finiteDiff(pT, lo, hi, h)
        val dB = finiteDiff(pB, lo, hi, h)
        val pair = outcomeOf { hermitesThrough(listOf(pT to dT, pB to dB), lo, hi, precision) }.orNull() ?: return false
        val (cT, cB) = pair
        eTop[e] = Edge(cT, e.start, e.end, topVerts.first, topVerts.second)
        eBot[e] = Edge(cB, e.start, e.end, botVerts.first, botVerts.second)
        val linearKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val degreeU = 3
        rimWallSurf[e] = BSplineSurface(degreeU, 1, cT.knots, linearKnots, cT.points.zip(cB.points) { p, q -> listOf(p, q) })
        return true
    }

    private fun projectedTrim(face: Face, edge: Edge, target: Surface, ends: Pair<Vertex, Vertex>): ((Double) -> Vec3)? {
        val single = region.size == 1 && target is BSplineSurface
        val supported = single || target is Cone
        if (!exact || !supported || edge.end <= edge.start) return null
        // Correct the imported edge on the source side. Moving the offset points afterwards takes them off the wall.
        val guide = clampedOffsetCurveFn(face, edge, 0.0, edge.startVertex to edge.endVertex)
        val point: (Double) -> Vec3 = { t -> exactOffsetPoint(face, guide(t), inDist, target) }
        val precision = min(fit.linear, Tolerance.DEFAULT.linear)
        return point.takeIf {
            point(edge.start).distanceTo(ends.first.position) <= precision &&
                point(edge.end).distanceTo(ends.second.position) <= precision
        }
    }

    private fun offsetEdgeCurve(
        f: Face,
        e: Edge,
        dist: Double,
        targetSurface: Surface,
        vertsAndRim: Pair<Pair<Vertex, Vertex>, Boolean>,
    ): Curve? {
        val (verts, isRim) = vertsAndRim
        val seam = dist == inDist && (e.startVertex in corrected || e.endVertex in corrected)
        val fittedRim = exact && isRim && f.surface is BSplineSurface
        val local = if (seam || fittedRim) {
            fit.copy(linear = min(fit.linear, Tolerance.DEFAULT.linear))
        } else {
            fit
        }
        directOffsetCurve(f, e, dist, verts, local)?.let { return it }
        val lo = min(e.start, e.end)
        val hi = max(e.start, e.end)
        val minParamSpan = 1e-12
        if (hi - lo > minParamSpan) {
            val pFn = clampedOffsetCurveFn(f, e, dist, verts, if (exact && isRim) targetSurface else null)
            val stepScale = 1e-4
            val dFn = finiteDiff(pFn, lo, hi, (hi - lo) * stepScale)
            outcomeOf { hermiteThrough(pFn, dFn, lo, hi, curveFit) }.orNull()?.let { return it }
        }
        return if (targetSurface !is OffsetSurface) ContactCurve(e.curve, targetSurface) else null
    }

    private fun appendRimWalls(uses: List<Pair<Face, Coedge>>, counts: Map<Edge, Int>, faces: MutableList<Face>): Boolean {
        val extensions = mutableMapOf<Face, RimExtension>()
        var idx = 0
        val half = 0.5
        for ((f, use) in uses) {
            if (counts.getValue(use.edge) == 1) {
                val e = use.edge
                val te = eTop.getValue(e)
                val be = eBot.getValue(e)
                val opened = openings[e]
                if (opened != null) {
                    val maker = extensions.getOrPut(opened) { RimExtension(opened, -inDist, fit) }
                    faces += maker.sides(use, te, be, idx++) { v -> riseEdge(v, f) } ?: return false
                    continue
                }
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
        faces += extensions.values.flatMap { it.ends }
        return openings.keys.all { counts[it] == 1 }
    }
}

// The rim and its vertices use the same parameters on the offset spline so the side meets the cap.
internal fun Face.openingSlab(outDist: Double, inDist: Double, fit: Tolerance): Body? =
    buildSmoothRegionSlab(listOf(this), outDist, inDist, fit, exact = true)

internal fun SharedWall.slab(thickness: Double, fit: Tolerance): Body? = buildSmoothRegionSlab(faces, 0.0, -thickness, fit)

private fun buildSmoothRegionSlab(region: List<Face>, outDist: Double, inDist: Double, fit: Tolerance, exact: Boolean = false): Body? =
    outcomeOf { SmoothSlabBuilder(region, outDist, inDist, fit, exact).build() }.orNull()

private fun offsetFaceSurface(face: Face, dist: Double, fit: Tolerance): Surface {
    if (abs(dist) <= fit.linear) return face.surface
    val signed = dist * (if (face.forward) 1.0 else -1.0)
    val surf = face.surface
    if (surf is BSplineSurface) {
        return fitOffsetSpline(surf, signed, fit) ?: cachedOffsetSurface(surf, signed)
    }
    return if (surf is OffsetSurface) cachedOffsetSurface(surf.base, surf.distance + signed) else surf.offset(signed)
}

/**
 * Fits a clamped tensor-product [BSplineSurface] to the exact offset of a non-periodic [BSplineSurface] within
 * `fit.linear / 4` and `2 * sqrt(sqrt(fit.angular))` via Greville collocation with adaptive span midpoint refinement,
 * returning null so the caller keeps the exact [OffsetSurface] if refinement does not converge.
 */
private class GlobalClipState(
    val body: Body,
    val thickness: Double,
    val fit: Tolerance,
    val compact: (Body) -> Body,
    open: Set<FaceName>,
) {
    private val caps = mutableSetOf<Face>()
    val appliedPlanes = mutableListOf<Face>()
    val appliedCyls = mutableListOf<Cylinder>()
    val rims = TorusStops(open, caps, thickness, fit, body::facesOn)

    fun clipped(face: Face): Boolean = face in caps

    fun record(face: Face) {
        caps += face
        appliedPlanes += face
    }

    fun clear() {
        caps.clear()
        appliedPlanes.clear()
        appliedCyls.clear()
    }
}

private fun clipGlobalFeatures(start: Body, kept: List<Face>, st: GlobalClipState, openings: List<Face>): Pair<Body, List<Face>>? {
    val (planes, curved) = kept.partition { it.surface is Plane }
    val (globalPlanes, localPlanes) = planes.partition { isGlobalBoundingPlane(st.body, it, st.fit) }
    val (afterPlanes, missedPlanes) = clipGlobalPlaneList(start, globalPlanes, st) ?: return null
    val opened = openings.mapNotNull { it.surface as? Cylinder }
    val roofs = mutableListOf<BarrelRoof>()
    val (globalCyls, localCurved) = curved.partition { face ->
        if (face.surface is Sphere) BarrelRoof.at(face, st.fit, st.body::facesOn)?.let { roofs += it }
        face.surface is Cylinder && opened.none { cylinder ->
            cylinder.coincidesWith(face.surface, st.fit, cylinder.frame.origin + cylinder.frame.x * cylinder.radius)
        } && isGlobalBoundingCylinder(st.body, face, st.thickness, st.fit)
    }
    val (afterCyls, missedCyls) = clipGlobalCylList(afterPlanes, globalCyls, st) ?: return null
    val local = missedPlanes + localPlanes + missedCyls + localCurved
    return if (roofs.isEmpty()) afterCyls to local else clipRoofs(afterCyls, roofs, st, local, openings)
}

private fun clipRoofs(
    start: Body,
    roofs: List<BarrelRoof>,
    st: GlobalClipState,
    local: List<Face>,
    openings: List<Face>,
): Pair<Body, List<Face>> {
    val handled = mutableSetOf<Face>()
    val core = roofs.groupBy { it.flat }.entries.fold(start) { current, (flat, group) ->
        val sides = group.flatMapTo(mutableSetOf()) { listOf(it.cap, it.side) }
        // The flat end only reaches beyond the plane at its shared barrel arcs. Every other edge belongs to a tested neighbour.
        val end = group.first().end
        val covered = flat !in openings && st.clipped(end) && group.all { it.end === end && it.side !in openings } &&
            flat.boundsExcept(st.body, st.fit, sides + end)
        if (!covered) return@fold current
        val cut = clipUnderRoofs(current, flat, group, st) ?: return@fold current
        handled += flat
        handled += sides
        cut
    }
    return core to if (handled.isEmpty()) local else local.filterNot { it in handled }
}

private fun clipUnderRoofs(core: Body, flat: Face, roofs: List<BarrelRoof>, st: GlobalClipState): Body? {
    val base = inwardHalfSpace(flat, st.thickness, core.bounds, st.fit) ?: return null
    // Offset the plane and the round roofs separately, then meet them at the new sharp rim.
    val limit = roofs.fold(base) { half, roof ->
        val tool = roof.tool(st.thickness, st.fit) ?: return null
        safeUnion(half, tool, st.fit) ?: return null
    }
    return safeIntersect(core, limit, st.fit)?.takeUnless { it.isEmpty }
}

private fun clipGlobalPlaneList(start: Body, globalPlanes: List<Face>, st: GlobalClipState): Pair<Body, List<Face>>? {
    val unique = mutableListOf<Face>()
    for (f in globalPlanes) {
        if (unique.none { samePlaneSide(it, f, st.fit) }) unique += f
    }
    if (unique.isEmpty()) return start to emptyList()
    val hb = safeBounds(start) ?: return null
    val batchClip = if (unique.size >= 2) {
        buildConvexClipSolid(unique, st.thickness, hb, st.fit)?.let { safeIntersect(start, it, st.fit) }
    } else {
        null
    }
    return if (batchClip != null) {
        unique.forEach(st::record)
        st.compact(batchClip) to emptyList()
    } else {
        clipGlobalPlanesOneByOne(start, unique, st)
    }
}

private fun clipGlobalPlanesOneByOne(start: Body, unique: List<Face>, st: GlobalClipState): Pair<Body, List<Face>>? {
    var hollow = start
    val missed = mutableListOf<Face>()
    for (f in unique) {
        if (hollow.isEmpty) return null
        val clipped = inwardHalfSpace(f, st.thickness, hollow.bounds, st.fit)?.let { safeIntersect(hollow, it, st.fit) }
        if (clipped == null) {
            missed += f
        } else if (clipped.isEmpty) {
            return null
        } else {
            hollow = st.compact(clipped)
            st.record(f)
        }
    }
    return hollow to missed
}

private fun clipGlobalCylList(start: Body, globalCyls: List<Face>, st: GlobalClipState): Pair<Body, List<Face>>? {
    var hollow = start
    val missed = mutableListOf<Face>()
    for (f in globalCyls) {
        if (hollow.isEmpty) return null
        val c = f.surface as Cylinder
        if (st.appliedCyls.any { it.coincidesWith(c, st.fit, c.frame.origin + c.frame.x * c.radius) }) continue
        val clipped = inwardCylinder(f, st.thickness, hollow.bounds, st.fit)?.let { safeIntersect(hollow, it, st.fit) }
        if (clipped == null) {
            missed += f
        } else if (clipped.isEmpty) {
            return null
        } else {
            hollow = st.compact(clipped)
            st.appliedCyls += c
        }
    }
    return hollow to missed
}

internal class OffsetSplineFitter(private val fit: Tolerance) {
    private val posTol = fit.linear * 0.25
    private val normTol = sqrt(sqrt(fit.angular)) * 2.0

    fun fit(base: BSplineSurface, dist: Double): BSplineSurface? {
        if (base.periodU != null || base.periodV != null) return null
        val cl = base.clamped()
        var knotsU = cl.knotsU
        var knotsV = cl.knotsV
        val maxAttempts = 3
        var result: BSplineSurface? = null
        var attempt = 0
        while (attempt < maxAttempts && result == null) {
            val fitted = interpolateGrid(cl, knotsU, knotsV, dist) ?: break
            val (badU, badV) = failingSpans(cl, fitted, dist, knotsU, knotsV)
            if (badU.isEmpty() && badV.isEmpty()) {
                result = fitted
            } else {
                if (badU.isNotEmpty()) knotsU = (knotsU + badU).sorted()
                if (badV.isNotEmpty()) knotsV = (knotsV + badV).sorted()
            }
            attempt++
        }
        return result
    }

    private fun interpolateGrid(cl: BSplineSurface, knotsU: List<Double>, knotsV: List<Double>, dist: Double): BSplineSurface? {
        val gu = grevilleAbscissae(knotsU, cl.degreeU)
        val gv = grevilleAbscissae(knotsV, cl.degreeV)
        val nU = gu.size
        val nV = gv.size
        val coords = 3
        val matU = Array(nU) { i -> bsplineBasisRow(knotsU, cl.degreeU, nU, gu[i]) }
        val matV = Array(nV) { j -> bsplineBasisRow(knotsV, cl.degreeV, nV, gv[j]) }
        val rhsU = Array(nU) { i ->
            DoubleArray(nV * coords).also { row ->
                for (j in 0 until nV) {
                    val uv = Vec2(gu[i], gv[j])
                    val p = cl.point(uv) + cl.normal(uv) * dist
                    row[j * coords] = p.x
                    row[j * coords + 1] = p.y
                    row[j * coords + 2] = p.z
                }
            }
        }
        val qU = solveCollocation(matU, rhsU) ?: return null
        val rhsV = Array(nV) { j ->
            DoubleArray(nU * coords).also { row ->
                for (i in 0 until nU) {
                    row[i * coords] = qU[i][j * coords]
                    row[i * coords + 1] = qU[i][j * coords + 1]
                    row[i * coords + 2] = qU[i][j * coords + 2]
                }
            }
        }
        val ctrl = solveCollocation(matV, rhsV) ?: return null
        val net = List(nU) { i -> List(nV) { j -> Vec3(ctrl[j][i * coords], ctrl[j][i * coords + 1], ctrl[j][i * coords + 2]) } }
        return BSplineSurface(cl.degreeU, cl.degreeV, knotsU, knotsV, net)
    }

    private fun failingSpans(
        cl: BSplineSurface,
        fitted: BSplineSurface,
        dist: Double,
        knotsU: List<Double>,
        knotsV: List<Double>,
    ): Pair<Set<Double>, Set<Double>> {
        val uSpans = distinctIntervals(knotsU)
        val vSpans = distinctIntervals(knotsV)
        val half = 0.5
        val uMids = uSpans.map { (it.first + it.second) * half }
        val vMids = vSpans.map { (it.first + it.second) * half }
        val uKnots = boundaryParams(uSpans)
        val vKnots = boundaryParams(vSpans)
        val badU = LinkedHashSet<Double>()
        val badV = LinkedHashSet<Double>()
        for (u in uMids) {
            for (v in vKnots) {
                if (!matchesOffsetAt(cl, fitted, dist, Vec2(u, v))) badU += u
            }
        }
        for (u in uKnots) {
            for (v in vMids) {
                if (!matchesOffsetAt(cl, fitted, dist, Vec2(u, v))) badV += v
            }
        }
        for (u in uMids) {
            for (v in vMids) {
                if (!matchesOffsetAt(cl, fitted, dist, Vec2(u, v)) && u !in badU && v !in badV) {
                    badU += u
                    badV += v
                }
            }
        }
        return badU to badV
    }

    private fun boundaryParams(spans: List<Pair<Double, Double>>): List<Double> = buildList {
        add(spans.first().first)
        for ((_, b) in spans) add(b)
    }

    private fun matchesOffsetAt(cl: BSplineSurface, fitted: BSplineSurface, dist: Double, uv: Vec2): Boolean {
        val expectedN = cl.normal(uv)
        val expectedP = cl.point(uv) + expectedN * dist
        val gotP = fitted.point(uv)
        val gotN = fitted.normal(uv)
        return gotP.distanceTo(expectedP) <= posTol && (expectedN dot gotN) >= 0.0 && (expectedN - gotN).length <= normTol
    }

    private fun distinctIntervals(knots: List<Double>): List<Pair<Double, Double>> {
        val eps = 1e-12
        val out = mutableListOf<Pair<Double, Double>>()
        for (i in 0 until knots.lastIndex) {
            if (knots[i + 1] - knots[i] > eps) out += knots[i] to knots[i + 1]
        }
        return out
    }
}

private fun finiteDiff(fn: (Double) -> Vec3, lo: Double, hi: Double, h: Double): (Double) -> Vec3 = { t ->
    val a = max(lo, t - h)
    val b = min(hi, t + h)
    (fn(b) - fn(a)) / (b - a)
}

private fun exactOffsetPoint(face: Face, p: Vec3, dist: Double, target: Surface): Vec3 {
    val surf = face.surface
    if (surf is BSplineSurface) {
        val uv = clampBsplineUv(surf, surf.parameters(p))
        return when {
            dist == 0.0 -> surf.point(uv)
            target is BSplineSurface && target !== surf -> target.point(clampBsplineUv(target, uv))
            else -> surf.point(uv) + surf.normal(uv) * (if (face.forward) dist else -dist)
        }
    }
    val onBase = if (surf is OffsetSurface) p else surf.point(surf.parameters(p))
    return if (dist == 0.0) onBase else onBase + face.normalAt(onBase) * dist
}

private fun clampedOffsetCurveFn(
    face: Face,
    edge: Edge,
    dist: Double,
    verts: Pair<Vertex, Vertex>,
    targetSurface: Surface? = null,
): (Double) -> Vec3 {
    val lo = min(edge.start, edge.end)
    val hi = max(edge.start, edge.end)
    val span = hi - lo
    val vLo = if (edge.start <= edge.end) verts.first.position else verts.second.position
    val vHi = if (edge.start <= edge.end) verts.second.position else verts.first.position
    val raw: (Double) -> Vec3 = if (targetSurface != null) {
        { t -> exactOffsetPoint(face, edge.curve.point(t), dist, targetSurface) }
    } else if (dist == 0.0) {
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
    if (abs(dist) <= fit.linear) {
        return edge.curve.takeIf {
            it.point(edge.start).distanceTo(verts.first.position) <= fit.linear &&
                it.point(edge.end).distanceTo(verts.second.position) <= fit.linear
        }
    }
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
    val outerSurf: Surface = if (abs(outDist) <= fit.linear) surf else cachedOffsetSurface(surf, offsets.outAdv)
    val innerSurf: Surface = if (abs(inDist) <= fit.linear) surf else cachedOffsetSurface(surf, offsets.inAdv)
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
    max(0.0, max(u, v))
}

private fun allInward(plane: Plane, forward: Boolean, adjacent: List<Face>, fit: Tolerance): Boolean {
    val sign = if (forward) 1.0 else -1.0
    return adjacent.isNotEmpty() && adjacent.all { side ->
        side.edges.all { edge ->
            plane.signedDistance(edge.startVertex.position) * sign <= fit.linear &&
                plane.signedDistance(edge.midpoint) * sign <= fit.linear &&
                plane.signedDistance(edge.endVertex.position) * sign <= fit.linear
        }
    }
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

private fun safeSubtract(a: Body, b: Body, fit: Tolerance): Body? = safeCut { Booleans.subtract(a, b, fit).orNull() }

private fun safeSubtract(a: Body, b: CompoundTool, fit: Tolerance): Body? = safeCut { b.subtractFrom(a, fit).orNull() }

private inline fun safeCut(cut: () -> Body?): Body? = try {
    cut()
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

private fun subtractIfTouching(hollow: Body, tool: Body, fit: Tolerance): Body? =
    whenOverlapping(hollow, tool) { safeSubtract(hollow, tool, fit) }

private fun subtractIfTouching(hollow: Body, tool: CompoundTool, fit: Tolerance): Body? =
    whenOverlapping(hollow, tool.body) { safeSubtract(hollow, tool, fit) }

private inline fun whenOverlapping(hollow: Body, tool: Body, cut: () -> Body?): Body? {
    val hb = safeBounds(hollow) ?: return null
    val tb = safeBounds(tool) ?: return null
    return if (!hb.overlaps(tb)) hollow else cut()
}

private fun samePlaneSide(a: Face, b: Face, fit: Tolerance): Boolean {
    val pa = a.surface as Plane
    val pb = b.surface as Plane
    val na = if (a.forward) pa.frame.z else -pa.frame.z
    val nb = if (b.forward) pb.frame.z else -pb.frame.z
    return (na dot nb) > 0.0 && pa.coincidesWith(pb, fit, pb.frame.origin)
}

internal fun Body.abovePlane(flat: Face, thickness: Double, fit: Tolerance): Body? {
    val beneath = inwardHalfSpace(flat, thickness, bounds, fit) ?: return null
    return safeSubtract(this, beneath, fit)?.takeUnless { it.isEmpty }
}

private fun isGlobalBoundingPlane(body: Body, face: Face, fit: Tolerance): Boolean = face.boundsExcept(body, fit, emptySet())

internal fun Face.boundsHollow(tree: BoxTree, fit: Tolerance, at: (Int) -> Face): Boolean = boundsExcept(tree, fit, emptySet(), at)

private fun Face.boundsExcept(body: Body, fit: Tolerance, covered: Set<Face>): Boolean {
    val plane = surface as? Plane ?: return false
    val out = if (forward) plane.frame.z else -plane.frame.z
    val limit = (plane.frame.origin dot out) + fit.linear
    val reaches = { box: Aabb -> reachesPlane(box, out, limit) }
    return !body.anyFaceHoldingWhere(reaches) { other -> reachesBeyondPlane(other, covered, out, limit, reaches) }
}

private fun Face.boundsExcept(tree: BoxTree, fit: Tolerance, covered: Set<Face>, at: (Int) -> Face): Boolean {
    val plane = surface as? Plane ?: return false
    val out = if (forward) plane.frame.z else -plane.frame.z
    val limit = (plane.frame.origin dot out) + fit.linear
    val reaches = { box: Aabb -> reachesPlane(box, out, limit) }
    return !tree.anyWhere(reaches) { index -> reachesBeyondPlane(at(index), covered, out, limit, reaches) }
}

internal fun reachesPlane(box: Aabb, out: Vec3, limit: Double): Boolean {
    val x = if (out.x < 0) box.minX else box.maxX
    val y = if (out.y < 0) box.minY else box.maxY
    val z = if (out.z < 0) box.minZ else box.maxZ
    return x * out.x + y * out.y + z * out.z > limit
}

private fun Face.reachesBeyondPlane(other: Face, covered: Set<Face>, out: Vec3, limit: Double, reaches: (Aabb) -> Boolean): Boolean {
    val shape = other.surface
    // A loose trim enlarges the box but cannot move the cylinder past its tangent plane.
    val behind = shape is Cylinder && shape.behind(out, limit) && !reaches(other.bounds)
    if (other === this || other in covered || behind) return false
    return when (shape) {
        // Positive weights keep even a tilted rational patch inside its control hull.
        is BSplineSurface -> shape.net.any { row -> row.any { (it dot out) > limit } }
        else -> (other.spanAlong(out)?.endInclusive ?: Double.POSITIVE_INFINITY) > limit
    }
}

private fun Cylinder.behind(out: Vec3, limit: Double): Boolean = (frame.z dot out) == 0.0 && (frame.origin dot out) + radius <= limit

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
    val reaches = { box: Aabb -> boxCorners(box).any { cyl.signedDistance(it) > fit.linear } }
    return !body.anyFaceWhere(reaches) { other ->
        other.edges.any {
            cyl.signedDistance(it.startVertex.position) > fit.linear || cyl.signedDistance(it.endVertex.position) > fit.linear
        }
    }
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

private fun isClearFast(hollow: Body, f: Face, hollowBounds: Aabb, thickness: Double, fit: Tolerance): Boolean {
    val fb = f.bounds.grown(thickness + fit.linear)
    if (!hollowBounds.overlaps(fb) || isAlreadyClearOfHollow(f, hollowBounds, thickness, fit)) return true
    if (!hollow.anyFaceMeeting(fb, fit.linear)) {
        val probe = f.edges.firstOrNull()?.midpoint ?: fb.center
        if (hollow.locate(probe, fit) == Containment.OUTSIDE) return true
    }
    return false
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

/**
 * Outward dual of [Session]: constructs `farAir = outerBox \ body` with zero Booleans, carves outward wall slabs,
 * sharp convex edge miter wedges, and sharp convex vertex miter polyhedra out of `farAir` in spatially compact batches,
 * extracts the grown `outside` solid by flipping the inner cavity of `farAir`, and hollows it with `body` (extended
 * through any opened faces).
 */
private class OutwardSession(
    private val body: Body,
    private val thickness: Double,
    private val open: Set<FaceName>,
    private val name: String,
    private val fit: Tolerance,
    private val join: Boolean = true,
) {
    private val analytics = AnalyticWalls(thickness, fit)
    private val openedFaces = body.facesCalledAny(open)
    private val bodySize = body.bounds.size
    private val backScale = 0.1
    private val back = thickness * backScale
    private val names = ShellNames("oh")

    fun build(): Body? {
        val kept = body.faces.filter { it.name !in open }
        if ((open.isNotEmpty() && openedFaces.isEmpty()) || kept.isEmpty()) return null
        val boxFactor = 4.0
        val quarter = 0.25
        val margin = max(thickness * boxFactor, bodySize.length * quarter)
        val outerBox = body.bounds.grown(margin)
        val flippedBody = body.faces.map { f -> Face(f.surface, !f.forward, f.loops.map(Loop::reversed), f.name, f.origins) }
        val afterFaces = makeEnclosingBox(outerBox)
            ?.let { boxBody -> carveKeptFaces(Body(boxBody.faces + flippedBody), kept) }
            ?: return null
        val minVol = fit.linear * fit.linear * fit.linear
        fun finishWith(validate: Boolean): Body? {
            val afterVerts = carveSharpConvexFeatures(afterFaces, kept, validate)
            val made = extractOutsideFromFarAir(afterVerts, outerBox)
                ?.let { outside -> finishOutward(outside, flippedBody) }
                ?: return null
            return made.takeIf { MassProperties.of(it).volume > minVol && BodyCheck.wholeSince(it, listOf(body), fit) }
        }
        return finishWith(validate = false) ?: finishWith(validate = true)
    }

    // A tangent rim grows beyond the original opening plane. Only the opening itself cuts through that lip.
    private val clipPlanes by lazy {
        openedFaces.filter { it.surface is Plane && !tangentRim(it) && isGlobalBoundingPlane(body, it, fit) }
    }

    private fun tangentRim(face: Face): Boolean = face.edges.all { edge ->
        body.facesOn(edge).any { other -> other !== face && other.name !in open && smoothAlong(edge, face, other, fit) }
    }

    fun openExternalOutside(outside: Body): Body? {
        if (openedFaces.isEmpty()) return null
        val globalOpen = clipPlanes
        val trimmed = globalOpen.fold(outside as Body?) { cur, o ->
            cur?.let { b ->
                whileWanted(::wantedStill)
                inwardHalfSpace(o, 0.0, b.bounds, fit)?.let { hs -> safeIntersect(b, hs, fit) }
                    ?.takeIf { !it.isEmpty }
                    ?.let(::compactNames)
            }
        }
        val localOpen = openedFaces.filter { it !in globalOpen }
        val hollow = when {
            trimmed == null -> null
            localOpen.isEmpty() -> body
            else -> extendOpenedFaces(localOpen)
        }
        val made = if (trimmed != null && hollow != null) safeSubtract(trimmed, hollow, fit)?.takeIf { !it.isEmpty } else null
        val minVol = fit.linear * fit.linear * fit.linear
        return made?.takeIf { MassProperties.of(it).volume > minVol && BodyCheck.wholeSince(it, listOf(body), fit) }
    }

    private fun carveSharpConvexFeatures(afterFaces: Body, kept: List<Face>, validate: Boolean): Body {
        val miters = OutwardMiters(body, thickness, open, name, fit)
        val sharpEdges = miters.findSharpConvexKeptEdges(kept).filterNot { it.first in covered }
        val edgePad = 2.5
        val edgeTools = sharpEdges.mapNotNull { entry ->
            whileWanted(::wantedStill)
            val curve = entry.first.curve
            val eligible = (curve is Line || curve is Circle) &&
                !isToolClearOfAir(afterFaces, entry.first.bounds.grown(thickness * edgePad))
            if (eligible) miters.buildEdgeMiter(entry) else null
        }
        val edgeSpec = BatchSpec(cap = 20, spanFraction = 0.65)
        val afterEdges = carveToolsInBatches(afterFaces, edgeTools, edgeSpec, validate)
        val vertSpec = BatchSpec(cap = 32, spanFraction = 0.75)
        val vertTools = miters.buildVertexMiters(sharpEdges) { box -> isToolClearOfAir(afterEdges, box) }
        return carveToolsInBatches(afterEdges, vertTools, vertSpec, validate)
    }

    private fun makeEnclosingBox(box: Aabb): Body? {
        val sx = box.max.x - box.min.x
        val sy = box.max.y - box.min.y
        val sz = box.max.z - box.min.z
        val frame = Frame(box.min, Vec3.X, Vec3.Y)
        return Solids.extrude(Profile.rectangle(sx, sy), frame, sz, "outbox", fit).orNull()
    }

    private fun carveKeptFaces(start: Body, kept: List<Face>): Body? {
        val (first, stuck) = carveKeptFacesOnce(start, kept, emptyList())
        if (first != null) return first
        return if (stuck.isNotEmpty() && stuck.size * 2 <= kept.size) {
            carveKeptFacesOnce(start, kept, stuck).first
        } else {
            null
        }
    }

    private val bevels = OutwardBevels(open, fit, body::facesOn)
    private val covered = mutableSetOf<Edge>()
    var joinedBevel = false
        private set

    private fun carveKeptFacesOnce(start: Body, kept: List<Face>, priority: List<Face>): Pair<Body?, List<Face>> {
        covered.clear()
        val handled = LinkedHashSet<Face>()
        val failed = mutableListOf<Face>()
        val afterPrio = if (priority.isEmpty()) {
            start
        } else {
            handled += priority
            carveFaceGroup(start, priority, BatchSpec(cap = 12, spanFraction = 0.55), failed)
        }
        val restKept = if (priority.isEmpty()) kept else kept.filter { it !in handled }
        val afterSmooth = carveOutwardSmoothRegions(afterPrio, restKept, handled)
        val remaining = restKept.filter { it !in handled }
        val (planes, rest) = remaining.partition { it.surface is Plane }
        val (bsps, analyticsList) = rest.partition { it.surface is BSplineSurface }
        val afterPlanes = carveFaceGroup(afterSmooth, planes, BatchSpec(cap = 16, spanFraction = 0.65), failed)
        val afterAnalytics = carveFaceGroup(afterPlanes, analyticsList, BatchSpec(cap = 12, spanFraction = 0.55), failed)
        val afterBsps = carveFaceGroup(afterAnalytics, bsps, BatchSpec(cap = 12, spanFraction = 0.55), failed)
        return retryOutwardFaces(afterBsps, failed.distinct(), collectStuck = priority.isEmpty())
    }

    private fun carveFaceGroup(start: Body, group: List<Face>, spec: BatchSpec, failedOut: MutableList<Face>): Body {
        val joined = mutableSetOf<Face>()
        if (group.isEmpty()) return start
        val index = CoaxialIndex(group)
        val tools = mutableListOf<Pair<List<Face>, Body>>()
        val claimed = LinkedHashSet<Face>()
        for (f in group.sortedBy(bodySize::spatialKey)) {
            whileWanted(::wantedStill)
            if (f in claimed) continue
            val tool = if (join) bevels.tool(f, thickness) { it in clipPlanes }?.takeIf { safeBounds(it) != null } else null
            val built = if (tool == null) {
                outwardPrimaryWall(f, index)
            } else {
                joinedBevel = true
                joined += f
                listOf(f) to tool
            }
            if (built != null) {
                tools += built
                claimed += built.first
            } else if (!isFoldingOutwardBspline(f)) {
                failedOut += f
            }
        }
        val (after, failedMain) = applyIndexedBatches(start, tools, spec)
        if (joined.isNotEmpty()) joined.removeAll(failedMain.toSet())
        joined.flatMapTo(covered) { it.edges }
        failedOut += failedMain
        return after
    }

    private fun carveOutwardSmoothRegions(start: Body, kept: List<Face>, handled: MutableSet<Face>): Body {
        val seeds = kept.filter { it.surface is BSplineSurface && !isFoldingOutwardBspline(it) && it !in handled }
        if (seeds.isEmpty()) return start
        val allowed = kept.filter { it !in handled && canJoinOutwardSmooth(it) }.toMutableSet()
        val visited = LinkedHashSet<Face>()
        val regions = mutableListOf<List<Face>>()
        for (seed in seeds) {
            whileWanted(::wantedStill)
            if (seed !in handled && seed !in visited && seed in allowed) {
                val region = collectSmoothRegion(body, seed, allowed)
                visited += region
                allowed -= region.toSet()
                if (region.size >= 2) regions += region
            }
        }
        if (regions.isEmpty()) return start
        val after = if (regions.size >= 2) {
            SmoothRegionBatcher(fit, ::buildOutwardPreferredSlab, ::subtractOutwardRegion, ::compactNames)
                .subtractAll(start, regions, handled)
        } else {
            carveSingleSmoothRegion(start, regions.single(), handled)
        }
        return regions.filter { reg -> reg.any { it !in handled } }.fold(after) { cur, reg ->
            refineOutwardRegion(reg).fold(cur) { acc, sub -> carveSingleSmoothRegion(acc, sub, handled) }
        }
    }

    private fun refineOutwardRegion(region: List<Face>): List<List<Face>> {
        val half = 0.5
        val tight = thickness to (fit.linear * half)
        val allowed = region.toMutableSet()
        val visited = LinkedHashSet<Face>()
        val subRegions = mutableListOf<List<Face>>()
        for (seed in region.filter { it.surface is BSplineSurface }) {
            if (seed !in visited && seed in allowed) {
                val sub = collectSmoothRegion(body, seed, allowed, tight)
                visited += sub
                allowed -= sub.toSet()
                if (sub.size >= 2 && sub.size < region.size) subRegions += sub
            }
        }
        return subRegions
    }

    private fun buildOutwardPreferredSlab(region: List<Face>): Body? {
        val safeBack = safeOutwardRegionBack(region)
        val inDist = if (safeBack > 0.0) -safeBack else 0.0
        return buildSmoothRegionSlab(region, thickness, inDist, fit)
    }

    private fun subtractOutwardRegion(air: Body, region: List<Face>, triedPreferred: Boolean): Body? {
        val safeBack = safeOutwardRegionBack(region)
        val inShifts = when {
            !triedPreferred && safeBack > 0.0 -> listOf(-safeBack, 0.0)
            !triedPreferred -> listOf(0.0)
            safeBack > 0.0 -> listOf(0.0)
            else -> emptyList()
        }
        for (inDist in inShifts) {
            whileWanted(::wantedStill)
            val slab = buildSmoothRegionSlab(region, thickness, inDist, fit)
            val sub = slab?.takeIf { BodyCheck.findings(it, fit).isEmpty() }?.let { safeSubtract(air, it, fit) }
            if (sub != null && !sub.isEmpty) return sub
        }
        return null
    }

    private fun carveSingleSmoothRegion(air: Body, region: List<Face>, handled: MutableSet<Face>): Body {
        val safeBack = safeOutwardRegionBack(region)
        val inShifts = if (safeBack > 0.0) listOf(-safeBack, 0.0) else listOf(0.0)
        for (inDist in inShifts) {
            whileWanted(::wantedStill)
            val slab = buildSmoothRegionSlab(region, thickness, inDist, fit)
            val sub = slab?.takeIf { BodyCheck.findings(it, fit).isEmpty() }?.let { safeSubtract(air, it, fit) }
            if (sub != null && !sub.isEmpty) {
                handled += region
                return compactNames(sub)
            }
        }
        return air
    }

    private fun safeOutwardRegionBack(region: List<Face>): Double {
        val quarter = 0.25
        val minFactor = 4.0
        var b = back
        for (f in region) {
            when (val s = f.surface) {
                is Cylinder -> if (f.forward) b = min(b, s.radius * quarter)
                is Sphere -> if (f.forward) b = min(b, s.radius * quarter)
                is Torus -> if (f.forward) b = min(b, s.minor * quarter)
                is BSplineSurface -> if (cachedFoldsOffset(s, if (f.forward) -b else b)) b = 0.0
                else -> Unit
            }
        }
        return if (b > fit.linear * minFactor) b else 0.0
    }

    private fun canJoinOutwardSmooth(face: Face): Boolean = when (val s = face.surface) {
        is Plane -> true
        is BSplineSurface -> !cachedFoldsOffset(s, if (face.forward) thickness else -thickness)
        is Cylinder -> face.forward || s.radius > thickness + fit.linear
        is Sphere -> face.forward || s.radius > thickness + fit.linear
        is Torus -> face.forward || (s.minor > thickness + fit.linear && s.major > s.minor + thickness + fit.linear)
        is Cone -> true
        else -> false
    }

    private fun isFoldingOutwardBspline(face: Face): Boolean {
        val s = face.surface as? BSplineSurface ?: return false
        return cachedFoldsOffset(s, if (face.forward) thickness else -thickness)
    }

    private fun outwardPrimaryWall(f: Face, index: CoaxialIndex): Pair<List<Face>, Body>? {
        coaxialOutwardWall(f, index)?.let { return it }
        val tool = when (f.surface) {
            is Plane -> outwardPlaneSlab(f)
            is Cylinder, is Cone, is Torus, is Sphere -> analytics.outwardWallSolid(f)
            is BSplineSurface -> if (isFoldingOutwardBspline(f)) null else outwardBsplineSlab(f)
            else -> CurvedOffsetSlab.slabOf(body, f, thickness, fit)
        }
        return tool?.let { listOf(f) to it }
    }

    private fun coaxialOutwardWall(f: Face, index: CoaxialIndex): Pair<List<Face>, Body>? {
        if (hasOpenedCoaxialOut(f)) return null
        return when (val s = f.surface) {
            is Cylinder -> axialCluster(index.cyls[cylKey(s, f.forward)].orEmpty(), f, s.frame, fit)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.outwardMergedCylinderWall(cl, s, f.forward)?.let { cl to it } }
            is Cone -> axialCluster(index.cones[coneKey(s, f.forward)].orEmpty(), f, s.frame, fit)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.coneWallSolid(cl, s, !f.forward, allowAxExt = false)?.let { cl to it } }
            is Torus -> connectedCluster(index.toruses[torusKey(s, f.forward)].orEmpty(), f)
                .takeIf { it.size >= 2 }?.let { cl -> analytics.torusWallSolid(cl, s, !f.forward)?.let { cl to it } }
            else -> null
        }
    }

    private fun hasOpenedCoaxialOut(f: Face): Boolean = when (val s = f.surface) {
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

    private fun outwardPlaneSlab(face: Face, backShift: Double = back): Body? {
        val plane = face.surface as Plane
        val frame = if (face.forward) plane.frame else Frame(plane.frame.origin, plane.frame.x, -plane.frame.y)
        val loops = face.loops.mapNotNull { cleanProfileLoop(it, frame, fit) }
        val tag = "$name.ow.${face.name.value}"
        if (loops.isEmpty() || backShift <= fit.linear) return Prisms.of(face, thickness, tag, fit).orNull()
        val outer = loops.maxBy { abs(profileLoopArea(it)) }
        val profile = Profile(outer, loops.filter { it !== outer })
        return Prisms.of(frame.copy(origin = frame.origin - frame.z * backShift), profile, thickness + backShift, tag, fit).orNull()
            ?: Prisms.of(face, thickness, tag, fit).orNull()
    }

    private fun outwardBsplineSlab(face: Face): Body? = buildSeamedClosedBsplineSlab(face, thickness, -back, fit)
        ?: buildSeamedClosedBsplineSlab(face, thickness, 0.0, fit)
        ?: CurvedOffsetSlab.backShiftOf(face, thickness, fit)?.let { CurvedOffsetSlab.slabBetween(body, face, it, thickness, fit) }
        ?: CurvedOffsetSlab.slabOf(body, face, thickness, fit)
        ?: singletonOutwardBsplineSlab(face)

    private fun singletonOutwardBsplineSlab(face: Face): Body? {
        val safeBack = safeOutwardRegionBack(listOf(face))
        val withBack = if (safeBack > 0.0) buildSmoothRegionSlab(listOf(face), thickness, -safeBack, fit) else null
        return withBack?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
            ?: buildSmoothRegionSlab(listOf(face), thickness, 0.0, fit)?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun retryOutwardFaces(start: Body, pending: List<Face>, collectStuck: Boolean): Pair<Body?, List<Face>> {
        var air = start
        val stuck = mutableListOf<Face>()
        for (f in pending) {
            whileWanted(::wantedStill)
            if (isToolClearOfAir(air, f.bounds.grown(thickness + fit.linear)) || isNormalSlabClear(air, f, thickness, fit, sign = 1.0)) {
                continue
            }
            val next = retrySingleOutwardFace(air, f)
            if (next != null) {
                air = compactNames(next)
            } else if (!isFoldingOutwardBspline(f)) {
                if (!collectStuck) return null to emptyList()
                stuck += f
            }
        }
        return (if (stuck.isEmpty()) air else null) to stuck
    }

    private fun retrySingleOutwardFace(air: Body, f: Face): Body? {
        val half = 0.5
        val quarter = 0.25
        val tiny = 0.02
        val builders: List<() -> Body?> = when (val s = f.surface) {
            is Plane -> listOf(
                { Prisms.of(f, thickness, "$name.ow.${f.name.value}", fit).orNull() },
                { outwardPlaneSlab(f, thickness * quarter) },
                { outwardPlaneSlab(f, thickness * tiny) },
                { outwardPlaneSlab(f, back) },
                { outwardPlaneSlab(f, thickness * half) },
            )
            is Torus -> listOf(
                { analytics.outwardWallSolid(f) },
                { analytics.torusWallSolid(listOf(f), s, !f.forward, TorusWallOpts(widenPhi = f.forward)) },
                { analytics.torusWallSolid(listOf(f), s, !f.forward, TorusWallOpts(widenLon = true)) },
                { analytics.torusWallSolid(listOf(f), s, !f.forward, TorusWallOpts(widenLon = true, widenPhi = f.forward)) },
                { analytics.torusWallSolid(listOf(f), s, !f.forward, TorusWallOpts(backScaleOverride = 0.0)) },
                { CurvedOffsetSlab.slabOf(body, f, thickness, fit) },
            )
            is Cylinder, is Cone, is Sphere -> listOf(
                { analytics.outwardWallSolid(f) },
                { CurvedOffsetSlab.slabOf(body, f, thickness, fit) },
            )
            else -> listOf(
                { singletonOutwardBsplineSlab(f) },
                { CurvedOffsetSlab.slabOf(body, f, thickness, fit) },
            )
        }
        return builders.firstNotNullOfOrNull { build ->
            whileWanted(::wantedStill)
            build()?.let { tool -> subtractIfTouching(air, tool, fit)?.takeIf { !it.isEmpty } }
        }
    }

    private fun applyIndexedBatches(
        start: Body,
        items: List<Pair<List<Face>, Body>>,
        spec: BatchSpec,
        validate: Boolean = false,
    ): Pair<Body, List<Face>> {
        val maxSpan = bodySize.length * spec.spanFraction
        var air = start
        val failed = mutableListOf<Face>()
        val remaining = items.mapNotNull { item -> safeBounds(item.second)?.let { item to it } }.toMutableList()
        while (remaining.isNotEmpty()) {
            whileWanted(::wantedStill)
            val batch = packOutwardBatch(air, remaining, spec.cap, maxSpan)
            air = if (batch.isNotEmpty()) {
                subtractIndexedBatch(air, batch, failed, validate)
            } else {
                subtractSingleRemaining(air, remaining, failed, validate)
            }
        }
        return air to failed
    }

    private fun packOutwardBatch(
        air: Body,
        remaining: MutableList<Pair<Pair<List<Face>, Body>, Aabb>>,
        cap: Int,
        maxSpan: Double,
    ): List<Pair<List<Face>, Body>> {
        val padFactor = 4.0
        val batch = mutableListOf<Pair<List<Face>, Body>>()
        val usedBoxes = mutableListOf<Aabb>()
        var batchBox: Aabb? = null
        val iter = remaining.iterator()
        while (iter.hasNext() && batch.size < cap) {
            val (item, box) = iter.next()
            if (isToolClearOfAir(air, box)) {
                iter.remove()
            } else if (canPackOutwardBox(box, usedBoxes, batchBox, maxSpan, padFactor)) {
                batch += item
                usedBoxes += box.grown(fit.linear * padFactor)
                batchBox = batchBox?.let { unionAabb(it, box) } ?: box
                iter.remove()
            }
        }
        return batch
    }

    private fun canPackOutwardBox(box: Aabb, usedBoxes: List<Aabb>, batchBox: Aabb?, maxSpan: Double, padFactor: Double): Boolean {
        val padded = box.grown(fit.linear * padFactor)
        return usedBoxes.none { it.overlaps(padded) } &&
            (batchBox == null || unionAabb(batchBox, box).size.length <= maxSpan)
    }

    private fun subtractSingleRemaining(
        air: Body,
        remaining: MutableList<Pair<Pair<List<Face>, Body>, Aabb>>,
        failed: MutableList<Face>,
        validate: Boolean,
    ): Body {
        val entry = remaining.removeFirstOrNull() ?: return air
        return if (isToolClearOfAir(air, entry.second)) air else subtractIndexedBatch(air, listOf(entry.first), failed, validate)
    }

    private fun isToolClearOfAir(air: Body, box: Aabb): Boolean =
        !air.anyFaceMeeting(box, fit.linear) && air.locate(box.center, fit) == Containment.OUTSIDE

    private fun subtractIndexedBatch(
        start: Body,
        items: List<Pair<List<Face>, Body>>,
        failed: MutableList<Face>,
        validate: Boolean,
    ): Body = when {
        items.isEmpty() || start.isEmpty -> start
        items.size == 1 -> subtractSingleItem(start, items.single(), failed, validate)
        else -> {
            val compound = CompoundTool(items.map { it.second })
            val merged = subtractIfTouching(start, compound, fit)?.takeIf {
                !it.isEmpty && (!validate || BodyCheck.wholeSince(it, listOf(body), fit))
            }
            if (merged != null) {
                compactNames(merged)
            } else {
                val mid = items.size / 2
                val left = subtractIndexedBatch(start, items.take(mid), failed, validate)
                subtractIndexedBatch(left, items.drop(mid), failed, validate)
            }
        }
    }

    private fun subtractSingleItem(start: Body, item: Pair<List<Face>, Body>, failed: MutableList<Face>, validate: Boolean): Body {
        val (fs, tool) = item
        val tb = safeBounds(tool)
        if (tb != null && isToolClearOfAir(start, tb)) return start
        val sub = subtractIfTouching(start, tool, fit)?.takeIf {
            !it.isEmpty && (!validate || BodyCheck.wholeSince(it, listOf(body), fit))
        }
        return if (sub != null) compactNames(sub) else start.also { failed += fs }
    }

    private fun carveToolsInBatches(start: Body, tools: List<Body>, spec: BatchSpec, validate: Boolean): Body {
        if (tools.isEmpty()) return start
        val indexed = tools.map { emptyList<Face>() to it }
        val (after, _) = applyIndexedBatches(start, indexed, spec, validate)
        return after
    }

    private fun extractOutsideFromFarAir(farAir: Body, outerBox: Aabb): Body? {
        val innerShells = farAir.shells.filter { sh -> !shellTouchesOuterBox(sh, outerBox) }
        if (innerShells.isEmpty()) return null
        val offsets = mutableListOf<Face>()
        val outsideFaces = innerShells.flatten().mapIndexed { i, f ->
            val face = Face(f.surface, !f.forward, f.loops.map(Loop::reversed), FaceName("$name.o$i"))
            if (face.surface is OffsetSurface) offsets += face
            face
        }
        val skin = Body(outsideFaces)
        val outside = if (offsets.isEmpty()) skin else RollingOffsets(body, fit).recover(skin, offsets)
        val minVol = fit.linear * fit.linear * fit.linear
        return outside.takeIf { it.properties.volume > body.properties.volume + minVol }
    }

    private fun shellTouchesOuterBox(shell: List<Face>, outerBox: Aabb): Boolean {
        val eps = fit.linear * 4.0
        return shell.any { f ->
            val b = f.bounds
            abs(b.min.x - outerBox.min.x) <= eps || abs(b.max.x - outerBox.max.x) <= eps ||
                abs(b.min.y - outerBox.min.y) <= eps || abs(b.max.y - outerBox.max.y) <= eps ||
                abs(b.min.z - outerBox.min.z) <= eps || abs(b.max.z - outerBox.max.z) <= eps
        }
    }

    private fun finishOutward(outside: Body, flippedBody: List<Face>): Body? = if (open.isEmpty()) {
        finishClosedOutward(outside, flippedBody)
    } else {
        val hasGlobalPlane = clipPlanes.isNotEmpty()
        val direct = if (hasGlobalPlane) openExternalOutside(outside) else null
        direct ?: extendOpenedBody()?.let { extended -> safeSubtract(outside, extended, fit)?.takeIf { !it.isEmpty } }
    }

    private fun finishClosedOutward(outside: Body, flippedBody: List<Face>): Body? {
        val clear = outside.faces.none { of -> body.anyFaceMeeting(of.bounds, fit.linear) } ||
            isCoreStrictlyInsideBody(body, outside, fit)
        val direct = carriedBody(outside, emptyMap(), flippedBody)
        val directSound = { BodyCheck.wholeSince(direct, listOf(body), fit) }
        return when {
            clear && directSound() -> direct
            else -> safeSubtract(outside, body, fit)?.takeIf { !it.isEmpty } ?: direct.takeIf { directSound() }
        }
    }

    private fun extendOpenedBody(): Body? = extendOpenedFaces(openedFaces)

    private fun extendOpenedFaces(faces: List<Face>): Body? {
        var hollow = body
        for (o in faces) {
            whileWanted(::wantedStill)
            val next = outwardCapForOpened(o)?.let { safeUnion(hollow, it, fit) }
                ?: Shells.moveFace(hollow, o.name, thickness, fit).orNull()
                ?: return null
            hollow = compactNames(next)
        }
        return hollow
    }

    private fun outwardCapForOpened(o: Face): Body? = when (val s = o.surface) {
        is Plane -> outwardPlaneSlab(o)
        is Cylinder -> if (canUseCoaxialOutwardCap(o, s.frame, fit)) analytics.outwardCap(o) else null
        is Cone -> if (canUseCoaxialOutwardCap(o, s.frame, fit)) analytics.outwardCap(o) else null
        is Torus -> if (o.edges.none { it.curve is BSplineCurve }) analytics.outwardCap(o) else null
        is BSplineSurface -> outwardBsplineSlab(o)
        else -> null
    } ?: CurvedOffsetSlab.slabOf(body, o, thickness, fit)

    private fun compactNames(current: Body): Body = names.compact(current)
}

/** Sharp convex edge and vertex miter solids filling the outward offset corners for [OutwardSession]. */
private class OutwardMiters(
    private val body: Body,
    private val thickness: Double,
    private val open: Set<FaceName>,
    private val name: String,
    private val fit: Tolerance,
) {
    private val backScale = 0.1
    private val back = thickness * backScale

    fun findSharpConvexKeptEdges(kept: List<Face>): List<Triple<Edge, Pair<Face, Coedge>, Pair<Face, Coedge>>> {
        val keptSet = kept.toSet()
        return body.usesOf.entries.mapNotNull { (edge, uses) -> sharpConvexEntry(edge, uses, keptSet) }
    }

    private fun sharpConvexEntry(
        edge: Edge,
        uses: List<Pair<Face, Coedge>>,
        keptSet: Set<Face>,
    ): Triple<Edge, Pair<Face, Coedge>, Pair<Face, Coedge>>? {
        if (uses.size != 2) return null
        val (f1, ce1) = uses[0]
        val (f2, ce2) = uses[1]
        if (f1 !in keptSet || f2 !in keptSet || f1 === f2) return null
        val half = 0.5
        val smoothSin = 0.005
        val midT = (edge.start + edge.end) * half
        val p = edge.curve.point(midT)
        val rawTan = edge.curve.derivative(midT)
        if (rawTan.length <= fit.linear) return null
        val tEdge = (if (ce1.forward) rawTan else -rawTan).normalized()
        val convex = ((tEdge cross f1.normalAt(p)) dot f2.normalAt(p)) > smoothSin
        return if (convex) Triple(edge, f1 to ce1, f2 to ce2) else null
    }

    fun buildEdgeMiter(entry: Triple<Edge, Pair<Face, Coedge>, Pair<Face, Coedge>>): Body? {
        val (edge, u1, u2) = entry
        val (f1, _) = u1
        val (f2, _) = u2
        return when (val curve = edge.curve) {
            is Line -> buildLineEdgeMiter(edge, f1, f2)
            is Circle -> buildCircleEdgeMiter(edge, curve, f1, f2)
            else -> null
        }
    }

    private fun isExactMiterFace(f: Face): Boolean = when (f.surface) {
        is Plane -> true
        is Cylinder, is Cone, is Sphere, is Torus -> f.forward
        else -> false
    }

    private fun otherFacesAt(v: Vertex, f1: Face, f2: Face): List<Face> = facesAtVert[v].orEmpty().filter { it !== f1 && it !== f2 }

    private fun buildLineEdgeMiter(edge: Edge, f1: Face, f2: Face): Body? {
        val p0 = edge.startVertex.position
        val p1 = edge.endVertex.position
        val len = p0.distanceTo(p1)
        if (!isExactMiterFace(f1) || !isExactMiterFace(f2) || len <= fit.linear) return null
        val dir = (p1 - p0) / len
        val mid = edge.midpoint
        val n1 = f1.normalAt(mid)
        val n2 = f2.normalAt(mid)
        val steadyAng = 0.03
        val steady = listOf(p0, p1).all { q ->
            (f1.normalAt(q) - n1).length <= steadyAng && (f2.normalAt(q) - n2).length <= steadyAng
        }
        val poly = if (steady) miterPoly3D(n1, n2) else null
        return poly?.let { extrudeAndClipLineMiter(edge, f1, f2, it) }
    }

    private fun extrudeAndClipLineMiter(edge: Edge, f1: Face, f2: Face, poly: List<Vec3>): Body? {
        val p0 = edge.startVertex.position
        val p1 = edge.endVertex.position
        val len = p0.distanceTo(p1)
        val dir = (p1 - p0) / len
        val v0Other = otherFacesAt(edge.startVertex, f1, f2)
        val v1Other = otherFacesAt(edge.endVertex, f1, f2)
        val ext0 = tangentTorusEndExtension(p0, -dir, v0Other)
        val ext1 = tangentTorusEndExtension(p1, dir, v1Other)
        val x = f1.normalAt(edge.midpoint)
        val y = (dir cross x).normalized()
        val pts2 = poly.map { q -> Vec2(q dot x, q dot y) }
        val ordered = if (polygonSignedArea2D(pts2) >= 0.0) pts2 else pts2.reversed()
        val raw = Solids.extrude(Profile.polygon(ordered), Frame(p0 - dir * ext0, x, y), len + ext0 + ext1, "$name.em", fit).orNull()
        val convexEnds = (if (ext0 > 0.0) v0Other else emptyList()) + (if (ext1 > 0.0) v1Other else emptyList())
        return raw?.let { clipMiterByConvexFaces(it, (listOf(f1, f2) + convexEnds).distinct()) }
            ?.let { clipMiterByEndPlanes(it, edge, f1, f2) }
    }

    private fun tangentTorusEndExtension(vPos: Vec3, outDir: Vec3, others: List<Face>): Double {
        val tangentAng = 0.03
        val eligible = others.isNotEmpty() &&
            others.all { it.surface is Torus && it.forward && it.name !in open && abs(it.normalAt(vPos) dot outDir) <= tangentAng }
        return if (eligible) thickness + back else 0.0
    }

    private val facesAtVert: Map<Vertex, List<Face>> by lazy { facesAtVertices(body) }

    private fun clipMiterByEndPlanes(raw: Body, edge: Edge, f1: Face, f2: Face): Body? {
        val endPairs = listOf(edge.startVertex to edge.endVertex, edge.endVertex to edge.startVertex)
        val planes = endPairs.flatMap { (v, other) ->
            facesAtVert[v].orEmpty().filter { ep ->
                ep !== f1 && ep !== f2 && ep.surface is Plane && isConvexEndPlane(ep, other.position)
            }
        }.distinct()
        return clipBodyByPlanes(raw, planes)
    }

    private fun clipBodyByPlanes(raw: Body, planes: List<Face>): Body? {
        if (planes.isEmpty()) return raw
        return planes.fold(raw as Body?) { cur, ep ->
            cur?.let { b ->
                val plane = ep.surface as Plane
                val n = ep.normalAt(plane.frame.origin)
                val limit = if (ep.name in open) 0.0 else thickness
                val exceeds = aabbCorners(b.bounds).any { pt -> ((pt - plane.frame.origin) dot n) > limit + fit.linear }
                if (!exceeds) {
                    b
                } else {
                    whileWanted(::wantedStill)
                    val hs = inwardHalfSpace(ep, -limit, b.bounds.grown(limit), fit) ?: return@let b
                    safeIntersect(b, hs, fit)?.takeIf { !it.isEmpty && BodyCheck.findings(it, fit).isEmpty() }
                }
            }
        }
    }

    private fun isConvexEndPlane(planeFace: Face, otherPoint: Vec3): Boolean {
        val plane = planeFace.surface as Plane
        val n = planeFace.normalAt(plane.frame.origin)
        return ((otherPoint - plane.frame.origin) dot n) <= fit.linear
    }

    private fun miterPoly3D(n1: Vec3, n2: Vec3): List<Vec3>? {
        val d = n1 dot n2
        val t1Raw = n2 - n1 * d
        val t2Raw = n1 - n2 * d
        val sum = n1 + n2
        if (t1Raw.length <= fit.angular || t2Raw.length <= fit.angular || sum.length <= fit.angular) return null
        val t1 = t1Raw.normalized()
        val t2 = t2Raw.normalized()
        val bis = sum.normalized()
        val q0 = -bis * back
        val q1 = n1 * thickness - t1 * back
        val q3 = n2 * thickness - t2 * back
        val maxMiter = 4.0
        val denom = 1.0 + d
        val raw = if (denom > fit.angular) sum / denom else null
        return if (raw != null && raw.length <= maxMiter) {
            listOf(q0, q1, raw * thickness, q3)
        } else {
            val cosHalf = (bis dot n1).coerceIn(0.0, 1.0)
            val perpRaw = n1 - bis * cosHalf
            val sinHalf = perpRaw.length
            if (sinHalf <= fit.angular) return null
            val perp = perpRaw / sinHalf
            val bDist = maxMiter * thickness
            val s = (thickness - bDist * cosHalf) / sinHalf
            listOf(q0, q1, bis * bDist + perp * s, bis * bDist - perp * s, q3)
        }
    }

    private fun buildCircleEdgeMiter(edge: Edge, circle: Circle, f1: Face, f2: Face): Body? {
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val sweep = if (edge.isClosed) TWO_PI else hi - lo
        if (sweep <= fit.angular) return null
        val axis = circle.frame.z
        val origin = circle.frame.origin
        val half = 0.5
        val pMid = circle.point((lo + hi) * half)
        val radMid = (pMid - origin).normalized()
        val n1 = Vec2(f1.normalAt(pMid) dot radMid, f1.normalAt(pMid) dot axis)
        val n2 = Vec2(f2.normalAt(pMid) dot radMid, f2.normalAt(pMid) dot axis)
        val steadyAng = 0.03
        val steady = listOf(lo, hi).all { t ->
            val q = circle.point(t)
            val rad = (q - origin).normalized()
            val a = Vec2(f1.normalAt(q) dot rad, f1.normalAt(q) dot axis)
            val b = Vec2(f2.normalAt(q) dot rad, f2.normalAt(q) dot axis)
            a.distanceTo(n1) <= steadyAng && b.distanceTo(n2) <= steadyAng
        }
        val poly = if (steady) circleMiterPolygon(circle.radius, n1, n2) else null
        return poly?.let { revolveAndClipCircleMiter(edge, circle, f1, f2, it) }
    }

    private data class CircleEndTrim(val extLo: Double, val extHi: Double, val endPlanes: List<Face>, val concaveCyls: List<Face>)

    private fun revolveAndClipCircleMiter(edge: Edge, circle: Circle, f1: Face, f2: Face, poly: List<Vec2>): Body? {
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val sweep = if (edge.isClosed) TWO_PI else hi - lo
        val trim = circleEndTrim(edge, circle, f1, f2, poly)
        val revFrame = Frame(circle.frame.origin, (circle.point(lo - trim.extLo) - circle.frame.origin).normalized(), circle.frame.z)
        val raw = Solids.revolve(
            Profile.polygon(poly),
            revFrame,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            min(TWO_PI, sweep + trim.extLo + trim.extHi),
            "$name.cm",
            fit,
        ).orNull()
        val clipFaces = listOf(f1, f2).filter { f -> needsCircleMiterClip(f, circle) }
        return raw?.let { clipMiterByConvexFaces(it, clipFaces) }
            ?.let { clipBodyByPlanes(it, trim.endPlanes) }
            ?.let { clipMiterByConcaveCylinders(it, trim.concaveCyls) }
    }

    private fun circleEndTrim(edge: Edge, circle: Circle, f1: Face, f2: Face, poly: List<Vec2>): CircleEndTrim {
        if (edge.isClosed) return CircleEndTrim(0.0, 0.0, emptyList(), emptyList())
        val lo = min(edge.start, edge.end)
        val hi = max(edge.start, edge.end)
        val sweep = hi - lo
        val half = 0.5
        val quarter = 0.25
        val pMid = circle.point((lo + hi) * half)
        val maxAng = min(sweep, (TWO_PI - sweep) * quarter)
        val vLo = if (edge.start <= edge.end) edge.startVertex else edge.endVertex
        val vHi = if (edge.start <= edge.end) edge.endVertex else edge.startVertex
        val loOther = otherFacesAt(vLo, f1, f2)
        val hiOther = otherFacesAt(vHi, f1, f2)
        val outLo = -circle.derivative(lo).normalized()
        val outHi = circle.derivative(hi).normalized()
        val plLo = circlePlaneExtension(circle, poly, loOther, Triple(vLo.position, outLo, pMid), lo to -maxAng)
        val plHi = circlePlaneExtension(circle, poly, hiOther, Triple(vHi.position, outHi, pMid), hi to maxAng)
        val cvLo = if (plLo > 0.0) 0.0 else circleConcaveCylExtension(circle, poly, loOther, vLo.position to outLo, lo to -maxAng)
        val cvHi = if (plHi > 0.0) 0.0 else circleConcaveCylExtension(circle, poly, hiOther, vHi.position to outHi, hi to maxAng)
        val endPlanes = ((if (plLo > 0.0) loOther else emptyList()) + (if (plHi > 0.0) hiOther else emptyList())).distinct()
        val concaveCyls = ((if (cvLo > 0.0) loOther else emptyList()) + (if (cvHi > 0.0) hiOther else emptyList())).distinct()
        return CircleEndTrim(max(plLo, cvLo), max(plHi, cvHi), endPlanes, concaveCyls)
    }

    private fun circlePlaneExtension(
        circle: Circle,
        poly: List<Vec2>,
        others: List<Face>,
        endGeom: Triple<Vec3, Vec3, Vec3>,
        tAndSignedMax: Pair<Double, Double>,
    ): Double {
        val (vPos, outTan, pMid) = endGeom
        val (tEnd, signedMax) = tAndSignedMax
        val valid = others.isNotEmpty() &&
            others.all { ep -> ep.surface is Plane && (ep.normalAt(vPos) dot outTan) > fit.angular && isConvexEndPlane(ep, pMid) }
        if (!valid) return 0.0
        val minDot = others.minOf { ep -> ep.normalAt(vPos) dot outTan }
        val ang = (thickness + thickness + back) / (max(circle.radius, thickness) * minDot)
        val tExt = tEnd + if (signedMax < 0.0) -ang else ang
        return if (ang <= abs(signedMax) && circleCapCrossesPlanes(circle, poly, tExt, others)) ang else 0.0
    }

    private fun circleCapCrossesPlanes(circle: Circle, poly: List<Vec2>, tExt: Double, planes: List<Face>): Boolean {
        val origin = circle.frame.origin
        val axis = circle.frame.z
        val rad = (circle.point(tExt) - origin).normalized()
        return planes.all { ep ->
            val pl = ep.surface as Plane
            val n = ep.normalAt(pl.frame.origin)
            val limit = if (ep.name in open) 0.0 else thickness
            poly.all { q -> ((origin + rad * q.x + axis * q.y - pl.frame.origin) dot n) > limit + fit.linear }
        }
    }

    private fun circleConcaveCylExtension(
        circle: Circle,
        poly: List<Vec2>,
        others: List<Face>,
        endVecs: Pair<Vec3, Vec3>,
        tAndSignedMax: Pair<Double, Double>,
    ): Double {
        val (vPos, outTan) = endVecs
        val (tEnd, signedMax) = tAndSignedMax
        val valid = others.isNotEmpty() &&
            others.all { f ->
                f.surface is Cylinder && !f.forward && f.name !in open && (f.normalAt(vPos) dot outTan) > fit.angular
            }
        if (!valid) return 0.0
        val minDot = others.minOf { f -> f.normalAt(vPos) dot outTan }
        val ang = min(abs(signedMax), (thickness + back) / (max(circle.radius, thickness) * minDot))
        val closesBore = others.all { f -> (f.surface as Cylinder).radius <= thickness + fit.linear }
        val tExt = tEnd + if (signedMax < 0.0) -ang else ang
        return if (closesBore || circleCapHitsConcaveCyls(circle, poly, tExt, others)) ang else 0.0
    }

    private fun circleCapHitsConcaveCyls(circle: Circle, poly: List<Vec2>, tExt: Double, cylFaces: List<Face>): Boolean {
        val origin = circle.frame.origin
        val axis = circle.frame.z
        val rad = (circle.point(tExt) - origin).normalized()
        return cylFaces.all { f ->
            val cyl = f.surface as Cylinder
            val rCore = cyl.radius - thickness - fit.linear
            poly.any { q -> cyl.frame.offAxis(origin + rad * q.x + axis * q.y) < rCore }
        }
    }

    private fun clipMiterByConcaveCylinders(raw: Body, faces: List<Face>): Body? {
        if (faces.isEmpty()) return raw
        return faces.fold(raw as Body?) { cur, f ->
            cur?.let { b ->
                val cyl = f.surface as? Cylinder ?: return@let b
                whileWanted(::wantedStill)
                val core = cylinderBound(cyl, b.bounds, -thickness) ?: return@let b
                if (!core.bounds.overlaps(b.bounds.grown(fit.linear))) {
                    b
                } else {
                    safeSubtract(b, core, fit)?.takeIf { !it.isEmpty && BodyCheck.findings(it, fit).isEmpty() }
                }
            }
        }
    }

    private fun needsCircleMiterClip(face: Face, circle: Circle): Boolean {
        if (!face.forward) return false
        return when (val s = face.surface) {
            is Torus, is Sphere -> true
            is Cylinder -> (s.frame.z cross circle.frame.z).length > fit.angular || s.frame.offAxis(circle.frame.origin) > fit.linear
            is Cone -> (s.frame.z cross circle.frame.z).length > fit.angular || s.frame.offAxis(circle.frame.origin) > fit.linear
            else -> false
        }
    }

    private fun circleMiterPolygon(radius: Double, n1: Vec2, n2: Vec2): List<Vec2>? {
        val d = n1.x * n2.x + n1.y * n2.y
        val t1Raw = Vec2(n2.x - n1.x * d, n2.y - n1.y * d)
        val t2Raw = Vec2(n1.x - n2.x * d, n1.y - n2.y * d)
        val l1 = hypot(t1Raw.x, t1Raw.y)
        val l2 = hypot(t2Raw.x, t2Raw.y)
        val sum = Vec2(n1.x + n2.x, n1.y + n2.y)
        val sumLen = hypot(sum.x, sum.y)
        if (l1 <= fit.angular || l2 <= fit.angular || sumLen <= fit.angular) return null
        val t1 = Vec2(t1Raw.x / l1, t1Raw.y / l1)
        val t2 = Vec2(t2Raw.x / l2, t2Raw.y / l2)
        val bis = Vec2(sum.x / sumLen, sum.y / sumLen)
        val p0 = Vec2(radius, 0.0)
        val q0 = Vec2(p0.x - bis.x * back, p0.y - bis.y * back)
        val q1 = Vec2(p0.x + n1.x * thickness - t1.x * back, p0.y + n1.y * thickness - t1.y * back)
        val q3 = Vec2(p0.x + n2.x * thickness - t2.x * back, p0.y + n2.y * thickness - t2.y * back)
        val capPts = circleMiterCap2D(p0, n1, bis, d) ?: return null
        val poly = listOf(q0, q1) + capPts + listOf(q3)
        val clipped = clipPoly2DMinX(poly, 0.0, fit.linear)
        val minVerts = 3
        val area = if (clipped.size >= minVerts) polygonSignedArea2D(clipped) else 0.0
        return when {
            abs(area) <= fit.linear * fit.linear -> null
            area > 0.0 -> clipped
            else -> clipped.reversed()
        }
    }

    private fun circleMiterCap2D(p0: Vec2, n1: Vec2, bis: Vec2, dot: Double): List<Vec2>? {
        val maxMiter = 4.0
        val denom = 1.0 + dot
        val cosHalf = (bis.x * n1.x + bis.y * n1.y).coerceIn(0.0, 1.0)
        val miterLen = if (cosHalf > fit.angular) 1.0 / cosHalf else Double.POSITIVE_INFINITY
        return if (denom > fit.angular && miterLen <= maxMiter) {
            listOf(Vec2(p0.x + bis.x * miterLen * thickness, p0.y + bis.y * miterLen * thickness))
        } else {
            val px = n1.x - bis.x * cosHalf
            val py = n1.y - bis.y * cosHalf
            val sinHalf = hypot(px, py)
            if (sinHalf <= fit.angular) return null
            val bDist = maxMiter * thickness
            val s = (thickness - bDist * cosHalf) / sinHalf
            val ux = px / sinHalf
            val uy = py / sinHalf
            listOf(
                Vec2(p0.x + bis.x * bDist + ux * s, p0.y + bis.y * bDist + uy * s),
                Vec2(p0.x + bis.x * bDist - ux * s, p0.y + bis.y * bDist - uy * s),
            )
        }
    }

    fun buildVertexMiters(sharpEdges: List<Triple<Edge, Pair<Face, Coedge>, Pair<Face, Coedge>>>, isClear: (Aabb) -> Boolean): List<Body> {
        val sharpCount = LinkedHashMap<Vertex, Int>()
        for ((edge, _, _) in sharpEdges) {
            if (!edge.isClosed) {
                sharpCount[edge.startVertex] = (sharpCount[edge.startVertex] ?: 0) + 1
                sharpCount[edge.endVertex] = (sharpCount[edge.endVertex] ?: 0) + 1
            }
        }
        val halfFactor = 4.0
        val vertPad = thickness * halfFactor
        val candidates = sharpCount.filterValues { it >= 2 }.keys.filter { v ->
            whileWanted(::wantedStill)
            !isClear(Aabb(v.position, v.position).grown(vertPad))
        }.toSet()
        if (candidates.isEmpty()) return emptyList()
        val facesAt = facesAtVertices(body)
        val edgesAt = LinkedHashMap<Vertex, MutableList<Edge>>()
        for (edge in body.edges) {
            if (!edge.isClosed) {
                if (edge.startVertex in candidates) edgesAt.getOrPut(edge.startVertex) { mutableListOf() } += edge
                if (edge.endVertex in candidates) edgesAt.getOrPut(edge.endVertex) { mutableListOf() } += edge
            }
        }
        return candidates.mapNotNull { v ->
            whileWanted(::wantedStill)
            buildSingleVertexMiter(v, facesAt[v].orEmpty(), edgesAt[v].orEmpty())
        }
    }

    private fun buildSingleVertexMiter(v: Vertex, faces: List<Face>, edges: List<Edge>): Body? {
        val minVertexFaces = 3
        val valid = faces.size >= minVertexFaces &&
            faces.all { f -> if (f.name in open) f.surface is Plane else isExactMiterFace(f) }
        if (!valid) return null
        val p = v.position
        val halfFactor = 4.0
        val halfBox = thickness * halfFactor
        val quarter = 0.25
        val eps = fit.linear * quarter
        val minPolyFaces = 4
        var polys = initialBoxPolys(p - Vec3(halfBox, halfBox, halfBox), p + Vec3(halfBox, halfBox, halfBox))
        for (f in faces) {
            val n = f.normalAt(p)
            val cutOrigin = if (f.name !in open) p + n * thickness else p
            polys = clipPolysByHalfSpace(polys, cutOrigin, n, eps)
            if (polys.size < minPolyFaces) return null
        }
        for (e in edges) {
            val tan = edgeUnitOutOfVertex(e, v) ?: continue
            val clipped = clipPolysByHalfSpace(polys, p + tan * back, tan, eps)
            if (clipped.size >= minPolyFaces) polys = clipped
        }
        val boxLimit = halfBox - fit.linear * halfFactor
        val raw = if (polysTouchBox(polys, p, boxLimit)) null else buildPolyhedronBody(polys, fit)
        return raw?.let { clipMiterByConvexFaces(it, faces.filter { f -> f.name !in open }) }
    }

    private fun polysTouchBox(polys: List<Pair<List<Vec3>, Vec3>>, p: Vec3, boxLimit: Double): Boolean = polys.any { (pts, _) ->
        pts.any { q -> abs(q.x - p.x) >= boxLimit || abs(q.y - p.y) >= boxLimit || abs(q.z - p.z) >= boxLimit }
    }

    private fun clipMiterByConvexFaces(raw: Body, faces: List<Face>): Body? {
        val convex = faces.filter { f ->
            f.forward && (f.surface is Cylinder || f.surface is Cone || f.surface is Sphere || f.surface is Torus)
        }
        if (convex.isEmpty()) return raw
        return convex.fold(raw as Body?) { cur, f ->
            cur?.let { b ->
                whileWanted(::wantedStill)
                val bound = convexOffsetBound(f, b.bounds) ?: return@let null
                safeIntersect(b, bound, fit)?.takeIf { !it.isEmpty && BodyCheck.findings(it, fit).isEmpty() }
            }
        }
    }

    private fun convexOffsetBound(face: Face, box: Aabb): Body? = when (val s = face.surface) {
        is Cylinder -> cylinderBound(s, box, thickness)
        is Cone -> convexConeBound(s, box)
        is Sphere -> convexSphereBound(s)
        is Torus -> convexTorusBound(s)
        else -> null
    }

    private fun cylinderBound(cyl: Cylinder, box: Aabb, shift: Double): Body? {
        val r = cyl.radius + shift
        if (r <= fit.linear) return null
        val zs = aabbCorners(box).map { (it - cyl.frame.origin) dot cyl.frame.z }
        val zMin = zs.min() - thickness
        val zMax = zs.max() + thickness
        val frame = Frame(cyl.frame.origin + cyl.frame.z * zMin, cyl.frame.x, cyl.frame.y)
        return Solids.extrude(Profile.circle(r), frame, zMax - zMin, "$name.cb", fit).orNull()
    }

    private fun convexConeBound(cone: Cone, box: Aabb): Body? {
        val zs = aabbCorners(box).map { (it - cone.frame.origin) dot cone.frame.z }
        val shift = thickness * hypot(1.0, cone.slope)
        val rAt = { z: Double -> cone.radius + cone.slope * z + shift }
        var z0 = zs.min() - thickness
        var z1 = zs.max() + thickness
        if (abs(cone.slope) > fit.angular) {
            val zApex = -(cone.radius + shift) / cone.slope
            if (rAt(z0) < 0.0) z0 = zApex
            if (rAt(z1) < 0.0) z1 = zApex
        }
        val r0 = max(0.0, rAt(z0))
        val r1 = max(0.0, rAt(z1))
        val rawPts = listOf(Vec2(0.0, z0), Vec2(r0, z0), Vec2(r1, z1), Vec2(0.0, z1))
        val pts = rawPts.filterIndexed { i, pt -> pt.distanceTo(rawPts[(i + 3) % 4]) > fit.linear }
        val minVerts = 3
        val valid = z1 - z0 > fit.linear && max(r0, r1) > fit.linear && pts.size >= minVerts
        return if (!valid) {
            null
        } else {
            val frame = Frame(cone.frame.origin, cone.frame.x, cone.frame.z)
            Solids.revolve(Profile.polygon(pts), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "$name.cb", fit).orNull()
        }
    }

    private fun convexSphereBound(sphere: Sphere): Body? {
        val r = sphere.radius + thickness
        val origin = Vec2(0.0, 0.0)
        val profile = Profile(
            ProfileLoop.Path(Vec2(0.0, -r), listOf(Segment.ArcTo(Vec2(0.0, r), origin, true), Segment.LineTo(Vec2(0.0, -r)))),
        )
        return Solids.revolve(profile, Frame(sphere.frame.origin, Vec3.X, Vec3.Z), Axis2(origin, Vec2(0.0, 1.0)), TWO_PI, "$name.cb", fit)
            .orNull()
    }

    private fun convexTorusBound(torus: Torus): Body? {
        val rOut = torus.minor + thickness
        val profile = if (torus.major - rOut > fit.linear) {
            Profile(ProfileLoop.Round(Vec2(torus.major, 0.0), rOut, true))
        } else {
            val ySq = rOut * rOut - torus.major * torus.major
            if (ySq <= fit.linear * fit.linear) return null
            val y = sqrt(ySq)
            val c = Vec2(torus.major, 0.0)
            Profile(ProfileLoop.Path(Vec2(0.0, -y), listOf(Segment.ArcTo(Vec2(0.0, y), c, true), Segment.LineTo(Vec2(0.0, -y)))))
        }
        val frame = Frame(torus.frame.origin, torus.frame.x, torus.frame.z)
        return Solids.revolve(profile, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "$name.cb", fit).orNull()
    }

    private fun aabbCorners(box: Aabb): List<Vec3> = listOf(
        Vec3(box.min.x, box.min.y, box.min.z),
        Vec3(box.max.x, box.min.y, box.min.z),
        Vec3(box.min.x, box.max.y, box.min.z),
        Vec3(box.max.x, box.max.y, box.min.z),
        Vec3(box.min.x, box.min.y, box.max.z),
        Vec3(box.max.x, box.min.y, box.max.z),
        Vec3(box.min.x, box.max.y, box.max.z),
        Vec3(box.max.x, box.max.y, box.max.z),
    )

    private fun edgeUnitOutOfVertex(e: Edge, v: Vertex): Vec3? {
        val raw = if (e.startVertex === v) e.curve.derivative(e.start) else -e.curve.derivative(e.end)
        return if (raw.length <= fit.linear) null else raw.normalized()
    }
}

private class OpenedBsplineGapCarver(
    private val body: Body,
    private val openedFaces: List<Face>,
    private val open: Set<FaceName>,
    private val thickness: Double,
    private val fit: Tolerance,
    private val compact: (Body) -> Body,
) {
    fun subtractRemaining(start: Body, opening: RimOpening, smooth: Set<Face>): Body? {
        val remaining = opening.rims.filterValues { it !in smooth }
        if (remaining.size == opening.rims.size) return null
        val tools = remaining.map { (edge, face) ->
            val gap = buildOpenedBsplineGapExtension(face, edge, opening.face, thickness, fit) ?: return null
            edge to gap
        }
        val cut = mutableSetOf<Edge>()
        return subtract(start, tools, cut).takeIf { cut == remaining.keys }
    }

    fun walls(): List<Pair<Face, Body>> {
        val concaveOpened = openedFaces.filter { it.surface !is Plane && !it.forward }
        if (concaveOpened.isEmpty()) return emptyList()
        return concaveOpened.flatMap { o ->
            o.edges.mapNotNull { e ->
                if (e.isClosed) {
                    null
                } else {
                    val keptBsp = body.facesOn(e).firstOrNull { it !== o && it.name !in open && it.surface is BSplineSurface }
                    keptBsp?.let { bsp -> buildOpenedBsplineGapExtension(bsp, e, o, thickness, fit)?.let { bsp to it } }
                }
            }
        }
    }

    fun <T> subtract(start: Body, gapWalls: List<Pair<T, Body>>, handled: MutableSet<T>? = null): Body {
        if (gapWalls.isEmpty() || start.isEmpty) return start
        val padFactor = 4.0
        val walls = gapWalls.mapNotNull { item ->
            val box = safeBounds(item.second) ?: return@mapNotNull null
            if (!start.anyFaceMeeting(box, fit.linear)) null else item to box.grown(fit.linear * padFactor)
        }
        var cur = start
        for (batch in shellBatches(walls.map { it.second })) {
            if (cur.isEmpty) break
            whileWanted(::wantedStill)
            cur = applyBatch(cur, batch.map { walls[it].first }, handled)
        }
        return cur
    }

    private fun <T> applyBatch(start: Body, items: List<Pair<T, Body>>, handled: MutableSet<T>?): Body {
        if (items.isEmpty() || start.isEmpty) return start
        if (items.size == 1) {
            val (face, tool) = items.single()
            val tb = safeBounds(tool)
            val next = if (tb != null && start.anyFaceMeeting(tb, fit.linear)) {
                safeSubtract(start, tool, fit)?.takeIf { !it.isEmpty }?.let(compact)
            } else {
                null
            }
            return next?.also { handled?.add(face) } ?: start
        }
        val compound = CompoundTool(items.map { it.second })
        val merged = safeSubtract(start, compound, fit)?.takeIf { !it.isEmpty }
        return if (merged != null) {
            handled?.addAll(items.map { it.first })
            compact(merged)
        } else {
            val mid = items.size / 2
            val afterLeft = applyBatch(start, items.take(mid), handled)
            applyBatch(afterLeft, items.drop(mid), handled)
        }
    }
}

private fun buildOpenedBsplineGapExtension(face: Face, edge: Edge, opened: Face, thickness: Double, fit: Tolerance): Body? {
    val lo = min(edge.start, edge.end)
    val hi = max(edge.start, edge.end)
    val minParamSpan = 1e-12
    val half = 0.5
    val mid = (lo + hi) * half
    val along = edge.curve.derivative(mid)
    val spanOk = hi - lo > minParamSpan &&
        edge.startVertex.position.distanceTo(edge.endVertex.position) > fit.linear &&
        along.length > fit.linear
    if (!spanOk) return null
    val dots = listOf(lo, mid, hi).map { t -> edge.curve.point(t).let { p -> face.normalAt(p) dot opened.normalAt(p) } }
    val sinMin = dots.minOf { d -> sqrt(max(0.0, 1.0 - d * d)) }
    if (sinMin <= fit.angular) return null
    val wExt = max(thickness * (max(0.0, dots.max()) / sinMin) * 2.0, thickness * half)
    return fitOpenedExtensionRails(face to opened, edge to along, lo to hi, thickness to wExt, fit)
        ?.let { assembleOpenedExtensionSolid(it, lo to hi, along.normalized(), fit) }
}

private fun fitOpenedExtensionRails(
    faces: Pair<Face, Face>,
    edgeAlong: Pair<Edge, Vec3>,
    span: Pair<Double, Double>,
    sizes: Pair<Double, Double>,
    fit: Tolerance,
): List<BSplineCurve>? {
    val (face, opened) = faces
    val (edge, along) = edgeAlong
    val (lo, hi) = span
    val (thickness, wExt) = sizes
    val half = 0.5
    val quarter = 0.25
    val backShare = 0.35
    val nOut = thickness * quarter
    val wBack = thickness * backShare
    val outTanAt = { p: Vec3 ->
        val nf = face.normalAt(p)
        val no = opened.normalAt(p)
        (no - nf * (no dot nf)).normalized()
    }
    val midP = edge.curve.point((lo + hi) * half)
    val flipQuad = ((face.normalAt(midP) cross outTanAt(midP)) dot along) < 0.0
    val stepScale = 1e-4
    val h = (hi - lo) * stepScale
    val specs = (0 until 4).map { k ->
        val idx = if (flipQuad) (4 - k) % 4 else k
        val nShift = if (idx == 0 || idx == 1) nOut else -thickness
        val wShift = if (idx == 1 || idx == 2) wExt else -wBack
        val fn = { t: Double ->
            val p = edge.curve.point(t)
            p + face.normalAt(p) * nShift + outTanAt(p) * wShift
        }
        fn to finiteDiff(fn, lo, hi, h)
    }
    return outcomeOf { hermitesThrough(specs, lo, hi, fit.linear) }.orNull()
}

private fun quadRingEdges(verts: List<Vertex>, fit: Tolerance): List<Edge>? = (0 until 4).map { k ->
    val a = verts[k]
    val b = verts[(k + 1) % 4]
    val d = b.position - a.position
    if (d.length <= fit.linear) return null
    Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
}

private fun assembleOpenedExtensionSolid(curves: List<BSplineCurve>, span: Pair<Double, Double>, along: Vec3, fit: Tolerance): Body? {
    val (lo, hi) = span
    val loVerts = curves.map { Vertex(it.point(lo)) }
    val hiVerts = curves.map { Vertex(it.point(hi)) }
    val loEdges = quadRingEdges(loVerts, fit)
    val hiEdges = quadRingEdges(hiVerts, fit)
    val startN = (loVerts[3].position - loVerts[0].position) cross (loVerts[1].position - loVerts[0].position)
    val endN = (hiVerts[1].position - hiVerts[0].position) cross (hiVerts[3].position - hiVerts[0].position)
    val capsOk = loEdges != null && hiEdges != null &&
        startN.length > fit.linear * fit.linear &&
        endN.length > fit.linear * fit.linear
    if (!capsOk) return null
    val railEdges = curves.indices.map { k -> Edge(curves[k], lo, hi, loVerts[k], hiVerts[k]) }
    val startCap = Face(
        Plane(Frame.fromZ(loVerts[0].position, startN.normalized())),
        true,
        listOf(Loop(listOf(Coedge(loEdges[3], false), Coedge(loEdges[2], false), Coedge(loEdges[1], false), Coedge(loEdges[0], false)))),
        FaceName("og.s"),
    )
    val endCap = Face(
        Plane(Frame.fromZ(hiVerts[0].position, endN.normalized())),
        true,
        listOf(Loop(listOf(Coedge(hiEdges[0], true), Coedge(hiEdges[1], true), Coedge(hiEdges[2], true), Coedge(hiEdges[3], true)))),
        FaceName("og.e"),
    )
    val half = 0.5
    val mid = (lo + hi) * half
    val sides = (0 until 4).map { k ->
        val next = (k + 1) % 4
        val cA = curves[k]
        val cB = curves[next]
        val surf = BSplineSurface(cA.degree, 1, cA.knots, listOf(0.0, 0.0, 1.0, 1.0), cA.points.zip(cB.points) { a, b -> listOf(a, b) })
        val wantOut = ((cB.point(mid) - cA.point(mid)) cross along).normalized()
        val sFwd = (surf.normal(Vec2(mid, half)) dot wantOut) > 0.0
        val loop = Loop(
            listOf(
                Coedge(loEdges[k], true),
                Coedge(railEdges[next], true),
                Coedge(hiEdges[k], false),
                Coedge(railEdges[k], false),
            ),
        )
        Face(surf, sFwd, listOf(loop), FaceName("og.f$k"))
    }
    return Body(listOf(startCap, endCap) + sides).takeIf { BodyCheck.findings(it, fit).isEmpty() }
}

private fun polygonSignedArea2D(pts: List<Vec2>): Double {
    val half = 0.5
    var sum = 0.0
    for (i in pts.indices) {
        val a = pts[i]
        val b = pts[(i + 1) % pts.size]
        sum += a.x * b.y - b.x * a.y
    }
    return sum * half
}

private fun clipPoly2DMinX(pts: List<Vec2>, minX: Double, eps: Double): List<Vec2> {
    val out = mutableListOf<Vec2>()
    for (i in pts.indices) {
        val a = pts[i]
        val b = pts[(i + 1) % pts.size]
        val aIn = a.x >= minX - eps
        val bIn = b.x >= minX - eps
        if (aIn) out += Vec2(max(a.x, minX), a.y)
        if (aIn != bIn) {
            val t = (minX - a.x) / (b.x - a.x)
            out += Vec2(minX, a.y + (b.y - a.y) * t)
        }
    }
    val dedup = mutableListOf<Vec2>()
    for (p in out) {
        if (dedup.isEmpty() || dedup.last().distanceTo(p) > eps) dedup += p
    }
    if (dedup.size >= 2 && dedup.first().distanceTo(dedup.last()) <= eps) dedup.removeAt(dedup.lastIndex)
    return dedup
}
