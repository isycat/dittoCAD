package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.inFrameOfItsOwn
import dittocad.model.document.Material

/** Marks a saved material's row: this, a colon and its name. */
const val MATERIAL_SAVED = "material-saved"

/** Marks the field that filters the saved materials by name, and the list of them, which scrolls. */
const val MATERIAL_FILTER = "material-filter"
const val MATERIAL_LIST = "material-list"

/** Marks the field a material is named in to save it, and the button that saves it. */
const val MATERIAL_SAVE_NAME = "material-save-name"
const val MATERIAL_SAVE = "material-save"

/** Marks the field a saved material is renamed in, and its menu's row that deletes it. */
const val MATERIAL_RENAME = "material-rename"
const val MATERIAL_DELETE = "material-delete"

/**
 * The saved materials, in the material popup: a field filtering them by name, Enter in it putting on the first left;
 * then each a swatch and its name in a list that scrolls past [LIST_ROWS] rows, a click putting it on what the popup
 * sets as [onChange] does by hand, its menu (the right button) renaming or deleting it; and a name to save [material]
 * under, Enter or the button saving it.
 */
@Composable
internal fun MaterialLibrarySection(library: MaterialLibrary, material: Material, onChange: (Material) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (library.saved.isNotEmpty()) {
            var typed by remember { mutableStateOf("") }
            val shown = library.filtered(typed)
            // Enter puts on the first material the filter leaves.
            val first = { shown.firstOrNull()?.let { onChange(it.material) } }
            Field(
                typed,
                { typed = it },
                Modifier.fillMaxWidth().testTag(MATERIAL_FILTER).valueKeys(LocalHome.current, take = { first() }, putBack = { typed = "" }),
                placeholder = FILTER,
            )
            // A change to the filter shows its first match.
            val scroll = rememberLazyListState()
            LaunchedEffect(typed) {
                inFrameOfItsOwn()
                scroll.scrollToItem(0)
            }
            LazyColumn(
                state = scroll,
                modifier = Modifier.fillMaxWidth().heightIn(max = ROW_HEIGHT * LIST_ROWS).testTag(MATERIAL_LIST),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(shown, key = { it.key }) { saved -> SavedRow(library, saved) { onChange(saved.material) } }
            }
        }
        var name by remember { mutableStateOf("") }
        val save = {
            if (library.save(name, material)) name = ""
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Field(
                name,
                { name = it },
                Modifier.weight(1f).testTag(MATERIAL_SAVE_NAME).valueKeys(LocalHome.current, take = { save() }, putBack = { name = "" }),
                placeholder = SAVE_AS,
            )
            PanelButton(Icons.Outlined.Save, SAVE_TIP, enabled = name.isNotBlank(), modifier = Modifier.testTag(MATERIAL_SAVE)) { save() }
        }
    }
}

/** A saved material's row: its swatch and name, [pick] on a click, renamed or deleted from its menu. */
@Composable
private fun SavedRow(library: MaterialLibrary, saved: SavedMaterial, pick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().height(ROW_HEIGHT).clip(MaterialTheme.shapes.small).testTag("$MATERIAL_SAVED:${saved.name}")
                .clickable(onClick = pick)
                .pointerInput(saved.name) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) menu = true
                        }
                    }
                }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(SWATCH).clip(MaterialTheme.shapes.extraSmall).background(saved.material.base.color())
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraSmall),
                contentAlignment = Alignment.Center,
            ) {
                if (saved.material.glows) Box(Modifier.size(GLOW_DOT_SIZE).background(saved.material.emissive.color(), CircleShape))
            }
            if (renaming) {
                var typed by remember { mutableStateOf(saved.name) }
                val done = { take: Boolean ->
                    if (!take || library.rename(saved.name, typed)) renaming = false
                }
                Field(
                    typed,
                    { typed = it },
                    Modifier.weight(1f).testTag(MATERIAL_RENAME).valueKeys(LocalHome.current, take = {
                        done(true)
                    }, putBack = { done(false) }),
                )
            } else {
                Text(saved.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            MenuRow(RENAME_TITLE, {
                menu = false
                renaming = true
            })
            MenuRow(DELETE_TITLE, {
                menu = false
                library.delete(saved.name)
            }, Modifier.testTag(MATERIAL_DELETE))
        }
    }
}

private const val SAVE_AS = "Name"
private const val FILTER = "Filter"
private const val LIST_ROWS = 7
private const val SAVE_TIP = "Save material"
private const val RENAME_TITLE = "Rename"
private val ROW_HEIGHT = 28.dp
private val SWATCH = 18.dp
private val GLOW_DOT_SIZE = 6.dp
