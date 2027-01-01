package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.ImageFeature
import dittocad.model.document.PartId
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.lengthWritten
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.plainStanding
import dittocad.model.evaluation.planeAmong
import dittocad.model.evaluation.point
import dittocad.viewport.Camera
import kotlin.math.abs

/** The plane [place] is, drawn; null where it is not there. */
internal fun Session.imagePlaneOf(place: SketchPlace): ImagePlane? {
    val drawn = ownPlaced()
    val frame = when (place) {
        is SketchPlace.OnPlane -> return ImagePlane(Frame(Vec3.ZERO, place.plane.across, place.plane.up), place)
        is SketchPlace.OnDatum -> (evaluation.datums[place.plane] as? DatumGeometry.Plane)?.frame
        is SketchPlace.OnFace -> planeAmong(
            FaceReference(place.face.name.value),
            evaluation.bodies.filterKeys { it.value == place.face.body }.laidOutView(),
        )
    } ?: return null
    return ImagePlane(if (drawn == Transform.IDENTITY) frame else frame.transformed(drawn), place)
}

/** The plane of the sketch open, where one is: an image put there lies under what is drawn, on what the sketch is on. */
private fun Session.sketchedPlane(): ImagePlane? = view.sketch.feature?.let { sketch ->
    val frame = evaluation.sketches[sketch]?.frame ?: return null
    ImagePlane(frame, sketchOf(this, sketch)?.on?.let(SketchPlace::OnDatum))
}

/** The plane picked, a flat face or a construction plane, where one is. */
private fun Session.planePicked(): ImagePlane? = when (val picked = view.selection) {
    is Selection.Feature -> imagePlaneOf(SketchPlace.OnDatum(picked.id)).takeIf { imageOf(picked.id) == null }
    else -> flatFacePicked()?.let { imagePlaneOf(SketchPlace.OnFace(it)) }
}

/**
 * Where [picture] is put with the pointer at [at], seen by [camera] over [size] pixels: on the flat face or construction plane [under]
 * it, the open sketch's plane, or else on the principal plane the view faces most. Without [at], on the plane picked, or
 * in the middle of the view.
 */
internal fun Session.imagePlaceAt(camera: Camera, size: Pair<Int, Int>, picture: Picture, at: Offset?, under: SketchPlace?): ImagePlace? {
    val (width, height) = size
    val ray = camera.ray(at?.x?.toDouble() ?: (width / 2.0), at?.y?.toDouble() ?: (height / 2.0), width, height)
    val given = sketchedPlane() ?: if (at == null) planePicked() else under?.let { imagePlaneOf(it) }
    val plane = given ?: principalFacing(camera)
    // One picked may lie out of the middle of the view: the image goes where that plane is drawn from.
    val middle = plane.meets(ray)?.takeIf { at != null || view.sketch.feature != null || given == null } ?: middleOf(plane) ?: return null
    return imagePlaceIn(plane, middle, picture, camera, size)
}

/** Where [picture] is put, let go of at [at] in the window; without it, or while no view shows, as [imagePlaceAt] puts it. */
internal fun Session.imagePlace(picture: Picture, at: Offset?): ImagePlace? = view.images.placesImage
    ?.let { places -> places(picture, at?.minus(view.images.modelAt)) }
    ?: imagePlaceAt(view.camera, UNSEEN_SIZE, picture, at = null, under = null)

/** The middle of what [plane] is: a face's centroid, or where a construction plane is drawn about. */
private fun Session.middleOf(plane: ImagePlane): Vec3? = when (val on = plane.on) {
    is SketchPlace.OnFace -> Anchor.Centroid(active, listOf(linkTo(BodyId(on.face.body), on.face.name)))
        .point(evaluation.bodies.laidOutView(), evaluation.datums)?.let { ownPlaced().point(it) }
    is SketchPlace.OnDatum -> (evaluation.datums[on.plane] as? DatumGeometry.Plane)
        ?.let { ownPlaced().point(DatumReach.of(this).centreOf(it)) }
    is SketchPlace.OnPlane, null -> plane.frame.origin
}

