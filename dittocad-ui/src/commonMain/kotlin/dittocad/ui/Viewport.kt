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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.isycat.compose.ui.listenForWheelNotches
import com.isycat.compose.ui.wheelNotches
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.ImportedFeature
import dittocad.model.document.PartId
import dittocad.model.document.PatternFeature
import dittocad.model.document.locationHolderOf
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.OwnMotion
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.followedOriginalOf
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.originalOf
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Picking
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.annotate
import dittocad.viewport.depthOf
import dittocad.viewport.lockedAbout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The model view, filling its place: the part drawn, the face under the pointer lit, the selection highlighted with
 * its sizes. A click picks a face (Shift adds or removes one), a double click [opens] what was clicked, given what was
 * selected before its first click; the right button asks for the [menu] there; dragging with the left button orbits,
 * with the middle or right button pans, and the wheel zooms towards the pointer.
 */
@Composable
fun Viewport(session: Session, menu: (Offset) -> Unit, opens: (Pick?, Selection) -> Unit, modifier: Modifier = Modifier) {
    SideEffect { PanelWork.seen("Viewport") }
    val colors = MaterialTheme.colorScheme
    val grips = remember(session) { HandleGrips() }
    FlushEachFrame(session.view.handleFrames)
    BoxWithConstraints(modifier.background(colors.background).clipToBounds().handleGrips(session, grips)) {
        SideEffect { PanelWork.seen("ViewportBody") }
        val density = LocalDensity.current
        val width = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
        val height = with(density) { maxHeight.roundToPx() }.coerceAtLeast(1)
        val shown = session.view.shown
        // The camera is read where the view is drawn, laid out and pointed at, never here: turning the view, by keys,
        // a 3D mouse or a drag alike, draws it again and composes only what follows it, the sizes and handles.
        val cameraNow = remember(session) { { session.view.camera } }
        // Construction planes are painted in depth with the model, as sheets to see through.
        val datumReach = DatumReach.of(session)
        val planes = shownDatums(session).filterValues { it is DatumGeometry.Plane }
        val sheets = remember(planes, datumReach) { planes.values.map { datumReach.sheetOf(it as DatumGeometry.Plane) } }
        // The GPU draws the scene as it is shown: where the platform has none, nothing of the model is drawn.
        val gpu = LocalModelDrawing.current
        SideEffect { session.view.painting = shown }
        val painted = session.view.painted
        // Each made from the last, so a change remakes only what it changed: a move, the moved body's alone.
        // Kept with the view, not with this place on the screen: coming back from another tab makes nothing again.
        val lastPicks = session.view.picks
        val picking = remember(shown) { lastPicks.pickingOf(shown) }
        val pickables = remember(shown) { lastPicks.pickablesOf(shown) }
        // What the pointer looks things up in, made off the window's thread as the scene arrives.
        LaunchedEffect(pickables) { withContext(Dispatchers.Default) { pickables.warm() } }
        LaunchedEffect(picking) { withContext(Dispatchers.Default) { picking.warm { isActive } } }
        // What the pointer is on, by the one pick a click makes there: lit as the click would pick it.
        val pointerOn = session.view.hovering
        // What the list under a held press points at is lit as the pointer on the model lights it.
        val hovered = session.view.through?.pointed ?: pointerOn
        val picked = highlightedFaces(session, session.view.selection) + session.contextFaces()
        // A volume, element or part selected whole is tinted lightly, its shading kept.
        val whole = session.view.selection.let {
            it is Selection.Body || it is Selection.Feature || it is Selection.Element || it is Selection.Part
        }
        // While the document is looked at whole, the pointer lights the part a click would pick.
        val hover = (hovered as? Pick.OnFace)?.key?.let {
            if (session.view.inPart) listOf(it) else highlightedFaces(session, Selection.Part(session.view.drawing.partOf(it.body)))
        }
        val pointed = hover.orEmpty() + session.view.pointing?.let { highlightedFaces(session, it) }.orEmpty()
        val editing = session.view.editing
        val sketching = session.view.sketch.feature
        val part = session.part
        val inPart = session.view.inPart
        // While a sketch on a plane is open the part is its backdrop: faded, and out of the pointer's reach; so are the
        // other parts while one is edited. A sketch in space is drawn on the model, its points held to the faces, edges and
        // corners clicked, so the model stays in reach.
        val inSpace = sketching != null && spaceOf(session, sketching) != null
        val reach = if (sketching == null || inSpace) session.view.reacher() else PicksReach.ofBodies { false }
        val failed = session.failedFaces()
        val lineWidth = with(density) { EDGE_WIDTH.toPx().toDouble() }
        val pickedFeature = (session.view.selection as? Selection.Feature)?.id
        val sheetColours = planes.keys.map {
            sheetColour(
                it == pickedFeature || it == (hovered as? Pick.OnDatum)?.feature,
                colors,
                session.cuts(it),
                it in session.view.hiddenDatums,
            )
        }
        val tangentEdges = session.view.tangentEdges
        val blackLevel = session.view.blackLevel
        val drawnAs = listOf(lineWidth, sheetColours, tangentEdges, blackLevel)
        val look =
            remember(painted, picked, whole, pointed, colors, editing, sketching, part, inPart, failed, drawnAs) {
                val marks = marksOf(painted, Highlights(picked, pointed, failed, whole), reach, colors, session.view::seeThrough)
                Look(marks, EDGES, lineWidth, sheetColours, tangentEdges, blackLevel)
            }
        val corner = with(density) { CORNER_SNAP.toPx() }
        val aims =
            remember(shown, picking, width, height, corner) { ByCamera { seen -> Aim(shown, picking, seen, width to height, corner) } }
        val aimNow = remember(aims) { { aims.of(session.view.camera) } }
        val seenNow = remember(aimNow) { { at: Vec3 -> aimNow().visible(at) } }
        // Looked at whole, a click is for a part: an edge or a vertex is picked with the pointer on it, else the face under
        // it picks its part whole (report 592; on the RC buggy, an edge a few pixels off took most clicks on a face).
        val reaches = with(density) {
            if (inPart) VERTEX_REACH.toPx() to EDGE_REACH.toPx() else OUTSIDE_VERTEX_REACH.toPx() to OUTSIDE_EDGE_REACH.toPx()
        }
        // Construction geometry is picked as the model is, but not while a sketch is open.
        val datums = if (sketching == null) shownDatums(session) else emptyMap()
        val current by rememberUpdatedState(Picture(aimNow, reach, pickables, reaches, datums to datumReach))
        val reachPx = with(density) { SKETCH_REACH.toPx() }
        val sketchPointer by rememberUpdatedState(
            sketching?.let {
                SketchPointer(session, it, cameraNow, width to height, reachPx) { at -> current.modelHit(at) }
            },
        )
        val home = LocalHome.current
        val motion = LocalMotion.current
        val actions =
            ViewportActions(hover = {
                session.view.hovering = it
            }, menu = menu, opens = opens, press = { home?.requestFocus() }, sketch = { sketchPointer }, flying = {
                motion?.input?.moving == true
            })
        val gestures = remember(session) { ViewportGestures(session, { current }, actions) }
        FlushEachFrame(gestures.perFrame)
        FlushEachFrame(gestures.wheelFrame)
        motion?.let { motion ->
            FlyEachFrame(session, motion) { orbitPivot(session, current.aim, session.view.orbitAbout, session.view.pointer) }
        }
        val input = Modifier.pointerInput(session) {
            listenForWheelNotches()
            gestures.run(this)
        }
        val hiddenLayers = hiddenLayers(session)
        val background = colors.background.toRgb()
        // Painted from the camera as it is when the frame is drawn.
        val gridStyle = GridStyle(
            with(density) { GRID_PIXELS.toPx() },
            with(density) { GRID_LINE.toPx() },
            colors.onSurfaceVariant,
            Color(0xFFE5534B).copy(alpha = AXIS_ALPHA),
            Color(0xFF57AB5A).copy(alpha = AXIS_ALPHA),
        )
        val grids = remember { Grids() }
        val pointer = if (session.view.overHandle != null) PointerIcon.Hand else pointerOf(session)
        // Where the GPU shows the model on a surface of its own, that surface lies under everything drawn here.
        (gpu as? ModelSurface)?.Host(Modifier.fillMaxSize())
        // Counts the frames the GPU has made off the window's thread.
        var made by remember { mutableIntStateOf(0) }
        // The move handle, drawn in the model by the GPU: its handles found once for each edit, laid out for each frame.
        val moving = remember(session) { derivedStateOf { handlesShown(session)?.second?.filter { it.gizmoAxis != null && !it.ring } } }
        val centreColour = colors.onSurface
        Canvas(Modifier.fillMaxSize().pointerHoverIcon(pointer).then(input).semantics { contentDescription = "model view" }) {
            val drawing = gpu ?: return@Canvas
            session.view.modelDraws++
            val (w, h) = size.width.roundToInt().coerceAtLeast(1) to size.height.roundToInt().coerceAtLeast(1)
            val framing = Framing(session.view.camera, w, h)
            val grid = if (session.view.grid) grids.of(framing, gridStyle, session.viewFrame()) else null
            val lit = session.view.dragging?.let(::keyOf) ?: session.view.overHandle
            val gizmo = moving.value?.takeIf { it.isNotEmpty() }?.let { gizmoOf(it, Seen(framing.camera, w, h), lit, centreColour) }
            val frame = ModelFrame(
                painted,
                sheets,
                look,
                framing,
                Backdrop(background, grid),
                hiddenLayers,
                session.view.smoothing,
                session.view,
                gizmo,
                session.view.bloom,
            )
            // Read here, so a frame made has the canvas draw again.
            if (made >= 0) {
                drawIntoCanvas {
                    drawing.draw(it.skiaCanvas, frame) {
                        made++
                        session.view.presented = true
                    }
                }
            }
        }
        if (sketching == null) PickedEdges(session, pickables, aimNow, hovered)
        SketchOverlay(session, cameraNow, width, height)
        SpaceSketchOverlay(session, cameraNow, width, height)
        SelectedSketchesOverlay(session, cameraNow, width, height)
        DatumsOverlay(session, cameraNow, width, height, (hovered as? Pick.OnDatum)?.feature, seenNow)
        CurvesOverlay(session, cameraNow, width, height)
        RegionsOverlay(session, cameraNow, width, height)
        ConstraintMarks(session, cameraNow, width, height)
        if (session.view.sketch.placing) PlacingOverlay(session.view.sketch.aimed, cameraNow, width, height)
        SizesAndHandles(session, aimNow, cameraNow, width to height, menu, grips, gestures::clickOnHandle)
        session.view.through?.let { ThroughList(session, it) }
        FailureOverlay(session, cameraNow, width, height)
        if (shown.bodies.isEmpty() && sketching == null) {
            Caption(if (session.scene.bodies.isEmpty()) "Empty part" else "Every volume is hidden", Modifier.align(Alignment.Center))
        }
    }
}

/**
 * What follows the view as it turns: the sizes on the model and the handles that drag them, and where a click would
 * reach while a handle waits for one. Read from the camera here, this alone composes again as the view turns, and only
 * while it shows something.
 */
