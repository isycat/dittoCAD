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
 * Frames what is picked, or everything shown where nothing is (report 497: "f shortcut should work on selection, only
 * everything when no selection").
 */
fun PartView.frame() {
    if (selection == Selection.Empty || pickedPoints(session, selection).isEmpty()) frameAll() else frameSelection()
}

/** This camera, projecting and coming face-on as [settings] does, as the user's view settings set it. */
internal fun Camera.keepingSettingsOf(settings: Camera) =
    copy(projection = settings.projection, orthoWhenFaceOn = settings.orthoWhenFaceOn, faceOnWithin = settings.faceOnWithin)

/** Frames the selection's faces, edges or vertices, keeping the direction the view looks from; a point, at the same distance. */
fun PartView.frameSelection() {
    val points = pickedPoints(session, selection).ifEmpty { return }
    val bounds = points.map { Aabb(it, it) }.reduce(Aabb::union)
    camera = if (bounds.size.length == 0.0) {
        camera.copy(target = bounds.center)
    } else {
        Camera.framing(bounds, camera.yaw, camera.pitch, camera.projection)
    }
}

/** A camera that frames [scene], or a 100 mm cube about the origin where it is empty. */
internal fun framing(scene: Scene) = Camera.framing(scene.bodies.map { it.body.bounds }.reduceOrNull(Aabb::union) ?: EMPTY)

private const val EMPTY_HALF = 50.0
private val EMPTY = Aabb(Vec3(-EMPTY_HALF, -EMPTY_HALF, -EMPTY_HALF), Vec3(EMPTY_HALF, EMPTY_HALF, EMPTY_HALF))
