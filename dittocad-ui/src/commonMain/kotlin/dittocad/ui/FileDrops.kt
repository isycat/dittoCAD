package dittocad.ui

import androidx.compose.ui.Modifier

/** Takes files dropped on what it modifies, from the system's file manager: [onFiles] gets their paths, in order. */
internal expect fun Modifier.fileDrops(onFiles: (List<String>) -> Unit): Modifier