@Composable
private fun SizesAndHandles(
    session: Session,
    aimNow: () -> Aim,
    cameraNow: () -> Camera,
    size: Pair<Int, Int>,
    menu: (Offset) -> Unit,
    grips: HandleGrips,
    clickOnHandle: (Offset, Long, Boolean) -> Boolean,
) {
    val density = LocalDensity.current
    val labelPixels = with(density) { GIZMO_LENGTH.toPx() * GIZMO_LABEL_AT }
    // What follows the view, found once for each view and edit, where whatever it depends on changes: with nothing to
    // show, a turn of the view composes nothing; with something, it is composed from what was found, never found twice.
    val found = remember(session, aimNow, labelPixels) {
        derivedStateOf<Following?>(nothingAlike) {
            val aim = aimNow()
            val over = overOf(session, aim)
            // The handles found once: on a many-sided sketch's wall each is costly, and a face's typed move reads them too.
            val handles = handlesShown(session)
            val sized = typableSizes(session, aim, over, labelPixels, handles)
            val follows = session.view.reaching != null || handles != null || drawingSizes(session).isNotEmpty() ||
                dragSize(session, sized.first).isNotEmpty() || sized.first.isNotEmpty() ||
                annotationsOf(session, sized.first, over).isNotEmpty()
            Following(follows, aim, over, sized, handles)
        }
    }.value
    if (found == null || !found.follows) {
        // Nothing on the model to open what was just made in, as a fillet that failed as made shows no size: the
        // inspector opens it, so what is typed next is still that value.
        session.view.opening?.takeIf { it.onModel == null && !session.evaluating }?.let { opening ->
            LaunchedEffect(opening) { session.view.opening = opening.copy(onModel = false) }
        }
        return
    }
    SideEffect { PanelWork.seen("SizesAndHandles") }
    val (width, height) = size
    val (_, aim, over, sized) = found
    val camera = aim.camera
    val values = session.evaluation.parameters.inScope
    val (driven, onSet) = sized
    // What was just made, evaluated, opens the value it is made around where its size shows on the model.
    session.view.opening?.takeIf { it.onModel == null && !session.evaluating }?.let { opening ->
        LaunchedEffect(opening, driven) {
            val size = driven.firstOrNull { it.label == opening.field.label && !it.measured }
            session.view.opening = opening.copy(onModel = size != null)
            size?.let { session.view.editingSize = it.key }
        }
    }
    val held = remember(session) { HeldHandles() }
    val shownHandles = held.steady(found.handles, session.view.dragging)
    // Sizes keep clear of the panels, the view cube and the action bar standing over the viewport, in its pixels.
    val panels = LocalPanelArea.current
    // And of the window's edges: a size pushed off the viewport is not drawn half out of it, under a panel there.
    val (w, h) = width.toFloat() to height.toFloat()
    val outside = listOf(
        Rect(-OUTSIDE, -OUTSIDE, 0f, h + OUTSIDE),
        Rect(w, -OUTSIDE, w + OUTSIDE, h + OUTSIDE),
        Rect(-OUTSIDE, -OUTSIDE, w + OUTSIDE, 0f),
        Rect(-OUTSIDE, h, w + OUTSIDE, h + OUTSIDE),
    )
    // A handle wins over a label: no size or note stands over the move handle, its arrows' reach round its origin.
    val gizmoArea = shownHandles?.second.orEmpty().firstOrNull { it.gizmoAxis != null && !it.ring }
        ?.let { camera.project(it.at, width, height)?.pixel }
        ?.let { at -> with(density) { GIZMO_LENGTH.toPx() }.let { reach -> Rect(Offset(at.x.toFloat(), at.y.toFloat()), reach) } }
    val covered = panels.over.values.map { it.translate(-panels.origin) } + outside + listOfNotNull(gizmoArea)
    // Sizes keep clear of the handles, foot to tip.
    // The move handle's arrows stand on an origin, never where a size goes.
    val handleSpots = shownHandles?.second.orEmpty().filter { it.gizmoAxis == null }.mapNotNull { onScreen(it, camera, width, height) }
        .map { it.at to it.along }
    Dimensions(
        annotationsOf(session, driven, over),
        camera,
        width,
        height,
        live = drawingSizes(session) + dragSize(session, driven),
        driven = driven,
        check = { size ->
            size.drive?.let(session::driveCheck)
                ?: expressionCheck(values, size.dimension)
        },
        onSet = onSet,
        avoid = handleSpots,
        covered = covered,
        editing = session.view.editingSize,
        edit = { session.view.editingSize = it },
        items = sketchSizeItems(session, menu),
        // A constraint waiting for its picks takes the geometry, never a size drawn over it.
        passive = session.view.sketch.let { it.feature != null && it.arming != null },
        typing = { session.view.reaching = null },
        // Escape discards and exits (owner): in the field a tool opened with, it cancels the tool too, not the field alone.
        escaped = { if (session.toolOpen) session.cancelTool() },
        // All a value box on the model takes live is one edit; Escape takes it all back, leaving nothing to undo.
        opened = session.typed::begin,
        closed = session.typed::end,
    )
    session.view.reaching?.let { waiting ->
        // Ctrl taken or let go, or the view moved, with the pointer still: where a click would go is found again.
        LaunchedEffect(waiting, waiting.planes, aim) {
            waiting.pointer?.let { waiting.toward = aim.reachAt(waiting.handle, it, waiting.planes) }
        }
        ReachOverlay(waiting, cameraNow, width, height, aim.planesHalf)
    }
    session.view.tool?.takeIf { it.waiting }?.let { tool ->
        tool.aimed?.let { PlaceOverlay(it, tool.from, cameraNow, width, height) }
    }
    session.view.draggedOnto?.let { PlaceOverlay(it.point to it.on, null, cameraNow, width, height) }
    // The handles over everything else: whatever is in front of one, the pointer finds the handle first.
    shownHandles?.let { (feature, handles) ->
        val actions = HandleActions(
            set = { session.dragTo(feature, it) },
            pick = { arrows -> session.tapped(feature, arrows) },
            // Dragging the origin point, the corners and edges of everything but what it moves.
            // An element's or a part's onto everything but what it holds.
            snap = { at ->
                val moving = if (feature == null) session.view.bodiesOf(session.view.selection) else emptySet()
                aimNow().snapAt(at) { body -> BodyId(body).creator != feature && BodyId(body) !in moving }
                    ?.let { (point, on) -> SnapTarget(point, on) }
            },
            snapped = { arrows, target -> session.offerLink(feature, arrows, target) },
            model = clickOnHandle,
        )
        // A picked face's handle and the move handle always show (report 305); a volume's or an element's sizes as
        // the view menu says.
        val picked = session.view.selection is Selection.Faces
        val show = session.view.handleShow
        val near = !picked && show == HandleShow.NEAR
        val shownNow = if (picked || show != HandleShow.OFF) handles else handles.filter { it.gizmoAxis != null }
        if (shownNow.isNotEmpty()) DragHandles(session, shownNow, cameraNow, width, height, actions, grips, near)
    }
}

/** What follows the view as it is seen through [aim]: whether anything does, the sizes shown, and the handles. */
private data class Following(
    val follows: Boolean,
    val aim: Aim,
    val over: (Vec3) -> Over,
    val sized: Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>,
    val handles: Pair<FeatureId?, List<Handle>>?,
)

// Two findings of nothing to follow are alike, however the view turned: one with something is never like another. The
// runtime asks it of a finding not made yet too, as null, while it checks whether a recomposition is needed (a group
// moved with a face picked: NullPointerException in the probe of report 551), which is alike to nothing.
private val nothingAlike = object : SnapshotMutationPolicy<Following?> {
    override fun equivalent(a: Following?, b: Following?) = a != null && b != null && !a.follows && !b.follows
}

/**
 * What the viewport shows now: the camera and image size, the meshes a pointer picks on, which faces it may pick, how
 * near a corner a pointer must be, in pixels, to bring a size to it, the edges and vertices it may pick, how near a
 * vertex and an edge it must be, in pixels, to pick one, and the construction geometry it may pick, where it shows.
 */
