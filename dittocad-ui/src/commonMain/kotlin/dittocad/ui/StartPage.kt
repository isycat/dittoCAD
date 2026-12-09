package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.revision.BUILD_REVISION

/** Marks each choice on the start page. */
const val START_CHOICE = "start-choice"

/** The page a new tab opens on: a new part, a part's file, the files opened lately, and the samples, each opening in this tab. */
@Composable
fun StartPage(workspace: Workspace, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        HintedColumn(Modifier.fillMaxSize(), Alignment.CenterHorizontally) {
            Column(
                Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(START_TITLE, style = MaterialTheme.typography.headlineSmall)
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
                    if (files.recent.isNotEmpty()) Heading(Language.spoken.recent())
                    files.recent.forEach { place ->
                        StartChoice(
                            Icons.Outlined.History,
                            place.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".$PART_EXTENSION"),
                            place,
                        ) {
                            files.request(FileRequest.OpenRecent(place))
                        }
                    }
                }
                Heading(Language.spoken.samples())
                StartChoice(
                    Icons.Outlined.ViewInAr,
                    Language.spoken.sampleModel2(),
                    Language.spoken.aPlateDrawnInTheWindow(),
                ) {
                    workspace.open(Session(SampleModel.document(), SampleModel.TITLE, evaluations = workspace.evaluations))
                }
                StartChoice(Icons.Outlined.Category, Language.spoken.bracket(), Language.spoken.composedOfElementsAPlateA()) {
                    workspace.open(Session(BracketModel.document(), BracketModel.TITLE, evaluations = workspace.evaluations))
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

/** A choice on the start page: its icon, title and what it opens, and the keys that do the same. */
@Composable
private fun StartChoice(icon: ImageVector, title: String, detail: String, keys: String? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag(START_CHOICE),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(CHOICE_ICON), tint = colors.primary)
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Caption(detail)
            }
            keys?.let { Caption(it) }
        }
    }
}

/** How wide the start page and the settings grow at most, so lines stay readable in a wide window. */
val PAGE_WIDTH = 860.dp
private val CHOICE_ICON = 26.dp
