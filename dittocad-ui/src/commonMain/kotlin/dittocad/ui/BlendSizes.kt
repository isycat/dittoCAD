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
import dittocad.kernel.topology.locate
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.evaluateExpression
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.Scene
import dittocad.viewport.Work
import kotlin.math.abs

/**
 * The size [feature], a blend, drives, with [parameters]' values, drawn on one of the faces it made in [scene]: a
 * fillet's radius, from the axis or path its ball rolls along out to the face; a chamfer's distance back along a face
 * it cuts, from the chamfer's edge on that face to where the edge it bevels was, set off out of that face. Of the
 * places it could go, it goes on a face [view]'s onFace keeps, where a face is picked; at a place it says is seen, over
 * what it ranks best, on a face turned most to the viewer, nearest the face's middle. None where its size does not
 * evaluate to a length, or where none of its faces is in the scene.
 */
internal fun blendSizes(feature: Feature, parameters: Map<String, Quantity>, scene: Scene, view: SizeView): List<DrivenSize> {
    val camera = view.camera
    val blend = feature.definition as? BlendFeature ?: return emptyList()
    // Where it could go, found once for the scene and the blend as they are; only which way a chamfer's arrows read is
    // the view's, so a turn of the view ranks the places again and finds none.
    val key = PlacesKey(scene, feature.id, blend, parameters)
    val places = lastPlaces?.takeIf { it.first == key }?.second ?: placesOf(feature, blend, scene, parameters).also {
        lastPlaces = key to it
    }
    val field = if (blend.shape == BlendShape.FILLET) SizeField.RADIUS else SizeField.DISTANCE
    // What each place is drawn over and whether it is seen are rays cast through the model: asked only of the places
    // that could still beat the best found, a few a frame of a turn, however many the blend's faces offer.
    val facing = -camera.facing
    val cheap = { place: Place -> (place.out dot facing) + (place.out dot camera.up) * UPWARDS - place.offMiddle * MIDDLE }
    return bestScoring(
        places.filter { view.onFace?.invoke(it.place.at) != false },
        { (place) -> Over.AIR.rank * OVER_WEIGHT + SEEN + cheap(place) },
    ) { (place), best ->
        val over = view.over(place.beyond).rank * OVER_WEIGHT
        // What it is drawn over counts most: where even seen it would not beat the best, whether it is seen is not asked.
        val atMost = over + SEEN + cheap(place)
        if (beaten(atMost, best)) return@bestScoring atMost
        over + (if (view.visible(place.at)) SEEN else 0.0) + (place.out dot facing) +
            (place.out dot camera.up) * UPWARDS - place.offMiddle * MIDDLE
    }?.let { listOf(DrivenSize(field.label, blend.sizeAt(it.half), it.place.seenBy(camera), half = it.half)) }.orEmpty()
}

/** What the places of a blend's size were found for: the scene, the blend, and the parameters its sizes read. */
private data class PlacesKey(val scene: Scene, val feature: FeatureId, val blend: BlendFeature, val parameters: Map<String, Quantity>)

/** A place a blend's size could go, on the half [half] of it a cut divided and the user unlinked, where it is on one. */
private data class BlendPlace(val place: Place, val half: FaceReference?)

// The places found last, with what they were found for: asked on every frame of a turn while the blend is selected.
private var lastPlaces: Pair<PlacesKey, List<BlendPlace>>? = null

/** How many times a blend's places were found, since the start: once a scene and blend, however the view turns. */
internal val blendPlacesFound = Work()

/**
 * Where the size of [blend], [feature]'s, could go on what it made in [scene], each written as its size reads with
 * [parameters]: the blend's own, or on a half of it unlinked, that half's. None on a face whose size is not a length.
 */
private fun placesOf(feature: Feature, blend: BlendFeature, scene: Scene, parameters: Map<String, Quantity>): List<BlendPlace> {
    blendPlacesFound.add()
    val made = MadeFaces.of(scene).of(feature.id).map { Made(it.body.body, it.mesh.face, it.mesh.positions) }
    val sides = (blend.edgesNamed.flatMap { listOf(it.first.value, it.second.value) } + blend.chains.map { it.along.value }).toSet()
    return made.flatMap { face ->
        val half = halfOf(blend, face.body, face.face)
        val written = blend.sizeAt(half)
        val value = evaluateExpression(written, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }
            ?: return@flatMap emptyList()
        val label = sizeLabel(written, value)
        when (blend.shape) {
            BlendShape.FILLET -> filletPlaces(face, "R $label")
            BlendShape.CHAMFER -> chamferPlaces(face, sides, value.value, label)
        }.map { BlendPlace(it, half) }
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
private class Made(val body: Body, val face: Face, val points: List<Vec3>) {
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

/**
 * A chamfer's distance on [made]: at the middle of each of its edges along a face it cut back, one of those [sides]
 * names, from that edge square across the face, the way the chamfer leans, [distance] to where the bevelled edge was,
 * set off out of that face; written [text].
 */
private fun chamferPlaces(made: Made, sides: Set<String>, distance: Double, text: String): List<Place> =
    made.face.edges.distinct().mapNotNull { edge ->
        val beside = made.body.faces.firstOrNull { face ->
            face !== made.face && face.name.value in sides && face.edges.any { it === edge }
        } ?: return@mapNotNull null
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
        )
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
