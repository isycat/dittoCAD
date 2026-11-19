package dittocad.ui

import androidx.compose.ui.Modifier

/** The browser's page opens no file by its path: nothing dropped is taken. */
internal actual fun Modifier.fileDrops(onFiles: (List<String>) -> Unit): Modifier = this
