package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dittocad.model.document.FeatureDefinition

/** Marks the heads-up readout. */
const val HEADS_UP = "heads-up"

/**
 * What an interaction under way has to say, large, at one fixed heads-up place at the top of the viewport, gone when
 * it ends (docs/interface-design.md, Principles): how far a held handle has moved its face, signed, with how it snaps
 * while a key changes that; or, while a handle waits for a target, the size the pointer would give it.
 */
@Composable
fun HeadsUp(session: Session, modifier: Modifier) {
    val view = session.view
    val dragging = view.dragging
    val reaching = view.reaching
    when {
        view.sketch.typed != null -> Readout(checkNotNull(view.sketch.typed), null, modifier)
        view.sketch.placing -> Readout(placingText(view.sketch.aimed, session::nameOf), null, modifier)
        view.pickingCurves != null -> Readout(PICK_PATH, null, modifier)
        view.pickingFace != null -> {
            val text = when (session.part.features.firstOrNull { it.id == view.pickingFace }?.definition) {
                is FeatureDefinition.Mirror -> MIRROR_IN_FACE
                is FeatureDefinition.PlaneCut -> CUT_WITH_FACE
                else -> UP_TO_FACE
            }
            Readout(text, null, modifier)
        }
        dragging != null -> Readout(
            dragging.all.joinToString("  ") { signed(it.change) },
            when (dragging.snap) {
                Snap.ZOOM -> null
                Snap.LARGE -> "large steps"
                Snap.NONE -> "no snapping"
            },
            modifier,
        )
        reaching != null -> reaching.toward?.takeIf { it.reachable }?.let { reach ->
            // The origin's three arrows together say where all three coordinates would go.
            val text = if (reaching.together.size > 1) {
                reaching.together.joinToString("  ") { Units.onModel.length(it.lengthReaching(reach.point)) }
            } else {
                sizeText(reaching.handle, reach.length)
            }
            Readout(text, null, modifier)
        }
    }
}

// What an extrusion waiting for a face to run up to shows, and a mirror waiting for one to reflect in.
private const val UP_TO_FACE = "Up to a flat face"
private const val PICK_PATH = "Along the curves picked"
private const val MIRROR_IN_FACE = "Mirror in a flat face"
private const val CUT_WITH_FACE = "Cut with a flat face"

/** A change written with its sign and unit, as +12 mm or −3 mm; no change as 0 mm. */
fun signed(change: Double): String {
    val size = Units.shown.length(kotlin.math.abs(change))
    return when {
        size == Units.shown.length(0.0) -> size
        change > 0 -> "+$size"
        else -> "\u2212$size"
    }
}

/** A size as a handle shows it: a radius with its R, any other length as it is. */
fun sizeText(handle: Handle, length: Double): String =
    handle.says?.invoke(length) ?: ((if (handle.axis != null) "R " else "") + Units.onModel.length(length))

@Composable
private fun Readout(value: String, note: String?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shadow = halo(colors.background)
    Column(modifier.testTag(HEADS_UP), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineMedium.copy(shadow = shadow), color = colors.primary)
        note?.let { Text(it, style = MaterialTheme.typography.labelMedium.copy(shadow = shadow), color = colors.onSurfaceVariant) }
    }
}
