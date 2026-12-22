package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.model.document.CodeFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.PatternWay
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.evaluation.Names

/** Marks the heads-up readout. */
const val HEADS_UP = "heads-up"

/**
 * What an interaction under way has to say, large, at one fixed heads-up place at the top of the viewport, gone when
 * it ends (docs/interface-design.md, Principles): how far a held handle has moved its face, signed, with how it snaps
 * while a key changes that; or, while a handle waits for a target, the size the pointer would give it; or, after a
 * snap, whether to link what it moved to what it was snapped to. Why an edit was refused is a failure's to say.
 */
@Composable
fun HeadsUp(session: Session, modifier: Modifier, told: (Notice) -> Unit = {}) {
    val view = session.view
    val dragging = view.dragging
    val reaching = view.reaching
    when {
        view.sketch.typed != null -> Readout(checkNotNull(view.sketch.typed), null, modifier)
        view.sketch.placing -> Readout(placingText(view.sketch.aimed, session::nameOf), null, modifier)
        view.sketch.arming != null -> Readout(checkNotNull(view.sketch.arming).title, null, modifier)
        view.pickingCurves != null -> Readout(PICK_PATH, null, modifier)
        // A pattern or a mirror of parts waits for its line or plane as one of a part's features does.
        view.pickingForParts != null -> {
            val mirror = session.document.patterns.firstOrNull { it.name == view.pickingForParts }?.way is PatternWay.Mirror
            Readout(if (mirror) MIRROR_IN_FACE else ROUND_TO_REPEAT_ROUND, null, modifier)
        }
        view.pickingFace != null -> {
            val text =
                view.replacingFace?.let { gone ->
                    Language.spoken.theFaceToReadInPlace(Names.ofFace(session.part, gone.value, session.evaluation))
                }
                    ?: view.replacingLink?.let { gone ->
                        Language.spoken.theFaceToFollowInPlace(Names.ofFace(session.part, gone.made, session.evaluation))
                    }
                    ?: view.pickingAxisOf?.let { PICK_AXIS_LINE }
                    ?: when (session.part.featureOrNull(view.pickingFace)?.definition) {
                        is MirrorFeature -> MIRROR_IN_FACE
                        is PlaneCutFeature -> CUT_WITH_FACE
                        is DraftFeature -> DRAFT_ABOUT_FACE
                        is CodeFeature -> Language.spoken.aFlatFaceFor(view.pickingInput.toString())
                        is PatternFeature -> ROUND_TO_REPEAT_ROUND
                        is RevolveFeature -> ROUND_TO_TURN_ABOUT
                        else -> UP_TO_FACE
                    }
            Readout(text, null, modifier)
        }
        // A locked parameter's handle held: its size stays, and the place says so with the lock.
        dragging?.handle?.locked != null -> Readout(
            "${dragging.handle.locked} = ${sizeText(dragging.handle, dragging.length)}",
            Language.spoken.lockedLetGoToUnlockIt(),
            modifier,
            locked = true,
        )
        dragging != null -> Readout(
            dragging.all.joinToString("  ") { signed(it.change) },
            when (dragging.snap) {
                Snap.ZOOM -> null
                Snap.LARGE -> Language.spoken.largeSteps()
                Snap.NONE -> Language.spoken.noSnapping()
            },
            modifier,
        )
        view.partDragSays != null -> checkNotNull(view.partDragSays).let { (said, note) -> Readout(said, note, modifier) }
        reaching?.handle?.ring == true -> Readout(PICK_TURN_LINE, null, modifier)
        view.cut?.let { it.cutter == null } == true -> Readout(PICK_CUTTER, null, modifier)
        view.construct?.let { it.made == null } == true -> Readout(checkNotNull(view.construct).needs, null, modifier)
        view.waiting != null -> Readout(checkNotNull(view.waiting).needs, null, modifier)
        view.tool?.waitingFor == Waiting.ORIGIN -> Readout(PICK_ORIGIN, null, modifier)
        view.tool?.waitingFor == Waiting.AXIS -> Readout(PICK_AXIS_LINE, null, modifier)
        view.tool?.waitingFor == Waiting.PIVOT -> Readout(PICK_PIVOT_POINT, null, modifier)
        view.tool?.pointing == true -> Readout(if (view.tool?.from == null) PICK_FROM else PICK_TO, null, modifier)
        // Linked again, what waits is named, wherever the pointer is.
        reaching?.again != null -> Readout(session.linkAgainPrompt(checkNotNull(reaching.again)), null, modifier)
        reaching != null -> reaching.toward?.takeIf { it.reachable }?.let { reach ->
            // The origin's three arrows together say where all three coordinates would go.
            val text = if (reaching.together.size > 1) {
                reaching.together.joinToString("  ") { Units.onModel.length(it.lengthReaching(reach.point)) }
            } else {
                sizeText(reaching.handle, reach.length)
            }
            Readout(text, null, modifier)
        }
        else -> session.question(told)?.let { HeadsUpQuestion(it, modifier) }
            ?: view.announced?.let { Pulse(view, it, modifier) }
            ?: session.groupShown?.let { GroupName(session, it, modifier) }
    }
}

/** What a ring of the move tool clicked waits for, with its angle open to type. */
val PICK_TURN_LINE: String get() = Language.spoken.pickAnEdgeARoundFace()

/** What the rotate tool says while it waits for the line to rotate about. */
val PICK_AXIS_LINE: String get() = Language.spoken.clickAnEdgeARoundFace()

/** What point to point waits for: the point to move, then where it goes. */
val PICK_FROM: String get() = Language.spoken.pickThePointToMove()
val PICK_TO: String get() = Language.spoken.pickWhereItGoes()

/** What Set origin waits for: where the origin goes, nothing moved. */
val PICK_ORIGIN: String get() = Language.spoken.clickWhereItsOriginGoesNothing()
val PICK_PIVOT_POINT: String get() = Language.spoken.clickThePointToRotateAbout()

// What an extrusion waiting for a face to run up to shows, and a mirror waiting for one to reflect in.
private val UP_TO_FACE: String get() = Language.spoken.upToAFlatFace()
private val PICK_PATH: String get() = Language.spoken.alongTheCurvesPicked()
private val MIRROR_IN_FACE: String get() = Language.spoken.clickAFlatFaceOrA()
private val CUT_WITH_FACE: String get() = Language.spoken.cutWithAFlatFace()
private val DRAFT_ABOUT_FACE: String get() = Language.spoken.clickAFlatFaceOrA2()
private val ROUND_TO_REPEAT_ROUND: String get() = Language.spoken.clickARoundFaceToRepeat()
private val ROUND_TO_TURN_ABOUT: String get() = Language.spoken.aRoundFaceToRotateAbout()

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
private fun Readout(value: String, note: String?, modifier: Modifier, locked: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val shadow = halo(colors.background)
    Column(modifier.testTag(HEADS_UP), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (locked) {
                Icon(
                    Icons.Outlined.Lock,
                    null,
                    Modifier.padding(end = 6.dp).size(28.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(value, style = MaterialTheme.typography.headlineMedium.copy(shadow = shadow), color = colors.primary)
        }
        note?.let { Text(it, style = MaterialTheme.typography.labelMedium.copy(shadow = shadow), color = colors.onSurfaceVariant) }
    }
}
