package dittocad.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.evaluation.makerOf
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.DepthOrder
import dittocad.viewport.FaceKey
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.Painter
import dittocad.viewport.Picking
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.annotate
import dittocad.viewport.clearance
import dittocad.viewport.meshClearance
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.VertexMode
import kotlin.math.PI
import kotlin.math.abs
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
        val painter = remember(shown) { Painter(DepthOrder.of(shown)) }
        val picking = remember(shown) { Picking(shown) }
        var hovered by remember { mutableStateOf<FaceKey?>(null) }
        val picked = highlightedFaces(session, session.view.selection)
        val pointed = listOfNotNull(hovered) + session.view.pointing?.let { highlightedFaces(session, it) }.orEmpty()
        val editing = session.view.editing
        val sketching = session.view.sketch.feature
        val document = session.document
        // While a sketch is open the part is its backdrop: faded, and out of the pointer's reach.
        val reach = { face: FaceKey -> sketching == null && document.reaches(face, editing) }
        val failed = failedFaces(session.evaluation.problems)
        val lineWidth = with(density) { EDGE_WIDTH.toPx().toDouble() }
        val look = remember(shown, picked, pointed, colors, editing, sketching, document, failed, lineWidth) {
            Look(marksOf(shown, Highlights(picked, pointed, failed), reach, colors), EDGES, lineWidth)
        }
        val corner = with(density) { CORNER_SNAP.toPx() }
        val aim = remember(shown, picking, camera, width, height, corner) { Aim(shown, picking, camera, width to height, corner) }
        val current by rememberUpdatedState(Picture(aim, reach))
        val reachPx = with(density) { SKETCH_REACH.toPx() }
        val sketchPointer by rememberUpdatedState(
            sketching?.let {
                SketchPointer(session, it, camera, width to height, reachPx)
            },
        )
        val home = LocalHome.current
        val actions =
            ViewportActions(hover = {
                hovered = it
            }, menu = menu, opens = opens, press = { home?.requestFocus() }, sketch = { sketchPointer })
        val input = Modifier.pointerInput(session) { ViewportGestures(session, { current }, actions).run(this) }
        val vertices = remember { Paint() }
        // Painted from the camera as it is when the frame is drawn.
        val gridColours =
            Triple(colors.onSurfaceVariant, Color(0xFFE5534B).copy(alpha = AXIS_ALPHA), Color(0xFF57AB5A).copy(alpha = AXIS_ALPHA))
        Canvas(Modifier.fillMaxSize().then(input).semantics { contentDescription = "model view" }) {
            // The grid under the model, which covers it.
            if (session.view.grid) drawGrid(session.view.camera, gridColours.first, gridColours.second, gridColours.third)
            val painted = painter.paint(session.view.camera, size.width.roundToInt(), size.height.roundToInt(), look)
            drawIntoCanvas {
                it.skiaCanvas.drawVertices(VertexMode.TRIANGLES, painted.positions, painted.colors, null, null, BlendMode.DST, vertices)
            }
        }
        SketchOverlay(session, camera, width, height)
        val values = session.evaluation.parameters.inScope
        val over = overOf(session, aim)
        val (driven, onSet) = sizesShown(session, camera, values, aim, over)
        val held = remember(session) { HeldHandles() }
        val shownHandles = held.steady(handlesShown(session), session.view.dragging)
        // Sizes keep clear of the handles, foot to tip.
        val handleSpots = shownHandles?.second.orEmpty().mapNotNull { onScreen(it, camera, width, height) }.map { it.at to it.along }
        Dimensions(
            annotationsOf(session, driven, over) + drawingSizes(session) + dragSize(session),
            camera,
            width,
            height,
            driven = driven,
            check = {
                expressionCheck(values, Dimension.LENGTH)
            },
            onSet = onSet,
            avoid = handleSpots,
            editing = session.view.editingSize,
            edit = { session.view.editingSize = it },
        )
        shownHandles?.let { (feature, handles) ->
            val actions = HandleActions(set = { session.dragTo(feature, it) }, pick = {
                session.view.reaching = Reaching(feature, it)
                session.view.editingSize = sizeLabelOf(it)
            })
            // A picked face's handle always shows; a volume's or an element's as the view menu says.
            val picked = session.view.selection is Selection.Faces
            val show = session.view.handleShow
            if (picked ||
                show != HandleShow.OFF
            ) {
                DragHandles(
                    session,
                    handles,
                    camera,
                    width,
                    height,
                    actions,
                    near =
                    !picked && show == HandleShow.NEAR,
                )
            }
        }
        session.view.reaching?.let { waiting ->
            // Ctrl taken or let go, or the view moved, with the pointer still: where a click would go is found again.
            LaunchedEffect(waiting, waiting.planes, aim) {
                waiting.pointer?.let { waiting.toward = aim.reachAt(waiting.handle, it, waiting.planes) }
            }
            ReachOverlay(waiting, camera, width, height, aim.planesHalf)
        }
        SelectionThrough(session, camera, width, height)
        ThroughHighlight(session, camera, width, height)
        session.view.through?.let { ThroughList(session, it) }
        FailureMarkers(session, camera, width, height)
        if (shown.bodies.isEmpty() && sketching == null) {
            Caption(if (session.scene.bodies.isEmpty()) "Empty part" else "Every volume is hidden", Modifier.align(Alignment.Center))
        }
    }
}

