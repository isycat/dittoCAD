package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.viewport.Projection

/**
 * How the user chose parts' views to show the model, kept in [preferences]: how they project it, perspective with ortho
 * faces at first; which sizes a picked face shows, its overall ones at first; and what the view turns about, the
 * selection at first.
 */
class Viewing(private val preferences: Preferences) {
    var projection: Projection by mutableStateOf(
        preferences[PROJECTION]?.let { kept -> Projection.entries.firstOrNull { it.name == kept } }
            ?: Projection.PERSPECTIVE_WITH_ORTHO_FACES,
    )
        private set

    var orbitAbout: OrbitAbout by mutableStateOf(
        preferences[ORBIT]?.let { kept -> OrbitAbout.entries.firstOrNull { it.name == kept } } ?: OrbitAbout.SELECTION,
    )
        private set

    var faceSizes: FaceSizes by mutableStateOf(
        preferences[FACE_SIZES]?.let { kept -> FaceSizes.entries.firstOrNull { it.name == kept } } ?: FaceSizes.OVERALL,
    )
        private set

    /** Makes [chosen] how views project, in every one of [parts] and the parts opened after. */
    fun choose(chosen: Projection, parts: List<Session>) {
        projection = chosen
        preferences[PROJECTION] = chosen.name
        parts.forEach(::applyTo)
    }

    /** Makes [chosen] the sizes a picked face shows, in every one of [parts] and the parts opened after. */
    fun choose(chosen: FaceSizes, parts: List<Session>) {
        faceSizes = chosen
        preferences[FACE_SIZES] = chosen.name
        parts.forEach(::applyTo)
    }

    /** Makes [chosen] what views turn about, in every one of [parts] and the parts opened after. */
    fun choose(chosen: OrbitAbout, parts: List<Session>) {
        orbitAbout = chosen
        preferences[ORBIT] = chosen.name
        parts.forEach(::applyTo)
    }

    /** Has [session]'s view project, size faces and turn as chosen. */
    fun applyTo(session: Session) {
        session.view.camera = session.view.camera.copy(projection = projection)
        session.view.faceSizes = faceSizes
        session.view.orbitAbout = orbitAbout
    }

    private companion object {
        const val PROJECTION = "view.projection"
        const val FACE_SIZES = "view.face-sizes"
        const val ORBIT = "view.orbit"
    }
}

/**
 * The eye at the end of the status line: a menu of how the views project the model, of which sizes a picked face
 * shows and of what the view turns about, the ones in use ticked; and a reset of the part's view.
 */
@Composable
fun ViewMenu(workspace: Workspace, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        HoverTooltip(tooltip = { Tip(VIEW_TITLE) }) {
            IconButton(onClick = { open = true }, modifier = Modifier.size(VIEW_BUTTON).testTag(VIEW_MENU)) {
                Icon(Icons.Outlined.Visibility, VIEW_TITLE, Modifier.size(VIEW_ICON), tint = MaterialTheme.colorScheme.onSurface)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            PROJECTIONS.forEach { (projection, title) ->
                Choice(title, workspace.viewing.projection == projection, projection.name) {
                    workspace.viewing.choose(projection, workspace.parts)
                    open = false
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SIZES.forEach { (sizes, title) ->
                Choice(title, workspace.viewing.faceSizes == sizes, sizes.name) {
                    workspace.viewing.choose(sizes, workspace.parts)
                    open = false
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            ORBITS.forEach { (about, title) ->
                Choice(title, workspace.viewing.orbitAbout == about, about.name) {
                    workspace.viewing.choose(about, workspace.parts)
                    open = false
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Choice("Reset view", chosen = false, name = RESET) {
                workspace.front?.view?.frameAll()
                open = false
            }
        }
    }
}

/** One of the view menu's choices, ticked where [chosen], tagged by [name]. */
@Composable
private fun Choice(title: String, chosen: Boolean, name: String, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(title, style = MaterialTheme.typography.bodyMedium) },
    leadingIcon = { Box(Modifier.size(TICK)) { if (chosen) Icon(Icons.Outlined.Check, null, Modifier.size(TICK)) } },
    onClick = onClick,
    modifier = Modifier.testTag("$VIEW_MENU:$name"),
)

/** The view menu's test tag; each choice's is this, a colon and its name. */
const val VIEW_MENU = "view-menu"

private const val VIEW_TITLE = "View"

// The projections in the order the menu offers them, each with its title.
private val PROJECTIONS = listOf(
    Projection.ORTHOGRAPHIC to "Orthographic",
    Projection.PERSPECTIVE to "Perspective",
    Projection.PERSPECTIVE_WITH_ORTHO_FACES to "Perspective with Ortho Faces",
)

// What the view turns about, each with its title; and the reset's name.
private val ORBITS = listOf(
    OrbitAbout.SELECTION to "Orbit around selection",
    OrbitAbout.CENTRE to "Orbit around view centre",
)
private const val RESET = "RESET"

// Which sizes a picked face shows, each with its title.
private val SIZES = listOf(
    FaceSizes.OVERALL to "Main sizes",
    FaceSizes.EVERY_EDGE to "Every edge's size",
)

private val VIEW_BUTTON = 34.dp
private val VIEW_ICON = 20.dp
private val TICK = 20.dp
