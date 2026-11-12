package dittocad.ui

import androidx.compose.ui.platform.Clipboard

/**
 * [text] put on the system clipboard as plain text, as a text field's copy puts it: for what an editor copies itself, as
 * the text of several selections. Where the platform refuses it (a headless test's), the clipboard stays as it was.
 */
expect suspend fun Clipboard.putPlainText(text: String)
