// It sizes the part's own blends where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.makerOf
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Scene
import dittocad.viewport.Work
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import dittocad.viewport.drawnWith
import kotlin.math.abs

/**
 * The size [feature], a blend, drives, with [parameters]' values, drawn on one of the faces it made in [scene], or
 * those of a file's solid it holds, [held]: a
 * fillet's radius, from the axis or path its ball rolls along out to the face; a chamfer's distance back along a face
 * it cuts, from the chamfer's edge on that face to where the edge it bevels was, set off out of that face. Of the
 * places it could go, it goes on a face [onFace] keeps, where a face is picked; for each view, at a place it sees, over
 * what it ranks best, on a face turned most to the viewer, nearest the face's middle. None where its size does not
 * evaluate to a length, or where none of its faces is in the scene.
 */
internal fun blendSizes(
    feature: Feature,
    parameters: Map<String, Quantity>,
    scene: Scene,
    onFace: ((Vec3) -> Boolean)?,
    held: Set<FaceName>,
): ByView<List<DrivenSize>> {
    val blend = feature.definition as? BlendFeature ?: return unturned(emptyList())
    // Where it could go, found once for the scene and the blend as they are; only which way a chamfer's arrows read is
    // the view's, so a turn of the view ranks the places again and finds none.
    val places = placesOf(feature, blend, scene, parameters, held).filter { onFace?.invoke(it.place.at) != false }
    if (places.isEmpty()) return unturned(emptyList())
    val groups = places.groupBy { it.field }.entries.sortedBy { it.key }
    return groups.map { (field, candidates) -> blendSlot(field, candidates) }.each()
}

private fun blendSlot(field: SizeField, places: List<BlendPlace>): ByView<DrivenSize?> {
    // The size drawn at each place, its arrows read either way: made once, however often the view turns back to it.
    val drawn = Answers<Pair<BlendPlace, Annotation>, DrivenSize>()
    return ByView { view ->
        val camera = view.camera
        // What each place is drawn over and whether it is seen are rays cast through the model: asked only of the places
        // that could still beat the best found, a few a frame of a turn, however many the blend's faces offer.
        val facing = -camera.facing
        val cheap = { place: Place -> (place.out dot facing) + (place.out dot camera.up) * UPWARDS - place.offMiddle * MIDDLE }
        bestScoring(places, { (place) -> Over.AIR.rank * OVER_WEIGHT + SEEN + cheap(place) }) { (place), best ->
            val over = view.over(place.beyond).rank * OVER_WEIGHT
            // What it is drawn over counts most: where even seen it would not beat the best, whether it is seen is not asked.
            val atMost = over + SEEN + cheap(place)
            if (beaten(atMost, best)) return@bestScoring atMost
            over + (if (view.visible(place.at)) SEEN else 0.0) + (place.out dot facing) +
                (place.out dot camera.up) * UPWARDS - place.offMiddle * MIDDLE
        }?.let { best ->
            val seen = best.place.seenBy(camera)
            drawn.of(best to seen) { DrivenSize(field.label, best.written, seen, half = best.half) }
        }
    }
}

/** A place a blend's size could go, on the half [half] of it a cut divided and the user unlinked, where it is on one. */
private data class BlendPlace(val place: Place, val half: FaceReference?, val field: SizeField, val written: String)

/** How many times a blend's places were found, since the start: once a scene and blend, however the view turns. */
internal val blendPlacesFound = Work()

/**
 * Where the size of [blend], [feature]'s, could go on what it made in [scene], each written as its size reads with
 * [parameters]: the blend's own, or on a half of it unlinked, that half's. None on a face whose size is not a length.
 */
private fun placesOf(
    feature: Feature,
    blend: BlendFeature,
    scene: Scene,
    parameters: Map<String, Quantity>,
    held: Set<FaceName>,
): List<BlendPlace> {
    blendPlacesFound.add()
    val faces = MadeFaces.of(scene)
    val filed = held.mapTo(LinkedHashSet(), ::makerOf).let(faces::of).filter { it.mesh.face.name in held }
    val made = (faces.of(feature.id) + filed).map { Made(it.body.body, it.mesh.face, it.mesh.positions, it.key) }
    val sides = (blend.edgesNamed.flatMap { listOf(it.first.value, it.second.value) } + blend.chains.map { it.along.value }).toSet()
    return made.flatMap { face ->
        val half = halfOf(blend, face.body, face.face)
        val written = blend.sizeAt(half)
        val value = evaluateExpression(written, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }
            ?: return@flatMap emptyList()
        if (blend.shape == BlendShape.FILLET) {
            val label = sizeLabel(written, value)
            return@flatMap filletPlaces(face, "R $label").map { BlendPlace(it.drawnWith(face.key), half, SizeField.RADIUS, written) }
        }
        val named = sidesOf(face.face.name.value.removePrefix("${feature.id.value}["))?.toSet() ?: sides
        val first = blend.along?.value?.takeIf { it in named } ?: named.minOrNull()
        val second = blend.otherDistance(half)
        val other = second.takeIf { it.isNotBlank() }?.let { quantityOf(it, parameters, Dimension.LENGTH) }
        chamferPlaces(face, named) { side ->
            if (side != first && other != null) {
                ChamferSide(SizeField.SECOND_DISTANCE, second, other)
            } else {
                ChamferSide(SizeField.DISTANCE, written, value)
            }
        }.map { (place, side) -> BlendPlace(place.drawnWith(face.key), half, side.field, side.written) }
    }
}