private class Picture(
    private val aimOf: () -> Aim,
    val reach: (FaceKey) -> Boolean,
    val pickables: Pickables,
    val reaches: Pair<Float, Float>,
    val datums: Pair<Map<FeatureId, DatumGeometry>, DatumReach>,
) {
    /** The view as it is when the pointer asks. */
    val aim: Aim get() = aimOf()

    /**
     * What the pointer at [at] is on: a construction point where it is seen (at a vertex, on an edge or a face; one
     * hidden behind the model only by a held press's list); else a vertex, else an edge, else a construction line or ray, else the face under it or the
     * construction plane in front of that face, whichever is nearer.
     */
    fun pickAt(at: Offset): Pick? {
        val model = pickables.pickAt(at, aim, reach, reaches.first, reaches.second)
        val datum = datumAt(datums.first, datums.second, aim, at, reaches.second)
        val point = datum != null && datums.first[datum.feature] is DatumGeometry.Point
        return when {
            datum == null -> model
            point -> Pick.OnDatum(datum.feature)
            model is Pick.OnVertex || model is Pick.OnEdge -> model
            !datum.sheet || model == null || datum.depth < faceDepthAt(at) -> Pick.OnDatum(datum.feature)
            else -> model
        }
    }

    /** How far along the pointer's ray at [at] the face it meets first is; without end where it meets none. */
    private fun faceDepthAt(at: Offset): Double =
        aim.picking.hitAt(aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second))?.second
            ?: Double.POSITIVE_INFINITY

    fun placeAt(at: Offset): SketchPlace? = placeAt(aim, at, Datums(datums.first, datums.second), reach)

    fun faceAt(at: Offset): FaceKey? {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        return aim.picking.faceAt(ray)?.takeIf(reach)
    }

    fun reachAt(handle: Handle, at: Offset, planes: Boolean): Reach? = aim.reachAt(handle, at, planes)

    /**
     * Where on the model the pointer at [at] is, for a point of a sketch in space: at a vertex, on a straight edge
     * where the pointer's ray passes nearest it, or where the ray meets a face; null off the model.
     */
    fun modelHit(at: Offset): ModelHit? {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        val face = { aim.picking.hitAt(ray)?.let { (key, depth) -> ModelHit.OnFace(ray.origin + ray.direction * depth, key) } }
        return when (val pick = pickAt(at)) {
            is Pick.OnVertex -> ModelHit.OnVertex(pick.key.vertex.position)
            is Pick.OnEdge -> nearestOnEdge(pick.key.edge, ray)?.let { ModelHit.OnEdge(it, pick.key) } ?: face()
            is Pick.OnFace -> face()
            is Pick.OnDatum, null -> null
        }
    }

    /**
     * Everything at [at] that may be picked, as the list under a held press shows it (owner reports 286 and 512): the
     * vertices and edges seen within reach, nearest first, so the first is what a click picks, the construction geometry
     * there, hidden or not, every face under it, nearest first, then the vertices and edges within reach hidden behind
     * the model.
     */
    fun everythingAt(at: Offset): List<Pick> {
        val vertices = pickables.verticesNear(at, aim, reach, reaches.first)
        val edges = pickables.edgesNear(at, aim, reach, reaches.second)
        val hiddenVertices = pickables.verticesNear(at, aim, reach, reaches.first, hidden = true) - vertices.toSet()
        val hiddenEdges = pickables.edgesNear(at, aim, reach, reaches.second, hidden = true) - edges.toSet()
        return vertices.map(Pick::OnVertex) + edges.map(Pick::OnEdge) +
            listOfNotNull(datumAt(datums.first, datums.second, aim, at, reaches.second, hidden = true)?.let { Pick.OnDatum(it.feature) }) +
            facesThrough(at).map(Pick::OnFace) + hiddenVertices.map(Pick::OnVertex) + hiddenEdges.map(Pick::OnEdge)
    }

    /**
     * The places a press held still at [at] offers to snap to, where it is on a round face (owner report 630): the
     * face's rims' centres and points, then the face, as [roundPlaces] lists them; none elsewhere.
     */
    fun placesAt(session: Session, at: Offset): List<SnapPlace> {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        val (face, depth) = aim.picking.hitAt(ray)?.takeIf { reach(it.first) } ?: return emptyList()
        return session.roundPlaces(face, ray.origin + ray.direction * depth, rimsOf(face, pickables.edges.map { it.key }))
    }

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
internal fun sizesShown(
    session: Session,
    values: Map<String, Quantity>,
    aim: Aim,
    over: (Vec3) -> Over,
    labelPixels: Float,
): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit> {
    (openSketchSizes(session, values, aim) ?: typedTurn(session, aim, labelPixels))?.let { return it }
    val feature = sizedFeature(session)
    // A selected face shows its own sizes; a selected feature all of them.
    val face = (session.view.selection as? Selection.Faces)?.faces?.singleOrNull()
    // An extrusion of a sketch selected shows its sketch's sizes and its distance, each set where it is defined.
    feature?.takeIf { face == null }?.let { session.sweptSketchSizes(it, aim.camera, aim.size) }?.let { sizes ->
        // Its sketch's sizes stand where the volume stands, carried by its own location and rotation.
        return sizes.map { it.first }.carried(session.ownMotionOf(feature.id)?.carry) to
            { size, expression -> sizes.firstOrNull { it.first.key == size.key }?.second?.invoke(expression) }
    }
    val onFace = face?.let(::onFaceOf)
    val drivenOf = { on: ((Vec3) -> Boolean)? ->
        feature?.let { made ->
            drivenSizes(
                made, values, aim.camera, on, aim::visible, over, aim.scene, session::solvedSketch, session.evaluation.tools[made.id],
                session.evaluation.frameOf(made.element), session.ownMotionOf(made.id)?.carry,
            )
        }.orEmpty()
    }
    val drivenHere = feature?.let { made ->
        drivenOf(onFace).ifEmpty {
            // A code volume's sizes its script's numbers drive, each on a face it made.
            if (face == null) session.codeSizes(made.id, { ownSizes(session, it, over) }, aim::visible) else emptyList()
        }
    }.orEmpty()
    val picked = session.view.selection
    val shown = when {
        // Picked edges or vertices show what they measure, a number of their feature that drives it standing for it
        // there, named and edited as on a face (one matcher, drivenAt).
        // What no number drives is set by moving the face that ends it, or the round face it is the radius of.
        picked is Selection.Edges || picked is Selection.Vertices -> {
            val numbered = lineSizes(session, picked).mapNotNull { drivenAt(it, drivenOf(null)) }
            val typed = session.pickedSpanSize()?.takeIf { !drawnDriven(it.annotation, numbered, blended = false) }
            keyedApart(numbered + listOfNotNull(typed))
        }
        // Several faces' main sizes, each typed into where a face moves to set it.
        face == null -> drivenHere + waitingOrigin(session, aim, labelPixels) +
            (picked as? Selection.Faces)?.faces?.takeIf { it.size > 1 }?.let { faces ->
                val main = mainOfSeveral(session, faces, over).filterNot { drawnDriven(it, drivenHere, blended = false) }
                session.pickedSizesOf(main, faces.map { it.body }.distinct())
            }.orEmpty()
        // A blend's size drawn on the picked face it made: a fillet's radius, a chamfer's distance from its edge.
        feature?.definition is BlendFeature -> drivenHere
        else -> withTyped(session, faceDriven(session, face, drivenHere, over)) { drivenOf(null) }
    }
    // Each where it was dragged to, and dragged on by its text.
    val placed = feature?.let { made -> shown.map { session.movable(made, it, aim) } } ?: shown
    return placed to { size, expression -> session.setShownSize(face, feature?.id, size, expression) }
}

/** The open sketch's dimensions, each set in the sketch; null with no sketch open. */
private fun openSketchSizes(
    session: Session,
    values: Map<String, Quantity>,
    aim: Aim,
): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>? {
    val sketching = session.view.sketch.feature ?: return null
    val sketch = sketchOf(session, sketching)
    val solved = session.evaluation.sketches[sketching]
    if (sketch == null || solved == null) return null
    val sizes = sketchSizesShown(sketch, solved, values)
    return sizes.map { it.dragged(session, sketching, aim.camera, solved.frame, aim.size) } to { size, expression ->
        sizes.firstOrNull { it.shown.key == size.key }?.let { chosen -> session.editSketch(sketching) { chosen.set(it, expression) } }
    }
}

/**
 * The angle the open move tool turns by about the line picked, while it waits for one typed: written past its ring,
 * where it opens for typing as any size does, and turning what moves by that much from where it stood as the box opened,
 * however many values are taken live on the way (owner report 609).
 */
private fun typedTurn(session: Session, aim: Aim, labelPixels: Float): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit>? {
    if (session.view.editingSize != HandleName.TURN_ABOUT_LINE || session.view.tool?.about == null) return null
    val ring = session.toolHandles()?.second?.singleOrNull { it.name == HandleName.TURN_ABOUT_LINE } ?: return null
    val (width, height) = aim.size
    val reach = gizmoReach(ring, aim.camera, width, height, labelPixels) ?: return null
    val note = Annotation.Note(ring.at + ring.direction * reach, startingAngle(0.0), fixed = true)
    return listOf(DrivenSize(HandleName.TURN_ABOUT_LINE, startingAngle(0.0), note, dimension = Dimension.ANGLE)) to
        { _, expression ->
            // Each value taken, live or on Enter, is the whole turn from where the box opened, never one more past the last.
            session.typed.back()
            session.turnBy(expression)
        }
}

/** [own] sizes of a picked face, with the size a handle clicked opened for typing, of [whole], though the face shows others (report 484). */
private fun withTyped(session: Session, own: List<DrivenSize>, whole: () -> List<DrivenSize>): List<DrivenSize> {
    val typing = session.view.editingSize?.takeIf { key -> own.none { it.key == key } } ?: return own
    return own + whole().filter { it.key == typing }
}

/**
 * The coordinate an arrow of the move handle sets, while that arrow waits for a value: written past its arrow's head,
 * where it opens for typing as any size does.
 */
private fun waitingOrigin(session: Session, aim: Aim, labelPixels: Float): List<DrivenSize> {
    val axis = HandleName.ORIGIN.indexOf(session.view.editingSize)
    val feature = (session.view.selection as? Selection.Feature)?.id?.let { id -> session.part.featureOrNull(id) }
    val written = feature?.let { originOf(it.definition) }
    val arrow = feature?.takeIf { axis >= 0 }?.let {
        originHandlesOf(it, session.evaluation.parameters.inScope, session.evaluation.frameOf(it.element)).getOrNull(axis)
    }
    val (width, height) = aim.size
    val reach = arrow?.let { gizmoReach(it, aim.camera, width, height, labelPixels) }
    if (written == null || arrow == null || reach == null) return emptyList()
    val note = Annotation.Note(arrow.at + arrow.direction * reach, Units.onModel.length(arrow.length), fixed = true)
    return listOf(DrivenSize(HandleName.ORIGIN[axis], written[axis], note))
}

/** The feature whose sizes the selection shows and edits: a selected feature, or the one that made a selected face. */
private fun sizedFeature(session: Session): Feature? {
    val id = when (val selection = session.view.selection) {
        is Selection.Feature -> selection.id
        is Selection.Faces -> selection.faces.singleOrNull()?.let { session.seenMakerOf(it) }
        // Edges and vertices the feature that made them, as a double click climbs to it; none on a composite seen whole.
        is Selection.Edges, is Selection.Vertices ->
            lastMaker(session, linePicksFaces(selection)).takeIf { session.view.inPart && !session.picksInComposite(selection) }
        else -> null
    }
    return session.part.featureOrNull(id)
}

/** The faces picked edges or vertices lie on, all of them. */
private fun linePicksFaces(selection: Selection): Set<FaceName> = when (selection) {
    is Selection.Edges -> selection.edges.flatMapTo(HashSet()) { it.faces }
    is Selection.Vertices -> selection.vertices.flatMapTo(HashSet()) { it.faces }
    else -> emptySet()
}

/** What the viewport's gestures do besides moving the view: light, ask for the menu, open, take the keyboard, and draw in a sketch. */
private class ViewportActions(
    val hover: (Pick?) -> Unit,
    val menu: (Offset) -> Unit,
    val opens: (Pick?, Selection) -> Unit,
    val press: () -> Unit,
    val sketch: () -> SketchPointer?,
    /** Whether a 3D mouse's cap is pushed. */
    val flying: () -> Boolean,
)

/**
 * A press held still at a place: the list of everything under it, to pick one through the others, a round face picked
 * listing its rims after it; where something waits for a place, on a round face, the places on it to snap to instead.
 */
private fun Session.listThrough(picture: Picture, at: Offset) {
    if (waitsForPlace) {
        picture.placesAt(this, at).takeIf { it.isNotEmpty() }?.let { places ->
            view.through = Through(at, emptyList(), places = places)
            return
        }
    }
    val found = picture.everythingAt(at)
    val picks = rimsPicked(found, picture.pickables.edges.map { it.key })?.let { (face, rims) ->
        found.flatMap { pick -> if (pick == Pick.OnFace(face)) listOf(pick) + rims.map(Pick::OnEdge) else listOf(pick) }
    } ?: found
    view.through = picks.takeIf { it.isNotEmpty() }?.let { Through(at, it, wholesOf(it)) }
}

