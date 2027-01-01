package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.linkTo
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Ray
import kotlin.math.abs
import kotlin.math.tan

/** Where a new sketch can be drawn: on a plane through the origin, on a construction plane, or on a flat face of the part. */
sealed interface SketchPlace {
    data class OnPlane(val plane: OriginPlane) : SketchPlace

    data class OnDatum(val plane: FeatureId) : SketchPlace

    data class OnFace(val face: FaceKey) : SketchPlace
}

/** The sketch plane an origin plane is. */
val OriginPlane.sketchPlane: SketchPlane
    get() = when (this) {
        OriginPlane.XY -> SketchPlane.XY
        OriginPlane.XZ -> SketchPlane.XZ
        OriginPlane.YZ -> SketchPlane.YZ
    }

/**
 * The flat face or construction plane an image let go of at [at] lies on: never another image, nor a principal
 * plane.
 */
internal fun Picture.laysImageAt(at: Offset): SketchPlace? {
    val near = datums.near(aim, at, 0f).filterValues { (it as? DatumGeometry.Plane)?.image == null }
    return placesAt(aim, at, Datums(near, datums.reach), reach).filter { it.first !is SketchPlace.OnPlane }.minByOrNull { it.second }?.first
}

/**
 * Where a click at [pixel] would put a new sketch: the nearest under the pointer of a plane through the origin where its
 * small square is drawn ([placingSize]), a construction plane of [datums], and the face of the part, among those
 * [reaches] allows, where it is flat. Null over a curved face in front, and over nothing.
 */
fun placeAt(aim: Aim, pixel: Offset, datums: Datums, reaches: (FaceKey) -> Boolean): SketchPlace? =
    placesAt(aim, pixel, datums, reaches).minByOrNull { it.second }?.first

// The planes under [pixel] and the face in front there, no place where it is curved, each with its depth.
private fun placesAt(aim: Aim, pixel: Offset, datums: Datums, reaches: (FaceKey) -> Boolean): List<Pair<SketchPlace?, Double>> {
    val (key, depth) = aim.picking.hitAt(rayAt(aim, pixel))?.takeIf { (key, _) -> reaches(key) } ?: (null to 0.0)
    val face = key?.let { hit -> hit.takeIf(::sketchable)?.let(SketchPlace::OnFace) to depth }
    return planesAt(aim, pixel, datums) + listOfNotNull(face)
}

/** Everywhere under [pixel] a new sketch can go, nearest first, those behind others too: what the list under a held press offers. */
fun placesUnder(aim: Aim, pixel: Offset, datums: Datums, reaches: (FaceKey) -> Boolean): List<SketchPlace> {
    val faces = aim.picking.hitsAlong(rayAt(aim, pixel)).filter { (key, _) -> reaches(key) && sketchable(key) }
        .map { (key, depth) -> SketchPlace.OnFace(key) to depth }
    return (planesAt(aim, pixel, datums) + faces).sortedBy { it.second }.map { it.first }
}

/** The planes through the origin, where their small squares are drawn, and the construction planes of [datums] under [pixel], each with its depth. */
private fun planesAt(aim: Aim, pixel: Offset, datums: Datums): List<Pair<SketchPlace, Double>> {
    val size = placingSize(aim.camera)
    val through = originPlanesAt(rayAt(aim, pixel)) { plane, point -> plane.inSquare(point, size) }
        .map { (plane, _, depth) -> SketchPlace.OnPlane(plane) to depth }
    val planes = datums.shown.filterValues { it is DatumGeometry.Plane }
    return through + datumsAt(planes, datums.reach, aim, pixel, 0f).map { SketchPlace.OnDatum(it.feature) to it.depth }
}

/** Whether a sketch can be drawn on [face]: it is flat, and of a volume. */
private fun sketchable(face: FaceKey): Boolean = face.isOn(Plane::class) && toolOf(face.body) == null

private fun rayAt(aim: Aim, pixel: Offset): Ray = aim.camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), aim.size.first, aim.size.second)