/**
 * What the viewport shows now: the camera and image size, the meshes a pointer picks on, which faces it may pick, and
 * how near a corner a pointer must be, in pixels, to bring a size to it.
 */
private class Picture(val aim: Aim, val reach: (FaceKey) -> Boolean) {
    fun faceAt(at: Offset): FaceKey? {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        return aim.picking.faceAt(ray)?.takeIf(reach)
    }

    fun reachAt(handle: Handle, at: Offset, planes: Boolean): Reach? = aim.reachAt(handle, at, planes)

    /** Every face under [at] that may be picked, nearest first, those behind others too. */
    fun facesThrough(at: Offset): List<FaceKey> {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        return aim.picking.hitsAlong(ray).map { it.first }.filter(reach)
    }
}

/**
 * The sizes the viewport lets be edited where they are: an open sketch's dimensions, or the selected feature's driven
 * sizes; and what setting one does.
 */
private fun sizesShown(
    session: Session,
    camera: Camera,
    values: Map<String, Quantity>,
    aim: Aim,
    over: (Vec3) -> Over,
): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit> {
    val sketching = session.view.sketch.feature
    val sketch = sketchOf(session, sketching)
    val solved = sketching?.let { session.evaluation.sketches[it] }
    if (sketching != null && sketch != null && solved != null) {
        val sizes = sketchSizesShown(sketch, solved, values)
        return sizes.map { it.shown } to { size, expression ->
            sizes.firstOrNull {
                it.shown.label == size.label
            }?.let { chosen -> session.editSketch(sketching) { chosen.set(it, expression) } }
        }
    }
    val feature = sizedFeature(session)
    // A selected face shows its own sizes; a selected feature all of them.
    val face = (session.view.selection as? Selection.Faces)?.faces?.singleOrNull()
    val onFace = face?.let(::onFaceOf)
    val drivenHere = feature?.let { drivenSizes(it, values, camera, onFace, aim::visible, over) }.orEmpty()
    val shown = if (face == null) drivenHere else faceDriven(session, face, drivenHere, over)
    return shown to { size, expression ->
        feature?.let { made -> session.setDrivenSize(made.id, size, expression) }
    }
}

/** The feature whose sizes the selection shows and edits: a selected feature, or the one that made a selected face. */
private fun sizedFeature(session: Session): Feature? {
    val id = when (val selection = session.view.selection) {
        is Selection.Feature -> selection.id
        is Selection.Faces -> selection.faces.singleOrNull()?.let { makerOf(it.face.name) }
        else -> null
    }
    return session.document.features.firstOrNull { it.id == id }
}

/** What the viewport's gestures do besides moving the view: light, ask for the menu, open, take the keyboard, and draw in a sketch. */
private class ViewportActions(
    val hover: (FaceKey?) -> Unit,
    val menu: (Offset) -> Unit,
    val opens: (FaceKey?) -> Unit,
    val press: () -> Unit,
    val sketch: () -> SketchPointer?,
)

/** A press held still at a place: the list of every face under it, to pick one through the others. */
private fun Session.listThrough(picture: Picture, at: Offset) {
    view.through = picture.facesThrough(at).takeIf { it.isNotEmpty() }?.let { Through(at, it) }
}

/**
 * The pointer's gestures over the viewport, one at a time: hover, click, double click, drags and the wheel. While a
 * sketch is open, hovering, clicking and dragging its free points go to the sketch.
 */
