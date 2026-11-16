package dittocad.ui

import androidx.compose.runtime.Composable
import dittocad.model.document.FeatureId

/**
 * Where the volumes [maker] made stand, under its own numbers in the inspector, where it places them anywhere but where
 * those put them: how far they are carried, the line they are rotated about and by how much, how many times they are
 * grown and the pivot, each typed as any value is, and the move tool to edit them with its handle.
 */
@Composable
internal fun PlacementFields(session: Session, maker: FeatureId) {
    val placement = session.part.featureOrNull(maker)?.placement ?: return
    Heading(PLACEMENT)
    MoveEditor(session, maker, placement)
}

/**
 * While the move tool is open, volumes picked are what it moves, in place of those it moved (docs/ux-standards.md §8):
 * picking nothing, or only what it cannot move, leaves them as they are, the tool still open with its panel. A pick
 * the tool waits for, a place or a line, is no such pick; nor is any while it only sets an origin, which moves the
 * element picked as it opened.
 */
internal fun Session.retargetTool() {
    val open = view.tool?.takeIf { !it.waiting && view.reaching == null } ?: return
    if (open.placing == null) return
    val picked = movableBodies().takeIf { it.isNotEmpty() && it != open.bodies } ?: return
    open.bodies = picked
    open.placing = placementOf(picked)
}

/** The heading over a volume's placement in the inspector. */
const val PLACEMENT = "Placement"
