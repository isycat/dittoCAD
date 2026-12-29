package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.jetbrains.skia.Image

/**
 * A frame of the window drawn once the model's picture it asks for is made: frames until the picture drawn is the
 * window's own, not the one made before standing in for it, each after the picture asked is made. Read once an edit is
 * evaluated, a single frame drew the picture from before the edit (the assemblies' instance, 2026-11-30).
 */
internal fun UiRun.pictured(what: String): Image {
    while (true) {
        val made = stillness.picturesMade()
        val image = frame(what)
        if (!stillness.standingIn()) return image
        stillness.awaitPicture()
        // The picture asked was made and the frame still stands in: the view asked another since. One made and none
        // asked since is drawn by the next frame.
        if (stillness.picturesMade() == made) return image
    }
}

/** Frames until the window has nothing left to do now: all it was asked done, and drawn; its delays left pending. */
internal fun UiRun.idle(what: String) {
    settles(what, passingTime = false) { false }
}

internal fun UiRun.modelViewBounds() = step("finding the model view") {
    nodes.firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains(MODEL_VIEW)
    }?.boundsInRoot
} ?: fail("$name: no model view")