private class ViewportGestures(private val session: Session, private val picture: () -> Picture, private val actions: ViewportActions) {
    private var held: PointerButton? = null
    private var start = Offset.Zero
    private var last = Offset.Zero
    private var dragging = false

    // Whether the button held went down on a sketch's point, so the drag moves the point rather than the view.
    private var draggingPoint = false
    private var lastClickAt = Long.MIN_VALUE

    // What the view turns about while it is dragged round.
    private var pivot: Vec3? = null

    // When the primary button went down, as the pointer's events count time, and whether it was then held still long
    // enough to list what is under it.
    private var pressedAt = 0L
    private var lastAt = 0L
    private var heldStill = false
    private var lastClickWhere = Offset.Zero

    @OptIn(ExperimentalComposeUiApi::class)
    suspend fun run(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            // A primary press held still lists everything under it once it has been held as long as a long press.
            val waiting = held == PointerButton.Primary && !dragging && !draggingPoint && !heldStill && actions.sketch() == null
            val left = (pressedAt + viewConfiguration.longPressTimeoutMillis - lastAt).coerceAtLeast(1L)
            val event = if (waiting) withTimeoutOrNull(left) { awaitPointerEvent() } else awaitPointerEvent()
            if (event == null) {
                heldStill = true
                session.listThrough(picture(), start)
                continue
            }
            val change = event.changes.first()
            lastAt = change.uptimeMillis
            val at = change.position
            followCtrl(event)
            when (event.type) {
                PointerEventType.Press -> if (held == null && !change.isConsumed) {
                    pressedAt = change.uptimeMillis
                    pressed(event.button ?: PointerButton.Primary, at)
                }
                // Coming onto the model from over a handle or a panel is a move onto it.
                PointerEventType.Move, PointerEventType.Enter -> moved(at, viewConfiguration.touchSlop, size.height)
                PointerEventType.Release -> held?.takeIf { it == event.button }?.let { button ->
                    released(button, at, event.keyboardModifiers.isShiftPressed, change.uptimeMillis, viewConfiguration)
                }
                PointerEventType.Scroll -> zoom(change.scrollDelta.y, at, size.width, size.height)
                PointerEventType.Exit -> {
                    actions.hover(null)
                    session.view.pointer = null
                }
            }
        }
    }

    /** Whether Ctrl is held, as the pointer's event over the model says, for a handle waiting for a target. */
    private fun followCtrl(event: PointerEvent) {
        val over = event.type != PointerEventType.Exit && event.type != PointerEventType.Scroll
        if (over) session.view.reaching?.planes = event.keyboardModifiers.isCtrlPressed
    }

    private fun pressed(button: PointerButton, at: Offset) {
        actions.press()
        held = button
        start = at
        last = at
        dragging = false
        draggingPoint = button == PointerButton.Primary && actions.sketch()?.grab(at) == true
        pivot = null
    }

    private fun moved(at: Offset, slop: Float, height: Int) {
        session.view.pointer = at
        val button = held
        if (button == null) {
            session.view.reaching?.let {
                it.pointer = at
                it.toward = picture().reachAt(it.handle, at, it.planes)
            }
            actions.sketch()?.hover(at) ?: actions.hover(picture().faceAt(at))
            return
        }
        if (!dragging && (at - start).getDistance() > slop) dragging = true
        if (dragging && draggingPoint) actions.sketch()?.dragTo(at)
        if (dragging && !draggingPoint) drag(button, at - last, height)
        last = at
    }

    private fun released(button: PointerButton, at: Offset, adding: Boolean, time: Long, configuration: ViewConfiguration) {
        if (draggingPoint) {
            if (dragging) actions.sketch()?.drop() else session.view.sketch.dragged = null
            draggingPoint = false
        }
        if (heldStill) {
            // The press listed what is under it; letting go picks nothing.
            heldStill = false
        } else if (!dragging) {
            val double =
                time - lastClickAt <= configuration.doubleTapTimeoutMillis && (at - lastClickWhere).getDistance() <= configuration.touchSlop
            click(button, at, adding, double)
            lastClickAt = if (double) Long.MIN_VALUE else time
            lastClickWhere = at
        }
        held = null
    }

    private fun drag(button: PointerButton, by: Offset, height: Int) {
        session.view.camera = if (button == PointerButton.Primary) {
            // About one point for the whole drag, found as it starts.
            val about = pivot ?: orbitPivot(session, picture().aim, session.view.orbitAbout, start).also { pivot = it }
            session.view.camera.orbitedAbout(about, -by.x * ORBIT_RATE, by.y * ORBIT_RATE)
        } else {
            session.view.camera.panned(by.x.toDouble(), by.y.toDouble(), height)
        }
    }

    private fun click(button: PointerButton, at: Offset, adding: Boolean, double: Boolean) {
        session.view.reaching?.let { waiting ->
            if (button == PointerButton.Primary) reach(waiting, at) else session.view.reaching = null
            return
        }
        val face = picture().faceAt(at)
        val sketch = actions.sketch()
        when {
            button == PointerButton.Secondary -> {
                if (face != null && face !in highlightedFaces(session, session.view.selection)) session.view.select(face)
                actions.menu(at)
            }
            button != PointerButton.Primary -> Unit
            sketch != null -> sketch.click(at, adding)
            double -> actions.opens(face)
            else -> session.view.select(face, adding)
        }
    }

    /** Brings [waiting]'s size to what is clicked at [at]; a click on nothing stops waiting, one it cannot reach waits on. */
    private fun reach(waiting: Reaching, at: Offset) {
        val reach = picture().reachAt(waiting.handle, at, waiting.planes)
        if (reach == null) {
            session.view.reaching = null
            return
        }
        stepReaching(waiting, reach)?.let {
            session.dragTo(waiting.feature, it)
            session.view.reaching = null
        }
    }

    private fun zoom(wheel: Float, at: Offset, width: Int, height: Int) {
        session.view.camera = session.view.camera.zoomed(exp(wheel.toDouble() * ZOOM_RATE), at.x.toDouble(), at.y.toDouble(), width, height)
    }
}