/** A press held still in the open sketch at [at]: a round there, picked or wanted by a constraint, listed with its centre. */
private fun Session.listInSketch(sketch: SketchPointer, at: Offset): Boolean {
    val feature = view.sketch.feature ?: return false
    val items = roundSketchItems(feature, sketch.itemAt(at)).takeIf { it.isNotEmpty() } ?: return false
    view.through = Through(at, emptyList(), items = items)
    return true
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

    // The part picked whole that the primary button went down on, with the document looked at whole, which the drag moves.
    private var draggingPart: PartDrag? = null
    private var passing = false
    private var turning = false

    // Whether the button held went down on nothing of an open sketch, so the drag draws a box to pick in.
    private var boxing = false

    // Whether the button held is the primary one in an open sketch, which never moves the view, whatever it went down on.
    private var sketching = false

    // When the last click came, while it could still be the first of a double click; none after a double click, so a
    // third click starts afresh.
    private var lastClickAt: Long? = null

    // What the view turns about while it is dragged round.
    private var pivot: Vec3? = null

    // The camera an orbit drag has turned to, before it locks face-on; null while none is under way.
    private var orbiting: Camera? = null

    // How far along the view what a pan drag grabbed lies, found as it starts: it stays under the pointer.
    private var grabbed: Double? = null

    // When the primary button went down, as the pointer's events count time, and whether it was then held still long
    // enough to list what is under it.
    private var pressedAt = 0L
    private var lastAt = 0L
    private var heldStill = false
    private var lastClickWhere = Offset.Zero

    // What was selected before the last single click, which a double click's first click changes (owner report 292).
    private var selectedBefore: Selection = Selection.Empty

    // How far apart in time and place two clicks make a double click, as the pointer's own configuration says.
    private var configuration: ViewConfiguration? = null

    // What a move of the pointer asks for, hovering or dragging, done at most once a frame whatever its event rate.
    val perFrame = PerFrame()

    // The wheel's notches since the last frame, zoomed by once a frame.
    val wheelFrame = PerFrame()
    private var wheel = 0f

    @OptIn(ExperimentalComposeUiApi::class)
    suspend fun run(scope: PointerInputScope) = scope.awaitPointerEventScope {
        configuration = viewConfiguration
        while (true) {
            val event = next() ?: continue
            val change = event.changes.first()
            lastAt = change.uptimeMillis
            val at = change.position
            followCtrl(event)
            // Alt held while a part is dragged lets it pass through others, while it is held.
            passing = event.keyboardModifiers.isAltPressed
            // Ctrl held while a part free of joints is dragged turns it, while it is held.
            turning = event.keyboardModifiers.isCtrlPressed
            when (event.type) {
                PointerEventType.Press -> if (held == null && !change.isConsumed) {
                    pressedAt = change.uptimeMillis
                    pressed(buttonOf(event), at)
                }
                // Coming onto the model from over a panel is a move onto it; one a handle took is over the handle.
                PointerEventType.Move, PointerEventType.Enter -> moved(at, viewConfiguration.touchSlop, size.height, change.isConsumed)
                PointerEventType.Release -> held?.takeIf { event.button == null || it == event.button }?.let { button ->
                    // Where the pointer last was before letting go is where the drag ends up.
                    perFrame.flush()
                    released(button, at, event.keyboardModifiers.addsToSelection, change.uptimeMillis, viewConfiguration)
                }
                // A notch zooms as far on every platform: the browser reports pixels, the desktop notches.
                PointerEventType.Scroll -> {
                    // The notches of every event in a frame zoom once, about where the pointer last was.
                    wheel += event.wheelNotches()
                    val (width, height) = size.width to size.height
                    wheelFrame.offer {
                        zoom(wheel, at, width, height)
                        wheel = 0f
                    }
                }
                PointerEventType.Exit -> {
                    perFrame.drop()
                    actions.hover(null)
                    session.view.pointer = null
                }
            }
        }
    }

    /**
     * The pointer's next event; null where, waiting for it, a primary press held still as long as a long press listed
     * everything under it. Work a move asked for and kept for the next frame is done by [PerFrame.FlushEachFrame], never
     * by a timeout here: one racing an event makes Compose throw.
     */
    private suspend fun AwaitPointerEventScope.next(): PointerEvent? {
        val sketch = actions.sketch()
        // In a sketch only a round's list is offered, and a drag a press there began holds it no less still.
        val waiting = held == PointerButton.Primary && !dragging && !heldStill && (sketch != null || !draggingPoint)
        val left = (pressedAt + viewConfiguration.longPressTimeoutMillis - lastAt).coerceAtLeast(1L).takeIf { waiting }
        val wait = left ?: return awaitPointerEvent()
        withTimeoutOrNull(wait) { awaitPointerEvent() }?.let { return it }
        lastAt += wait
        heldStill = true
        if (sketch == null) session.listThrough(picture(), start) else session.listInSketch(sketch, start)
        return null
    }

    // Which button was pressed, from the buttons held where the event does not say, as the browser's may not.
    @OptIn(ExperimentalComposeUiApi::class)
    private fun buttonOf(event: PointerEvent): PointerButton = event.button ?: when {
        event.buttons.isSecondaryPressed -> PointerButton.Secondary
        event.buttons.isTertiaryPressed -> PointerButton.Tertiary
        else -> PointerButton.Primary
    }

    /** Whether Ctrl is held, as the pointer's event over the model says, for a handle waiting for a target. */
    private fun followCtrl(event: PointerEvent) {
        val over = event.type != PointerEventType.Exit && event.type != PointerEventType.Scroll
        if (over) session.view.reaching?.planes = event.keyboardModifiers.isCtrlPressed
    }

    private fun pressed(button: PointerButton, at: Offset) {
        held = button
        start = at
        last = at
        dragging = false
        draggingPoint = button == PointerButton.Primary && actions.sketch()?.grab(at) == true
        boxing = button == PointerButton.Primary && !draggingPoint && actions.sketch()?.boxesFrom(at) == true
        sketching = button == PointerButton.Primary && actions.sketch() != null
        draggingPart = if (button == PointerButton.Primary && !sketching) {
            val aim = picture().aim
            // The face under the pointer, never an edge or a vertex a few pixels off it: a press beside what is
            // picked orbits the view (report 578: the install's orbit check pressed by a picked part's edge).
            session.partDragAt(
                picture().faceAt(at)?.let(Pick::OnFace),
                aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second),
                aim.camera.facing,
            ) { point -> millimetresPerPixel(aim.camera, aim.size.first, aim.size.second, point) }
        } else {
            null
        }
        pivot = null
        orbiting = null
        grabbed = null
    }

    /**
     * The pointer moved to [at]: where it is, what it is over and what it drags all follow it once a frame, the latest
     * place winning, a drag moving by all the pointer went since the last frame, so the pointer's event rate costs
     * nothing. The event itself only keeps the work for the frame.
     */
    private fun moved(at: Offset, slop: Float, height: Int, onHandle: Boolean) {
        val button = held
        if (button != null && !dragging && (at - start).getDistance() > slop) dragging = true
        perFrame.offer {
            session.view.pointer = at
            when {
                // Over a handle, the model under it is not what the pointer is on.
                button == null && onHandle -> actions.hover(null)
                button == null -> hovered(at)
                dragging -> {
                    dragOn(button, at, height)
                    last = at
                }
                else -> last = at
            }
        }
    }

    /** What the pointer at [at], no button held, is over: lit, or where a waiting handle would go. */
    private fun hovered(at: Offset) {
        session.view.hoverPicks++
        session.view.reaching?.let {
            it.pointer = at
            it.toward = picture().reachAt(it.handle, at, it.planes)
        }
        session.view.tool?.takeIf { it.waiting }?.let { it.aimed = picture().aim.placeAt(at) }
        if (hoverWaiting(at)) return
        actions.sketch()?.hover(at) ?: run {
            // Inside a region of a selected sketch, the region is lit, not the model behind it (report 633).
            val region = picture().aim.let { selectedRegionUnder(session, it.camera, it.size, at) }
            if (session.view.regionHovered != region) session.view.regionHovered = region
            actions.hover(if (region == null) picture().pickAt(at) else null)
        }
    }

    /**
     * A drag on to [at]: what it went down on in a sketch follows it, or a box is drawn from where it began; in a sketch
     * the primary button does nothing else; a part picked whole that it went down on follows it as its joints let it;
     * else, or with another button, the view moves.
     */
    private fun dragOn(button: PointerButton, at: Offset, height: Int) {
        when {
            draggingPoint -> actions.sketch()?.dragTo(at)
            draggingPart != null -> picture().aim.let { aim ->
                session.dragPart(
                    checkNotNull(draggingPart),
                    aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second),
                    passing,
                    turning,
                )
            }
            boxing -> session.view.sketch.box = SketchBox(start, at)
            sketching -> Unit
            else -> drag(button, at - last, height)
        }
    }

    /**
     * A click let go on a handle at [at], at [time], that the model under it takes first, as though no handle were there
     * (report 345): the second click of a double click, which climbs or opens as one on the model does, the handle's
     * pick by the first let go; a click in a feature's edit context on what it can take; Shift and a click with a blend,
     * shell or draft selected. True where the model took it; else the handle picks it.
     */
    fun clickOnHandle(at: Offset, time: Long, adding: Boolean): Boolean {
        val double = configuration?.let { doubles(at, time, it) } == true
        lastClickWhere = at
        if (double) {
            lastClickAt = null
            session.view.reaching = null
            session.view.editingSize = null
            click(PointerButton.Primary, at, adding, double = true)
            return true
        }
        lastClickAt = time
        if (clickInContext(at, double = false, onHandle = true)) return true
        selectedBefore = session.view.selection
        return adding && toggleSelected(picture().pickAt(at))
    }

    /** Whether a click at [at], at [time], is the second of a double click, near enough the last in time and place. */
    private fun doubles(at: Offset, time: Long, configuration: ViewConfiguration) =
        lastClickAt?.let { time - it <= configuration.doubleTapTimeoutMillis } == true &&
            (at - lastClickWhere).getDistance() <= configuration.touchSlop

    // Whether the drag under way turns or moves the view, not a point, a box or a part.
    private val movingView get() = dragging && !draggingPoint && !boxing && !sketching && draggingPart == null

    private fun released(button: PointerButton, at: Offset, adding: Boolean, time: Long, configuration: ViewConfiguration) {
        val movedView = movingView
        if (draggingPoint) {
            actions.sketch()?.drop()
            draggingPoint = false
        }
        if (boxing) {
            if (dragging) actions.sketch()?.boxed(start, at, adding)
            boxing = false
        }
        // A part dragged is one edit; one only pressed on, a click.
        draggingPart?.let {
            session.view.partDragSays = null
            session.view.partDragSnap = null
            if (it.begun) session.endGesture()
            if (dragging) session.offerJoint(it.part, it.snapped)
        }
        // A view turned or moved looks at what is at its middle, whatever point the drag left the camera turning about.
        if (movedView) session.lookingAtMiddle(picture().aim)
        draggingPart = null
        // A press held still and let go where it went down is a click as any other, to every tool (owner report 394);
        // the list of what was under it stays open, to pick something else there.
        // A list that chooses what the press is (owner report 630) waits for its choice: letting go clicks nothing.
        val choosing = heldStill && session.view.through?.chooses == true
        heldStill = false
        if (!dragging && !choosing) {
            // Only a click takes the keyboard from the field typed in: turning, moving or zooming the view never does
            // (report 644).
            actions.press()
            val double = doubles(at, time, configuration)
            click(button, at, adding, double)
            lastClickAt = if (double) null else time
            lastClickWhere = at
        }
        held = null
    }

    private fun drag(button: PointerButton, by: Offset, height: Int) {
        session.view.viewSteps++
        session.view.camera = if (button == PointerButton.Primary) {
            // About one point for the whole drag, found as it starts.
            val about = pivot ?: orbitPivot(session, picture().aim, session.view.orbitAbout, start).also { pivot = it }
            // Turned as the pointer goes, and shown locked where that comes face-on: the drag goes on from where it turned to.
            val turned = (orbiting ?: session.view.camera).orbitedAbout(about, -by.x * ORBIT_RATE, by.y * ORBIT_RATE)
            orbiting = turned
            turned.lockedAbout(about)
        } else {
            val camera = session.view.camera
            val depth = grabbed ?: run {
                val aim = picture().aim
                (lookedAt(session, aim, start)?.let(camera::depthOf)?.takeIf { it > 0 } ?: camera.distance).also { grabbed = it }
            }
            camera.panned(by.x.toDouble(), by.y.toDouble(), height, depth)
        }
    }

    // The menu is the item's own; on nothing, the void's, as a click on nothing clears the selection.
    private fun menuOn(pick: Pick?, sketching: Boolean, at: Offset) {
        if (pick != null && !picked(session, pick)) session.view.select(pick)
        if (pick == null && !sketching) session.view.select(Selection.Empty)
        actions.menu(at)
    }

    /** What the pointer at [at] lights while something waits for it: a curve to pick, or a place for a new sketch. */
    private fun hoverWaiting(at: Offset): Boolean {
        val view = session.view
        view.pickingCurves?.let { waiting ->
            waiting.hovered = curveUnder(at)
            actions.hover(null)
        } ?: view.sketch.takeIf { it.placing }?.let { mode ->
            val aimed = picture().placeAt(at)
            mode.aimed = aimed
            actions.hover(aimed.lit())
        } ?: view.inContext?.takeIf { view.sketch.feature == null }?.let { context ->
            // In a feature's edit context the pointer lights what a click adds to it or takes away: a curve or a region
            // drawn over the model, or the model's face or edge.
            val under = underAt(at)
            context.hovered = session.inputAt(context.feature, under)
            actions.hover(under.pick.takeIf { context.hovered !is Input.Curve && context.hovered !is Input.Region })
        } ?: return false
        return true
    }

    /** What is under [at] that a feature in its edit context might act on. */
    private fun underAt(at: Offset): Under {
        val picture = picture()
        val feature = session.view.inContext?.feature
        val region = feature?.let { regionUnder(session, it, picture.aim.camera, picture.aim.size, at) }
        return Under(picture.pickAt(at), curveUnder(at), region)
    }

    /**
     * A click in a feature's edit context on something it might act on: added to it, or taken away where it has it. A
     * double click takes the whole of what is there instead, in place of what its first click did, one change in all;
     * where there is no more to take, it leaves the first click's change. A click [onHandle] takes only what lies on
     * the model under it ([inputUnderHandle]); anything else there is the handle's.
     */
    private fun clickInContext(at: Offset, double: Boolean, onHandle: Boolean = false): Boolean {
        val feature = session.view.inContext?.takeIf { session.view.sketch.feature == null }?.feature ?: return false
        val under = underAt(at)
        val whole = session.wholeAt(feature, under).takeIf { double }
        val input = whole ?: if (onHandle) session.inputUnderHandle(feature, under) else session.inputAt(feature, under)
        when {
            whole != null -> {
                if (clickChanged) session.undo()
                session.toggleInput(feature, whole)
                clickChanged = false
            }
            input != null && !double -> {
                val before = session.part
                session.toggleInput(feature, input)
                clickChanged = session.part != before
            }
        }
        return input != null
    }

    // Whether the last click in an edit context changed the feature, for a double click to take its change back.
    private var clickChanged = false

    /**
     * A click at [at] while something waits for one: a handle's target, a face, curves, or a new sketch's place; true
     * where it took the click. Waiting for curves, a click on one picks it, Shift adds it, a double click takes all
     * joined to it; a click on nothing, or the other button, is done.
     */
    private fun clickWaiting(button: PointerButton, at: Offset, adding: Boolean, double: Boolean): Boolean {
        val view = session.view
        val primary = button == PointerButton.Primary
        val reaching = view.reaching
        val face = view.pickingFace
        when {
            // A right click cancels the tool open, as Escape does: all it did taken back, and it closes (owner, 2026-11-16).
            button == PointerButton.Secondary && actions.sketch() == null && session.openTool() != null -> session.cancelTool()
            view.tool?.waiting == true -> clickMoveWaiting(primary, at)
            // The cut tool takes a plane, a flat face or a sketch's curve clicked as what it cuts with.
            view.toolTakesPicks -> if (!pickedForTool(primary, at, double)) return false
            reaching != null -> if (primary) reach(reaching, at) else view.reaching = null
            face != null -> {
                if (primary) pickedFor(face, at)
                view.pickingFace = null
            }
            view.pickingForParts != null -> {
                if (primary) session.partRepeatPicked(checkNotNull(view.pickingForParts), picture().pickAt(at))
                view.pickingForParts = null
            }
            view.pickingCurves != null -> pickedForPath(checkNotNull(view.pickingCurves).feature, primary, at, adding, double)
            view.sketch.placing -> if (primary) picture().placeAt(at)?.let(session::newSketchAt) else view.sketch.place(false)
            // With the rings shown, an edge or a construction line clicked is what they rotate about (report 609).
            primary && !double && session.turnsAboutClicked(picture().pickAt(at)) -> Unit
            else -> return false
        }
        return true
    }

    /**
     * A click at [at] for [feature]'s path: on a sketch's curve, it; else, for a path that may run along edges, the
     * model's edge there; on nothing, or with the other button, the path is done.
     */
    private fun pickedForPath(feature: FeatureId, primary: Boolean, at: Offset, adding: Boolean, double: Boolean) {
        val curve = curveUnder(at).takeIf { primary }
        val edge = (picture().pickAt(at) as? Pick.OnEdge)?.key?.takeIf { primary && curve == null && session.takesEdges(feature) }
            ?.let(::edgeReferenceOf)
        when {
            curve != null -> session.pickCurve(curve, adding, double)
            edge != null -> session.pickEdge(feature, edge, adding)
            else -> session.view.pickingCurves = null
        }
    }

    // Gives [feature], waiting for a face, what is clicked at [at]: a construction plane or line gives a mirror, a cut or a
    // pattern its plane or axis; a face what each takes of one.
    private fun pickedFor(feature: FeatureId, at: Offset) {
        val pick = picture().pickAt(at)
        val pattern = session.part.featureOrNull(feature)?.definition is PatternFeature
        when {
            pick is Pick.OnDatum -> session.datumPicked(feature, pick.feature)
            // A pattern waiting for its direction takes a straight edge; for anything else the face under it counts.
            pick is Pick.OnEdge && pattern -> session.edgePicked(feature, pick.key)
            else -> picture().faceAt(at)?.let { session.facePicked(feature, it) }
        }
    }

    /** The volume of the face, edge or corner under [at]; null over a datum or nothing. */
    private fun bodyUnder(at: Offset): BodyId? = when (val pick = picture().pickAt(at)) {
        is Pick.OnFace -> pick.key.body
        is Pick.OnEdge -> pick.key.body
        is Pick.OnVertex -> pick.key.body
        is Pick.OnDatum, null -> null
    }?.let(::BodyId)

    /** Gives the move tool what it waits for clicked at [at]: the origin, the line it rotates about, or a point. */
    private fun clickMoveWaiting(primary: Boolean, at: Offset) {
        val tool = session.view.tool ?: return
        when {
            tool.waitingFor == Waiting.ORIGIN -> {
                if (primary) picture().aim.placeAt(at)?.let { session.originTo(it.first) }
                tool.waitingFor = null
            }
            // The rotate tool takes an edge, a round face or a construction line clicked as the line it rotates about.
            tool.waitingFor == Waiting.AXIS -> {
                if (primary) session.turnAbout(picture().pickAt(at))
                tool.waitingFor = null
            }
            tool.waitingFor == Waiting.PIVOT -> {
                if (primary) picture().aim.placeAt(at)?.let { session.pivotTo(it.first) }
                tool.waitingFor = null
            }
            tool.pointing -> session.pointPicked(picture().aim.placeAt(at).takeIf { primary }, bodyUnder(at))
        }
    }

    /**
     * Gives the cut tool, or a construction way open as an operation, what is clicked at [at]: the cut what it cuts with,
     * the operation another pick, added or taken out, in any order; false where the click is not theirs.
     */
    private fun pickedForTool(primary: Boolean, at: Offset, double: Boolean): Boolean = when {
        session.view.cut != null -> cutterClicked(primary, at)
        // A sketch's curve clicked picks the sketch, for a tool waiting for one to sweep.
        primary && !double && session.view.waiting != null && curveUnder(at) != null ->
            true.also { session.view.select(Selection.Feature(checkNotNull(curveUnder(at)).sketch)) }
        primary && !double -> true.also { session.view.constructClicked(picture().pickAt(at)) }
        else -> false
    }

    /** Has the open cut tool cut with the sketch's curve, the plane or the flat face clicked at [at]; false where it is none. */
    private fun cutterClicked(primary: Boolean, at: Offset): Boolean {
        if (!primary) return false
        val curve = curveUnder(at) ?: return session.cutWithPick(picture().pickAt(at))
        session.cutWith(Cutter.OnProfile(curve.sketch))
        return true
    }

    /**
     * A click on nothing while a tool is open that works on what is selected (a move, a fillet, a chamfer, a cut): it is
     * done with, as Enter does, and closes (owner reports 590, 611: deselecting confirms, every tool alike). One waiting
     * for a pick, or a move waiting for a point, still takes the click as that pick.
     */
    private fun confirmedOnNothing(at: Offset): Boolean {
        val tool = session.openTool() ?: return false
        if (session.waitsForPick || session.view.tool?.waiting == true) return false
        if (actions.sketch() != null) return false
        if (tool is OpenTool.Operation && underAt(at).holdsAny) return false
        if (picture().pickAt(at) != null) return false
        session.leaveTool()
        return true
    }

    /** The curve of any sketch under [at], within the reach an edge is picked from. */
    private fun curveUnder(at: Offset): SketchCurveKey? =
        picture().let { curveAt(session, it.aim.camera, it.aim.size, at, it.reaches.second) }

    private fun click(button: PointerButton, at: Offset, adding: Boolean, double: Boolean) {
        val plain = button == PointerButton.Primary && !(adding || double)
        if (plain && confirmedOnNothing(at)) return
        clickOn(button, at, adding, double)
    }

    private fun clickOn(button: PointerButton, at: Offset, adding: Boolean, double: Boolean) {
        if (clickWaiting(button, at, adding, double)) return
        if (button == PointerButton.Primary && clickInContext(at, double)) return
        val pick = picture().pickAt(at)
        val sketch = actions.sketch()
        when {
            // A right click in a sketch cancels the tool in use first, an offset being placed taken back; with none, it opens the menu.
            button == PointerButton.Secondary && sketch != null && session.cancelOffsetAndStop() -> Unit
            button == PointerButton.Secondary -> menuOn(pick, sketching = sketch != null, at)
            button != PointerButton.Primary -> Unit
            // Drawing, every click places a point, however quickly it follows the one before.
            sketch != null && double && session.view.sketch.tool == SketchTool.SELECT && session.view.sketch.arming == null ->
                sketch.pickConnected(at)
            sketch != null -> sketch.click(at, adding)
            // Inside a region of a selected sketch, that region is picked as a profile, Ctrl or Shift adding it (report 633).
            !double && clickedRegion(at, adding) -> Unit
            // On an edge, its chain of linked edges; anything else climbs to what it belongs to.
            double && pick is Pick.OnEdge -> selectChain(pick.key, at, adding)
            double -> actions.opens(pick, selectedBefore)
            adding && toggleSelected(pick) -> Unit
            else -> {
                selectedBefore = session.view.selection
                session.view.select(pick, adding)
            }
        }
    }

    /** Picks the region of a selected sketch at [at], with [adding] added or taken out; false where there is none. */
    private fun clickedRegion(at: Offset, adding: Boolean): Boolean {
        val region = picture().aim.let { selectedRegionUnder(session, it.camera, it.size, at) } ?: return false
        selectedBefore = session.view.selection
        session.pickRegion(region, adding)
        return true
    }

    /**
     * Selects the chain of linked edges [key] is in ([edgeChain]), its reference plane that of a face selected before
     * the double click, if one bounds the edge, else that of the face seen under the pointer at [at]; with [adding],
     * added to what was selected before.
     */
    private fun selectChain(key: EdgeKey, at: Offset, adding: Boolean) {
        val picture = picture()
        val drawn = picture.pickables.edges
        val start = drawn.firstOrNull { it.key == key } ?: return
        val before = selectedBefore.picks
        val chain = edgeChain(start, drawn, before.faces.singleOrNull(), picture.aim.camera.facing, picture.faceAt(at))
        val edges = if (adding) (before.edges + chain).distinct() else chain
        session.view.select(if (adding) picked(before.faces, edges, before.vertices, before.datums) else picked(edges = edges))
    }

    /**
     * Shift and a click on an edge, a face or a volume with a blend, shell or draft selected, out of its edit context:
     * added to what it acts on, or taken away where it has it, as in its context (report 318); true where it took the click.
     */
    private fun toggleSelected(pick: Pick?): Boolean {
        val feature = (session.view.selection as? Selection.Feature)?.id?.takeIf { session.definitionOf(it)?.let(::facesOf) != null }
        val input = feature?.let { session.inputAt(it, Under(pick)) }?.takeIf {
            it is Input.Edge || it is Input.Edges || it is Input.Face ||
                it is Input.Volume
        }
        input?.let { session.toggleInput(checkNotNull(feature), it) }
        return input != null
    }

    /** Brings [waiting]'s size to what is clicked at [at]; a click on nothing stops waiting, one it cannot reach waits on. */
    private fun reach(waiting: Reaching, at: Offset) {
        // A ring of the move tool waits for the line to rotate about: an edge, a round face, a construction line.
        if (waiting.handle.ring) {
            session.turnAbout(picture().pickAt(at))
            session.view.reaching = null
            return
        }
        val reach = picture().reachAt(waiting.handle, at, waiting.planes)
        if (reach == null) {
            session.view.reaching = null
            return
        }
        session.bringTo(waiting, reach)
    }

    private fun zoom(wheel: Float, at: Offset, width: Int, height: Int) {
        // 3DxWare turns a cap tilted in an app it has no profile for into wheel notches too: the cap moves the view already.
        if (actions.flying()) return
        // Towards what is under the pointer, as far as it truly is: the same view zooms the same however it came there.
        val under = lookedAt(session, picture().aim, at)
        val factor = exp(wheel.toDouble() * ZOOM_RATE)
        val aim = picture().aim
        val zoomed = session.view.camera.zoomed(factor, at.x.toDouble(), at.y.toDouble(), width, height, under)
        // Zoomed and looking at what is at the middle then, as one change of the camera a frame, not two.
        session.view.camera = session.middleLookedAt(Aim(aim.scene, aim.picking, zoomed, aim.size, aim.snap))
    }
}

