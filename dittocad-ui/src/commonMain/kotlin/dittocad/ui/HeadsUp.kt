package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Joint
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PlaneCutFeature

/** Marks the heads-up readout. */
const val HEADS_UP = "heads-up"

/**
 * What an interaction under way has to say, large, at one fixed heads-up place at the top of the viewport, gone when
 * it ends (docs/interface-design.md, Principles): how far a held handle has moved its face, signed, with how it snaps
 * while a key changes that; or, while a handle waits for a target, the size the pointer would give it; or, after a
 * snap, whether to link what it moved to what it was snapped to. Why an edit was refused is a failure's to say.
 */
@Composable
fun HeadsUp(session: Session, modifier: Modifier) {
    val view = session.view
    val dragging = view.dragging
    val reaching = view.reaching
    when {
        view.sketch.typed != null -> Readout(checkNotNull(view.sketch.typed), null, modifier)
        view.sketch.placing -> Readout(placingText(view.sketch.aimed, session::nameOf), null, modifier)
        view.sketch.arming != null -> Readout(checkNotNull(view.sketch.arming).title, null, modifier)
        view.pickingCurves != null -> Readout(PICK_PATH, null, modifier)
        view.pickingFace != null -> {
            val text = when (session.part.featureOrNull(view.pickingFace)?.definition) {
                is MirrorFeature -> MIRROR_IN_FACE
                is PlaneCutFeature -> CUT_WITH_FACE
                is CodeFeature -> "A flat face for '${view.pickingInput}'"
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
        session.linkOffer != null -> LinkQuestion(session, modifier)
        view.jointOffer != null -> JointQuestion(session, checkNotNull(view.jointOffer), modifier)
    }
}

/** Marks the question a part let go near a matching face asks, and each of its answers by its label. */
const val JOINT_QUESTION = "joint-question"

/** "Make a mate joint?" after a part is let go near a matching face, with its answers in a row beneath. */
@Composable
private fun JointQuestion(session: Session, joint: Joint, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.testTag(JOINT_QUESTION), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "Make a ${joint.holds.word} joint?",
            style = MaterialTheme.typography.headlineMedium.copy(shadow = halo(colors.background)),
            color = colors.primary,
        )
        Row {
            TextButton(onClick = { session.acceptJointOffer() }, modifier = Modifier.testTag(MAKE_JOINT)) { Text(MAKE_JOINT) }
            TextButton(onClick = { session.view.jointOffer = null }, modifier = Modifier.testTag(NOT_NOW)) { Text(NOT_NOW) }
        }
    }
}

const val MAKE_JOINT = "Make joint"
const val NOT_NOW = "Not now"

/** Marks the question a snap asks, and each of its answers by its label. */
const val LINK_QUESTION = "link-question"

/** "Create link?" after a snap, with its answers in a row beneath, as large as any heads-up readout. */
@Composable
private fun LinkQuestion(session: Session, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.testTag(LINK_QUESTION), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(CREATE_LINK, style = MaterialTheme.typography.headlineMedium.copy(shadow = halo(colors.background)), color = colors.primary)
        Row {
            LinkAnswer.entries.forEach { answer ->
                TextButton(onClick = { session.answerLink(answer) }, modifier = Modifier.testTag(answer.label)) { Text(answer.label) }
            }
        }
    }
}

private const val CREATE_LINK = "Create link?"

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
