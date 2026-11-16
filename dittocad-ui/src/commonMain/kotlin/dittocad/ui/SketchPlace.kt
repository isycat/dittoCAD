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
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.linkTo
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import kotlin.math.abs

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
 * Where a click at [pixel] would put a new sketch: the face of the part the pointer is over, among those [reaches]
 * allows, where it is flat, or a construction plane of [datums] in front of it, as picking chooses between them; away
 * from both, the nearest plane through the origin the pointer is over, within [half] of the origin. The origin planes
 * are drawn see-through over the part, so the face one sees wins over one in front of it. Null over a curved face, and
 * over nothing.
 */
fun placeAt(aim: Aim, pixel: Offset, half: Double, datums: Datums, reaches: (FaceKey) -> Boolean): SketchPlace? {
    val (width, height) = aim.size
    val ray = aim.camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), width, height)
    val face = aim.picking.hitAt(ray)?.takeIf { (key, _) -> reaches(key) }
    val planes = datums.shown.filterValues { it is DatumGeometry.Plane }
    val datum = datumAt(planes, datums.reach, aim, pixel, 0f)?.takeIf { hit -> face == null || hit.depth < face.second }
    val plane = OriginPlane.entries.mapNotNull { plane ->
        val along = ray.direction dot plane.normal
        if (abs(along) < PARALLEL) return@mapNotNull null
        val distance = -(ray.origin dot plane.normal) / along
        val point = ray.origin + ray.direction * distance
        (plane to distance).takeIf { distance >= ray.from && plane.holds(point, half) }
    }.minByOrNull { it.second }
    return when {
        datum != null -> SketchPlace.OnDatum(datum.feature)
        face != null -> face.first.takeIf { it.face.surface is Plane && toolOf(it.body) == null }?.let { SketchPlace.OnFace(it) }
        else -> plane?.let { SketchPlace.OnPlane(it.first) }
    }
}

/** Starts a sketch at [place], open and facing the viewer. */
fun Session.newSketchAt(place: SketchPlace) {
    when (place) {
        is SketchPlace.OnPlane -> newSketch(plane = place.plane.sketchPlane)
        is SketchPlace.OnDatum -> newSketch(on = place.plane)
        // On a face, the sketch keeps a lasting link to it, which finds the face again however the part changes.
        is SketchPlace.OnFace -> newSketch(faceLink = linkTo(BodyId(place.face.body), place.face.face.name))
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
    null -> "Pick a plane or a flat face"
    is SketchPlace.OnPlane -> "Sketch on the ${aimed.plane.name} plane"
    is SketchPlace.OnDatum -> "Sketch on ${name(aimed.plane)}"
    is SketchPlace.OnFace -> "Sketch on the face"
}

/** The construction geometry the view [shown], where [reach] draws it. */
class Datums(val shown: Map<FeatureId, DatumGeometry>, val reach: DatumReach)

/** The planes through the origin, while a sketch is being placed: each faint, the one aimed at strong. */
@Composable
fun PlacingOverlay(aimed: SketchPlace?, camera: () -> Camera, width: Int, height: Int, half: Double) {
    Canvas(Modifier.fillMaxSize()) {
        OriginPlane.entries.forEach { plane ->
            val corners = plane.corners(half).map { camera().project(it, width, height)?.pixel ?: return@forEach }
            val outline = Path().apply {
                moveTo(corners[0].x.toFloat(), corners[0].y.toFloat())
                corners.drop(1).forEach { lineTo(it.x.toFloat(), it.y.toFloat()) }
                close()
            }
            val aim = (aimed as? SketchPlace.OnPlane)?.plane == plane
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
private val OUTLINE = 1.5.dp
