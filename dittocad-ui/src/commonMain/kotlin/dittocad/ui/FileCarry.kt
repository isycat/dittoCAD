package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.editormodule.Carried
import com.isycat.editormodule.CarryTarget
import com.isycat.editormodule.DropEffect
import com.isycat.editormodule.LetGo
import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.files.shown
import kotlin.math.roundToInt

/** Marks the frame that shows where an image held over the model would land. */
const val IMAGE_FRAME = "image-frame"

/**
 * What files held over the window would do there, the pointer [at] a place in the window: an image to lie where its
 * frame shows, once [picture] is read; else what is [said] of them, which is why where they are [refused].
 */
internal class CarriedFiles(val at: Offset, val picture: Picture? = null, val said: String? = null, val refused: Boolean = false)

/**
 * Takes files carried over [session]'s document, or over the start page where null, and [shows] what they would do:
 * images are put in the document, in a new one from the start page, and any other file dittoCAD opens in a tab. An
 * image is read with [read] as it is first held over, off the window's thread, in [scope], for its frame's shape.
 */
internal class FileCarry(
    private val workspace: Workspace,
    private val session: Session?,
    private val read: suspend (FilePath) -> ByteArray,
    private val scope: CoroutineScope?,
    private val shows: (CarriedFiles?) -> Unit,
) : CarryTarget {
    private var reading: FilePath? = null
    private var picture: Picture? = null
    private var held: Offset? = null

    override fun over(what: Carried, at: Offset): DropEffect {
        if (workspace.files == null || workspace.picking) return DropEffect.NONE
        held = at
        val files = what.files.orEmpty()
        val images = files.filter(::isImage)
        images.firstOrNull()?.let(::readFor)
        val carried = when {
            images.isNotEmpty() -> CarriedFiles(at, picture, Language.spoken.newDocumentWithImage().takeIf { session == null })
            files.isNotEmpty() -> if (files.any(::opens)) null else refused(at, files.first().extension)
            else -> browserImage(what, at)
        }
        shows(carried)
        val unnamedFiles = what.files == null && !what.text && what.count != 0
        return if (carried?.refused == true || (!unnamedFiles && files.isEmpty())) DropEffect.NONE else DropEffect.COPY
    }

    // A project may have no MIME type and the browser hides its name until drop.
    private fun browserImage(what: Carried, at: Offset): CarriedFiles? {
        val images = what.kinds.filter { it.startsWith(IMAGE_KIND) }.map { it.removePrefix(IMAGE_KIND) }
        return when {
            images.any { it in READ_KINDS } -> CarriedFiles(at, said = unnamed())
            images.isNotEmpty() && images.size == (what.count ?: what.kinds.size) -> refused(at, images.first())
            else -> null
        }
    }

    private fun opens(file: FilePath) = workspace.documentFiles?.opensDropped(file.name) == true

    private fun unnamed() = if (session == null) Language.spoken.newDocumentWithImage() else Language.spoken.placeInTheDocument()

    private fun refused(at: Offset, kind: String) =
        CarriedFiles(at, said = Language.spoken.cannotReadFiles(kind.uppercase()), refused = true)

    private fun readFor(file: FilePath) {
        if (file == reading || session == null || scope == null) return
        reading = file
        picture = null
        scope.launch {
            // One that cannot be read shows no frame, and says why once it is let go.
            val found = runCatching { withContext(offWindowFiles) { Picture.of(read(file)) } }.getOrNull()
            if (reading != file) return@launch
            picture = found
            held?.let { shows(CarriedFiles(it, found)) }
        }
    }

    override fun left() {
        reading = null
        picture = null
        held = null
        shows(null)
    }

    override fun dropped(what: LetGo, at: Offset): Boolean {
        left()
        val files = workspace.files ?: return false
        if (workspace.picking) return true
        val (images, others) = what.files.partition(::isImage)
        if (images.isNotEmpty()) {
            files.request(FileRequest.ImportImage(session, images.map { { PickedFile(it.name, read(it)) } }, at))
        }
        return if (workspace.documentFiles is PlacedFiles) {
            files.openDropped(others.map { it.shown })
            true
        } else {
            openInWindow(others, what.directories, images.isNotEmpty())
        }
    }

    private fun openInWindow(files: List<FilePath>, directories: List<FilePath>, hasImages: Boolean): Boolean {
        val window = workspace.sharedDocuments()
        if (window == null) {
            if (hasImages) files.filter(::opens).forEach { workspace.host?.open(it) }
            return hasImages
        }
        val projects = directories.isNotEmpty() && window.extensions.files.any { type -> type.saveTypes.any { it.directory } }
        if (projects) directories.forEach(window::open)
        val taken = hasImages || projects
        if (taken) files.filter { window.extensions.typesFor(it).isNotEmpty() }.forEach(window::open)
        return taken || (files.isNotEmpty() && window.openDropped(files) > 0)
    }
}

