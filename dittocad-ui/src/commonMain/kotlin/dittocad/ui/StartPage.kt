package dittocad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dittocad.revision.BUILD_REVISION

/** Marks each choice on the start page. */
const val START_CHOICE = "start-choice"

/** Marks the line the start page shows under Recent while no file has been opened. */
const val START_RECENT_EMPTY = "start-recent-empty"

/**
 * The page a new tab opens on, in one narrow column: the app's icon and name over what it makes, then a new part and a
 * part's file, the files opened lately, and the samples, each a compact card opening in this tab. The column stands
 * from the top, so nothing on it moves as the recent files come and go.
 */
@Composable
fun StartPage(workspace: Workspace, icon: Painter?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        HintedColumn(Modifier.fillMaxSize(), Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = START_WIDTH).fillMaxWidth().padding(horizontal = 28.dp, vertical = 40.dp)) {
                StartHeader(icon)
                Spacer(Modifier.height(24.dp))
                Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                    StartChoice(
                        Icons.Outlined.Add,
                        Language.spoken.newDocument(),
                        Language.spoken.oneEmptyPart(),
                        workspace.keymap.keysFor(Commands.NEW_DOCUMENT),
                    ) {
                        workspace.newDocument()
                    }
                    workspace.files?.let { files ->
                        StartChoice(
                            Icons.Outlined.FolderOpen,
                            Language.spoken.open(),
                            Language.spoken.aDocumentSavedBefore(),
                            workspace.keymap.keysFor(Commands.OPEN),
                        ) {
                            files.request(FileRequest.Open)
                        }
                    }
                }
                workspace.files?.let { files ->
                    Section(Language.spoken.recent())
                    if (files.recent.isEmpty()) {
                        StartCaption(Language.spoken.filesYouOpenShowHere(), Modifier.padding(vertical = 4.dp).testTag(START_RECENT_EMPTY))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                        files.recent.forEach { place ->
                            val name = place.substringAfterLast('/').substringAfterLast('\\')
                            val directory = place.removeSuffix(name).trimEnd('/', '\\')
                            StartChoice(Icons.Outlined.History, name.removeSuffix(".$PART_EXTENSION"), directory) {
                                files.request(FileRequest.OpenRecent(place))
                            }
                        }
                    }
                }
                Section(Language.spoken.samples())
                Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                    StartChoice(Icons.Outlined.ViewInAr, Language.spoken.sampleModel2(), Language.spoken.aPlateDrawnInTheWindow()) {
                        workspace.open(Session(SampleModel.document(), SampleModel.TITLE, evaluations = workspace.evaluations))
                    }
                    StartChoice(Icons.Outlined.Category, Language.spoken.bracket(), Language.spoken.composedOfElementsAPlateA()) {
                        workspace.open(Session(BracketModel.document(), BracketModel.TITLE, evaluations = workspace.evaluations))
                    }
                }
            }
        }
        if (BUILD_REVISION.isNotEmpty()) {
            Caption(BUILD_REVISION, Modifier.align(Alignment.BottomEnd).padding(12.dp).testTag(BUILD_REVISION_TAG))
        }
    }
}

/** Marks the build's revision at the foot of the start page. */
const val BUILD_REVISION_TAG = "build-revision"

/** The page's head: the app's icon on a raised tile, its name, and under it one muted line of what it makes. */
@Composable
private fun StartHeader(icon: Painter?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        icon?.let { painter ->
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                Image(painter, null, Modifier.padding(LOGO_INSET).size(LOGO - LOGO_INSET * 2))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(APP_NAME, style = startType().title, modifier = Modifier.semantics { heading() })
            StartCaption(Language.spoken.partsAssembliesAndDrawingsMade())
        }
    }
}

/** A section's name on the start page: small and bold in the accent, set apart by space alone, no rule. */
@Composable
private fun Section(text: String) {
    Text(
        text,
        style = startType().section,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 30.dp, bottom = 12.dp).semantics { heading() },
    )
}

/** A choice on the start page: its icon, title and one line of what it opens, and the keys that do the same at its end. */
@Composable
private fun StartChoice(icon: ImageVector, title: String, detail: String, keys: String? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CARD_SHAPE,
        color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag(START_CHOICE),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(CHOICE_ICON), tint = colors.primary)
            Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = startType().choice, maxLines = 1)
                if (detail.isNotBlank()) StartCaption(detail)
            }
            keys?.let { StartCaption(it, Modifier.padding(start = 12.dp)) }
        }
    }
}

/** The start page's muted small line: what a choice opens, its keys, the page's tagline. */
@Composable
private fun StartCaption(text: String, modifier: Modifier = Modifier) =
    Text(text, style = startType().caption, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

/** The start page's text, the theme's styles at ditto3D's compact sizes, so the two apps' starts read alike. */
private class StartType(typography: Typography) {
    val title = typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
    val choice = typography.bodyMedium.copy(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
    val caption = typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp)
    val section = typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun startType(): StartType {
    val typography = MaterialTheme.typography
    return remember(typography) { StartType(typography) }
}

/** How wide the settings grow at most, so lines stay readable in a wide window. */
val PAGE_WIDTH = 860.dp

// The start page's one column: as wide as a short list reads at a glance.
private val START_WIDTH = 580.dp
private val LOGO = 44.dp
private val LOGO_INSET = 7.dp
private val CHOICE_ICON = 20.dp
private val CARD_GAP = 10.dp

// Borderless filled tiles: the fill alone sets a card off the page, and hovering only changes that fill.
private val CARD_SHAPE = RoundedCornerShape(12.dp)
