package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.inFrameOfItsOwn
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.SearchField
import dittocad.model.document.Material
import com.isycat.compose.ditto.Field as SharedField
import com.isycat.compose.ditto.Text as SharedText

/** Marks a saved material's row: this, a colon and its name. */
const val MATERIAL_SAVED = "material-saved"

/** Marks the field that filters the saved materials by name, and the list of them, which scrolls. */
const val MATERIAL_FILTER = "material-filter"
const val MATERIAL_LIST = "material-list"

/** Marks the field a material is named in to save it, and the button that saves it. */
const val MATERIAL_SAVE_NAME = "material-save-name"
const val MATERIAL_SAVE = "material-save"

/**
 * The saved materials, in the material popup: a field filtering them by name, Enter in it putting on the first left;
 * then each a swatch and its name in a list that scrolls past [LIST_ROWS] rows, the one that is [material] lit, a click
 * putting it on what the popup sets as [onChange] does by hand, its buttons or its menu renaming or deleting it; and a
 * name to save [material] under, Enter or the button saving it.
 */
@Composable
internal fun MaterialLibrarySection(library: MaterialLibrary, material: Material, onChange: (Material) -> Unit) {
    SharedText(
        Language.spoken.library(),
        Modifier.padding(top = 8.dp).semantics {
            heading()
        },
        Ditto.type.caption.copy(fontWeight = FontWeight.SemiBold),
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Ditto.sizes.gap)) {
        if (library.saved.isNotEmpty()) {
            var typed by remember { mutableStateOf("") }
            val shown = library.filtered(typed)
            SearchField(
                typed,
                { typed = it },
                FILTER,
                Modifier.fillMaxWidth().typingField { it.hasFocus }.testTag(MATERIAL_FILTER),
                onEnter = { shown.firstOrNull()?.let { onChange(it.material) } },
            )
            // A change to the filter shows its first match.
            val scroll = rememberScrollState()
            LaunchedEffect(typed) {
                inFrameOfItsOwn()
                scroll.scrollTo(0)
            }
            ScrollColumn(Modifier.fillMaxWidth().heightIn(max = Ditto.sizes.item * LIST_ROWS).testTag(MATERIAL_LIST), scroll) {
                SavedMaterials(library, shown, material, onChange)
            }
        }
        var name by remember { mutableStateOf("") }
        val save = {
            if (library.save(name, material)) name = ""
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SharedField(
                name,
                { name = it },
                SAVE_AS,
                Modifier.weight(1f).typingField { it.hasFocus }.testTag(MATERIAL_SAVE_NAME),
                placeholder = SAVE_AS,
                live = true,
                onEnter = { true.also { save() } },
            )
            IconButton(
                Icons.Outlined.Save,
                SAVE_TIP,
                { save() },
                modifier = Modifier.testTag(MATERIAL_SAVE),
                enabled = name.isNotBlank(),
            )
        }
    }
}

/** The saved materials [shown], the one that is [worn] lit: a press on one is its [pick], and each is renamed where it stands. */
@Composable
private fun SavedMaterials(library: MaterialLibrary, shown: List<SavedMaterial>, worn: Material, pick: (Material) -> Unit) {
    var renaming by remember { mutableStateOf<String?>(null) }
    val byName = remember(shown) { shown.associateBy { it.name } }
    val items = shown.map { saved ->
        ListItem(
            saved.name,
            saved.name,
            picture = { SavedSwatch(saved.material) },
            modifier = Modifier.testTag("$MATERIAL_SAVED:${saved.name}"),
            trail = {
                IconButton(DittoIcons.Edit, RENAME_TITLE, { renaming = saved.name }, size = IconSize.Small)
                IconButton(DittoIcons.Delete, DELETE_TITLE, { library.delete(saved.name) }, size = IconSize.Small)
            },
        )
    }
    ItemList(
        items,
        shown.firstOrNull { it.material == worn }?.name,
        // The one worn is pressed again: it stays on.
        { name -> name?.let(byName::get)?.let { pick(it.material) } },
        menu = { name ->
            listOf(MenuItem(RENAME_TITLE) { renaming = name }, MenuItem(DELETE_TITLE, deletes = true) { library.delete(name) })
        },
        naming = renaming,
        onName = { name, to ->
            to?.let { library.rename(name, it) }
            renaming = null
        },
    )
}

@Composable
private fun SavedSwatch(material: Material) = Box(
    Modifier.size(SWATCH).background(material.base.color(), RoundedCornerShape(4.dp))
        .border(1.dp, Ditto.colors.outlineVariant, RoundedCornerShape(4.dp)),
    Alignment.Center,
) { if (material.glows) Box(Modifier.size(GLOW_DOT_SIZE).background(material.emissive.color(), CircleShape)) }

private val SAVE_AS: String get() = Language.spoken.name()
private val FILTER: String get() = Language.spoken.filter()
private const val LIST_ROWS = 7
private val SAVE_TIP: String get() = Language.spoken.saveMaterial()
private val RENAME_TITLE: String get() = Language.spoken.rename()
private val SWATCH = 16.dp
private val GLOW_DOT_SIZE = 6.dp
