package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Ray
import dittocad.viewport.sightTo
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * Where an image is put: its middle and its own axes where it is drawn, [frame], how [wide] and [high] it is, and what
 * it lies [on]; null for a plane nothing in the document is, as an open sketch's.
 */
class ImagePlace(val frame: Frame, val wide: Double, val high: Double, val on: SketchPlace?) {
    /** Its corners, round in order. */
    val corners: List<Vec3>
        get() = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1)
            .map { (x, y) -> frame.origin + frame.x * (x * wide / 2) + frame.y * (y * high / 2) }
}

/** What of an image goes on in a view: files held over it, and Scale by dimension. */
internal class ImagesInView {
    /** The files held over the document, and what letting them go would do; null while none are. */
    var carried: CarriedFiles? by mutableStateOf(null)

    /** Where the model's view stands in the window, as a place files are let go of at is told. */
    var modelAt: Offset = Offset.Zero

    /** Where a picture let go of at a place in the view, or put there without one, would lie ([imagePlaceAt]), while the view shows. */
    var placesImage: ((Picture, Offset?) -> ImagePlace?)? = null

    /** Scale by dimension, while it is open: the image it scales, and the line drawn on it. */
    var scaling: ImageScaleTool? by mutableStateOf(null)
}

/** This place [by] images further to the right, for one of several put at once. */
internal fun ImagePlace.beside(by: Int) = ImagePlace(Frame(frame.origin + frame.x * (wide * ASIDE * by), frame.x, frame.y), wide, high, on)

/** A plane an image can lie in, [frame], drawn, and what that plane is, [on]. */
internal class ImagePlane(val frame: Frame, val on: SketchPlace?)

/**
 * Where [picture] is put in [plane] with its middle at [middle], seen by [camera] over [size] pixels: turned a quarter
 * turn at a time to read upright, its front to the eye, and as wide as a round number that fills about half the view.
 */
internal fun imagePlaceIn(plane: ImagePlane, middle: Vec3, picture: Picture, camera: Camera, size: Pair<Int, Int>): ImagePlace {
    val normal = plane.frame.z.let { if ((it dot (camera.sightTo(middle).direction)) > 0.0) -it else it }
    val up = listOf(plane.frame.x, plane.frame.y, -plane.frame.x, -plane.frame.y)
        .maxBy { (it dot camera.up) + (it cross normal dot camera.right) }
    val tall = viewHeightAt(camera, middle) * VIEW_SHARE
    val fits = minOf(tall * size.first / size.second, tall * picture.wide / picture.high)
    val wide = roundBelow(fits)
    return ImagePlace(Frame(middle, up cross normal, up), wide, wide * picture.high / picture.wide, plane.on)
}

/** How many millimetres the view [camera] shows is high at [point]. */
private fun viewHeightAt(camera: Camera, point: Vec3): Double {
    val depth = if (camera.orthographic) camera.distance else (camera.eye - point) dot camera.facing
    return 2 * tan(camera.fieldOfView / 2) * depth
}

/** The largest round number no larger than [size]: one of [ROUND], times a power of ten. */
private fun roundBelow(size: Double): Double {
    val power = 10.0.pow(floor(log10(size)))
    return ROUND.last { it * power <= size * (1 + NEAR) } * power
}

/** The principal plane the view [camera] faces most. */
internal fun principalFacing(camera: Camera): ImagePlane = OriginPlane.entries.maxBy { abs(it.normal dot camera.facing) }
    .let { ImagePlane(Frame(Vec3.ZERO, it.across, it.up), SketchPlace.OnPlane(it)) }

/** Where [ray] meets this plane; null where it runs along it or meets it behind the eye. */
internal fun ImagePlane.meets(ray: Ray): Vec3? {
    val along = (ray.direction dot frame.z).takeIf { abs(it) > NEAR } ?: return null
    val far = ((frame.origin - ray.origin) dot frame.z) / along
    return if (far >= ray.from) ray.origin + ray.direction * far else null
}

// An image fills about this share of the view as it is put there, its width one of these numbers times a power of ten.
private const val VIEW_SHARE = 0.5
private val ROUND = listOf(1.0, 1.5, 2.0, 3.0, 4.0, 5.0, 6.0, 8.0)
private const val NEAR = 1e-9

// How far the next of several images put at once stands from the one before, in widths.
private const val ASIDE = 1.1