/** Whether [pick] is picked in [session] now. */
private fun picked(session: Session, pick: Pick): Boolean = when (pick) {
    is Pick.OnFace -> pick.key in highlightedFaces(session, session.view.selection)
    is Pick.OnEdge -> pick.key in session.view.selection.picks.edges
    is Pick.OnVertex -> pick.key in session.view.selection.picks.vertices
    is Pick.OnDatum -> pick.feature in session.pickedDatums()
}

/** Turns [session]'s view to look from [direction], easing from where it looks now by the shorter way round. */
suspend fun turnView(session: Session, direction: Vec3, right: Vec3? = null) =
    easeView(session, session.view.camera.turnedTo(direction, right), shorter = true)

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

/**
 * The drag handles the selection shows, with the feature whose sizes they drag: a selected extrusion's, with the move
 * handle at a selected feature's origin where it has one, or the one that moves a selected face of an extrusion along
 * its normal; a selected element's or part's move handle, of no feature, null. None while a sketch is open, nor
 * while the move tool waits for a click on the model.
 */
internal fun handlesShown(session: Session): Pair<FeatureId?, List<Handle>>? {
    if (session.view.sketch.feature != null) return null
    // While the move tool waits for a click on the model, point to point, a centre or an axis, its handle is not the
    // input and would only be in the way of the click: none is shown or picked until the wait ends.
    if (session.view.tool?.waiting == true) return null
    // The move tool open shows its own handle, whatever is picked, until it is applied or cancelled.
    // A size a locked parameter gives does not drag, whichever handle sets it.
    val locked = session.lockedParameters()
    session.toolHandles()?.let { (move, handles) ->
        return (move to handles.map { it.lockedBy(locked) }.filter { it.drags }).takeIf { handles.isNotEmpty() }
    }
    val values = session.evaluation.parameters.inScope
    fun of(id: FeatureId) = sizeHandlesOf(session, id)
    // A move handle dragged open stays on what was picked as it opened, whatever is picked after, until applied or cancelled.
    return when (val selection = session.view.tool?.picked?.takeIf { it != Selection.Empty } ?: session.view.selection) {
        // A feature shows the handles of its sizes; the starts of its sides show when they are picked, but for a cut or
        // an intersection, whose faces are not there to pick, which shows them all.
        is Selection.Feature ->
            // Of a size's two sides, the one turned most to the eye of those that drag: a sketched extrusion's start,
            // which its sketch moves, never hides its depth's end, from wherever it is seen.
            selection.id to towardsViewer(of(selection.id).filter { it.drags }, session.view.camera.facing) +
                placeHandles(session, selection.id) + movedFaceHandles(session, selection.id)
        is Selection.Faces -> selection.faces.singleOrNull()?.let { face ->
            if (session.view.faceRings) null to session.faceRingsOf(face) else faceHandles(session, face, ::of)
        } ?: facesHandles(session, selection.faces, locked, ::of)
        // An element, or a part among the document's parts, by its location, along its own axes from its origin.
        is Selection.Element, is Selection.Part -> null to session.locationHandlesOf(session.moversOf(selection))
        else -> null
        // A handle that cannot drag is not shown: it would only be in the way.
    }?.let { (maker, handles) ->
        maker to handles.map { it.lockedBy(locked).ownedIn(session, maker) }.filter { it.drags }
    }?.takeIf { it.second.isNotEmpty() }
}

