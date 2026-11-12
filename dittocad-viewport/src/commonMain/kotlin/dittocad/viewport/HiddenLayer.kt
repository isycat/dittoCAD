package dittocad.viewport

/**
 * [faces] drawn where something else hides them, in [argb]: filled [behind] opaque, with slanted stripes [stripe]
 * opaque over that fill, [gap] pixels apart and [width] pixels wide. Where one of them is what is seen, nothing is drawn.
 */
data class HiddenLayer(val faces: List<FaceKey>, val argb: Int, val behind: Float, val stripe: Float, val gap: Float, val width: Float)
