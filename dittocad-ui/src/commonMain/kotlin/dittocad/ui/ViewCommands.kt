package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LightMode

/** The view's settings as commands, to find by Ctrl+Space and to bind keys to, as the view menu offers them. */
object ViewCommands {
    const val BLOOM = "view.bloom"

    val ALL: List<Command> = listOf(
        Command(
            BLOOM,
            BLOOM_TITLE,
            Commands.VIEW,
            Icons.Outlined.LightMode,
            looks = { workspace -> Look(if (workspace.viewing.bloom) "Bloom off" else "Bloom on", Icons.Outlined.LightMode) },
        ) { it.viewing.showBloom(!it.viewing.bloom, it.documents) },
    )
}
