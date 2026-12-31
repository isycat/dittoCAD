package dittocad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.RenderVectorGroup
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.isycat.compose.ditto.Diagram
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Preset
import com.isycat.compose.ditto.PresetGroup
import com.isycat.compose.ditto.RecentDocument
import com.isycat.compose.ditto.StartAction
import dittocad.revision.BUILD_REVISION
import toolkit.ui.keyCaps
import com.isycat.compose.ditto.StartPage as SharedStartPage
import com.isycat.compose.ditto.Text as SharedText

/**
 * The page a new tab opens on, the shared one: at the left the app's [icon], its name and what it makes, then a new
 * document and Open; at the right the files opened lately, by their pictures where the computer keeps them, and the
 * samples. Typing anywhere finds among both.
 */
@Composable
fun StartPage(workspace: Workspace, icon: Painter?, modifier: Modifier = Modifier) {
    val files = workspace.files
    SharedStartPage(
        APP_NAME,
        Language.spoken.partsAssembliesAndDrawingsMade(),
        icon ?: partIcon(),
        listOfNotNull(
            StartAction(
                Language.spoken.newDocument(),
                Language.spoken.oneEmptyPart(),
                DittoIcons.Add,
                keyCaps(workspace.keymap.keysFor(Commands.NEW_DOCUMENT)),
            ) { workspace.newDocument() },
            files?.let {
                StartAction(
                    Language.spoken.open(),
                    Language.spoken.aDocumentSavedBefore(),
                    DittoIcons.FolderOpen,
                    keyCaps(workspace.keymap.keysFor(Commands.OPEN)),
                ) { files.request(FileRequest.Open) }
            },
            if (!workspace.gitHubOffered) {
                null
            } else {
                StartAction(
                    Language.spoken.githubOpen(),
                    Language.spoken.githubOpenDetail(),
                    Icons.Outlined.CloudDownload,
                    keyCaps(workspace.keymap.keysFor(GitHubCommands.OPEN)),
                ) { workspace.connectGitHub(null) }
            },
        ),
        files?.recent.orEmpty().map { recentDocument(checkNotNull(files), it) },
        listOf(PresetGroup(Language.spoken.samples(), samples(workspace))),
        modifier,
        wordmark = { SharedText(DittoTitleBarText, Modifier.semantics { heading() }, Ditto.type.headline) },
        foot = BUILD_REVISION,
        recentName = Language.spoken.recent(),
        search = null,
    )
}

/** A part's icon in the app's colour, for a window that brings no icon of its own, as a browser's. */
@Composable
internal fun partIcon(): Painter {
    val part = Icons.Outlined.ViewInAr
    return rememberVectorPainter(
        defaultWidth = part.defaultWidth,
        defaultHeight = part.defaultHeight,
        viewportWidth = part.viewportWidth,
        viewportHeight = part.viewportHeight,
        name = part.name,
        tintColor = Ditto.colors.primary,
        tintBlendMode = BlendMode.SrcIn,
        autoMirror = false,
    ) { _, _ -> RenderVectorGroup(part.root) }
}

/** What the start page knows of a file opened lately once it has looked: whether it is still there, and its picture. */
private class Looked(val there: Boolean, val picture: ImageBitmap?)

/** The file at [place], opened lately; one no longer there says so, to find again or take off the list. */
@Composable
private fun recentDocument(files: PartFiles, place: String): RecentDocument {
    val looked by produceState(Looked(there = true, picture = null), place) {
        files.stores.of(place)?.let { store -> value = Looked(store.isThere(place), store.picture(place)) }
    }
    val name = place.substringAfterLast('/').substringAfterLast('\\')
    val directory = place.removeSuffix(name).trimEnd('/', '\\')
    return RecentDocument(
        name.removeSuffix(".$PART_EXTENSION"),
        directory,
        missing = !looked.there,
        onFind = { files.request(FileRequest.Open) },
        onRemove = { files.remember(place, keep = false) },
        onOpen = { files.request(FileRequest.OpenRecent(place)) },
        icon = Icons.Outlined.ViewInAr,
        line = directory,
        picture = looked.picture?.let { picture -> { Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } },
    )
}

private fun samples(workspace: Workspace) = listOf(
    Preset(Language.spoken.sampleModel2(), SAMPLE_DRAWING, Language.spoken.aPlateDrawnInTheWindow()) {
        workspace.open(Session(SampleModel.document(), SampleModel.TITLE, evaluations = workspace.evaluations))
    },
    Preset(Language.spoken.bracket(), BRACKET_DRAWING, Language.spoken.composedOfElementsAPlateA()) {
        workspace.open(Session(BracketModel.document(), BracketModel.TITLE, evaluations = workspace.evaluations))
    },
)

private val SAMPLE_DRAWING = Diagram {
    line("M48 8L74 22V50L48 64L22 50V22Z")
    part("M22 22L48 36L74 22L48 8Z")
    line("M48 36V64")
}

private val BRACKET_DRAWING = Diagram {
    line("M20 58V50H62V12H76V44L66 58Z")
    accent("M34.5 54A1.5 1.5 0 1 1 37.5 54A1.5 1.5 0 1 1 34.5 54")
    accent("M62 50L76 44")
    line("M20 50L32 42H62")
}