/** Turns [session]'s view to look from [direction], easing from where it looks now by the shorter way round. */
suspend fun turnView(session: Session, direction: Vec3) = easeView(session, session.view.camera.turnedTo(direction), shorter = true)

/** Turns [session]'s view [quarters] quarter turns about the vertical, as [Camera.spun] does, easing round that way. */
suspend fun spinView(session: Session, quarters: Int) = easeView(session, session.view.camera.spun(quarters), shorter = false)

/** Eases [session]'s view from where it looks now to look as [to] does: round the vertical the [shorter] way, or as written. */
private suspend fun easeView(session: Session, to: Camera, shorter: Boolean) {
    val from = session.view.camera
    val yaw = if (shorter) ((to.yaw - from.yaw) % FULL_TURN + FULL_TURN + PI) % FULL_TURN - PI else to.yaw - from.yaw
    animate(0f, 1f, animationSpec = tween(TURN_MILLIS, easing = FastOutSlowInEasing)) { t, _ ->
        session.view.camera = from.copy(yaw = from.yaw + yaw * t, pitch = from.pitch + (to.pitch - from.pitch) * t)
    }
    // Exactly there at the end, so a view turned to a face looks straight at it and, with ortho faces, is parallel.
    session.view.camera = from.copy(yaw = to.yaw, pitch = to.pitch, turnedToFace = to.turnedToFace)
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

/**
 * The drag handles the selection shows, with the feature whose sizes they drag: a selected extrusion's, or the one
 * that moves a selected face of an extrusion along its normal. None while a sketch is open.
 */
internal fun handlesShown(session: Session): Pair<FeatureId, List<Handle>>? {
    if (session.view.sketch.feature != null) return null
    val values = session.evaluation.parameters.inScope
    val sketches = session.evaluation.sketches
    val right = session.view.camera.right
    fun of(id: FeatureId) =
        session.document.features.firstOrNull { it.id == id }?.let { handlesOf(it, values, sketches, right) }.orEmpty() +
            session.scriptHandlesOf(id)
    return when (val selection = session.view.selection) {
        // A feature shows the handles of its sizes; the starts of its sides show when they are picked.
        // A feature shows the handles of its sizes; the starts of its sides show when they are picked, but for a cut or
        // an intersection, whose faces are not there to pick, which shows them all.
        is Selection.Feature -> selection.id to towardsViewer(of(selection.id), session.view.camera.facing)
        is Selection.Faces -> selection.faces.singleOrNull()?.let { face ->
            val maker = makerOf(face.face.name)
            val mesh = session.scene.bodies.firstOrNull { it.id == face.body }?.mesh?.faces?.firstOrNull { it.face === face.face }
            maker to handlesMoving(face, of(maker), mesh)
        }
        else -> null
        // A handle that cannot drag is not shown: it would only be in the way.
    }?.let { (maker, handles) -> maker to handles.filter { it.drags } }?.takeIf { it.second.isNotEmpty() }
}

/** Of the handles that set one size from either side, the one whose arrow points most towards the viewer. */
private fun towardsViewer(handles: List<Handle>, facing: Vec3): List<Handle> =
    handles.groupBy(::sizeLabelOf).values.map { pair -> pair.maxBy { it.direction dot facing } }

/** The label of the size [handle] sets. */
internal fun sizeLabelOf(handle: Handle): String = when (handle.name) {
    HandleName.START -> SizeField.DISTANCE.label
    HandleName.WIDTH_START -> SizeField.WIDTH.label
    HandleName.HEIGHT_START -> SizeField.HEIGHT.label
    else -> handle.name
}

/**
 * The size a held handle sets, drawn as every dimension is, from where it is measured to the face as it moves; none
 * where the feature itself is selected, whose own size already shows it.
 */
private fun dragSize(session: Session): List<Annotation> {
    val drag = session.view.dragging ?: return emptyList()
    if (session.view.selection is Selection.Feature) return emptyList()
    val text = sizeText(drag.handle, drag.length)
    if (drag.handle.axis != null) return listOf(Annotation.Radius(drag.base, drag.end, text))
    val across = (session.view.camera.facing cross drag.handle.direction).takeIf { it.length > 0.0 }?.normalized()
    return listOf(Annotation.Span(drag.base, drag.end, across, text))
}

/** The sizes of what the open sketch's tool would draw next, live as the pointer moves, in the sketch's plane. */
private fun drawingSizes(session: Session): List<Annotation> {
    val frame = session.view.sketch.feature?.let { session.evaluation.sketches[it] }?.frame ?: return emptyList()
    return liveSizes(session.view.sketch).map { size ->
        if (size.radius) {
            Annotation.Radius(lifted(frame, size.from), lifted(frame, size.to), size.text)
        } else {
            val away = size.away?.let { lifted(frame, size.from + it) - lifted(frame, size.from) }
            Annotation.Span(lifted(frame, size.from), lifted(frame, size.to), away, size.text)
        }
    }
}

/**
 * A picked face's own sizes that a number of its feature gives: each drawn where the face's own size is, edited in
 * place; and the size its handle sets while the handle waits for a value. Never a size of the feature the face does not
 * have itself.
 */
private fun faceDriven(session: Session, face: FaceKey, driven: List<DrivenSize>, over: (Vec3) -> Over): List<DrivenSize> {
    val own = ownSizes(session, face, over)
    val matched = own.mapNotNull { size ->
        val span = size as? Annotation.Span ?: return@mapNotNull null
        driven.firstOrNull {
            sameSize(it.annotation, span)
        }?.let { DrivenSize(it.label, it.expression, span.copy(text = it.annotation.text)) }
    }
    val waiting = session.view.editingSize?.let { label -> driven.firstOrNull { it.label == label } }?.takeIf { w ->
        matched.none {
            it.label ==
                w.label
        }
    }
    return matched + listOfNotNull(waiting)
}

/** A picked face's own sizes, as the view is set: its main ones, or every edge's. */
private fun ownSizes(session: Session, face: FaceKey, over: (Vec3) -> Over): List<Annotation> {
    val all = annotate(face, session.view.camera.target - session.view.camera.eye, notation = Units.onModel).filterNot {
        it is Annotation.Note
    }
    return if (session.view.faceSizes == FaceSizes.OVERALL) mainSizes(face, over, session.view.camera.up, Units.onModel) ?: all else all
}

/** What a size at a point would be drawn over: the picked faces count as most in the way, then the rest of their bodies. */
internal fun overOf(session: Session, aim: Aim): (Vec3) -> Over {
    val picked = highlightedFaces(session, session.view.selection).toSet()
    val bodies = picked.map { it.body }.toSet()
    return { point ->
        val drawn = aim.drawnAt(point)
        when {
            drawn == null -> Over.AIR
            drawn in picked -> Over.PICKED
            drawn.body in bodies -> Over.SAME_BODY
            else -> Over.OTHER_BODY
        }
    }
}

/**
 * What the selection shows besides the sizes a feature drives: one face's sizes, overall or edge by edge as the view
 * is set, placed by what [over] says they would be drawn over, only its area where [driven] sizes of its feature stand
 * for its edges; or the distance or angle between two faces, or the clearance between two bodies.
 */
internal fun annotationsOf(
    session: Session,
    driven: List<DrivenSize> = emptyList(),
    over: (Vec3) -> Over = { Over.AIR },
): List<Annotation> {
    val faces = (session.view.selection as? Selection.Faces)?.faces.orEmpty()
    return when (faces.size) {
        // Its own sizes, but those a number drives, which are drawn to be edited; and its area.
        1 -> {
            val face = faces.single()
            ownSizes(session, face, over).filterNot { size ->
                driven.any {
                    it.annotation == size ||
                        (size is Annotation.Span && sameSize(it.annotation, size))
                }
            }
        }
        // Each face's own main sizes, with what relates the two.
        // Their main sizes, one for each size two of them share by an edge; and for two, what relates them.
        0 -> emptyList()
        2 -> mainSizesOf(faces, over, session.view.camera.up, Units.onModel) +
            listOfNotNull(relation(faces[0], faces[1]) ?: clearanceOf(session, faces))
        else -> mainSizesOf(faces, over, session.view.camera.up, Units.onModel)
    }
}

/** The clearance between the bodies of two [faces] on different bodies; null where they are on one. */
private fun clearanceOf(session: Session, faces: List<FaceKey>): Annotation? {
    val bodies = faces.map { key -> session.scene.bodies.first { it.id == key.body } }.distinct()
    if (bodies.size != 2) return null
    val (distance, from, to) = meshClearance(bodies[0].mesh, bodies[1].mesh)
    return clearance(distance, from, to, Session.CHORD_TOLERANCE, Units.onModel)
}

/**
 * What relates two flat faces: the distance between their planes where they are parallel, from the middle of [a]
 * square across to [b]'s plane; or the angle between them, drawn as an arc where their planes meet, nearest the
 * faces, from one face round to the other. Null where either is not flat.
 */
internal fun relation(a: FaceKey, b: FaceKey, notation: Notation = Units.onModel): Annotation? {
    val one = a.face.surface as? Plane ?: return null
    val other = b.face.surface as? Plane ?: return null
    val (normal, otherNormal) = one.frame.z to other.frame.z
    val middle = faceMiddle(a)
    if ((normal cross otherNormal).length <= PARALLEL) {
        val across = otherNormal * other.signedDistance(middle)
        return Annotation.Span(middle, middle - across, null, notation.length(across.length))
    }
    val line = (normal cross otherNormal).normalized()
    val otherMiddle = faceMiddle(b)
    // A point on both planes: from the first face's middle, across its plane square to the line, onto the second.
    val inFirst = (line cross normal).normalized()
    val onBoth = middle + inFirst * (-other.signedDistance(middle) / (inFirst dot otherNormal))
    val vertex = onBoth + line * ((((middle + otherMiddle) * HALF) - onBoth) dot line)
    fun arm(towards: Vec3) = (towards - vertex).let { it - line * (it dot line) }
    val (from, to) = arm(middle) to arm(otherMiddle)
    val radius = minOf(from.length, to.length) * HALF
    if (radius <= 0.0) return null
    val angle = kotlin.math.acos((from.normalized() dot to.normalized()).coerceIn(-1.0, 1.0))
    return Annotation.Angle(vertex, from.normalized(), to.normalized(), radius, notation.angle(angle))
}

/** A point in the middle of [key]'s face: the middle of its vertices, as far as a label needs. */
private fun faceMiddle(key: FaceKey): Vec3 {
    val corners = key.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
    return corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.coerceAtLeast(1).toDouble()
}

// How strongly the grid draws the X and Y axes.
private const val AXIS_ALPHA = 0.7f

// Planes whose normals' cross product is this short are parallel; half is half.
private const val PARALLEL = 1e-9
private const val HALF = 0.5

private const val ORBIT_RATE = 0.008
private const val ZOOM_RATE = 0.12
private const val FULL_TURN = 2 * PI
private const val TURN_MILLIS = 260
private const val PICKED = 0.5
private const val HOVERED = 0.22
private const val PICKED_AND_HOVERED = 0.62
private const val FADED = 0.68

// Edges: near black over every body colour, a little over a pixel wide.
private val EDGES = Rgb(14, 15, 18)
private val EDGE_WIDTH = 1.1.dp

// How near the pointer must be to a sketch's point or curve to reach it.
private val SKETCH_REACH = 8.dp

// How near a corner the pointer must be to bring a size to the corner rather than to the point under it.
private val CORNER_SNAP = 10.dp
private const val FAILED = 0.55