/**
 * The handles of several picked faces together, each face's as picking it alone shows them, each pulling every picked
 * face with it (`pulledTogether`): dragged or typed, all the faces move that far along their own normals, each by what
 * moves it alone, as one change. Where the faces have different makers, each handle names its own maker in what it
 * sets, so no one maker is needed.
 */
private fun facesHandles(
    session: Session,
    faces: List<FaceKey>,
    locked: Set<String>,
    of: (FeatureId) -> List<Handle>,
): Pair<FeatureId?, List<Handle>>? {
    val each = faces.mapIndexedNotNull { index, face ->
        faceHandles(session, face, of)?.let { (maker, handles) ->
            Triple(index, maker, handles.map { it.lockedBy(locked).ownedIn(session, maker) }.filter { it.drags })
        }
    }
    if (each.isEmpty()) return null
    val maker = each.map { it.second }.distinct().singleOrNull()
    val named = each.map { (index, own, handles) ->
        own to handles.mapNotNull { handle -> (if (maker != null || own == null) handle else handle.naming(own))?.copying(of = "$index") }
    }
    // Each face's own pull: its handle along its normal, the first it shows.
    val pulls = named.mapNotNull { (own, handles) -> handles.firstOrNull()?.let { it to own } }
    return maker to named.flatMap { (own, handles) ->
        handles.map { handle -> pulledTogether(listOf(handle to own) + pulls.filter { it.first.of != handle.of }) }
    }
}

/** [this] handle setting its numbers of [feature] by name, so it needs no feature of its own; null where one cannot be named so. */
private fun Handle.naming(feature: FeatureId): Handle? {
    val terms = (moves as? Moves.Numbers)?.terms ?: return this
    val named = terms.map { term -> term.copy(number = term.number.of(feature) ?: return null) }
    return copying(moves = Moves.Numbers(named))
}

/** [this] number named as [feature]'s where it is a number of the feature it is set on; itself where it names its own; null where it cannot be named. */
private fun Target.of(feature: FeatureId): Target? = when (this) {
    is Target.Size, is Target.Origin, is Target.Point, is Target.SketchSize, is Target.SketchPoint, is Target.SketchRadius,
    is Target.Half,
    -> Target.Of(feature, this)
    is Target.Control -> Target.Of(feature, this)
    Target.Grow -> null
    is Target.Parameter, is Target.Of, is Target.FaceMove, is Target.Along, is Target.Spin, is Target.Location,
    is Target.Rotation, is Target.FaceSpin,
    -> this
}

/** [this] handle setting a parameter only where the element it sizes owns it; a shared one stays as it is (report 281). */
private fun Handle.ownedIn(session: Session, maker: FeatureId?): Handle =
    owning { named, name -> (named ?: maker)?.let { session.evaluation.owns(it, name, session.part) } ?: true }

/**
 * The handles that move [face] along its normal, as picking it alone shows them, with the feature whose numbers they
 * set: its maker's size, where that size moves it, else a face move of it. Empty where none can.
 */
internal fun faceMoveHandles(session: Session, face: FaceKey): Pair<FeatureId?, List<Handle>> =
    faceHandles(session, face) { sizeHandlesOf(session, it) }?.let { (maker, handles) ->
        val locked = session.lockedParameters()
        maker to handles.map { it.lockedBy(locked).ownedIn(session, maker) }.filter { it.drags }
    } ?: (null to emptyList())

/** The handles of [feature]'s sizes, of its sides and of its script's roles, from every side. */
private fun sizeHandlesOf(session: Session, feature: FeatureId): List<Handle> =
    session.part.features.firstOrNull { it.id == feature }?.let {
        val scope = session.evaluation.frameOf(it.element)
        val values = session.evaluation.parameters.inScope
        // What its numbers place, as it is made, stands where its own location and rotation take what it makes.
        val motion = session.ownMotionOf(feature)?.takeIf { motion -> motion != OwnMotion.NONE }
        (
            handlesOf(
                it,
                values,
                session.evaluation.sketches,
                session.view.camera.right,
                session.sweptBy(feature),
                scope,
                session.view.camera.facing,
                session.lockedParameters(),
            ) { sketch ->
                sketchOf(session, sketch)
            } + ballHandlesOf(it, values, clearOfAxes(session.view.camera), scope)
            ).map { handle -> motion?.let(handle::carried) ?: handle } +
            madeHandlesOf(it, values, session.view.shown, session.evaluation.turnOf(feature), session.evaluation.pathLengthOf(feature))
    }.orEmpty() + session.offsetHandlesOf(feature) + session.ownScriptHandlesOf(feature) + session.codeFaceHandlesOf(feature)

/** The handles of [feature]'s script's roles, where its own location and rotation take what it makes. */
private fun Session.ownScriptHandlesOf(feature: FeatureId): List<Handle> {
    val motion = ownMotionOf(feature)?.takeIf { it != OwnMotion.NONE } ?: return scriptHandlesOf(feature)
    return scriptHandlesOf(feature).map { it.carried(motion) }
}

