package dittocad.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.FeatureDefinition
import dittocad.model.units.Dimension
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Mark
import dittocad.viewport.Rasterizer
import dittocad.viewport.RenderedFrame
import dittocad.viewport.Scene
import dittocad.viewport.annotate
import dittocad.viewport.clearance
import dittocad.viewport.marked
import dittocad.viewport.meshClearance
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * The model view, filling its place: the part drawn, the face under the pointer lit, the selection highlighted with
 * its sizes. A click picks a face (Shift adds or removes one), a double click [opens] what was clicked, the right button
 * asks for the [menu] there; dragging with the left button orbits, with the middle or right button pans, and the wheel
 * zooms towards the pointer.
 */
@Composable
fun Viewport(session: Session, menu: (Offset) -> Unit, opens: (FaceKey?) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.background(colors.background).clipToBounds()) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
        val height = with(density) { maxHeight.roundToPx() }.coerceAtLeast(1)
        val shown = session.view.shown
        val camera = session.view.camera
        val rasterizer = remember(colors) { Rasterizer(background = colors.background.toRgb()) }
        val frame = remember(shown, camera, width, height, rasterizer) { rasterizer.render(shown, camera, width, height) }
        var hovered by remember { mutableStateOf<FaceKey?>(null) }
        val picked = highlightedFaces(session, session.view.selection)
        val pointed = listOfNotNull(hovered) + session.view.pointing?.let { highlightedFaces(session, it) }.orEmpty()
        val editing = session.view.editing
        val document = session.document
        val reach = { face: FaceKey -> document.reaches(face, editing) }
        val failed = failedFaces(session.evaluation.problems)
        val image = remember(frame, picked, pointed, colors, editing, document, failed) {
            bitmapOf(frame, frame.marked(marksOf(shown, Highlights(picked, pointed, failed), reach, colors)))
        }
        val current by rememberUpdatedState(Picture(frame, shown, reach))
        val home = LocalHome.current
        val input = Modifier.pointerInput(session) {
            ViewportGestures(session, { current }, { hovered = it }, menu, opens) { home?.requestFocus() }.run(this)
        }
        Image(image, contentDescription = "model view", modifier = Modifier.fillMaxSize().then(input))
        val feature = (session.view.selection as? Selection.Feature)?.id?.let { id ->
            session.document.features.firstOrNull { it.id == id }
        }
        val values = session.evaluation.parameters.document
        Dimensions(
            annotationsOf(session),
            camera,
            frame.width,
            frame.height,
            driven = feature?.let { drivenSizes(it, values, camera.facing) }.orEmpty(),
            check = { expressionCheck(values, Dimension.LENGTH) },
            onSet = { size, expression ->
                feature?.let { made ->
                    session.update(made.id) {
                        it.copy(definition = (it.definition as FeatureDefinition.Extrude).withSize(size.field, expression))
                    }
                }
            },
        )
        FailureMarkers(session, camera, frame.width, frame.height)
        if (shown.bodies.isEmpty()) {
            Caption(if (session.scene.bodies.isEmpty()) "Empty part" else "Every body is hidden", Modifier.align(Alignment.Center))
        }
    }
}

/** What the viewport shows now: the frame drawn and the scene it was drawn from, and which faces can be picked. */
private class Picture(val frame: RenderedFrame, val scene: Scene, val reach: (FaceKey) -> Boolean) {
    fun faceAt(at: Offset): FaceKey? = scene.keyOf(frame.idAt(at.x.roundToInt(), at.y.roundToInt()))?.takeIf(reach)
}

/** The pointer's gestures over the viewport, one at a time: hover, click, double click, drags and the wheel. */
private class ViewportGestures(
    private val session: Session,
    private val picture: () -> Picture,
    private val hover: (FaceKey?) -> Unit,
    private val menu: (Offset) -> Unit,
    private val opens: (FaceKey?) -> Unit,
    private val onPress: () -> Unit,
) {
    private var held: PointerButton? = null
    private var start = Offset.Zero
    private var last = Offset.Zero
    private var dragging = false
    private var lastClickAt = Long.MIN_VALUE
    private var lastClickWhere = Offset.Zero

    @OptIn(ExperimentalComposeUiApi::class)
    suspend fun run(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.first()
            val at = change.position
            when (event.type) {
                PointerEventType.Press -> if (held == null) {
                    onPress()
                    held = event.button ?: PointerButton.Primary
                    start = at
                    last = at
                    dragging = false
                }
                PointerEventType.Move -> {
                    val button = held
                    if (button == null) {
                        hover(picture().faceAt(at))
                    } else {
                        if (!dragging && (at - start).getDistance() > viewConfiguration.touchSlop) dragging = true
                        if (dragging) drag(button, at - last, size.height)
                        last = at
                    }
                }
                PointerEventType.Release -> held?.takeIf { it == event.button }?.let { button ->
                    if (!dragging) {
                        val double = change.uptimeMillis - lastClickAt <= viewConfiguration.doubleTapTimeoutMillis &&
                            (at - lastClickWhere).getDistance() <= viewConfiguration.touchSlop
                        click(button, at, event.keyboardModifiers.isShiftPressed, double)
                        lastClickAt = if (double) Long.MIN_VALUE else change.uptimeMillis
                        lastClickWhere = at
                    }
                    held = null
                }
                PointerEventType.Scroll -> zoom(change.scrollDelta.y, at, size.width, size.height)
                PointerEventType.Exit -> hover(null)
            }
        }
    }

    private fun drag(button: PointerButton, by: Offset, height: Int) {
        session.view.camera = if (button == PointerButton.Primary) {
            session.view.camera.orbited(-by.x * ORBIT_RATE, by.y * ORBIT_RATE)
        } else {
            session.view.camera.panned(by.x.toDouble(), by.y.toDouble(), height)
        }
    }

    private fun click(button: PointerButton, at: Offset, adding: Boolean, double: Boolean) {
        val face = picture().faceAt(at)
        when {
            button == PointerButton.Secondary -> {
                if (face != null && face !in highlightedFaces(session, session.view.selection)) session.view.select(face)
                menu(at)
            }
            button != PointerButton.Primary -> Unit
            double -> opens(face)
            else -> session.view.select(face, adding)
        }
    }

    private fun zoom(wheel: Float, at: Offset, width: Int, height: Int) {
        session.view.camera = session.view.camera.zoomed(exp(wheel.toDouble() * ZOOM_RATE), at.x.toDouble(), at.y.toDouble(), width, height)
    }
}

