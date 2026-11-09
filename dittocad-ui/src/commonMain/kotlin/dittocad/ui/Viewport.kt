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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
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
        Canvas(Modifier.fillMaxSize().then(input).semantics { contentDescription = "model view" }) {
            val painted = painter.paint(session.view.camera, size.width.roundToInt(), size.height.roundToInt(), look)
            drawIntoCanvas {
                it.skiaCanvas.drawVertices(VertexMode.TRIANGLES, painted.positions, painted.colors, null, null, BlendMode.DST, vertices)
            }
        }
        SketchOverlay(session, camera, width, height)
        val values = session.evaluation.parameters.document
        val over = overOf(session, aim)
        val (driven, onSet) = sizesShown(session, camera, values, aim, over)
        val held = remember(session) { HeldHandles() }
        val shownHandles = held.steady(handlesShown(session), session.view.dragging)
        // Sizes keep clear of the handles, foot to tip.
        val handleSpots = shownHandles?.second.orEmpty().mapNotNull { onScreen(it, camera, width, height) }.map { it.at to it.along }
        Dimensions(
            annotationsOf(session, driven.isNotEmpty(), over) + drawingSizes(session) + dragSize(session),
            camera,
            width,
            height,
            driven = driven,
            check = {
                expressionCheck(values, Dimension.LENGTH)
            },
            onSet = onSet,
            avoid = handleSpots,
        )
        shownHandles?.let { (feature, handles) ->
            val actions = HandleActions(set = { session.dragTo(feature, it) }, pick = { session.view.reaching = Reaching(feature, it) })
            DragHandles(session, handles, camera, width, height, actions)
        }
        session.view.reaching?.let { ReachOverlay(it, camera, width, height) }
        FailureMarkers(session, camera, width, height)
        if (shown.bodies.isEmpty() && sketching == null) {
            Caption(if (session.scene.bodies.isEmpty()) "Empty part" else "Every body is hidden", Modifier.align(Alignment.Center))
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

    fun reachAt(handle: Handle, at: Offset): Reach? = aim.reachAt(handle, at)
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
    val onFace = face?.let { key ->
        { point: Vec3 ->
            abs(key.face.surface.signedDistance(point)) <= ON_FACE &&
                key.face.locate(point, Tolerance.DEFAULT) != Containment.OUTSIDE
        }
    }
    return feature?.let { drivenSizes(it, values, camera, onFace, aim::visible, over) }.orEmpty() to { size, expression ->
        feature?.let { made ->
            session.update(made.id) {
                it.copy(
                    definition = (it.definition as FeatureDefinition.Extrude).withSize(
                        SizeField.entries.first { field ->
                            field.label ==
                                size.label
                        },
                        expression,
                    ),
                )
            }
        }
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
    private var lastClickWhere = Offset.Zero

    @OptIn(ExperimentalComposeUiApi::class)
    suspend fun run(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.first()
            val at = change.position
            when (event.type) {
                PointerEventType.Press -> if (held == null && !change.isConsumed) pressed(event.button ?: PointerButton.Primary, at)
                PointerEventType.Move -> moved(at, viewConfiguration.touchSlop, size.height)
                PointerEventType.Release -> held?.takeIf { it == event.button }?.let { button ->
                    released(button, at, event.keyboardModifiers.isShiftPressed, change.uptimeMillis, viewConfiguration)
                }
                PointerEventType.Scroll -> zoom(change.scrollDelta.y, at, size.width, size.height)
                PointerEventType.Exit -> actions.hover(null)
            }
        }
    }

    private fun pressed(button: PointerButton, at: Offset) {
        actions.press()
        held = button
        start = at
        last = at
        dragging = false
        draggingPoint = button == PointerButton.Primary && actions.sketch()?.grab(at) == true
    }

    private fun moved(at: Offset, slop: Float, height: Int) {
        val button = held
        if (button == null) {
            session.view.reaching?.let { it.toward = picture().reachAt(it.handle, at) }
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
        if (!dragging) {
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
            session.view.camera.orbited(-by.x * ORBIT_RATE, by.y * ORBIT_RATE)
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
        val reach = picture().reachAt(waiting.handle, at)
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
suspend fun turnView(session: Session, direction: Vec3) {
    val from = session.view.camera
    val to = from.turnedTo(direction)
    val yaw = ((to.yaw - from.yaw) % FULL_TURN + FULL_TURN + PI) % FULL_TURN - PI
    animate(0f, 1f, animationSpec = tween(TURN_MILLIS, easing = FastOutSlowInEasing)) { t, _ ->
        session.view.camera = from.copy(yaw = from.yaw + yaw * t, pitch = from.pitch + (to.pitch - from.pitch) * t)
    }
    // Exactly there at the end, so a view turned to a face looks straight at it and, with ortho faces, is parallel.
    session.view.camera = from.copy(yaw = from.yaw + yaw, pitch = to.pitch)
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
    val values = session.evaluation.parameters.document
    val sketches = session.evaluation.sketches
    val right = session.view.camera.right
    fun of(id: FeatureId) = session.document.features.firstOrNull { it.id == id }?.let { handlesOf(it, values, sketches, right) }.orEmpty()
    return when (val selection = session.view.selection) {
        // A feature shows the handles of its sizes; the starts of its sides show when they are picked.
        // A feature shows the handles of its sizes; the starts of its sides show when they are picked, but for a cut or
        // an intersection, whose faces are not there to pick, which shows them all.
        is Selection.Feature -> selection.id to of(selection.id).filter { !it.start || removes(session, selection.id) }
        is Selection.Faces -> selection.faces.singleOrNull()?.let { face ->
            val maker = makerOf(face.face.name)
            val mesh = session.scene.bodies.firstOrNull { it.id == face.body }?.mesh?.faces?.firstOrNull { it.face === face.face }
            maker to handlesMoving(face, of(maker), mesh)
        }
        else -> null
        // A handle that cannot drag is not shown: it would only be in the way.
    }?.let { (maker, handles) -> maker to handles.filter { it.drags } }?.takeIf { it.second.isNotEmpty() }
}

/** Whether [feature] takes away rather than adds: a cut or an intersection, whose own faces are not on the part. */
private fun removes(session: Session, feature: FeatureId): Boolean =
    when ((session.document.features.firstOrNull { it.id == feature }?.definition as? FeatureDefinition.Extrude)?.operation) {
        is Operation.Cut, is Operation.Intersect -> true
        else -> false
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

/** What a size at a point would be drawn over: the picked faces count as most in the way, then the rest of their bodies. */
private fun overOf(session: Session, aim: Aim): (Vec3) -> Over {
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
internal fun annotationsOf(session: Session, driven: Boolean = false, over: (Vec3) -> Over = { Over.AIR }): List<Annotation> {
    val faces = (session.view.selection as? Selection.Faces)?.faces.orEmpty()
    return when (faces.size) {
        1 -> {
            val face = faces.single()
            val all = annotate(face, session.view.camera.target - session.view.camera.eye, notation = Notation.ON_MODEL)
            val notes = all.filterIsInstance<Annotation.Note>()
            when {
                driven -> notes
                session.view.faceSizes == FaceSizes.OVERALL -> overallSizes(
                    face,
                    over,
                    session.view.camera.up,
                    Notation.ON_MODEL,
                )?.plus(notes)
                    ?: all
                else -> all
            }
        }
        2 -> listOfNotNull(relation(faces[0], faces[1]) ?: clearanceOf(session, faces))
        else -> emptyList()
    }
}

/** The clearance between the bodies of two [faces] on different bodies; null where they are on one. */
private fun clearanceOf(session: Session, faces: List<FaceKey>): Annotation? {
    val bodies = faces.map { key -> session.scene.bodies.first { it.id == key.body } }.distinct()
    if (bodies.size != 2) return null
    val (distance, from, to) = meshClearance(bodies[0].mesh, bodies[1].mesh)
    return clearance(distance, from, to, Session.CHORD_TOLERANCE, Notation.ON_MODEL)
}

/**
 * What relates two flat faces: the distance between their planes where they are parallel, from the middle of [a]
 * square across to [b]'s plane; or the angle between them, written midway between their middles. Null where either is
 * not flat.
 */
private fun relation(a: FaceKey, b: FaceKey): Annotation? {
    val one = a.face.surface as? Plane ?: return null
    val other = b.face.surface as? Plane ?: return null
    val (normal, otherNormal) = one.frame.z to other.frame.z
    val middle = faceMiddle(a)
    val across = otherNormal * other.signedDistance(middle)
    return if ((normal cross otherNormal).length <= PARALLEL) {
        Annotation.Span(middle, middle - across, null, Notation.ON_MODEL.length(across.length))
    } else {
        val angle = kotlin.math.acos((normal dot otherNormal).coerceIn(-1.0, 1.0))
        Annotation.Note((middle + faceMiddle(b)) * HALF, Notation.ON_MODEL.angle(PI - angle))
    }
}

/** A point in the middle of [key]'s face: the middle of its vertices, as far as a label needs. */
private fun faceMiddle(key: FaceKey): Vec3 {
    val corners = key.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
    return corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.coerceAtLeast(1).toDouble()
}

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

// How near a face's surface a size's edge must be to be one of the face's own.
private const val ON_FACE = 1e-6

// How near a corner the pointer must be to bring a size to the corner rather than to the point under it.
private val CORNER_SNAP = 10.dp
private const val FAILED = 0.55