/** The arrows that set the location of the volumes [feature] makes; none where it makes none. */
private fun locationHandles(session: Session, feature: FeatureId): List<Handle> =
    session.locationHandlesOf(session.moversOf(Selection.Feature(feature)))

/**
 * The move handle a feature picked shows: a volume's location (owner, 2026-11-18),
 * else, for what makes none, as a plane or a cut, the arrows at the origin it is drawn from.
 */
private fun placeHandles(session: Session, feature: FeatureId): List<Handle> =
    // Opened in its own context, or picking curves for it, what it picks is under the pointer, never a move handle.
    locationHandles(session, feature).takeIf { session.view.operation != feature && session.view.pickingCurves == null }.orEmpty()
        .ifEmpty { originHandles(session, feature) }

/**
 * Every handle that drags the numbers of [owner] of part [part], from every side, as a selection of it shows them but
 * for the side turned from the viewer: what a link made by snapping one of them finds it by. A feature's and an
 * element's are found in the part being edited.
 */
internal fun handlesOf(session: Session, part: PartId, owner: HandleOwner): List<Handle> = when {
    owner == HandleOwner.Part -> session.locationHandlesOf(listOf(Mover.Part(part)))
    part != session.active -> emptyList()
    // A locked parameter's size does not drag, and a shared one stays as it is, as the handles shown drag them.
    owner is HandleOwner.Feature -> session.lockedParameters().let { locked ->
        (
            sizeHandlesOf(session, owner.feature) + originHandles(session, owner.feature) + movedFaceHandles(session, owner.feature) +
                locationHandles(session, owner.feature)
            ).map { it.lockedBy(locked).ownedIn(session, owner.feature) }
    }
    owner is HandleOwner.Element -> session.locationHandlesOf(listOf(Mover.Element(owner.element)))
    owner is HandleOwner.Face -> session.locationHandlesOf(listOf(Mover.Face(owner.face, owner.body)))
    else -> emptyList()
}.filter { it.drags }

/**
 * Of a [blend]'s [handles], those on [face]: another face of it can lie on the same surface, as the halves a cut divided
 * a fillet into do, each with a size of its own once unlinked; all of them where none is on it, or it is no blend.
 */
private fun ownHandlesOn(face: FaceKey, handles: List<Handle>, blend: Boolean): List<Handle> =
    if (!blend) handles else handles.filter { Located.on(face.face, it.at) != Containment.OUTSIDE }.ifEmpty { handles }

/**
 * The handle of [face], picked on its own: what already defines the face edits it first (report 281), its maker's size,
 * [of] gives its handles, where that size moves this face, but not on a piece a cutting plane left or one piece of a
 * face a cut split, or that a tool volume's face sizes; else the face move of it, an extension or a cut, which moves it
 * alone, on its own body where that is a piece a cutting plane left, the one face move it has edited from then on.
 */
private fun faceHandles(session: Session, face: FaceKey, of: (FeatureId) -> List<Handle>): Pair<FeatureId?, List<Handle>>? =
    if (session.compositeOf(face) != null &&
        toolOf(face.body) == null
    ) {
        compositeFaceHandles(session, face)
    } else {
        madeFaceHandles(session, face, of)
    }

/**
 * The handle of [face], a face of a composite seen as one solid: it moves alone, as any face of one volume no size of
 * its own maker moves; none of the composite's children's numbers is its to set (owner, 2026-11-20).
 */
private fun compositeFaceHandles(session: Session, face: FaceKey): Pair<FeatureId?, List<Handle>>? {
    val moving = session.part.faceMoving(face.face.name, null)?.let(session.part::feature)
    return faceMoveOf(session, face, session.view.shown.meshOf(face), moving, null)?.let { (moving?.id) to listOf(it) }
}

/** The handles of [face] as the feature that made it sizes it, else a face move of it. */
private fun madeFaceHandles(session: Session, face: FaceKey, of: (FeatureId) -> List<Handle>): Pair<FeatureId?, List<Handle>>? {
    val original = session.part.originalOf(face.face.name)
    if (original != face.face.name) return copyHandles(session, face, original, of)
    val maker = makerOf(face)
    val mesh = session.view.shown.meshOf(face)
    // A tool volume's face is the cut's to size, never a face of the model to press or pull.
    val tool = toolOf(face.body) != null
    // Any face of a piece a split left, and a piece of a face a cut split in two, move alone (reports 22, 59, 250, 258); the walls one cut leaves in
    // several bodies, and a face a cut only trimmed, are their makers' to size.
    val derived = BodyId(face.body) in session.evaluation.derived
    val split = baseOf(face.face.name).value != face.face.name.value
    // A face a later feature only trimmed, as the hole notches the plate's top, is still its maker's: dragging it
    // edits that size, never adding an element where one already defines the face (report 281).
    val alone = !(derived || split)
    // A ball's surface, in however many pieces, is sized by its radius.
    // A fillet's or a chamfer's face, however a later feature cut or split it, is sized by the blend's own size, the one
    // its inspector sets, never pressed or pulled on its own: one handle, the one nearest where the face shows.
    val blend = session.part.featureOrNull(maker)?.definition is BlendFeature
    val made = ownHandlesOn(face, of(maker), blend)
    val sized = session.ballFaceHandles(face, maker, mesh)
        ?: handlesMoving(face, made, mesh).filter { it.drags }.takeIf { tool || alone || blend }.orEmpty().let { found ->
            val middle = mesh?.let { middleOf(face.face, it) }
            if (blend && middle != null) listOfNotNull(found.minByOrNull { it.at.distanceTo(middle) }) else found
        }
    if (sized.isNotEmpty() || tool || blend) return maker to sized
    return movedAloneHandles(session, face, mesh, BodyId(face.body).takeIf { derived })
}

/**
 * The handle of [face], on its own body [on] where that is a piece a cutting plane left, that moves it alone: the face
 * move of it, an extension or a cut, the one it has edited from then on; or, for a flat face of a solid read from a
 * file that no face move moves, the face's own place, held by the solid ([placingHandleOf]).
 */
private fun movedAloneHandles(session: Session, face: FaceKey, mesh: FaceMesh?, on: BodyId?): Pair<FeatureId?, List<Handle>>? {
    val moving = session.part.faceMoving(face.face.name, on)?.let(session.part::feature)
    val pressing = faceMoveOf(session, face, mesh, moving, on) ?: return null
    val placing = if (moving == null) placingHandleOf(session, face, on, pressing) else null
    return (moving?.id) to listOf(placing ?: pressing)
}

/**
 * The handle that carries flat [face] of a solid read from a file along its normal as [pressing], the handle of a new
 * extension or cut of it, would: the solid holds the face's location (Model: attributes), so a plain pull changes the
 * solid's own face and adds nothing (report 470). Its length is how far the face stands from where the file put it,
 * so it drags back past there as an extension's does, and is its distance, typed where its handle is tapped. A round
 * face keeps [pressing], which changes its radius; and so does a face the solid cannot hold the place of. Null where
 * neither holds.
 */
private fun placingHandleOf(session: Session, face: FaceKey, on: BodyId?, pressing: Handle): Handle? {
    if (face.face.surface !is Plane) return null
    val reference = FaceReference(face.face.name.value)
    val holder = session.part.locationHolderOf(reference, on)
    if ((holder?.definition as? ImportedFeature)?.fromFile != true) return null
    val mover = Mover.Face(reference, on)
    val term = Term(Target.Along(listOf(mover), pressing.direction), session.handleOf(mover) dot pressing.direction, 1.0)
    val away = session.faceLocationIn(session.document, mover) dot pressing.direction
    return Handle(
        HandleName.DISTANCE,
        pressing.at,
        pressing.direction,
        away,
        Moves.Numbers(listOf(term)),
        lying = pressing.lying,
        free = true,
        reach = pressing.reach?.let { (it.start + away)..(it.endInclusive + away) },
    )
}

/**
 * The handles of [face], a face of a pattern's or a mirror's copy: those of [original], the face it copies, standing on
 * the copy, so dragging any copy edits the original and every copy follows (owner, 2026-11-16). They are the original
 * maker's sizes that move it, else the face move of the original face where the copies follow one; none otherwise.
 */
private fun copyHandles(
    session: Session,
    face: FaceKey,
    original: FaceName,
    of: (FeatureId) -> List<Handle>,
): Pair<FeatureId?, List<Handle>>? {
    val mesh = session.view.shown.meshOf(face) ?: return null
    val middle = middleOf(face.face, mesh) ?: return null
    val normal = face.face.normalAt(middle)
    val source = session.view.shown.faces.firstOrNull { !ofAnotherPart(it.body) && it.face.name == original }
    val maker = makerOf(original)
    val sized = source?.let { key ->
        val sourceMesh = session.view.shown.meshOf(key)
        val sourceMiddle = sourceMesh?.let { middleOf(key.face, it) }
        handlesMoving(key, of(maker), sourceMesh).filter { it.drags && it.axis == null }.mapNotNull { handle ->
            sourceMiddle?.let { at -> handle.movedTo(middle, normal * sign(key.face.normalAt(at) dot handle.direction)) }
        }
    }.orEmpty()
    if (sized.isNotEmpty()) return maker to sized
    // A face moved on the original shows on the copies only where they repeat its whole volume as it is edited.
    val followed = session.part.followedOriginalOf(face.face.name) ?: return null
    val moving = session.part.faceMoving(followed)?.let(session.part::feature)
    return faceMoveOf(session, face, mesh, moving, null, followed)?.let { (moving?.id) to listOf(it) }
}

/**
 * The handles of the faces [feature] moves as their own, where it is selected: a press-pull's on the face it moved,
 * the same handle a pick of that face shows.
 */
private fun movedFaceHandles(session: Session, feature: FeatureId): List<Handle> {
    val pressing = session.part.featureOrNull(feature)?.takeIf { it.definition is FaceMoveFeature }
        ?: return emptyList()
    val definition = pressing.definition as FaceMoveFeature
    val on = definition.body
    val among = on?.let { session.view.shown.facesOf(it.value) } ?: session.view.shown.faces
    return among.filter { it.face.name.value == definition.face.value }
        .mapNotNull { face ->
            val mesh = session.view.shown.meshOf(face)
            faceMoveOf(session, face, mesh, pressing, on)
        }
}

/**
 * The press-pull handle of [face], [moving] the press-pull that moves it, its reach as far as the faces round it allow
 * where the move applies: on the body as the features before it leave it, so a blend or anything else after it follows
 * the move rather than limiting it (report 311).
 */
private fun faceMoveOf(
    session: Session,
    face: FaceKey,
    mesh: FaceMesh?,
    moving: Feature?,
    on: BodyId?,
    moves: FaceName = face.face.name,
): Handle? {
    val values = session.evaluation.parameters.inScope
    val shown = session.view.shown.body(face.body)?.body ?: return null
    // A new move goes where pressing or pulling the face puts it: after a composite whose one solid the face is of.
    val level = if (moving == null) session.faceMoveLevel(moves) else moving.element
    val before = session.view.beforeMoves.of(
        session.evaluation,
        session.part,
        BeforeMoves.Asked(face.face.name, BodyId(face.body), moving?.id, level),
    )
    // Before the move its face is where it started; as shown, the move has taken it its distance already.
    val written = (moving?.definition as? FaceMoveFeature)?.distance?.let { lengthOf(it, values) } ?: 0.0
    val distance = if (before != null) 0.0 else written
    // Unknown while it is worked out aside (report 378): the handle drags freely until then. It is worked out only once
    // the pointer is on a handle, never for a pick alone (report 552).
    val held = session.view.dragging != null
    val reach = session.view.faceReach.of(before ?: shown, face.face.name, distance, held, wanted = held || session.view.overHandle != null)
        ?: Double.NEGATIVE_INFINITY..Double.POSITIVE_INFINITY
    return faceMoveHandleOf(face, mesh, moving, values, reach, on, moves)
}

