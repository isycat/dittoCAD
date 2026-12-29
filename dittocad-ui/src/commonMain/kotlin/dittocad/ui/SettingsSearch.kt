package dittocad.ui

import androidx.compose.ui.input.key.key

/**
 * Whether [query] finds [texts]: each of its words is in them, or in a word that means the same of one of them
 * ([SYNONYMS]), whatever its case. A blank query finds everything.
 */
fun finds(query: String, vararg texts: String): Boolean = finds(query, texts.asList())

/** Whether [query] finds [texts], as the other [finds] says. */
fun finds(query: String, texts: List<String>): Boolean {
    val wanted = query.lowercase().split(' ').filter { it.isNotBlank() }
    if (wanted.isEmpty()) return true
    val said = texts.joinToString(" ").lowercase()
    val meant = SYNONYMS.filterKeys { it in said }.values.joinToString(" ")
    return wanted.all { it in said || it in meant }
}

/**
 * Other words for what settings are called, so a setting is found by what the user calls it: each key, wherever it is in
 * a setting's words, finds it by the words given for it.
 */
private val SYNONYMS get() = mapOf(
    "orbit" to Language.spoken.rotateTurnSpinPivot(),
    "projection" to Language.spoken.perspectiveOrthographicOrthoCamera(),
    Language.spoken.smoothEdges() to Language.spoken.antialiasingAntiAliasingAliasingMsaaJaggies(),
    "grid" to "floor",
    "handles" to Language.spoken.arrowsGizmoManipulator(),
    Language.spoken.tangentEdges() to Language.spoken.smoothEdgesLines(),
    "sizes" to Language.spoken.dimensionsMeasurements(),
    Language.spoken.selectionThrough() to Language.spoken.pickBehindOccluded(),
    Language.spoken.t3dMouse3() to Language.spoken.spacemouseSpacenavigator3dconnexionSixAxis(),
    Language.spoken.codeTheme2() to Language.spoken.coloursColorsSchemeSyntaxHighlightingEditor(),
    Language.spoken.holdTime2() to Language.spoken.longPressDelay(),
    Language.spoken.linkWhenSnapping2() to Language.spoken.snapAttachConstraint(),
    Language.spoken.bugReports2() to Language.spoken.feedbackCrashLog(),
    "mcp" to Language.spoken.aiAssistantClaudeServerAutomation(),
    "panel" to Language.spoken.layoutDockWindow(),
    "inspector" to "properties",
    "shortcuts" to Language.spoken.keysKeybindingsKeyBindingsHotkeysKeyboard(),
    "quicklist" to Language.spoken.quickListFavouritesFavoritesMenu(),
    "files" to Language.spoken.fileAssociationExtensionOpenWith(),
    Language.spoken.meshExport2() to Language.spoken.stl3mfObjTrianglesTessellation(),
    "slicers" to Language.spoken.printPrintingPrinterPrusaCuraBambu(),
)

/**
 * The settings' other words, those meaning the same as its [title] or as the heading it is under, [group], with the
 * heading itself: what the host's search over Preferences finds it by besides its title.
 */
internal fun otherWords(title: String, group: String): List<String> {
    val said = "$title $group".lowercase()
    return listOf(group) + SYNONYMS.filterKeys { it in said }.values
}
