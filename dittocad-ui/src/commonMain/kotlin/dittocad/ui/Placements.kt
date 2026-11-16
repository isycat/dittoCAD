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

/** The heading over a volume's placement in the inspector. */
const val PLACEMENT = "Placement"