/**
 * Puts [picture] in the part as an image called [name], lying as [place] says, picked, as one step to undo. A link holds
 * it in the plane it lies on, and leaves where it is in that plane, and which way up, its own (Model: links).
 */
internal fun Session.addImage(name: String, picture: Picture, place: ImagePlace): FeatureId {
    val image = ImageFeature(picture, width = lengthWritten(place.wide))
    val level = part.levelFor(image, view.editing, evaluation)
    val back = ownPlaced().inverse()
    val scope = evaluation.frames[level] ?: Transform.IDENTITY
    val standing = plainStanding(DatumGeometry.Plane(place.frame.transformed(back)), scope)
    val held = place.on?.let { imagePlaneOf(it) }?.let { plane -> anchorOf(checkNotNull(place.on), plane.frame.transformed(back)) }
    val made = add(name, image) { feature ->
        val ties = held?.let { listOf(Tie(listOf(HandleNames.FACING), it), Tie(listOf(HandleNames.LOCATION[TURNED_ABOUT]), it)) }.orEmpty()
        TiedPlace(standing.location, standing.rotation, ties.map { it.holding(active, feature) })
    }
    view.announce(imageLaid(document, active, part.feature(made)))
    return made
}

/** What a link holds an image to [place] by, a plane lying as [plane] in the part; null for a principal plane, which never moves. */
private fun Session.anchorOf(place: SketchPlace, plane: Frame): Anchor? = when (place) {
    is SketchPlace.OnPlane -> null
    is SketchPlace.OnDatum -> Anchor.Construction(active, place.plane)
    is SketchPlace.OnFace -> place.face.anchorInPart(active, plane.origin, evaluation.bodies.laidOutView())
}

/** What the link of image [feature] of part [part] lays it on; null where none does. */
internal fun Document.laysOn(part: PartId, feature: FeatureId): Anchor? =
    snapLinksOf(part, HandleOwner.Feature(feature)).firstOrNull { it.handle.names == listOf(HandleNames.FACING) }?.to

/**
 * Starts a sketch on the plane [feature]: on an image, on what the image lies on, so the sketch stays should the image
 * go, and on the image itself where nothing holds it.
 */
internal fun Session.newSketchOnPlane(feature: FeatureId) = when (val on = imageOf(feature)?.let { document.laysOn(active, feature) }) {
    is Anchor.OnFace -> newSketch(faceLink = on.face)
    is Anchor.Construction -> newSketch(on = on.feature)
    else -> newSketch(on = feature)
}

/** Where [image] of part [part] lies, said as the heads-up and undo say it: "Image on face", "Image on XY plane". */
internal fun imageLaid(document: Document, part: PartId, image: Feature): String = when (val on = document.laysOn(part, image.id)) {
    is Anchor.OnFace -> Language.spoken.imageOnFace()
    is Anchor.Construction -> Language.spoken.imageOn(document.partsById[part]?.featureOrNull(on.feature)?.name.orEmpty())
    else -> {
        val normal = Locating.transformOf(image, emptyMap()).direction(Vec3.Z)
        OriginPlane.entries.firstOrNull { abs(it.normal dot normal) > 1 - NEAR }?.let { Language.spoken.imageOnPlane(it.name) }
            ?: Language.spoken.image()
    }
}

/** What letting go of an image does where it would lie [on], by its label on the frame. */
internal fun Session.imagePlacing(on: SketchPlace?): String = when (on) {
    is SketchPlace.OnFace -> Language.spoken.placeImageOnFace()
    is SketchPlace.OnPlane -> Language.spoken.placeImageOnPlane(on.plane.name)
    is SketchPlace.OnDatum -> Language.spoken.placeImageOn(part.featureOrNull(on.plane)?.name.orEmpty())
    null -> Language.spoken.placeInTheDocument()
}

private const val NEAR = 1e-9

// The view a new document is taken to have before it shows, in pixels.
private val UNSEEN_SIZE = 1600 to 1000
