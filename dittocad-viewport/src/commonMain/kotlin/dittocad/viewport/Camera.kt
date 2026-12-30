package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A ray in model space, from a pixel into the scene: the line through [origin] along unit [direction], from [from]
 * along it on. A parallel view's rays run from minus infinity: all along the line is in front of the viewer.
 */
data class Ray(val origin: Vec3, val direction: Vec3, val from: Double = 0.0)

/** The ray the view sees [point] along ([sightOf]), with nothing else made, as each frame asks it of many points. */
fun Camera.sightTo(point: Vec3): Ray = if (orthographic) {
    Ray(point, forward, Double.NEGATIVE_INFINITY)
} else {
    val away = awayOf(point)
    Ray(eye, Vec3((point.x - eye.x) / away, (point.y - eye.y) / away, (point.z - eye.z) / away))
}

/** How far along the ray the view sees [point] along it lies ([sightOf]): none in an orthographic view. */
fun Camera.awayOf(point: Vec3): Double = if (orthographic) {
    0.0
} else {
    val x = point.x - eye.x
    val y = point.y - eye.y
    val z = point.z - eye.z
    sqrt(x * x + y * y + z * z)
}

/** How far along the view from the eye [point] lies. */
fun Camera.depthOf(point: Vec3): Double = (point - eye) dot forward

/**
 * The same view, the eye where it is and looking the same way, its target [point]'s foot on the line of sight: so the
 * target is what the view looks at, never a point left behind by how the view came where it is. A parallel view, whose
 * distance is its size on the screen, and a point behind the eye leave it as it is.
 */
fun Camera.lookingAt(point: Vec3): Camera {
    val depth = depthOf(point)
    if (orthographic || depth <= Camera.NEAR) return this
    return copy(target = eye + forward * depth, distance = depth)
}

/** How a view projects the model onto the screen. */
enum class Projection {
    /** Parallel: sizes do not shrink with distance, and parallel edges stay parallel. */
    ORTHOGRAPHIC,
    PERSPECTIVE,

    /** In perspective, but orthographic while the view looks straight along an axis, as a view cube's face turns it. */
    PERSPECTIVE_WITH_ORTHO_FACES,
}

/**
 * A camera orbiting [target] at [distance], turned by [yaw] about Z and tilted by [pitch] above the XY plane; Z is up,
 * as in the model, unless the model is drawn in a frame of its own: then [turn] takes the world's directions into it,
 * and the camera turns about the world's vertical as it lies there (regression case 655: the view stays where it is in the
 * world as a part tilted in an assembly opens). [fieldOfView] is vertical, in radians; a parallel view shows what a perspective one would at the
 * target, so a change of [projection] keeps the target's size on the screen.
 */
