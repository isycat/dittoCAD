package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.check.canFollow
import dittocad.kernel.check.preparePatchProof
import dittocad.kernel.check.sharingPatchPoints
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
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
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.runsOn
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FirstExit
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs

interface DragRefit {
    fun at(value: Double): Body?

    fun agrees(value: Double, expected: Body): Boolean
}

// A clipping tool can leave several walls with one name. Each needs its own unchanged oriented support.
private class DraftStops(private val before: Body, private val after: Body, cut: FaceName) {
    private data class Key(val name: FaceName, val origins: Set<FaceName>, val plane: Plane, val forward: Boolean)

    private val shared = before.facesAnswering(cut).mapTo(LinkedHashSet()) { it.name }.filter { before.facesCalled(it).size > 1 }
    private val old = byWall(before)
    private val current = byWall(after)

    fun following(face: Face): Face? {
        val was = before.facesCalled(face.name)
        val now = after.facesCalled(face.name)
        if (was.size != now.size) return null
        if (was.size == 1) return now.single()
        return keyOf(face)?.let { key ->
            if (old[key]?.singleOrNull() === face) current[key]?.singleOrNull() else null
        }
    }

    fun sameBoundary(was: Face, now: Face): Boolean {
        val mapped = boundaries(before, was).map { loop ->
            loop.map { side -> if (side == null) null else following(side) ?: return false }
        }
        return mapped == boundaries(after, now)
    }

    private fun boundaries(body: Body, face: Face) = face.loops.map { loop ->
        val sides = loop.coedges.map { use -> body.facesOn(use.edge).singleOrNull { it !== face } }
        val start = sides.indices.minByOrNull { sides[it]?.name?.value.orEmpty() } ?: 0
        sides.drop(start) + sides.take(start)
    }

    private fun keyOf(face: Face) = (face.surface as? Plane)?.let { Key(face.name, face.origins, it, face.forward) }

    private fun byWall(body: Body) = shared.flatMap { body.facesCalled(it) }.groupBy(::keyOf)
}

/** Compare one more full edit with the refit before showing previews. Shared faces cancel. */
internal fun DragRefit.proves(value: Double, expected: Body, patch: Body, tolerance: Tolerance): Boolean =
    tried { at(value)?.proves(expected, patch, tolerance, null) } == true

private fun Body.proves(expected: Body, patch: Body, tolerance: Tolerance, cut: FaceName?): Boolean =
    sharingPatchPoints { measuredAgainst(expected, patch, tolerance, cut) }

private fun Body.measuredAgainst(expected: Body, patch: Body, tolerance: Tolerance, cut: FaceName?): Boolean = tried {
    val preview = this
    if (preview.faces.size != expected.faces.size) return@tried false
    val changed = preview.facesSince(expected)
    MoveWork.surfacesRead += changed.size
    val stops = cut?.let { DraftStops(preview, expected, it) }
    val area = changed.sumOf { face ->
        val other = if (stops == null) {
            if (preview.facesCalled(face.name).size != 1) return@tried false
            expected.facesCalled(face.name).singleOrNull() ?: return@tried false
        } else {
            stops.following(face) ?: return@tried false
        }
        if (face.loops.size != other.loops.size) return@tried false
        val fullArea = face.preparePatchProof(other)
        val measured = face.boundedArea()
        val difference = abs(measured - (fullArea ?: other.boundedArea()))
        if (!(difference <= tolerance.linear * face.bounds.size.length)) return@tried false
        measured
    }
    abs(MassProperties.difference(changed, expected.facesSince(preview), patch.bounds)) <= tolerance.linear * area
} == true

