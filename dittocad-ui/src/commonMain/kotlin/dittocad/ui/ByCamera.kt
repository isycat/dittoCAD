package dittocad.ui

import dittocad.viewport.Camera

/**
 * What [compute] makes of a camera, made again only when the camera is another. Asked where the view is drawn, laid out
 * or pointed at, never where it is composed, so turning the view draws again without composing anything.
 */
internal class ByCamera<T>(private val compute: (Camera) -> T) {
    private var last: Pair<Camera, T>? = null

    fun of(camera: Camera): T = last?.takeIf { it.first === camera }?.second ?: compute(camera).also { last = camera to it }
}
