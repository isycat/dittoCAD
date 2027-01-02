package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Scene

/** Frames everything shown, keeping how the view projects. */
fun PartView.frameAll() {
    camera = framing(shown).keepingSettingsOf(camera)
}

/**
 * Frames what is picked, or everything shown where nothing is (report 497).
 */
fun PartView.frame() {
    val before = camera
    val plane = sketch.feature?.takeUnless { sketch.threeD }?.let { session.evaluation.sketches[it]?.frame }
    val previous = sketch.framed
    sketch.framed = null
    if (plane != null && previous != null && previous.second == before) {
        camera = previous.first
        return
    }
    if (selection == Selection.Empty || pickedBounds(session, selection) == null) frameAll() else frameSelection()
    if (plane != null) {
        turning = null
        turningRight = null
        camera = camera.turnedTo(plane.z, plane.x)
        sketch.framed = before to camera
    } else if (sketch.feature != null && sketch.threeD) {
        camera = before.copy(target = camera.target, distance = camera.distance)
    }
}

/**
 * This camera, projecting and coming face-on as [settings] does, as the user's view settings set it, in the frame the
 * model is drawn in that [settings] is.
 */
internal fun Camera.keepingSettingsOf(settings: Camera) = copy(
    projection = settings.projection,
    orthoWhenFaceOn = settings.orthoWhenFaceOn,
    faceOnWithin = settings.faceOnWithin,
    turn = settings.turn,
)

/** Frames the selection's faces, edges or vertices, keeping the direction the view looks from; a point, at the same distance. */
fun PartView.frameSelection() {
    val bounds = pickedBounds(session, selection) ?: return
    camera = if (bounds.size.length == 0.0) {
        camera.copy(target = bounds.center)
    } else {
        Camera.framing(bounds, camera.yaw, camera.pitch, camera.projection).copy(turn = camera.turn)
    }
}

/** A camera that frames [scene], or a 100 mm cube about the origin where it is empty. */
internal fun framing(scene: Scene) = Camera.framing(scene.box ?: EMPTY)

private const val EMPTY_HALF = 50.0
private val EMPTY = Aabb(Vec3(-EMPTY_HALF, -EMPTY_HALF, -EMPTY_HALF), Vec3(EMPTY_HALF, EMPTY_HALF, EMPTY_HALF))
