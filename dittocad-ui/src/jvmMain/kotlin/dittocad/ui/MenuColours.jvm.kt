package dittocad.ui

import androidx.compose.foundation.DefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

// The desktop's context menus, a text field's among them, are drawn by Compose from this representation: given the
// app's menu colours, never its light default.
@Composable
internal actual fun PlatformMenus(colours: MenuColours, content: @Composable () -> Unit) {
    val menu = remember(colours) {
        DefaultContextMenuRepresentation(
            backgroundColor = colours.background,
            textColor = colours.text,
            itemHoverColor = colours.hover,
            disabledTextColor = colours.disabled,
        )
    }
    CompositionLocalProvider(LocalContextMenuRepresentation provides menu, content = content)
}
