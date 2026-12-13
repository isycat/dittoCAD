package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Speed

/** The view's settings as commands, to find by Ctrl+Space and to bind keys to, as the view menu offers them. */
object ViewCommands {
    const val BLOOM = "view.bloom"
    const val BLACK_LEVEL = "view.black-level"
    const val FPS = "view.fps"

    val ALL: List<Command> get() = listOf(
        Command(
            BLOOM,
            BLOOM_TITLE,
            Commands.VIEW,
            Icons.Outlined.LightMode,
            looks = { workspace ->
                Look(if (workspace.viewing.bloom) Language.spoken.bloomOff() else Language.spoken.bloomOn(), Icons.Outlined.LightMode)
            },
        ) { it.viewing.showBloom(!it.viewing.bloom, it.documents) },
        Command(
            FPS,
            FPS_TITLE,
            Commands.VIEW,
            Icons.Outlined.Speed,
            looks = { workspace ->
                Look(if (workspace.viewing.fps) Language.spoken.hideFps() else Language.spoken.showFps(), Icons.Outlined.Speed)
            },
        ) { it.viewing.fps = !it.viewing.fps },
        // A level is set where it is shown: the command opens Settings on it.
        Command(BLACK_LEVEL, BLACK_LEVEL_TITLE, Commands.VIEW, Icons.Outlined.Contrast) { it.openSettings(BLACK_LEVEL_TITLE) },
    )
}
