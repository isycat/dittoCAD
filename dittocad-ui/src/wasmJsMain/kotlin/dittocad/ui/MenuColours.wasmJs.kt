package dittocad.ui

import androidx.compose.runtime.Composable

// The browser draws a text field's menu itself, in the page's colours: nothing to give it.
@Composable
internal actual fun PlatformMenus(colours: MenuColours, content: @Composable () -> Unit) = content()
