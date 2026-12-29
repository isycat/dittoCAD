package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.exchange.step.Colour
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Material
import dittocad.model.document.ProfileDefinition
import dittocad.ui.APP_ROOT
import dittocad.ui.DELETE_TITLE
import dittocad.ui.MATERIAL_SAVE
import dittocad.ui.MATERIAL_SAVED
import dittocad.ui.MATERIAL_SAVE_NAME
import dittocad.ui.Selection
import dittocad.ui.change
import dittocad.ui.newDocument
import java.awt.event.KeyEvent

/**
 * Materials: a volume picked, its material popup opened from the inspector, a name typed and the save button clicked
 * keeps it in the library; another material set, a click on the saved one puts it back; its menu deletes it.
 */
internal fun UiRun.materialLibrary(): String? = gapOf {
    val session = step("a new document with a block") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(session.part.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "5 mm")).first)
        session
    }
    settled(session, "the block made")
    val block = step("finding the block") { session.part.features.single().id }
    step("picking the block") { session.view.select(Selection.Body(BodyId.of(block))) }
    val swatch = standing("the material swatch") { swatch() }.orGap("the inspector shows no material for a volume picked")
    clickAt(swatch.center, "the material swatch")
    val named = standing("the name to save as") { boundsOf(MATERIAL_SAVE_NAME) }
    clickAt(named.orGap("the material popup has no name to save it under").center, "the name to save as")
    "Walk".forEach { key(KeyEvent.getExtendedKeyCodeForChar(it.code), it, "'$it'") }
    clickAt(boundsOf(MATERIAL_SAVE).orGap("no save button").center, "Save")
    settles("the material saved") { boundsOf("$MATERIAL_SAVED:Walk") != null }
    val saved = step("reading the library") { workspace.materials.saved.firstOrNull { it.name == "Walk" } }
        .orGap("typing a name and clicking Save kept nothing")
    val other = Material(Colour(10, 200, 90))
    step("setting another material") { session.change(session.part.updating(block) { it.copy(material = other) }) }
    settled(session, "the other material")
    val row = boundsOf("$MATERIAL_SAVED:Walk").orGap("the saved material has no row in the popup")
    clickAt(row.center, "the saved material")
    settled(session, "the saved material put on")
    val picked = step("reading the block's material") { session.part.features.single().material } == saved.material
    clickAt(row.center, "the saved material's menu", button = PointerButton.Secondary)
    val delete = settles("its menu") { deleteRow() != null }
    step("finding Delete") { deleteRow() }?.let { clickAt(it.center, "Delete") }
    val deleted = settles("the material deleted") { workspace.materials.saved.none { it.name == "Walk" } }
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    listOfNotNull(
        "a click on the saved material did not put it on the volume".takeIf { !picked },
        "the right button on a saved material opened no Delete".takeIf { !delete },
        "Delete left the material in the library".takeIf { !deleted },
    ).joinToString("; ").ifEmpty { null }
}

/** The inspector's material swatch, where one is shown. */
private fun UiRun.swatch(): Rect? = step("finding the material swatch") {
    nodesTagged(APP_ROOT).firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Material #") } == true
    }?.boundsInRoot
}

/** The menu's Delete, where one is open. */
private fun UiRun.deleteRow(): Rect? =
    nodes.firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == DELETE_TITLE } }?.boundsInRoot

private fun UiRun.boundsOf(tag: String): Rect? = step("finding $tag") { nodesTagged(tag).firstOrNull()?.boundsInRoot }