/**
 * Whether [own], one of a picked blend face's own sizes, is what [driven], the blend's size drawn on that face,
 * stands for: a fillet's radius, or a chamfer's width across, which its distance sets.
 */
internal fun standsFor(driven: Annotation, own: Annotation): Boolean = when (driven) {
    is Annotation.Radius -> own is Annotation.Radius
    is Annotation.Span -> {
        val along = driven.normal
        own is Annotation.Span && along != null && abs((own.to - own.from).normalized() dot along) <= ACROSS
    }
    else -> false
}

/** A face a blend made, of [body], with the [points] of its mesh. */
private class Made(val body: Body, val face: Face, val points: List<Vec3>, val key: FaceKey) {
    val middle: Vec3 = points.fold(Vec3.ZERO) { sum, point -> sum + point } / points.size.coerceAtLeast(1).toDouble()
    val reach: Double = points.maxOfOrNull { it.distanceTo(middle) }?.takeIf { it > 0.0 } ?: 1.0
}

/**
 * Where a blend's size can be drawn: [annotation], at the point [at] it marks, looking out of the face along [out], with
 * what lies [beyond] where its set-off goes, [offMiddle] the share of the face's reach it is from its middle.
 */
private class Place(
    val annotation: Annotation,
    val at: Vec3,
    val out: Vec3,
    val beyond: Vec3,
    val offMiddle: Double,
    // A chamfer's edge, along which its arrows read, whichever way along it faces the viewer less.
    val along: Vec3? = null,
) {
    /** This place, worked out where [key]'s solid stands, where [key] is drawn. */
    fun drawnWith(key: FaceKey): Place =
        Place(annotation.drawnWith(key), key.drawnAt(at), key.drawnAlong(out), key.drawnAt(beyond), offMiddle, along?.let(key::drawnAlong))

    /** Its size as [camera] sees it: a chamfer's arrows reading the way along its edge that does not face the viewer. */
    fun seenBy(camera: Camera): Annotation = when {
        along == null || annotation !is Annotation.Span -> annotation
        (along dot camera.facing) > 0 -> annotation.copy(normal = -along)
        else -> annotation
    }
}

/**
 * A fillet's radius on [made]: from the centre its ball rolls round out to the face, at points of the face's mesh, and
 * along a straight fillet, the same points slid to halfway along it.
 */
private fun filletPlaces(made: Made, text: String): List<Place> {
    val surface = made.face.surface
    val step = (made.points.size / MOST_POINTS).coerceAtLeast(1)
    val points = made.points.filterIndexed { i, _ -> i % step == 0 }
    val halfway = (surface as? Cylinder)?.frame?.z?.let { axis -> points.map { it + axis * ((made.middle - it) dot axis) } }.orEmpty()
    return (points + halfway + made.middle).mapNotNull { point ->
        val on = surface.point(surface.parameters(point))
        if (made.face.locate(on, Tolerance.DEFAULT) == Containment.OUTSIDE) return@mapNotNull null
        val centre = centreOf(surface, on) ?: return@mapNotNull null
        val out = made.face.normalAt(on)
        Place(Annotation.Radius(centre, on, text), on, out, on + out * made.reach * BEYOND_SHARE, on.distanceTo(made.middle) / made.reach)
    }
}

/** The centre of the ball a fillet's [surface] is swept by, nearest its point [on]; null for a surface no ball sweeps. */
private fun centreOf(surface: Surface, on: Vec3): Vec3? = when (surface) {
    is Cylinder -> surface.frame.origin + surface.frame.z * ((on - surface.frame.origin) dot surface.frame.z)
    is Sphere -> surface.frame.origin
    is Torus -> {
        val offset = on - surface.frame.origin
        val flat = offset - surface.frame.z * (offset dot surface.frame.z)
        flat.takeIf { it.length > 0.0 }?.let { surface.frame.origin + it.normalized() * surface.major }
    }
    is Pipe -> surface.spine.point(surface.spine.parameter(on))
    else -> null
}

private class ChamferSide(val field: SizeField, val written: String, val value: Quantity)

private fun chamferPlaces(made: Made, sides: Set<String>, size: (String) -> ChamferSide): List<Pair<Place, ChamferSide>> =
    made.face.edges.distinct().mapNotNull { edge ->
        val beside = made.body.facesOn(edge).firstOrNull { face ->
            face !== made.face && face.name.value in sides
        } ?: return@mapNotNull null
        val side = size(beside.name.value)
        val distance = side.value.value
        val text = sizeLabel(side.written, side.value)
        val middle = edge.midpoint
        val along = edge.curve.derivative((edge.start + edge.end) / 2).normalized()
        val out = beside.normalAt(middle)
        val square = (out cross along).normalized()
        // Over the face, the chamfer leans towards where the edge was.
        val back = if ((square dot (made.middle - middle)) > 0) square else -square
        val corner = middle + back * distance
        Place(
            Annotation.Span(middle, corner, out, text, normal = along),
            middle,
            out,
            (middle + corner) * HALF + out * distance,
            middle.distanceTo(made.middle) / made.reach,
            along,
        ) to side
    }

// A place is scored as a size's place on an extrusion is: what it is drawn over first, then whether it is seen, then
// how much its face is turned to the viewer and set off upwards; nearer a face's middle breaks ties.
private const val SEEN = 3.0
private const val UPWARDS = 0.5
private const val MIDDLE = 1.0

// At most about this many points of a face's mesh are tried for a fillet's radius.
private const val MOST_POINTS = 48

// A chamfer's own size runs across it where it is this near square to the bevelled edge.
private const val ACROSS = 1e-6
private const val HALF = 0.5
