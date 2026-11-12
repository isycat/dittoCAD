package dittocad.ui

import androidx.compose.ui.platform.Clipboard
import kotlinx.browser.window

// Compose for the web makes no plain-text clip entry in common code; the browser's own clipboard takes the text, as a
// key press allows it to.
actual suspend fun Clipboard.putPlainText(text: String) {
    window.navigator.clipboard.writeText(text)
}