data class Camera(
    val target: Vec3,
    val distance: Double,
    val yaw: Double,
    val pitch: Double,
    val fieldOfView: Double = DEFAULT_FIELD_OF_VIEW,
    val projection: Projection = Projection.PERSPECTIVE_WITH_ORTHO_FACES,
    /** Whether it was turned to look straight at a face, as a view cube's face turns it, and has not been orbited since. */
    val turnedToFace: Boolean = false,
    /** Whether, with ortho faces, coming face-on any other way, as by orbiting, makes the view parallel too. */
    val orthoWhenFaceOn: Boolean = false,
    /** How far off looking straight along an axis, in radians, orbiting locks the view to it, where [orthoWhenFaceOn]. */
    val faceOnWithin: Double = 0.0,
    /** The turn taking the world's directions into the frame the model is drawn in: none where it is drawn in the world's. */
    val turn: Transform = Transform.IDENTITY,
    /** How far off the grid's spacing is sized for: set on zoom and fit, kept on turn, pan, look and lock. */
    val gridDistance: Double = distance,
) {
    // The directions below are worked out once, as the camera is made, not at each asking: a frame asks them hundreds of
    // times, each a new vector (motor encoder, a face picked: about 15 KB a frame, BenchFrameProbe 2026-11-17).

    /** The direction from the target to the eye. */
    val facing: Vec3 = turned(turn, Vec3(cos(pitch) * cos(yaw), cos(pitch) * sin(yaw), sin(pitch)))

    /** Whether the view is parallel now: always where orthographic, and with ortho faces while it looks along an axis. */
    val orthographic: Boolean get() = when (projection) {
        Projection.ORTHOGRAPHIC -> true
        Projection.PERSPECTIVE -> false
        Projection.PERSPECTIVE_WITH_ORTHO_FACES -> (turnedToFace || orthoWhenFaceOn) &&
            facing.let { maxOf(abs(it.x), abs(it.y), abs(it.z)) >= 1 - SQUARE }
    }

    /** How far, in radians, the view looks off the axis nearest the way it looks. */
    val offAxis: Double get() = acos(facing.let { maxOf(abs(it.x), abs(it.y), abs(it.z)) }.coerceIn(-1.0, 1.0))

    val eye: Vec3 = target + facing * distance

    internal val forward: Vec3 = -facing

    // From the yaw alone, so a view straight down or straight up keeps its bearings.

    /** The screen's right and up, as directions in the model. */
    val right: Vec3 = turned(turn, Vec3(-sin(yaw), cos(yaw), 0.0))
    val up: Vec3 = right cross forward

    /**
     * The pixel a point projects to in a [width] by [height] image, with its depth along the view from the eye, or null
     * behind the eye; nothing is behind a parallel view.
     */
    fun project(p: Vec3, width: Int, height: Int): Projected? {
        // The projector of the size asked, kept for the next point asked of it: a frame projects hundreds of points, the
        // view cube's and the sizes', and made one for each, eye and axes worked out again each time.
        val kept = projector?.takeIf { it.width == width && it.height == height } ?: Projector(this, width, height).also { projector = it }
        return kept.project(p)
    }

    // The projector made last; a camera never changes, so it holds for as long as the size asked is its own.
    private var projector: Projector? = null

    /** The ray through the centre of pixel ([x], [y]): from the eye, or for a parallel view along the view's line there. */
    fun ray(x: Double, y: Double, width: Int, height: Int): Ray {
        val scale = 2.0 * tan(fieldOfView / 2) / height
        val across = right * ((x - width / 2.0) * scale) - up * ((y - height / 2.0) * scale)
        return if (orthographic) {
            Ray(eye + across * distance, forward, Double.NEGATIVE_INFINITY)
        } else {
            Ray(eye, (forward + across).normalized())
        }
    }

    /** The ray the view sees [point] along, and how far along it [point] is. */
    fun sightOf(point: Vec3): Pair<Ray, Double> = sightTo(point) to awayOf(point)

    /** [direction] as the view shows it: how far right and how far up on the screen, for a model-space direction. */
    fun onScreen(direction: Vec3): Vec2 = Vec2(direction dot right, direction dot up)

    fun orbited(dYaw: Double, dPitch: Double) =
        copy(yaw = yaw + dYaw, pitch = (pitch + dPitch).coerceIn(-MAX_PITCH, MAX_PITCH), turnedToFace = false)

    /** Turned as [orbited] turns it, about [pivot], which stays where it is on the screen. */
    fun orbitedAbout(pivot: Vec3, dYaw: Double, dPitch: Double): Camera {
        val turned = orbited(dYaw, dPitch)
        val offset = pivot - eye
        val eye = pivot - turned.right * (offset dot right) - turned.up * (offset dot up) - turned.forward * (offset dot forward)
        return turned.copy(target = eye + turned.forward * distance)
    }

    /**
     * Moved across the view as a drag of [dx], [dy] pixels in a view [height] pixels tall moves what lies [depth] along
     * the view from the eye ([depthOf]): what was grabbed stays under the pointer. A parallel view moves as its size says.
     */
    fun panned(dx: Double, dy: Double, height: Int, depth: Double = distance): Camera {
        val perPixel = 2.0 * tan(fieldOfView / 2) * (if (orthographic) distance else depth) / height
        return copy(target = target - right * (dx * perPixel) + up * (dy * perPixel))
    }

    /**
     * [factor] times as far from [under], what is under pixel ([x], [y]), which stays there, as a wheel zooms towards
     * the pointer; with nothing under it, towards the plane through the target there.
     */
    fun zoomed(factor: Double, x: Double, y: Double, width: Int, height: Int, under: Vec3? = null): Camera {
        val point = under ?: ray(x, y, width, height).let { ray -> ray.origin + ray.direction * (distance / (ray.direction dot forward)) }
        return copy(
            target = point + (target - point) * factor,
            distance = distance * factor,
            gridDistance = gridDistance * factor,
        )
    }

    /**
     * Looking at the target from [direction], as a view cube's face, edge or corner turns the view. Straight down and
     * straight up keep the way the view is turned about the vertical, to the nearest quarter turn, so the side at the
     * bottom of the screen is the one nearest it before; or, given [right], turn it so that way is to the right.
     */
    fun turnedTo(direction: Vec3, right: Vec3? = null): Camera {
        // Given in the frame the model is drawn in; the camera turns about the world's vertical.
        val back = turn.takeIf { it != Transform.IDENTITY }?.inverse()
        val shown = direction.normalized()
        val unit = back?.direction(shown) ?: shown
        val across = right?.let { back?.direction(it) ?: it }
        val vertical = abs(unit.x) < POLE && abs(unit.y) < POLE
        // A face's direction runs along one axis alone; an edge's or a corner's does not.
        val face = listOf(shown.x, shown.y, shown.z).count { abs(it) > POLE } == 1
        return copy(
            // Straight up or down, the view turns about the vertical to put [right] to the right where it is given.
            yaw = when {
                !vertical -> atan2(unit.y, unit.x)
                across != null && abs(across.x) + abs(across.y) > POLE -> atan2(-across.x, across.y)
                else -> quarterNearest(yaw)
            },
            pitch = asin(unit.z.coerceIn(-1.0, 1.0)),
            turnedToFace = face,
        )
    }

    /**
     * Turned to look from the way [facing] of the world's, with [right] of the world's to the right on the screen: all of
     * a turn a camera that never rolls takes. Within rounding of a quarter, it is that quarter exactly.
     */
    fun turnedAs(facing: Vec3, right: Vec3): Camera {
        fun exact(angle: Double) = quarterNearest(angle).takeIf { abs(it - angle) < POLE } ?: angle
        val turned = copy(
            yaw = exact(atan2(-right.x, right.y)),
            pitch = exact(atan2(facing.z, sqrt(facing.x * facing.x + facing.y * facing.y))),
        )
        return turned.copy(turnedToFace = turned.facing.let { maxOf(abs(it.x), abs(it.y), abs(it.z)) >= 1 - SQUARE })
    }

    companion object {
        const val DEFAULT_FIELD_OF_VIEW = 0.7
        internal const val NEAR = 1e-3
        const val MAX_PITCH = PI / 2
        const val QUARTER_TURN = PI / 2

        /** The quarter turn nearest [angle], in radians. */
        fun quarterNearest(angle: Double): Double = round(angle / QUARTER_TURN) * QUARTER_TURN

        // How close to Z a direction is taken as straight up or down; far below any direction a view cube offers.
        private const val POLE = 1e-9

        // How near an axis a view must look to look straight along it: a view cube's face turns it to well within this.
        private const val SQUARE = 1e-9

        /** A camera that frames [bounds] from the front-right, above, projecting as [projection]. */
        fun framing(
            bounds: Aabb,
            yaw: Double = FRAMING_YAW,
            pitch: Double = FRAMING_PITCH,
            projection: Projection = Projection.PERSPECTIVE_WITH_ORTHO_FACES,
        ): Camera {
            val radius = bounds.size.length / 2
            return Camera(bounds.center, radius / sin(DEFAULT_FIELD_OF_VIEW / 2) * FRAMING_MARGIN, yaw, pitch, projection = projection)
        }

        private const val FRAMING_MARGIN = 1.15
        private const val FRAMING_YAW = -0.9
        private const val FRAMING_PITCH = 0.55
    }
}