/** A preview starts its edges at the last full result and takes each new surface from the original part. */
class FaceRefit private constructor(
    private val from: Body,
    private val full: Body,
    private val patch: Patch,
    private val picked: List<Pick>,
    private val request: Request,
    private val tolerance: Tolerance,
) : DragRefit {
    private interface End {
        val face: Face
        val stops: List<Face> get() = emptyList()

        fun following(pick: Pick, target: Pair<Surface, Boolean>, tolerance: Tolerance): Following?
    }

    private class Bound(override val face: Face, override val stops: List<Face>) : End {
        override fun following(pick: Pick, target: Pair<Surface, Boolean>, tolerance: Tolerance): Following? {
            val plane = target.first as? Plane ?: return null
            val radius = PlaneDraftDepths(pick.source, plane, target.second, tolerance).inwardRadius() ?: return null
            val cylinder = Cylinder((face.surface as Cylinder).frame, radius)
            return Following(mapOf(pick.placed.name to target, face.name to (cylinder to face.forward)), 0.0)
        }
    }

    private class Slab(val from: Body, override val face: Face, val rim: Edge, val ruling: Edge) : End {
        override fun following(pick: Pick, target: Pair<Surface, Boolean>, tolerance: Tolerance): Following? {
            val ruled = target.first as? BSplineSurface ?: return null
            val panels = DraftBoolean.ends(from, pick.source, ruled, target.second, tolerance)
            val panel = panels?.singleOrNull { it.name == face.name } ?: return null
            val targets = mapOf(pick.placed.name to target, face.name to (panel.plane to panel.forward))
            return Following(targets, 0.0, carried = mapOf(rim to rim.curve, ruling to panel.ruling))
        }
    }

    private class Pick(val source: Face, val placed: Face, val rim: DraftMove.Rim?, val cut: FaceName? = null, val end: End? = null) {
        fun answersIn(expected: Body): Boolean = when {
            cut != null -> true
            source.name == placed.name -> true
            else -> expected.facesCalled(source.name).isEmpty() && expected.facesAnswering(source.name).singleOrNull()?.name == placed.name
        }

        fun target(change: SurfaceMove): Pair<Surface, Boolean>? {
            if (change is DraftMove && rim != null) return rim.on(change)
            val surface = change.surfaceOf(source)
            val forward = change.forwardOf(source)
            if (cut == null || forward == placed.forward) return surface to forward
            val frame = (surface as? Plane)?.frame ?: return null
            return Plane(Frame(frame.origin, frame.x, -frame.y)) to placed.forward
        }
    }

    private val placedNames = picked.flatMapTo(LinkedHashSet()) { listOfNotNull(it.placed.name, it.end?.face?.name) }

    private val band = picked.singleOrNull()?.takeIf {
        request.neutral == null && request.shift == null && request.first > 0.0 &&
            it.source.surface is Cone && it.placed.surface is Cone && !patch.reversible
    }?.let { ConeBand.held(it.source, it.placed, patch.local, tolerance) }

    private val moving = if (band == null) {
        placedNames + request.rounds.map { it.face }
    } else {
        patch.local.mapTo(linkedSetOf()) { it.name }
    }

    private class Patch(val local: Set<Face>, val reversible: Boolean, val radial: List<Face>, val prism: DraftPrism?) {
        val body = Body(local.toList())
    }

    /** A single draft wall can prove the next angle by rebuilding the first edit from it. */
    fun second(value: Double): Body? = tried {
        val neutral = request.neutral ?: return@tried null
        val pick = picked.singleOrNull() ?: return@tried null
        if (value <= request.first || pick.rim != null) return@tried null
        val shown = at(value)?.takeIf(pick::answersIn) ?: return@tried null
        val back = prepare(from, shown, Request(request.names, value, neutral), tolerance) ?: return@tried null
        if (back.placedNames != placedNames || back.patch.local.size != patch.local.size) return@tried null
        val cut = pick.cut ?: patch.radial.firstOrNull()?.name
        if (cut != null && (!keepsCut(shown, cut, value) || !back.keepsCut(full, cut, request.first))) return@tried null
        val restored = back.refit(request.first) ?: return@tried null
        shown.takeIf { restored.proves(full, patch.body, tolerance, cut) }
    }

    override fun at(value: Double): Body? = tried {
        stillWanted()
        if (value == 0.0) return@tried from
        if (value == request.first) return@tried full
        if ((value < 0.0) != (request.first < 0.0)) return@tried null
        if (!patch.reversible && request.returns(value)) return@tried null
        refit(value)
    }

    private fun refit(value: Double): Body? = tried {
        val move = request.at(value, picked, tolerance) ?: return@tried null
        val remade = if (band == null) {
            Resurfacing(patch.body, move, tolerance).remadeFaces()
        } else {
            band.extended(from, picked.single().source, value) ?: return@tried null
        }
        val trim = picked.first().rim?.trim
        val changes = if (trim == null) remade else trim.finished(remade) ?: return@tried null
        val result = carriedBody(full, changes, emptyList())
        result.takeIf {
            if (!matches(it, move, changes)) return@takeIf false
            FirstExit.carry(full, it, changes)
            BodyCheck.newFindings(it, listOf(full), tolerance).isEmpty() && clear(it, changes)
        }
    }

    private fun clear(result: Body, changes: Map<Face, List<Face>>): Boolean {
        val pick = picked.singleOrNull()
        if (pick?.end !is Bound) {
            val check = patch.prism?.clearance(picked.single().placed, changes, request.neutral)
            return full.clearForRefit(result, moving, tolerance, null, check)
        }
        val was = pick.placed
        val now = result.facesCalled(was.name).singleOrNull() ?: return false
        val pivot = DraftPivot(was, now, result, tolerance)
        return clearForRefit(full, result, moving - was.name, tolerance) &&
            full.clearForRefit(result, setOf(was.name), tolerance, null, pivot::misses)
    }

    override fun agrees(value: Double, expected: Body): Boolean {
        if (value == 0.0 || value == request.first) return false
        if (expected.faces.size != full.faces.size) return false
        val cut = picked.first().cut ?: patch.radial.firstOrNull()?.name
        if (cut != null && tried { keepsCut(expected, cut, value) } != true) return false
        return picked.all { it.answersIn(expected) } && tried {
            val preview = at(value) ?: return@tried false
            picked.first().rim?.trim?.matches(preview, expected) != false && preview.proves(expected, patch.body, tolerance, cut)
        } == true
    }

    private fun keepsCut(expected: Body, cut: FaceName, value: Double): Boolean {
        if (!patch.radial.all { was -> expected.holdsPanel(was) }) return false
        val stops = DraftStops(full, expected, cut)
        if (!sameStops(expected, cut, stops)) return false
        val move = request.at(value, picked, tolerance) ?: return false
        return patch.local.all { was ->
            stops.following(was)?.let { now ->
                val held = when {
                    was.name !in placedNames -> sameSide(was, now, tolerance)
                    picked.first().rim != null || (was.surface is Cylinder && picked.first().end is Bound) ->
                        move.surfaceOf(was) == now.surface && move.forwardOf(was) == now.forward
                    else -> move.places(now, tolerance)
                }
                held && was.origins == now.origins && stops.sameBoundary(was, now)
            } == true
        }
    }

    private fun Body.holdsPanel(was: Face): Boolean {
        val now = facesAnswering(was.name).singleOrNull() ?: return false
        return now.name == was.name && now.surface == was.surface && now.forward == was.forward && now.origins == was.origins
    }

    private fun sameStops(expected: Body, cut: FaceName, stops: DraftStops): Boolean {
        val source = picked.first().source.name
        if (full.facesAnswering(source).map { it.name } != expected.facesAnswering(source).map { it.name }) return false
        val before = full.facesAnswering(cut)
        if (before.size != expected.facesAnswering(cut).size) return false
        return before.all { was ->
            stops.following(was)?.let { now ->
                was.origins == now.origins && (was.name in placedNames || sameSide(was, now, tolerance))
            } == true
        }
    }

    private fun matches(result: Body, move: Following, changes: Map<Face, List<Face>>): Boolean {
        val layout = Layout(full, patch.local)
        return patch.local.all { was ->
            val face = if (picked.first().cut != null) {
                changes[was]?.single() ?: was
            } else {
                result.facesCalled(was.name).singleOrNull() ?: return false
            }
            move.forwardOf(was) == face.forward && layout.keeps(was, face, tolerance)
        } && supported(result, placedNames, request, tolerance)
    }

    private class Request(
        val names: Set<FaceName>,
        val first: Double,
        val neutral: Frame?,
        val shift: Vec3? = null,
        val rounds: List<RoundAnew> = emptyList(),
    ) {
        fun returns(value: Double): Boolean = if (first > 0) value < first else value > first

        fun picks(from: Body, made: Body, tolerance: Tolerance, asked: Tolerance): List<Pick>? {
            val name = names.singleOrNull()
            if (neutral != null && name != null) {
                val source = from.facesCalled(name).singleOrNull() ?: return null
                val cut = draftPlaneOrigin(source)
                val generated = made.facesAnswering(cut)
                if (source.surface is Plane && generated.isNotEmpty() && from.facesAnswering(cut).isEmpty()) {
                    val draft = DraftMove(names, first, neutral, tolerance)
                    return onPlane(source, generated, made, draft, tolerance)
                }
            }
            return names.mapNotNull { pick(from, made, it, tolerance, asked) }.takeIf { it.size == names.size }
        }

        // The same half-space tool bounds the drafted plane and the walls that stop it.
        private fun onPlane(source: Face, generated: List<Face>, made: Body, move: DraftMove, tolerance: Tolerance): List<Pick>? {
            val cut = draftPlaneOrigin(source)
            val target = move.surfaceOf(source) as? Plane ?: return null
            val forward = move.forwardOf(source)
            val placed = generated.filterTo(LinkedHashSet()) { face ->
                face.surface is Plane && sameSide(Face(target, forward, face.loops, face.name), face, tolerance)
            }
            val named = made.facesAnswering(source.name)
            return when {
                placed.isEmpty() || !placed.containsAll(named) -> null
                placed.any { made.facesCalled(it.name).size != 1 } -> null
                made.sharedStop(source) -> null
                else -> placed.map { Pick(source, it, null, cut) }
            }
        }

        // Two stops cut by the same tool side can exchange split origins at the next angle.
        private fun Body.sharedStop(source: Face): Boolean {
            val tool = draftToolName(source)
            // The profile of coneSolid starts on the sloping side or on its bottom cap.
            return (0..1).any { piece ->
                val side = FaceName("$tool.${ExtrusionRoles.side(0, piece)}")
                facesAnswering(side).count { it.surface is Cone || it.surface is Cylinder } > 1
            }
        }

        private fun pick(from: Body, made: Body, name: FaceName, tolerance: Tolerance, asked: Tolerance): Pick? {
            val source = from.facesCalled(name).singleOrNull() ?: return null
            val placed = made.facesCalled(name).ifEmpty {
                if (neutral == null) emptyList() else made.facesAnswering(name)
            }.singleOrNull() ?: return null
            return when {
                placed.name != name && made.facesCalled(placed.name).size != 1 -> null
                source.surface == placed.surface -> null
                direct(source, tolerance) -> Pick(source, placed, null, end = bound(from, made, source, placed, tolerance))
                placed.surface is BSplineSurface && placed.name != name -> through(from, made, source, placed, asked)
                placed.surface is BSplineSurface -> onSlab(from, made, source, placed, tolerance)
                placed.surface !is Plane && placed.surface !is Cone -> null
                else -> DraftMove(names, first, checkNotNull(neutral), tolerance).analyticRim(source)?.let { Pick(source, placed, it) }
            }
        }

        // A cylindrical cutter leaves its two planar ends fixed and its side at the cut depth.
        private fun bound(from: Body, made: Body, source: Face, placed: Face, tolerance: Tolerance): Bound? = tried {
            if (neutral == null || names.size != 1 || source.surface !is Cylinder) return@tried null
            val origin = draftPlaneOrigin(source)
            if (from.facesAnswering(origin).isNotEmpty() || made.facesAnswering(origin).singleOrNull() !== placed) return@tried null
            val change = DraftMove(names, first, neutral, tolerance)
            val plane = change.surfaceOf(source) as? Plane ?: return@tried null
            val depth = PlaneDraftDepths(source, plane, change.forwardOf(source), tolerance)
            val tool = depth.inwardCylinder() ?: return@tried null
            val sides = tool.faces.map { side ->
                if (from.facesAnswering(side.name).isNotEmpty()) return@tried null
                made.cutSide(side, placed) ?: return@tried null
            }
            cutBound(sides)
        }

        private fun cutBound(sides: List<Face>): Bound? {
            val moving = sides.singleOrNull { it.surface is Cylinder } ?: return null
            val ends = sides.filter { it.surface is Plane }
            return if (ends.size == 2 && sides.size == ends.size + 1) Bound(moving, ends) else null
        }

        private fun Body.cutSide(side: Face, placed: Face): Face? {
            val wall = facesAnswering(side.name).singleOrNull() ?: return null
            if (wall.name != side.name || wall.forward == side.forward || wall.surface != side.surface) return null
            return wall.takeIf { it.edges.any { edge -> edge in placed.edges } }
        }

        // A file's draft can use the settled edges and local tolerance kept by editedOn.
        private fun through(from: Body, made: Body, source: Face, placed: Face, asked: Tolerance): Pick? = tried {
            if (source.surface !is Cone || names.size != 1 || from.facesAnswering(placed.name).isNotEmpty()) return@tried null
            val pull = neutral ?: return@tried null
            fun rim(body: Body, fit: Tolerance): DraftMove.Rim? = tried {
                body.facesCalled(source.name).singleOrNull()?.let { face ->
                    val move = DraftMove(names, first, pull, fit.over(body))
                    move.carriedLike(body, face, made, placed)
                }
            }
            val laid = from.laidAmong.kept(setOf(source) to asked)
            val same = laid?.let { rim(it.body, it.tolerance) } ?: rim(from, asked) ?: return@tried null
            Pick(source, placed, same, cut = placed.name)
        }

        private fun onSlab(from: Body, made: Body, source: Face, placed: Face, tolerance: Tolerance): Pick? = tried {
            if (source.surface !is Cone || names.size != 1 || placed.name != source.name) return@tried null
            val ruling = placed.edges.singleOrNull { it.curve is Line } ?: return@tried null
            val end = made.facesOn(ruling).singleOrNull { it !== placed } ?: return@tried null
            if (end.surface !is Plane || from.facesAnswering(end.name).isNotEmpty()) return@tried null
            val rim = placed.edges.singleOrNull { it.curve is BSplineCurve } ?: return@tried null
            if (source.edges.none { it.curve == rim.curve }) return@tried null
            val base = made.facesOn(rim).singleOrNull { it !== placed }?.surface as? Plane ?: return@tried null
            val pull = checkNotNull(neutral)
            val parallel = (base.frame.z cross pull.z).length <= tolerance.angular
            if (!parallel || abs(base.signedDistance(pull.origin)) > tolerance.linear) return@tried null
            Pick(source, placed, null, cut = end.name, end = Slab(from, end, rim, ruling))
        }

        fun at(value: Double, faces: Collection<Pick>, tolerance: Tolerance): Following? {
            if (!value.isFinite() || value == 0.0) return null
            if (shift != null) {
                val face = faces.single().source
                val surface = face.surface.transformed(Transform.translation(shift * value))
                val slide = if (face.surface is Cone && value != first) {
                    ShiftMove(names, shift * (value - first), tolerance, face.bounds.size.length, anew = rounds)
                } else {
                    null
                }
                return Following(mapOf(face.name to (surface to face.forward)), value - first, slide)
            }
            return when {
                neutral == null -> following(faces, OffsetMove({ value }, tolerance), value - first, tolerance)
                value < 0.0 || value >= PI / 2 -> null
                else -> following(faces, DraftMove(names, value, neutral, tolerance), 0.0, tolerance)
            }
        }

        private fun following(faces: Collection<Pick>, change: SurfaceMove, by: Double, tolerance: Tolerance): Following? {
            val targets = faces.associate { pick -> pick.placed.name to (pick.target(change) ?: return null) }
            val pick = faces.singleOrNull()
            val end = pick?.end
            val trim = pick?.rim?.trim
            return when {
                end != null -> end.following(pick, targets.getValue(pick.placed.name), tolerance)
                trim != null -> trim.on(targets.getValue(pick.placed.name).first)?.let {
                    Following(targets, by, carried = it.curves, railEnds = it.corners)
                }
                else -> Following(targets, by)
            }
        }

        private fun direct(face: Face, tolerance: Tolerance): Boolean {
            val pull = neutral?.z ?: return true
            return when (val surface = face.surface) {
                is Plane, is Sphere -> true
                is Cylinder -> (surface.frame.z cross pull).length <= tolerance.angular ||
                    abs(surface.frame.z dot pull) <= tolerance.angular
                is Cone -> (surface.frame.z cross pull).length <= tolerance.angular
                is Torus -> (surface.frame.z cross pull).length <= tolerance.angular
                else -> false
            }
        }
    }

    private class Following(
        private val targets: Map<FaceName, Pair<Surface, Boolean>>,
        private val by: Double,
        private val slide: ShiftMove? = null,
        private val carried: Map<Edge, Curve> = emptyMap(),
        override val railEnds: Map<Vertex, Vec3> = emptyMap(),
    ) : SurfaceMove {
        // A cut can place the frame elsewhere on the same oriented plane.
        fun places(full: Face, tolerance: Tolerance): Boolean {
            val (target, forward) = targets.getValue(full.name)
            val actual = full.surface
            if (target == actual) return forward == full.forward
            if (actual is OffsetSurface && target is OffsetSurface) {
                return actual.distance == target.distance && actual.base.runsOn(target.base) && forward == full.forward
            }
            return sameSide(Face(target, forward, full.loops, full.name), full, tolerance)
        }

        override val followOnly: Boolean get() = true

        override fun surfaceOf(face: Face): Surface = slide?.surfaceOf(face) ?: targets[face.name]?.first ?: face.surface

        override fun forwardOf(face: Face): Boolean = slide?.forwardOf(face) ?: targets[face.name]?.second ?: face.forward

        override fun distanceOf(face: Face): Double = slide?.distanceOf(face) ?: if (face.name in targets) by else 0.0

        override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = slide?.cornerCarried(faces, p)

        override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? =
            slide?.smooth(edge, a, b, start, end) ?: edge.curve.takeUnless { a.name in targets || b.name in targets }

        override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = when {
            slide != null -> slide.curveCarried(edge, a, b)
            carried.isNotEmpty() -> carried[edge]
            else -> panelCurve(edge, a, b)
        }

        private fun panelCurve(edge: Edge, a: Face, b: Face): Curve? {
            val (wall, panel) = if (a.name in targets) a to b else b to a
            val ruled = panel.surface as? Ruled
            val cylinder = targets[wall.name]?.first as? Cylinder
            val cut = edge.curve as? ContactCurve
            if (panel.name in targets || ruled == null || cylinder == null) return null
            return cut?.takeIf { it.surface == wall.surface }?.let { radial(ruled, it, cylinder) }
        }

        private fun radial(ruled: Ruled, cut: ContactCurve, cylinder: Cylinder): ContactCurve? {
            val mate = when (cut) {
                ruled.first -> ruled.second
                ruled.second -> ruled.first
                else -> null
            }
            val base = mate as? ContactCurve ?: return null
            if (base.spine !== cut.spine || !cylinder.extendsPanel(base, cut)) return null
            return ContactCurve(cut.spine, cylinder)
        }

        // Projections onto coaxial cylinders run along the same radial lines at every radius.
        private fun Cylinder.extendsPanel(base: ContactCurve, cut: ContactCurve): Boolean {
            val start = base.surface as? Cylinder ?: return false
            val last = cut.surface as? Cylinder ?: return false
            val sameSide = (last.radius - start.radius) * (radius - start.radius) > 0.0
            val aligned = start.frame == last.frame && frame == last.frame
            return sameSide && radius > 0.0 && aligned
        }
    }

    companion object {
        fun move(from: Body, made: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): FaceRefit? = tried {
            val slide = coneSlide(from, made, face, tolerance)
            val ends = if (slide == null) emptyList() else TaperedRounds.ends(made, face, tolerance.over(from)) ?: return@tried null
            prepare(from, made, Request(setOf(face), distance, null, slide, ends), tolerance)
        }

        private fun coneSlide(from: Body, made: Body, face: FaceName, tolerance: Tolerance): Vec3? {
            val was = from.faceCalled(face)?.surface as? Cone ?: return null
            val now = made.faceCalled(face)?.surface as? Cone ?: return null
            val across = ((now.frame.origin - was.frame.origin) cross was.frame.z).length
            return if (was.radius == now.radius && across > tolerance.linear) TaperedRounds.slideOf(from, face, tolerance) else null
        }

        /** A flat face moved by its location keeps the translated plane frame of [Shells.shiftFace]. */
        fun shift(from: Body, made: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): FaceRefit? {
            val picked = from.facesCalled(face).singleOrNull() ?: return null
            val plane = picked.surface as? Plane ?: return null
            val normal = picked.normalAt(plane.frame.origin)
            return prepare(from, made, Request(setOf(face), distance, null, normal), tolerance)
        }

        fun draft(
            from: Body,
            made: Body,
            faces: Set<FaceName>,
            angle: Double,
            neutral: Frame,
            tolerance: Tolerance = Tolerance.DEFAULT,
        ): DragRefit? = prepare(from, made, Request(faces.toSet(), angle, neutral), tolerance)
            ?: DraftPanels.prepare(from, made, faces, angle, neutral, tolerance)

        private fun prepare(from: Body, made: Body, request: Request, asked: Tolerance): FaceRefit? = tried {
            stillWanted()
            if (request.names.isEmpty()) return@tried null
            val tolerance = asked.over(from)
            val picked = request.picks(from, made, tolerance, asked) ?: return@tried null
            val placed = picked.flatMap { listOfNotNull(it.placed, it.end?.face) }
            val names = placed.mapTo(LinkedHashSet()) { it.name }
            if (names.size != placed.size) return@tried null
            val move = request.at(request.first, picked, tolerance) ?: return@tried null
            if (!placed.all { move.places(it, tolerance) }) return@tried null
            if (!supported(made, names, request, tolerance)) return@tried null
            val ends = request.rounds.map { made.facesCalled(it.face).singleOrNull() ?: return@tried null }
            val local = incident(made, placed + ends) ?: return@tried null
            val changed = made.facesSince(from)
            MoveWork.surfacesRead += changed.size
            val radial = picked.singleOrNull()?.end?.stops ?: radialPanels(from, made, picked, move, tolerance)
            val reversible = made.faces.size == from.faces.size && changed.all {
                from.facesCalled(it.name).size == made.facesCalled(it.name).size
            }
            val plane = picked.singleOrNull()?.takeIf { it.cut == draftPlaneOrigin(it.source) }
            val prism = plane?.let { DraftPrism.held(from, made, it.source, local, tolerance) }
            val patch = Patch(local, reversible, radial, prism)
            if (request.neutral != null && !from.keepsWalls(changed, names, picked.first(), patch, tolerance)) return@tried null
            FaceRefit(from, made, patch, picked, request, tolerance)
        }

        private fun Body.keepsWalls(
            changed: Collection<Face>,
            names: Set<FaceName>,
            pick: Pick,
            patch: Patch,
            tolerance: Tolerance,
        ): Boolean {
            val stops = pick.cut?.let {
                facesBeside(pick.source).groupBy { face -> (face.surface as? Plane)?.frame?.origin }
            }.orEmpty()
            val cutPlane = pick.cut == draftPlaneOrigin(pick.source)
            val sides = patch.prism?.sides ?: patch.radial
            return changed.all {
                val kept = it.name in names || it in sides || keepsSurface(it, pick.cut, stops, tolerance)
                kept || (cutPlane && it in patch.local && toolPlane(pick.source, it, tolerance))
            }
        }

        // A sector's two radial planes are set by the cylinder's end lines and the pull, independent of the draft angle.
        private fun radialPanels(from: Body, made: Body, picks: List<Pick>, move: Following, tolerance: Tolerance): List<Face> {
            val pick = picks.singleOrNull()?.takeIf { it.cut == null && it.rim == null } ?: return emptyList()
            val cone = pick.draftedCone(move, tolerance) ?: return emptyList()
            val lines = from.outsideRulings(pick, tolerance)
            val roles = listOf(RevolutionRoles.START, RevolutionRoles.END)
            if (lines.size != roles.size) return emptyList()
            val ends = roles.mapNotNull { role ->
                val name = FaceName(draftToolName(pick.source) + "." + role)
                if (from.facesAnswering(name).isNotEmpty()) return@mapNotNull null
                val side = made.panelAt(name, pick.placed) ?: return@mapNotNull null
                side.radialLine(cone.frame, lines, tolerance)?.let { side to it }
            }
            return if (ends.size == roles.size && ends.first().second !== ends.last().second) ends.map { it.first } else emptyList()
        }

        private fun Pick.draftedCone(move: Following, tolerance: Tolerance): Cone? {
            val cylinder = source.surface as? Cylinder ?: return null
            val cone = move.surfaceOf(placed) as? Cone ?: return null
            return cone.takeIf { (cylinder.frame.z cross it.frame.z).length <= tolerance.angular }
        }

        private fun Body.panelAt(name: FaceName, cone: Face): Face? {
            val side = facesAnswering(name).singleOrNull() ?: return null
            val triangle = 3
            if (side.name != name || side.loops.size != 1 || side.edges.size != triangle) return null
            return side.takeIf { it.edges.any { edge -> edge.curve is Line && edge in cone.edges } }
        }

        // A seam that disappeared inside the drafted cone cannot locate the end of the turn.
        private fun Body.outsideRulings(pick: Pick, tolerance: Tolerance): List<Edge> {
            val walls = pick.placed.origins.mapNotNullTo(LinkedHashSet()) { name ->
                facesCalled(name).singleOrNull()?.takeIf { it.surface is Cylinder && sameSide(pick.source, it, tolerance) }
            }
            if (pick.source !in walls) return emptyList()
            return walls.flatMap { wall -> wall.edges.filter { edge -> edge.curve is Line && facesOn(edge).count { it in walls } == 1 } }
        }

        private fun Face.radialLine(target: Frame, lines: List<Edge>, tolerance: Tolerance): Edge? {
            val plane = surface as? Plane ?: return null
            val frame = plane.frame
            if (frame.origin.distanceTo(target.origin) != 0.0 || frame.y.distanceTo(target.z) != 0.0) return null
            return lines.singleOrNull { edge ->
                ((edge.midpoint - frame.origin) dot frame.x) > tolerance.linear &&
                    abs(plane.signedDistance(edge.startVertex.position)) <= tolerance.linear &&
                    abs(plane.signedDistance(edge.endVertex.position)) <= tolerance.linear
            }
        }

        // A clip plane can leave the opposite side of an old wall exposed.
        private fun Body.toolPlane(source: Face, face: Face, tolerance: Tolerance): Boolean {
            val plane = face.surface as? Plane ?: return false
            val base = source.surface as? Plane ?: return false
            val rim = source.edges.singleOrNull { it.onPlane(plane, tolerance) } ?: return false
            val old = facesOn(rim).singleOrNull { it !== source } ?: return false
            return if (draftPlaneOrigin(source) in face.origins) {
                old.surface is Cylinder && abs(base.frame.z dot plane.frame.z) <= tolerance.angular
            } else {
                val name = FaceName(old.name.value + ".wall." + ExtrusionRoles.BOTTOM)
                old.surface is Plane && face.name == name && name in face.origins && coincident(old, face, tolerance)
            }
        }

        private fun Edge.onPlane(plane: Plane, tolerance: Tolerance): Boolean {
            val line = curve as? Line ?: return false
            return abs(plane.frame.z dot line.direction) <= tolerance.angular &&
                abs(plane.signedDistance(startVertex.position)) <= tolerance.linear &&
                abs(plane.signedDistance(endVertex.position)) <= tolerance.linear
        }

        private fun Body.keepsSurface(face: Face, cut: FaceName?, stops: Map<Vec3?, List<Face>>, tolerance: Tolerance): Boolean {
            if (cut != null && cut in face.origins) {
                val plane = face.surface as? Plane ?: return false
                return stops[plane.frame.origin].orEmpty().any { sameSide(it, face, tolerance) } || keepsPlane(face, plane)
            }
            return face.origins.any { name ->
                facesAnswering(name).any { was ->
                    when {
                        was.surface == face.surface -> was.forward == face.forward
                        cut != null && was.surface is Plane && face.surface is Plane -> sameSide(was, face, tolerance)
                        cut != null && was.surface is Cone && face.surface is Cone -> sameSide(was, face, tolerance)
                        else -> false
                    }
                }
            }
        }

        // A cut may reach an old wall beyond the faces that bordered the original plane.
        private fun Body.keepsPlane(face: Face, plane: Plane): Boolean = face.origins.any { name ->
            val was = facesCalled(name).singleOrNull() ?: return@any false
            was.surface == plane && was.forward == face.forward
        }

        private fun sameSide(was: Face, now: Face, tolerance: Tolerance): Boolean {
            if (was.surface == now.surface) return was.forward == now.forward
            if (!coincident(was, now, tolerance)) return false
            val point = now.edges.firstOrNull()?.startVertex?.position ?: return false
            return (was.normalAt(point) dot now.normalAt(point)) > 0.0
        }

        private fun incident(body: Body, picked: List<Face>): Set<Face>? {
            val corners = picked.flatMap { it.edges }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            val local = corners.flatMapTo(LinkedHashSet()) { body.facesAt.getValue(it) }
            if (!local.containsAll(picked)) return null
            // Proving a curved support with more loops than moved corners integrates unrelated boundaries.
            return local.takeUnless { faces -> faces.any { it.surface !is Plane && it.loops.size > corners.size } }
        }

        private fun supported(body: Body, names: Set<FaceName>, request: Request, tolerance: Tolerance): Boolean = names.all { name ->
            val face = body.facesCalled(name).single()
            val slide = request.shift?.takeIf { face.surface is Cone }
            if (slide != null && TaperedRounds.slideOf(body, name, tolerance) == null) return false
            face.edges.all { edge ->
                val pair = body.facesOn(edge)
                val beside = pair.singleOrNull { it !== face } ?: return false
                when {
                    pair.size != 2 -> false
                    request.rounds.any { it.face == beside.name } -> smoothAlong(edge, face, beside, tolerance)
                    !smoothAlong(edge, face, beside, tolerance) -> true
                    slide == null -> false
                    else -> {
                        val plane = beside.surface as? Plane ?: return false
                        abs(plane.frame.z dot slide.normalized()) <= tolerance.angular
                    }
                }
            }
        }
    }
}