private fun isImage(file: FilePath) = file.extension.lowercase() in Picture.EXTENSIONS

/**
 * The empty dashed frame of an image held over [session]'s model, where and as large as it would land, with what
 * letting it go does. [camera] shows the model over [width] by [height] pixels.
 */
@Composable
internal fun CarriedImage(session: Session, camera: () -> Camera, width: Int, height: Int) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val carried = session.view.images.carried
    val place = carried?.picture?.let { session.imagePlace(it, carried.at) }
    val colors = Ditto.colors
    fun corners(of: ImagePlace) = of.corners.mapNotNull { at: Vec3 -> camera().project(at, width, height)?.pixel }
        .map { Offset(it.x.toFloat(), it.y.toFloat()) }.takeIf { it.size == of.corners.size }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        session.view.images.modelAt = origin
        val shown = place?.let(::corners) ?: return@Canvas
        dashedFrame(shown, colors.outline)
    }
    if (place != null) {
        FrameLabel(
            session.imagePlacing(place.on),
            Modifier.layout { measurable, constraints ->
                val label = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val middle = corners(place)?.let { all -> all.reduce(Offset::plus) / all.size.toFloat() } ?: Offset.Zero
                layout(label.width, label.height) {
                    label.place((middle.x - label.width / 2).roundToInt(), (middle.y - label.height / 2).roundToInt())
                }
            },
        )
    }
}

/** The dashed outline through [corners] a thing let go of would land in. */
private fun DrawScope.dashedFrame(corners: List<Offset>, colour: Color) {
    val outline = Path().apply {
        moveTo(corners[0].x, corners[0].y)
        corners.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    val dash = PathEffect.dashPathEffect(floatArrayOf(FRAME_DASH.toPx(), FRAME_DASH.toPx()))
    drawPath(outline, colour, style = Stroke(FRAME_LINE.toPx(), pathEffect = dash))
}

/** What files held over the start page would do: a new document in a dashed frame over all of it, or why they are refused. */
@Composable
internal fun CarriedOverStart(workspace: Workspace) {
    val carried = workspace.carried ?: return
    val said = carried.said ?: return
    val colors = Ditto.colors
    Box(Modifier.fillMaxSize().padding(START_MARGIN), Alignment.Center) {
        if (!carried.refused) {
            Canvas(Modifier.fillMaxSize()) {
                val end = Offset(size.width, size.height)
                dashedFrame(listOf(Offset.Zero, Offset(end.x, 0f), end, Offset(0f, end.y)), colors.outline)
            }
        }
        FrameLabel(said, Modifier)
    }
}

@Composable
private fun FrameLabel(said: String, modifier: Modifier) = Text(
    said,
    modifier.testTag(IMAGE_FRAME).background(Ditto.colors.surface, RoundedCornerShape(LABEL_ROUND)).padding(LABEL_PAD),
    style = Ditto.type.caption,
    color = Ditto.colors.onSurface,
)

private const val IMAGE_KIND = "image/"
private val READ_KINDS = setOf("png", "jpeg", "jpg", "webp", "gif", "bmp")
private val FRAME_LINE = 1.5.dp
private val FRAME_DASH = 6.dp
private val LABEL_ROUND = 6.dp
private val LABEL_PAD = 6.dp
private val START_MARGIN = 12.dp