/** Each plane through the origin [ray] meets where [drawn] says it is drawn: the point, and how far along the ray. */
internal fun originPlanesAt(ray: Ray, drawn: (OriginPlane, Vec3) -> Boolean): List<Triple<OriginPlane, Vec3, Double>> =
    OriginPlane.entries.mapNotNull { plane ->
        val along = ray.direction dot plane.normal
        if (abs(along) < PARALLEL) return@mapNotNull null
        val distance = -(ray.origin dot plane.normal) / along
        val point = ray.origin + ray.direction * distance
        Triple(plane, point, distance).takeIf { distance >= ray.from && drawn(plane, point) }
    }

/**
 * How far along each of its axes a plane through the origin is drawn while a sketch is placed: as far as [PLACING_SHARE]
 * of the view's height at the origin, so the three stay small, apart and in sight at any zoom and with any model, never
 * filling the view (regression case 493).
 */
fun placingSize(camera: Camera): Double {
    val depth = if (camera.orthographic) camera.distance else maxOf((Vec3.ZERO - camera.eye) dot -camera.facing, NEAREST)
    return 2.0 * tan(camera.fieldOfView / 2) * depth * PLACING_SHARE
}

/** Starts a sketch at [place], open and facing the viewer. */
fun Session.newSketchAt(place: SketchPlace) {
    when (place) {
        is SketchPlace.OnPlane -> newSketch(plane = place.plane.sketchPlane)
        is SketchPlace.OnDatum -> newSketchOnPlane(place.plane)
        // On a face, the sketch keeps a lasting link to it, which finds the face again however the part changes.
        is SketchPlace.OnFace -> newSketch(faceLink = linkTo(BodyId(place.face.body), place.face.name))
    }
}

/** What a place lights in the model while a sketch is being placed: the face, or the construction plane. */
fun SketchPlace?.lit(): Pick? = when (this) {
    is SketchPlace.OnFace -> Pick.OnFace(face)
    is SketchPlace.OnDatum -> Pick.OnDatum(plane)
    is SketchPlace.OnPlane, null -> null
}

/** What a click would do now, for the heads-up while a sketch is being placed, construction planes by [name]. */
fun placingText(aimed: SketchPlace?, name: (FeatureId) -> String): String = when (aimed) {
    null -> Language.spoken.pickAPlaneOrAFlat()
    is SketchPlace.OnPlane -> Language.spoken.sketchOnThePlane(aimed.plane.name)
    is SketchPlace.OnDatum -> Language.spoken.sketchOn(name(aimed.plane))
    is SketchPlace.OnFace -> Language.spoken.sketchOnTheFace()
}

/** The construction geometry the view [shown], where [reach] draws it. */
class Datums(val shown: Map<FeatureId, DatumGeometry>, val reach: DatumReach)

/** The planes through the origin, while a sketch is being placed: each faint, the one aimed at strong. */
@Composable
fun PlacingOverlay(aimed: SketchPlace?, camera: () -> Camera, width: Int, height: Int, half: Double? = null) {
    Canvas(Modifier.fillMaxSize()) {
        val size = placingSize(camera())
        OriginPlane.entries.forEach { plane ->
            val aim = (aimed as? SketchPlace.OnPlane)?.plane == plane
            if (half != null && !aim) return@forEach
            val corners = (half?.let(plane::corners) ?: plane.square(size)).map {
                camera().project(it, width, height)?.pixel ?: return@forEach
            }
            val outline = Path().apply {
                moveTo(corners[0].x.toFloat(), corners[0].y.toFloat())
                corners.drop(1).forEach { lineTo(it.x.toFloat(), it.y.toFloat()) }
                close()
            }
            drawPath(outline, plane.colour.copy(alpha = if (aim) AIMED_FILL else PLANE_FILL))
            drawPath(outline, plane.colour.copy(alpha = if (aim) 1f else PLANE_LINE), style = Stroke(OUTLINE.toPx()))
        }
    }
}

// How strongly the planes are drawn while a sketch is placed, and the one aimed at; and how near parallel to a plane a
// ray must be to miss it.
private const val PLANE_FILL = 0.08f
private const val PLANE_LINE = 0.5f
private const val AIMED_FILL = 0.28f
private const val PARALLEL = 1e-12

// The planes through the origin reach this share of the view's height while a sketch is placed; the origin is taken
// as at least this far ahead of the eye.
private const val PLACING_SHARE = 0.18
private const val NEAREST = 1e-3
private val OUTLINE = 1.5.dp