data class Projected(val pixel: Vec2, val depth: Double)

/**
 * As it is, or locked to look straight along the axis nearest the way it looks, turned about [pivot]: where, with ortho
 * faces, coming face-on by orbiting makes the view parallel and it looks no further than [Camera.faceOnWithin] off that
 * axis. The pivot stays where it is on the screen and as large as it was.
 */
fun Camera.lockedAbout(pivot: Vec3): Camera {
    val locks = projection == Projection.PERSPECTIVE_WITH_ORTHO_FACES && orthoWhenFaceOn && offAxis <= faceOnWithin
    if (!locks) return this
    val square = turnedTo(nearestAxis(facing))
    // The shorter way round to the axis's bearing.
    val yawBy = (square.yaw - yaw).let { it - FULL_TURN * round(it / FULL_TURN) }
    val locked = orbitedAbout(pivot, yawBy, square.pitch - pitch)
    // A parallel view shows everything at the size the view in perspective shows what lies as far off as its target.
    // The target may lie far before or behind what is turned about, as after zooming towards the pointer, and the model
    // would jump to another size as the view locks (regression case 393). From the same eye, looking the same way, the
    // target is taken as far off as the pivot: in perspective nothing changes, and locked the pivot keeps its size.
    val depth = (pivot - locked.eye) dot locked.forward
    return if (depth > 0.0) locked.copy(target = locked.eye + locked.forward * depth, distance = depth) else locked
}

private const val FULL_TURN = 2 * PI

/** The axis, either way along it, nearest [direction]. */
private fun nearestAxis(direction: Vec3): Vec3 {
    val (x, y, z) = Triple(abs(direction.x), abs(direction.y), abs(direction.z))
    return when {
        z >= x && z >= y -> Vec3(0.0, 0.0, sign(direction.z))
        x >= y -> Vec3(sign(direction.x), 0.0, 0.0)
        else -> Vec3(0.0, sign(direction.y), 0.0)
    }
}

/** [direction], one of the world's, in the frame [turn] takes the world's directions into. */
internal fun turned(turn: Transform, direction: Vec3): Vec3 = if (turn == Transform.IDENTITY) direction else turn.direction(direction)

/**
 * This camera, kept in the world's frame, as the model drawn from [frame] (taking the drawn frame into the world's) is
 * seen: its target carried into that frame, and its directions with it. Its yaw and pitch stay the world's.
 */
fun Camera.drawnFrom(frame: Transform): Camera = if (frame == Transform.IDENTITY) {
    this
} else {
    frame.inverse().let { back -> copy(target = back.point(target), turn = back.copy(translation = Vec3.ZERO)) }
}

/**
 * This camera as it sees what stands where [seen] carries it from to be drawn: what it shows of a point drawn at
 * `seen.point(p)`, the camera returned shows of `p` itself, on the same pixel at the same depth.
 */
fun Camera.seeing(seen: Transform): Camera = if (seen == Transform.IDENTITY) {
    this
} else {
    seen.inverse().let { back -> copy(target = back.point(target), turn = back.copy(translation = Vec3.ZERO) after turn) }
}

/** [direction], one of the world's, in the frame the model is drawn in, as [Camera.turnedTo] takes it. */
fun Camera.fromWorld(direction: Vec3): Vec3 = turned(turn, direction)
