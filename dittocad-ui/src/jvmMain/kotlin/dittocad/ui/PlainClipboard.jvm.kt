package dittocad.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import java.awt.datatransfer.StringSelection

// The desktop's clip entry wraps an AWT transferable, its constructor marked experimental.
@OptIn(ExperimentalComposeUiApi::class)
actual suspend fun Clipboard.putPlainText(text: String) {
    runCatching { setClipEntry(ClipEntry(StringSelection(text))) }
}
