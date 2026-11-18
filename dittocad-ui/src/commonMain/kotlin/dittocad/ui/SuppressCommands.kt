package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId

/**
 * Suppress and Unsuppress, on one element picked or on several (report 643), listed
 * under [category]: Suppress where any of them acts on the model, Unsuppress where all of them are suppressed, and both
 * where some are and some are not. One step for all of them, named for how many: "Suppress 4 elements". Never "Apply",
 * which confirms an open tool (docs/terminology.md).
 */
internal fun suppressCommands(category: String): List<Command> = listOf(
    Command(
        Commands.SUPPRESS_FEATURE,
        SUPPRESS,
        category,
        Icons.Outlined.Block,
        forSelection = true,
        available = { it.onPart { session -> session.pickedFeatures().isNotEmpty() } },
        looks = { workspace ->
            workspace.front?.pickedFeatures()?.takeIf { it.isNotEmpty() }
                ?.let {
                    if (it.all(Feature::suppressed)) Look(UNSUPPRESS, Icons.Outlined.CheckCircle) else Look(SUPPRESS, Icons.Outlined.Block)
                }
        },
    ) { workspace ->
        val picked = workspace.session.pickedFeatures()
        workspace.session.setSuppressed(picked.map { it.id }, !picked.all(Feature::suppressed))
    },
    Command(
        Commands.UNSUPPRESS_FEATURES,
        UNSUPPRESS,
        category,
        Icons.Outlined.CheckCircle,
        forSelection = true,
        available = {
            it.onPart { session ->
                session.pickedFeatures().let { picked ->
                    picked.any(Feature::suppressed) &&
                        !picked.all(Feature::suppressed)
                }
            }
        },
    ) { workspace -> workspace.session.setSuppressed(workspace.session.pickedFeatures().map { it.id }, false) },
)

/** The features picked: the one picked, or every feature among several rows picked. */
internal fun Session.pickedFeatures(): List<Feature> = when (val picked = view.selection) {
    is Selection.Feature -> listOfNotNull(part.featureOrNull(picked.id))
    is Selection.Rows -> picked.rows.filterIsInstance<Selection.Feature>().mapNotNull { part.featureOrNull(it.id) }
    else -> emptyList()
}

/** Suppresses [features], or unsuppresses them where not [suppressed], in one step: "Suppress 4 elements". */
internal fun Session.setSuppressed(features: List<FeatureId>, suppressed: Boolean) =
    change(part.copy(features = part.features.map { if (it.id in features) it.copy(suppressed = suppressed) else it }))