/** The move handle at [feature]'s origin, where it has one. */
private fun originHandles(session: Session, feature: FeatureId): List<Handle> {
    val found = session.part.featureOrNull(feature) ?: return emptyList()
    val values = session.evaluation.parameters.inScope
    val scope = session.evaluation.frameOf(found.element)
    // A plane's arrow stands where the plane is drawn, about the model's middle, wherever its origin is.
    val plane = session.evaluation.datums[feature] as? DatumGeometry.Plane ?: return originHandlesOf(found, values, scope)
    val centre = DatumReach.of(session).centreOf(plane)
    return originHandlesOf(found, values, scope).map { it.movedTo(centre) }.ifEmpty { normalHandleOf(found, values, plane.frame, centre) }
}

/** Of the handles that set one size from either side, the one whose arrow points most towards the viewer. */
private fun towardsViewer(handles: List<Handle>, facing: Vec3): List<Handle> =
    handles.groupBy(::sizeLabelOf).values.map { pair -> pair.maxBy { it.direction dot facing } }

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
    val matched = own.mapNotNull { size -> drivenAt(size, driven) ?: session.codeDriven(face, size) }
    // What no number drives is set by moving the face it ends on, as a face move (report 371); a radius by moving the
    // round face it is the radius of.
    val moved = own.filterIsInstance<Annotation.Span>().filter { span -> matched.none { sameSize(it.annotation, span) } }
        .mapIndexedNotNull { index, span -> session.faceSpanSize(face, span, index) } +
        own.filterIsInstance<Annotation.Radius>().filter { radius -> matched.none { sameRadius(it.annotation, radius) } }
            .mapIndexedNotNull { index, radius -> session.faceRadiusSize(face, radius, index) }
    val waiting = session.view.editingSize?.let { label -> driven.firstOrNull { it.label == label } }?.takeIf { w ->
        matched.none {
            it.label ==
                w.label
        }
    }
    return keyedApart(matched + moved + listOfNotNull(waiting))
}

/** A picked face's own sizes, as the view is set: its main ones, or every edge's. */
private fun ownSizes(session: Session, face: FaceKey, over: (Vec3) -> Over): List<Annotation> {
    // Worked out once a frame: the sizes edited in place and those only shown both ask, and placing each casts rays.
    val key = listOf(face, over, session.view.faceSizes, session.view.camera)
    session.view.ownSizesLast?.takeIf { it.first == key }?.let { return it.second }
    return ownSizesOf(session, face, over).also { session.view.ownSizesLast = key to it }
}

private fun ownSizesOf(session: Session, face: FaceKey, over: (Vec3) -> Over): List<Annotation> {
    // Every edge's sizes are worked out only where they are shown: each finds its outward side by a point-in-face test,
    // which a turning frame of the overall sizes never needs (motor encoder, a face picked: BenchFrameProbe 2026-11-17).
    val all = {
        annotate(face, session.view.camera.target - session.view.camera.eye, notation = Units.onModel).filterNot {
            it is Annotation.Note
        }
    }
    if (session.view.faceSizes != FaceSizes.OVERALL) return all()
    return mainSizes(face, over, session.view.camera.up, Units.onModel) ?: all()
}

/**
 * What the selection shows besides the sizes a feature drives: one face's sizes, overall or edge by edge as the view
 * is set, placed by what [over] says they would be drawn over, only its area where [driven] sizes of its feature stand
 * for its edges; or what relates two faces, most telling first, as the least distance between them; or what picked
 * edges or vertices measure; or what lies between two picks of different kinds; or the net volume of volumes picked.
 */
internal fun annotationsOf(
    session: Session,
    driven: List<DrivenSize> = emptyList(),
    over: (Vec3) -> Over = { Over.AIR },
): List<Annotation> = when (val picked = session.view.selection) {
    // A length or a distance typed where it is drawn is drawn once, as the size to type.
    is Selection.Edges -> lineSizes(session, picked).filterNot { size -> drawnDriven(size, driven, blended = false) }.let { shown ->
        // Two edges show the least distance between them within their ends too, where what is shown is not it.
        picked.edges.takeIf { it.size == 2 }?.let { (a, b) ->
            withLeast(session.view.shown, Pick.OnEdge(a), Pick.OnEdge(b), shown, Units.onModel)
        } ?: shown
    }
    is Selection.Vertices -> lineSizes(session, picked).filterNot { size -> drawnDriven(size, driven, blended = false) }
    // Any two picks, construction geometry among them, show the least distance between them (owner's ask).
    is Selection.Mixed -> (picked.each() + picked.datums.map(Pick::OnDatum)).takeIf { it.size == 2 }?.let { (a, b) ->
        withLeast(session.view.shown, a, b, between(a, b, Units.onModel), Units.onModel, session.evaluation.datums)
    }.orEmpty()
    // A part picked whole, the document looked at whole, says how it can still move, over its middle.
    is Selection.Part -> session.freedomShown(picked.id) + session.partDragSnapShown()
    // Two parts picked whole show the least clearance between them. A clash is a warning, its overlap drawn, never
    // written on the model (owner report 573).
    is Selection.Rows -> session.partClearanceShown()
    Selection.Empty -> emptyList()
    // How much space volumes picked take up is read in the inspector, never written on the model.
    else -> facesShow(session, (picked as? Selection.Faces)?.faces.orEmpty(), driven, over)
}

/** What picked edges or vertices measure, as they are drawn: lengths, radii, angles, distances, where a vertex stands. */
private fun lineSizes(session: Session, picked: Selection): List<Annotation> = when (picked) {
    is Selection.Edges -> edgeSizes(
        picked.edges,
        { key -> session.view.shown.facesOf(key.body).filter { it.face.name in key.faces } },
        session.view.camera.facing,
        Units.onModel,
    )
    is Selection.Vertices -> vertexSizes(picked.vertices, Units.onModel)
    else -> emptyList()
}

/** What picked [faces] show besides the [driven] sizes, placed by what [over] says they would be drawn over. */
private fun facesShow(session: Session, faces: List<FaceKey>, driven: List<DrivenSize>, over: (Vec3) -> Over): List<Annotation> =
    when (faces.size) {
        // Its own sizes, but those a number drives, which are drawn to be edited; and its area.
        1 -> {
            val face = faces.single()
            val blended = session.part.featureOrNull(makerOf(face))?.definition is BlendFeature
            ownSizes(session, face, over).filterNot { size -> drawnDriven(size, driven, blended) }
        }
        0 -> emptyList()
        // What relates the two, most telling first, then as many of their main sizes as leave the whole readable.
        // Those that a value typed sets stand with the sizes to edit.
        // One that a value typed sets, as the angle between faces sharing an edge, is drawn once, as that size.
        2 -> mainOfSeveral(session, faces, over).filterNot { drawnDriven(it, driven, blended = false) } +
            drawnRelations(session).filter { it.move == null }.mapNotNull { it.drawn }.filterNot { drawn ->
                driven.any {
                    it.annotation ==
                        drawn
                }
            }
        // Their main sizes, one for each size two of them share by an edge.
        else -> mainOfSeveral(session, faces, over).filterNot { drawnDriven(it, driven, blended = false) }
    }

/** Several picked [faces]' main sizes, as many as leave the whole readable beside what relates two of them. */
private fun mainOfSeveral(session: Session, faces: List<FaceKey>, over: (Vec3) -> Over): List<Annotation> {
    val room = MOST_SIZES - if (faces.size == 2) drawnRelations(session).size else 0
    return mainSizesOf(faces, over, session.view.camera.up, Units.onModel).take(room)
}

// At most this many sizes stand on several picked faces at once (owner report 372).
private const val MOST_SIZES = 4

/**
 * What relates planes [one] and [other], written in [notation]: the distance between them where they are parallel, from
 * [middle] on the first square across to the second; or the angle between them, drawn as an arc where they meet, nearest
 * [middle] and [otherMiddle], from the first round to the second. Null where the arc would have no size.
 */
internal fun planesRelation(one: Plane, middle: Vec3, other: Plane, otherMiddle: Vec3, notation: Notation): Annotation? {
    val (normal, otherNormal) = one.frame.z to other.frame.z
    if ((normal cross otherNormal).length <= PARALLEL) {
        val across = otherNormal * other.signedDistance(middle)
        return Annotation.Span(middle, middle - across, null, notation.length(across.length))
    }
    val line = (normal cross otherNormal).normalized()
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
internal fun faceMiddle(key: FaceKey): Vec3 {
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

// Edges: near black over every body colour, a little over a pixel wide.
private val EDGES = Rgb(14, 15, 18)
private val EDGE_WIDTH = 1.1.dp

// How near the pointer must be to a sketch's point or curve to reach it.
private val SKETCH_REACH = 8.dp

// How near a corner the pointer must be to bring a size to the corner rather than to the point under it.
private val CORNER_SNAP = 10.dp

// How near a vertex, and an edge, the pointer must be to pick it rather than the face under it.
private val VERTEX_REACH = 8.dp
private val EDGE_REACH = 5.dp

// How near an edge or a vertex the pointer must be to pick it while the document is looked at whole.
private val OUTSIDE_VERTEX_REACH = 2.dp
private val OUTSIDE_EDGE_REACH = 2.dp

// How far past the viewport's edges what stands outside it reaches, as sizes see it.
private const val OUTSIDE = 10_000f

/**
 * The picking structures made for the scene last shown: the same scene shown again has them as they are, and the next
 * takes what is unchanged from them.
 */
internal class LastPicks {
    private var picking: Pair<Scene, Picking>? = null
    private var pickables: Pair<Scene, Pickables>? = null

    /** How many times picking structures have been made for a scene. */
    var made = 0
        private set

    fun pickingOf(scene: Scene): Picking = picking?.takeIf { it.first === scene }?.second
        ?: Picking(scene, picking?.second).also {
            picking = scene to it
            made++
        }

    fun pickablesOf(scene: Scene): Pickables = pickables?.takeIf { it.first === scene }?.second
        ?: Pickables(scene, pickables?.second).also {
            pickables = scene to it
            made++
        }
}

/** Where on the straight [edge] [ray] passes nearest it; null for an edge that is not straight. */
private fun nearestOnEdge(edge: dittocad.kernel.topology.Edge, ray: dittocad.viewport.Ray): Vec3? {
    if (edge.curve !is dittocad.kernel.geometry.Line) return null
    val start = edge.startVertex.position
    val along = edge.endVertex.position - start
    val length = along.length.takeIf { it > 0.0 } ?: return null
    val u = along / length
    val w = start - ray.origin
    val b = u dot ray.direction
    val across = 1 - b * b
    // The point along the edge nearest the ray's line; for a ray along the edge, its start.
    val t = if (across < 1e-12) 0.0 else (b * (w dot ray.direction) - (w dot u)) / across
    return start + u * t.coerceIn(0.0, length)
}