/** Turns [session]'s view to look from [direction], easing from where it looks now by the shorter way round. */
suspend fun turnView(session: Session, direction: Vec3) {
    val from = session.view.camera
    val to = from.turnedTo(direction)
    val yaw = ((to.yaw - from.yaw) % FULL_TURN + FULL_TURN + PI) % FULL_TURN - PI
    animate(0f, 1f, animationSpec = tween(TURN_MILLIS, easing = FastOutSlowInEasing)) { t, _ ->
        session.view.camera = from.copy(yaw = from.yaw + yaw * t, pitch = from.pitch + (to.pitch - from.pitch) * t)
    }
}

/** The faces marked over their shading: those picked, those pointed at, and those failures name. */
private class Highlights(val picked: List<FaceKey>, val pointed: List<FaceKey>, val failed: Set<FaceName>)

/**
 * The marks over each face id: the faces out of [reach] while an element is edited in place faded into the background,
 * the faces a failure names in the error colour, the picked faces in the accent, those pointed at lighter, every other
 * face unmarked.
 */
private fun marksOf(scene: Scene, highlights: Highlights, reach: (FaceKey) -> Boolean, colors: ColorScheme): List<Mark?> {
    val accent = colors.primary.toRgb()
    val faded = Mark(colors.background.toRgb(), FADED)
    val failure = Mark(colors.error.toRgb(), FAILED)
    val pickedIds = highlights.picked.map(scene::idOf).toSet()
    val pointedIds = highlights.pointed.map(scene::idOf).toSet()
    return List(scene.faces.size + 1) { id ->
        when {
            id == 0 -> null
            !reach(scene.faces[id - 1]) -> faded
            scene.faces[id - 1].face.name in highlights.failed && id !in pickedIds -> failure
            id in pickedIds && id in pointedIds -> Mark(accent, PICKED_AND_HOVERED)
            id in pickedIds -> Mark(accent, PICKED)
            id in pointedIds -> Mark(accent, HOVERED)
            else -> null
        }
    }
}

/** What the selection shows: one face's sizes, or the clearance between two bodies' faces. */
private fun annotationsOf(session: Session): List<Annotation> {
    val faces = (session.view.selection as? Selection.Faces)?.faces.orEmpty()
    if (faces.size == 1) return annotate(faces.single(), session.view.camera.target - session.view.camera.eye)
    val bodies = faces.map { key -> session.scene.bodies.first { it.id == key.body } }.distinct()
    if (faces.size != 2 || bodies.size != 2) return emptyList()
    val (distance, from, to) = meshClearance(bodies[0].mesh, bodies[1].mesh)
    return listOf(clearance(distance, from, to, Session.CHORD_TOLERANCE))
}

/** [colors] as an image Compose can draw: ARGB ints written little-endian are skia's N32 layout, blue, green, red, alpha. */
private fun bitmapOf(frame: RenderedFrame, colors: IntArray): ImageBitmap {
    val bytes = ByteArray(colors.size * Int.SIZE_BYTES)
    colors.forEachIndexed { index, color ->
        repeat(Int.SIZE_BYTES) { byte -> bytes[index * Int.SIZE_BYTES + byte] = (color ushr (byte * Byte.SIZE_BITS)).toByte() }
    }
    return Image.makeRaster(ImageInfo.makeN32Premul(frame.width, frame.height), bytes, frame.width * Int.SIZE_BYTES)
        .toComposeImageBitmap()
}

private const val ORBIT_RATE = 0.008
private const val ZOOM_RATE = 0.12
private const val FULL_TURN = 2 * PI
private const val TURN_MILLIS = 260
private const val PICKED = 0.5
private const val HOVERED = 0.22
private const val PICKED_AND_HOVERED = 0.62
private const val FADED = 0.68
private const val FAILED = 0.55