// A moved edge must have both of its faces in the patch. Its two uses must still agree on the edge and its corners.
internal class Layout(private val body: Body, private val local: Set<Face>) {
    private val edges = Matching<Edge>()
    private val corners = Matching<Vertex>()

    fun keeps(was: Face, now: Face, tolerance: Tolerance): Boolean {
        if (was.origins != now.origins || was.loops.size != now.loops.size) return false
        if (now.surface is Plane && now.boundedArea() <= tolerance.linear * now.bounds.size.length) return false
        return was.loops.indices.all { i ->
            val before = was.loops[i].coedges
            val after = now.loops[i].coedges
            before.size == after.size && before.indices.all { j ->
                joins(before[j], after[j]) && (before[j].edge === after[j].edge || now.canFollow(after[j]))
            }
        }
    }

    private fun joins(was: Coedge, now: Coedge): Boolean {
        if (was.edge !== now.edge && !local.containsAll(body.facesOn(was.edge))) return false
        if (was.startVertex !== now.startVertex && !local.containsAll(body.facesAt.getValue(was.startVertex))) return false
        return !turnedBack(was, now) && edges.match(was.edge, now.edge) &&
            corners.match(was.startVertex, now.startVertex) && corners.match(was.endVertex, now.endVertex)
    }

    private fun turnedBack(was: Coedge, now: Coedge): Boolean =
        was.edge.curve is Line && now.edge.curve is Line && (direction(was) dot direction(now)) <= 0.0

    private fun direction(use: Coedge): Vec3 = use.endVertex.position - use.startVertex.position

    private class Matching<T : Any> {
        private val before = LinkedHashMap<T, T>()
        private val after = LinkedHashMap<T, T>()

        fun match(was: T, now: T): Boolean = before.getOrPut(now) { was } === was && after.getOrPut(was) { now } === now
    }
}
