// It places handles on the part's own faces, which are drawn where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoColors
import com.isycat.compose.ditto.HeldList
import com.isycat.compose.ditto.gridLine
import com.isycat.compose.ditto.gridX
import com.isycat.compose.ditto.gridY
import com.isycat.compose.ui.listenForWheelNotches
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.PatternFeature
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.OwnMotion
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.filletRunOf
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
import dittocad.viewport.InPart
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Picking
import dittocad.viewport.Ray
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.depthOf
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import dittocad.viewport.inPart
import dittocad.viewport.lockedAbout
import dittocad.viewport.standingAlong
import dittocad.viewport.standingAt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The model view, filling its place: the part drawn, the face under the pointer lit, the selection highlighted with
 * its sizes. A click picks a face (Shift adds or removes one), a double click [opens] what was clicked, given what was
 * selected before its first click; the right button asks for the [menu] there; dragging with the left button orbits,
 * with the middle or right button pans, and the wheel zooms towards the pointer. Two fingers move the view and zoom it.
 */
@Composable
fun Viewport(session: Session, menu: (Offset) -> Unit, opens: (Pick?, Selection) -> Unit, modifier: Modifier = Modifier) {
    SideEffect { PanelWork.seen(Language.spoken.viewport()) }
    val colors = Ditto.colors
    val grips = remember(session) { HandleGrips() }
    val pinched = remember(session) { arrayOfNulls<ViewportGestures>(1) }
    // Over all that stands in the view, so a finger on a handle or a size pinches too.
    val fingers = Modifier.pinchSteps(
        givesWay = {
            grips.giveWay()
            pinched[0]?.giveWay()
        },
        over = { pinched[0]?.fingersLeft() },
    ) { pinched[0]?.pinched(it) }
    BoxWithConstraints(modifier.background(colors.surface).clipToBounds().then(fingers).handleGrips(session, grips)) {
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
        val datumsShown = shownDatums(session)
        val planes = datumsShown.filterValues { it is DatumGeometry.Plane }
        val rasters = rememberRasters(planes.values.mapNotNullTo(LinkedHashSet()) { (it as DatumGeometry.Plane).image?.picture })
        val sketched = session.view.sketch.feature?.let { session.evaluation.sketches[it]?.frame }
        val sheets = remember(planes, datumReach, rasters, sketched) {
            planes.values.map { datumReach.sheetOf(it as DatumGeometry.Plane, rasters::get, sketched) }
        }
        // The GPU draws the scene as it is shown: where the platform has none, nothing of the model is drawn.
        val gpu = LocalModelDrawing.current
        SideEffect { session.view.painting = shown }
        val painted = session.view.painted
        // Each made from the last, so a change remakes only what it changed: a move, the moved body's alone.
        // Kept with the view, not with this place on the screen: coming back from another tab makes nothing again.
        val lastPicks = session.view.picks
        val picking = remember(shown) { lastPicks.pickingOf(shown) }
        val pickables = remember(shown) { lastPicks.pickablesOf(shown) }
        // What the pointer looks things up in, made off the window's thread as the scene arrives: body trees always,
        // the open part's solids while in a part, and other parts' solids and large faces' triangle trees on demand as
        // the pointer reaches them.
        val coldHover = remember(picking) { Channel<Pair<Offset, Ray>>(Channel.CONFLATED) }
        val inPart = session.view.inPart
        LaunchedEffect(pickables, inPart) {
            pickables.warm(openOnly = true, inPart = inPart) { work -> withContext(offWindow) { work() } }
        }
        LaunchedEffect(picking) { withContext(offWindow) { picking.warmBodies { isActive } } }
        val snaps = remember(shown) { lastPicks.snapsOf(shown) }
        LaunchedEffect(snaps) { withContext(offWindow) { snaps.warm { isActive } } }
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
        // While a sketch is open the part is its backdrop: faded, and out of the pointer's reach; so are the other parts
        // while one is edited. Drawing in 3D, its points are held to the faces, edges and corners clicked, so the model
        // stays in reach.
        val inSpace = sketching != null && session.view.sketch.threeD
        val reach = if (sketching == null || inSpace) session.view.reacher() else PicksReach.NONE
        val failed = session.failedFaces()
        val lineWidth = with(density) { EDGE_WIDTH.toPx().toDouble() }
        val pickedFeature = (session.view.selection as? Selection.Feature)?.id
        val sheetColours = planes.map { (it, plane) ->
            val lit = it == pickedFeature || it == (hovered as? Pick.OnDatum)?.feature
            val image = (plane as DatumGeometry.Plane).image
            if (image != null && image.picture in rasters) return@map imageTint(lit, colors)
            sheetColour(
                lit,
                colors,
                session.cuts(it),
                it in session.view.hiddenDatums,
            )
        }
        val tangentEdges = session.view.tangentEdges
        val blackLevel = session.view.blackLevel
        val drawnAs = listOf(lineWidth, sheetColours, tangentEdges, blackLevel)
        val look =
            remember(painted, picked, whole, pointed, colors, editing, sketching, inSpace, part, inPart, failed, drawnAs) {
                val highlights = Highlights(picked, pointed, failed, whole)
                val marks = marksOf(painted, highlights, reach, colors, session.view.seesThrough(), session.view.marksKept)
                Look(marks, EDGES, lineWidth, sheetColours, tangentEdges, blackLevel)
            }
        val corner = with(density) { CORNER_SNAP.toPx() }
        val aims =
            remember(shown, picking, snaps, width, height, corner) {
                ByCamera { seen -> Aim(shown, picking, seen, width to height, corner, snaps) }
            }
        val aimNow = remember(aims) { { aims.of(session.view.camera) } }
        val surface = gpu as? ModelSurface
        // Overlays drawn over the model follow the camera of the picture shown in this frame (CAD-143), never a newer
        // camera the GPU has not finished yet; they fall back to the live camera where no shared picture is shown.
        val shownCameraNow = remember(session, surface) {
            if (surface == null) {
                cameraNow
            } else {
                { surface.shownCamera(session.view, session.viewFrame()) ?: session.view.camera }
            }
        }
        val shownAims = remember(aims, surface) {
            if (surface == null) aims else ByCamera { seen -> Aim(shown, picking, seen, width to height, corner, snaps) }
        }
        val shownAimNow = remember(shownAims, shownCameraNow) {
            if (surface == null) aimNow else ({ shownAims.of(shownCameraNow()) })
        }
        val shownSeenNow = remember(shownAimNow) { { at: Vec3 -> shownAimNow().visible(at) } }
        // Looked at whole, a click is for a part: an edge or a vertex is picked with the pointer on it, else the face under
        // it picks its part whole (report 592; on the RC buggy, an edge a few pixels off took most clicks on a face).
        val reaches = with(density) {
            if (inPart) VERTEX_REACH.toPx() to EDGE_REACH.toPx() else OUTSIDE_VERTEX_REACH.toPx() to OUTSIDE_EDGE_REACH.toPx()
        }
        // Construction geometry is picked as the model is, but not while a sketch is open.
        val datums = if (sketching == null) datumsShown else emptyMap()
        val datumIndex = remember(datums, datumReach) { DatumIndex(datums, datumReach) }
        val current by rememberUpdatedState(
            Picture(aimNow, reach, pickables, reaches, datumIndex) { at, ray -> coldHover.trySend(at to ray) },
        )
        DisposableEffect(session, width, height) {
            val places = { picture: dittocad.exchange.picture.Picture, at: Offset? ->
                session.imagePlaceAt(session.view.camera, width to height, picture, at, at?.let(current::laysImageAt))
            }
            session.view.images.placesImage = places
            onDispose { if (session.view.images.placesImage === places) session.view.images.placesImage = null }
        }
        LaunchedEffect(picking) {
            for ((at, ray) in coldHover) {
                if (withContext(offWindow) { picking.warmAlong(ray) } && session.view.pointer == at) {
                    session.view.hovering = current.pickAt(at, hovering = true)
                }
            }
        }
        val reachPx = with(density) { SKETCH_REACH.toPx() }
        val sketchPointer by rememberUpdatedState(
            sketching?.let {
                SketchPointer(session, it, cameraNow, width to height, reachPx) { at -> current.modelHit(at) }
            },
        )
        // A lock tapped shows at once where the next point would go, without waiting for the pointer to move.
        LaunchedEffect(session.view.sketch.spaceLock) { session.view.sketch.spacePointer?.let { sketchPointer?.hover(it) } }
        val home = LocalHome.current
        val motion = LocalMotion.current
        val listColors by rememberUpdatedState(colors)
        val actions =
            ViewportActions(hover = {
                session.view.hovering = it
            }, menu = menu, opens = opens, press = { home?.requestFocus() }, sketch = { sketchPointer }, flying = {
                motion?.input?.moving == true
            })
        val gestures = remember(session) { ViewportGestures(session, { current }, actions, colors = { listColors }) }
        SideEffect { pinched[0] = gestures }
        motion?.let { motion ->
            FlyEachFrame(session, motion) {
                orbitPivot(session, current.aim, current.pickables, session.view.orbitAbout, session.view.pointer)
            }
        }
        remember { listenForWheelNotches() }
        val input = Modifier.pointerSteps(session, holdMillis = { gestures.holdMillis(this) }) { gestures.on(this, it) }
        val hiddenLayers = hiddenLayers(session)
        val background = colors.surface.toRgb()
        // Painted from the camera as it is when the frame is drawn.
        val gridStyle = GridStyle(
            with(density) { GRID_PIXELS.toPx() },
            with(density) { GRID_LINE.toPx() },
            colors.gridLine,
            colors.gridX,
            colors.gridY,
        )
        val grids = remember { Grids() }
        val gridField = rememberGridField(session, painted)
        val pointer = if (session.view.overHandle != null) PointerIcon.Hand else pointerOf(session)
        // Where the GPU shows the model on a surface of its own, that surface lies under everything drawn here.
        (gpu as? ModelSurface)?.Host(Modifier.fillMaxSize())
        // Counts the frames the GPU has made off the window's thread.
        var made by remember { mutableIntStateOf(0) }
        // The move handle, drawn in the model by the GPU: its handles found once for each edit, laid out for each frame.
        val moving = remember(session) {
            derivedStateOf {
                val found = session.handlesKept.found?.takeIf { it.hasOrigin } ?: return@derivedStateOf null
                session.view.movingChecks++
                found.seenBy(session.view.camera)?.second?.filter { it.movesOrigin }
            }
        }
        val centreColour = colors.onSurface
        Canvas(
            Modifier.fillMaxSize().pointerHoverIcon(pointer).then(input).semantics {
                contentDescription = Language.spoken.modelView()
            },
        ) {
            val drawing = gpu ?: return@Canvas
            session.view.modelDraws++
            val w = size.width.roundToInt().coerceAtLeast(1)
            val h = size.height.roundToInt().coerceAtLeast(1)
            val framing = Framing(session.view.camera, w, h)
            if (framing.camera != session.view.lastDrawnCamera) {
                session.view.turnedDraws++
                session.view.lastDrawnCamera = framing.camera
            }
            val field = gridField.value
            val viewFrame = session.viewFrame()
            val grid = if (session.view.gridVisible && (field != null || !session.view.gridRoundParts)) {
                grids.of(
                    Framing(session.view.worldCamera, w, h),
                    gridStyle.copy(opacity = session.view.gridOpacity),
                    field,
                    grids.drawnFrom(viewFrame),
                )
            } else {
                null
            }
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
                viewFrame,
            )
            // Read here, so a frame made has the canvas draw again.
            if (made >= 0) {
                drawIntoCanvas {
                    drawing.draw(it.skiaCanvas, frame) {
                        made++
                        // The empty scene a file shows while it opens is not its model reaching the screen.
                        if (painted.bodies.isNotEmpty()) session.view.presented = true
                    }
                }
            }
        }
        CarriedImage(session, shownCameraNow, width, height)
        if (session.view.images.scaling != null) ScaleLineOverlay(session, shownCameraNow, width, height)
        // Each overlay composed only while it shows something: one left out is not composed again as the model changes
        // under it, as each step of a drag changes it (PERF-72).
        if (sketching == null && edgesPicked(session, pickables, hovered)) PickedEdges(session, pickables, shownAimNow, hovered)
        if (sketching != null) {
            SketchOverlay(session, shownCameraNow, width, height)
            SpaceSketchOverlay(session, shownCameraNow, width, height)
        }
        // While a tool waits for a profile, every sketch is drawn to click, those picked marked region by region.
        if (!regionsShown(session) && sketchesDrawn(session).isNotEmpty()) SelectedSketchesOverlay(session, shownCameraNow, width, height)
        if (datumsShown.isNotEmpty()) {
            DatumsOverlay(session, shownCameraNow, width, height, (hovered as? Pick.OnDatum)?.feature, shownSeenNow)
        }
        if (curvesShown(session)) CurvesOverlay(session, shownCameraNow, width, height)
        if (regionsShown(session)) RegionsOverlay(session, shownCameraNow, width, height)
        // Under the marks and sizes, so that they stay on top of it and take their own clicks.
        if (sketching != null) SketchChosenHandle(session, shownCameraNow, width, height) { sketchPointer }
        if (sketching != null) ConstraintMarks(session, shownCameraNow, width, height)
        if (session.view.sketch.placing) {
            PlacingOverlay(session.view.sketch.aimed, shownCameraNow, width, height)
        } else {
            session.view.through?.plane?.let {
                PlacingOverlay(SketchPlace.OnPlane(it), shownCameraNow, width, height, shownAimNow().planesHalf)
            }
        }
        SizesAndHandles(session, shownAimNow, shownCameraNow, width to height, menu, grips, gestures::clickOnHandle)
        if (session.view.through != null) ClosesOnEscape(session.view.held::close)
        HeldList(session.view.held)
        if (session.failing.isNotEmpty()) FailureOverlay(session, shownCameraNow, width, height)
        val empty = shown.bodies.isEmpty() && rasters.isEmpty()
        if (empty && sketching == null && !session.offersAStart()) {
            Caption(
                if (session.scene.bodies.isEmpty()) Language.spoken.emptyPart() else Language.spoken.everyVolumeIsHidden(),
                Modifier.align(Alignment.Center),
            )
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
    val arrowPixels = with(density) { FACE_ARROW.toPx() }
    // What follows the view: the sizes and handles found once for what is selected and made (Session.sizesKept,
    // Session.handlesKept), each placed for this view. With nothing to show, a turn of the view composes nothing.
    val found = remember(session, aimNow, labelPixels, arrowPixels) {
        derivedStateOf<Following?>(nothingAlike) {
            val sizes = session.sizesKept.found
            val handles = session.handlesKept.found
            val mayFollow =
                session.view.reaching != null || session.view.sketch.madeInput != null || handles != null ||
                    sizes !== EMPTY_SIZES || session.view.sketch.feature != null || session.view.dragging != null ||
                    session.view.tool != null || session.view.images.scaling != null
            if (!mayFollow) return@derivedStateOf null
            session.view.followingChecks++
            val aim = aimNow()
            val over = overOf(session, aim)
            // A face picked and the open tool keep theirs (Session.handlesStay); the rest stand only on faces the eye sees.
            val shown = handles?.seenBy(aim.camera)
                ?.let { (feature, all) -> feature to if (session.handlesStay) all else aim.inSight(all, arrowPixels) }
            val sized = sizes.at(SizeView(aim.camera, aim.size, aim::visible, over, labelPixels))
            val follows =
                session.view.reaching != null || session.view.sketch.madeInput != null || shown != null ||
                    drawingSizes(session).isNotEmpty() ||
                    dragSize(session, sized.driven, aim.camera).isNotEmpty() || sized.driven.isNotEmpty() || sized.notes.isNotEmpty()
            Following(follows, aim, sized, shown)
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
    val (_, aim, sized) = found
    val camera = aim.camera
    val values = session.evaluation.parameters.inScope
    val (driven, typed) = session.typedApart(sized.driven)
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
    val live = listOfNotNull(typed) + drawingSizes(session) + dragSize(session, driven, camera)
    if (sized.notes.isNotEmpty() || live.isNotEmpty() || driven.isNotEmpty()) {
        // Sizes keep clear of the panels, the view cube and the action bar standing over the viewport, in its pixels.
        val panels = LocalViewRoom.current
        val places = LocalPanelPlaces.current
        // And of the window's edges: a size pushed off the viewport is not drawn half out of it, under a panel there.
        val outside = remember(width, height) {
            val w = width.toFloat()
            val h = height.toFloat()
            listOf(
                Rect(-OUTSIDE, -OUTSIDE, 0f, h + OUTSIDE),
                Rect(w, -OUTSIDE, w + OUTSIDE, h + OUTSIDE),
                Rect(-OUTSIDE, -OUTSIDE, w + OUTSIDE, 0f),
                Rect(-OUTSIDE, h, w + OUTSIDE, h + OUTSIDE),
            )
        }
        // A handle wins over a label: no size or note stands over the move handle, its arrows' reach round its origin.
        val gizmoArea = shownHandles?.second.orEmpty().firstOrNull { it.gizmoAxis != null && !it.ring }
            ?.let { camera.project(it.at, width, height)?.pixel }
            ?.let { at -> with(density) { GIZMO_LENGTH.toPx() }.let { reach -> Rect(Offset(at.x.toFloat(), at.y.toFloat()), reach) } }
        val covered =
            (panels.over.values + places?.covered.orEmpty()).map { it.translate(-panels.origin) } + outside +
                listOfNotNull(gizmoArea)
        // Sizes keep clear of the handles, foot to tip.
        // The move handle's arrows stand on an origin, never where a size goes.
        val handleSpots = shownHandles?.second.orEmpty().filter { it.gizmoAxis == null }.mapNotNull { onScreen(it, camera, width, height) }
            .map { it.at to it.along }
        Dimensions(
            sized.notes,
            camera,
            width,
            height,
            live = live,
            liveEditing = if (typed != null || session.view.images.scaling?.typing != null) {
                0
            } else {
                session.view.sketch.drawingInput?.dimensionIndex
            },
            liveField = { if (session.view.images.scaling == null) DrawingSizeField(session) else ScaleLengthField(session) },
            driven = driven,
            lock = sized.lock,
            unlock = { session.view.unlockOffer = it },
            check = { size ->
                size.drive?.let(session::driveCheck)
                    ?: expressionCheck(values, size.dimension)
            },
            onSet = sized.set,
            avoid = handleSpots,
            covered = covered,
            editing = session.view.editingSize,
            edit = { session.view.editingSize = it },
            items = sketchSizeItems(session, menu),
            // A constraint waiting for its picks takes the geometry, never a size drawn over it.
            passive = session.view.sketch.let { it.feature != null && (it.arming != null || it.tool != SketchTool.SELECT) },
            typing = {
                session.view.reaching = null
                session.view.startingHold?.letGo()
            },
            // Escape discards and exits: in the field a tool opened with, it cancels the tool too, not the field alone.
            // The length of the line an image is scaled by goes back alone: the line is still there to measure.
            escaped = {
                session.view.images.scaling?.putBack() ?: run { if (!session.endWait() && session.toolOpen) session.cancelTool() }
            },
            // All a value box on the model takes live is one edit; Escape takes it all back, leaving nothing to undo.
            opened = {
                session.typed.beginSize()
                session.view.images.scaling?.opened()
            },
            closed = session.typed::end,
            still = session.view.turning == null,
            // A value just made opens in the inspector where its size has nowhere to stand on the model.
            unplaced = {
                // Let go on the model first: that lets go of what was just made too, which opens again in the inspector.
                val opening = session.view.opening
                session.view.editingSize = null
                opening?.takeIf { it.onModel == true }?.let { session.view.opening = it.copy(onModel = false) }
            },
        )
    }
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
        // A picked face's handle, the open tool's and the move handle always show (report 305); a volume's or an
        // element's sizes as the view menu says.
        val stay = session.handlesStay
        val show = session.view.handleShow
        val near = !stay && show == HandleShow.NEAR
        val shownNow = if (stay || show != HandleShow.OFF) handles else handles.filter { it.gizmoAxis != null }
        if (shownNow.isNotEmpty()) DragHandles(session, shownNow, cameraNow, width, height, actions, grips, near)
    }
}

/** What follows the view as it is seen through [aim]: whether anything does, the sizes shown, and the handles. */
private data class Following(val follows: Boolean, val aim: Aim, val sized: SizesSeen, val handles: Pair<FeatureId?, List<Handle>>?)

// Two findings of nothing to follow are alike, however the view turned: one with something is never like another. The
// runtime asks it of a finding not made yet too, as null, while it checks whether a recomposition is needed (a group
// moved with a face picked: NullPointerException in the probe of report 551), which is alike to nothing.
private val nothingAlike = object : SnapshotMutationPolicy<Following?> {
    override fun equivalent(a: Following?, b: Following?) = (a == null || !a.follows) && (b == null || !b.follows)
}

/**
 * What the viewport shows now: the camera and image size, the meshes a pointer picks on, which faces it may pick, how
 * near a corner a pointer must be, in pixels, to bring a size to it, the edges and vertices it may pick, how near a
 * vertex and an edge it must be, in pixels, to pick one, and the construction geometry it may pick, where it shows.
 */
internal class Picture(
    private val aimOf: () -> Aim,
    val reach: (FaceKey) -> Boolean,
    val pickables: Pickables,
    val reaches: Pair<Float, Float>,
    val datums: DatumIndex,
    private val warmFace: (Offset, Ray) -> Unit = { _, _ -> },
) {
    /** The view as it is when the pointer asks. */
    val aim: Aim get() = aimOf()

    /**
     * What the pointer at [at] is on: a construction point where it is seen (at a vertex, on an edge or a face; one
     * hidden behind the model only by a held press's list); else a vertex, else an edge, else a construction line or ray, else the face under it or the
     * construction plane in front of that face, whichever is nearer. With [hovering], only of the bodies whose edges
     * and trees are made already, as the pointer passing over makes none of them on the window's thread (the RC
     * buggy's first hover back in a part, 2026-11-26); a click finds every one.
     */
    fun pickAt(at: Offset, hovering: Boolean = false): Pick? {
        val coldBefore = if (hovering) aim.picking.coldHits else 0
        val model = pickables.pickAt(at, aim, reach, reaches.first, reaches.second, builtOnly = hovering)
        val near = datums.near(aim, at, reaches.second)
        val datum = datumAt(near, datums.reach, aim, at, reaches.second)
        val point = datum != null && near[datum.feature] is DatumGeometry.Point
        val picked = when {
            datum == null -> model
            point -> Pick.OnDatum(datum.feature)
            model is Pick.OnVertex || model is Pick.OnEdge -> model
            !datum.sheet || model == null || datum.covers(faceDepthAt(at, hovering)) -> Pick.OnDatum(datum.feature)
            else -> model
        }
        if (hovering && aim.picking.coldHits > coldBefore) warmFace(at, aim.rayAt(at))
        return picked
    }

    /** How far along the pointer's ray at [at] the face it meets first is; without end where it meets none. */
    private fun faceDepthAt(at: Offset, warmOnly: Boolean): Double =
        aim.picking.hitAt(aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second), warmOnly)?.second
            ?: Double.POSITIVE_INFINITY

    fun planesAt(at: Offset) = Datums(datums.near(aim, at, 0f), datums.reach)

    fun placeAt(at: Offset): SketchPlace? = placeAt(aim, at, planesAt(at), reach)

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
            is Pick.OnVertex -> ModelHit.OnVertex(aim.scene.asDrawn(pick.key).position, pick.key.body)
            is Pick.OnEdge -> nearestOnEdgeDrawn(pick.key, ray)?.let { ModelHit.OnEdge(it, pick.key) } ?: face()
            is Pick.OnFace -> face()
            is Pick.OnDatum, null -> null
        }
    }

    /**
     * Everything at [at] that may be picked, as the list under a held press shows it: the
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
            datumsAt(datums.near(aim, at, reaches.second), datums.reach, aim, at, reaches.second, hidden = true)
                .map { Pick.OnDatum(it.feature) } +
            facesThrough(at).map(Pick::OnFace) + hiddenVertices.map(Pick::OnVertex) + hiddenEdges.map(Pick::OnEdge)
    }

    /**
     * The places a press held still at [at] offers to snap to, where it is on a round face (regression case 630): the
     * face's rims' centres and points, then the face, as [roundPlaces] lists them; none elsewhere.
     */
    fun placesAt(session: Session, at: Offset): List<SnapPlace> {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        val (face, depth) = aim.picking.hitAt(ray)?.takeIf { reach(it.first) } ?: return emptyList()
        return session.roundPlaces(face, ray.origin + ray.direction * depth, rimsOf(face, pickables.edgesOf(face.body).map { it.key }))
    }

    /**
     * Everything under a press held still at [at], as [everythingAt] lists it, as places to snap to: a vertex itself,
     * the point of an edge nearest the press, the point of a face the press is over; construction geometry is not a place.
     */
    fun placesThrough(session: Session, at: Offset): List<SnapPlace> {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        val depths = aim.picking.hitsAlong(ray).toMap()
        val over = ray.origin + ray.direction * (depths.values.minOrNull() ?: (aim.camera.target - ray.origin).dot(ray.direction))
        val found = everythingAt(at).mapNotNull { pick ->
            when (pick) {
                is Pick.OnVertex -> Triple(pick, aim.scene.asDrawn(pick.key).position, Snapped.VERTEX) to pick.key.body
                is Pick.OnEdge -> {
                    val drawn = aim.scene.asDrawn(pick.key)
                    val point = nearestOnEdgeDrawn(pick.key, ray) ?: drawn.pointAt(drawn.parameterOf(over))
                    Triple(pick, point, Snapped.EDGE) to pick.key.body
                }
                is Pick.OnFace -> depths[pick.key]?.let { Triple(pick, ray.origin + ray.direction * it, Snapped.FACE) to pick.key.body }
                is Pick.OnDatum -> null
            }
        }
        val names = distinct(found.map { (place, _) -> describe(session, selectionOf(place.first)).orEmpty() })
        return found.zip(names).map { (found, name) ->
            val (place, body) = found
            SnapPlace(name, place.second, place.third, BodyId(body), selectionOf(place.first))
        }
    }

    /**
     * The point of [key]'s edge nearest [ray], where it is drawn: the ray gone back to where the edge's volume stands
     * through its key, the point found there carried where it is drawn; null as [nearestOnEdge] finds none.
     */
    private fun nearestOnEdgeDrawn(key: EdgeKey, ray: Ray): Vec3? {
        val drawn = aim.scene.asDrawn(key)
        return nearestOnEdge(key.edge, Ray(drawn.standingAt(ray.origin), drawn.standingAlong(ray.direction), ray.from))?.let(drawn::drawnAt)
    }

    /** Every face under [at] that may be picked, nearest first, those behind others too. */
    fun facesThrough(at: Offset): List<FaceKey> {
        val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
        return aim.picking.hitsAlong(ray).map { it.first }.filter(reach)
    }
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

/** A press held still in the open sketch at [at]: a round there, picked or wanted by a constraint, listed with its centre. */
private fun Session.listInSketch(sketch: SketchPointer, at: Offset, colors: DittoColors) {
    val feature = view.sketch.feature ?: return
    val items = roundSketchItems(feature, sketch.itemAt(at)).takeIf { it.isNotEmpty() } ?: return
    view.underHeld.show(Through(at, emptyList(), items = items)) { rowsUnder(it, colors) }
}

/**
 * The pointer's gestures over the viewport, one at a time: hover, click, double click, drags and the wheel. While a
 * sketch is open, hovering, clicking and dragging its free points go to the sketch.
 */
private class ViewportGestures(
    private val session: Session,
    private val picture: () -> Picture,
    private val actions: ViewportActions,
    /** The colours a held press's list draws its rows' icons in. */
    private val colors: () -> DittoColors,
) {
    private var held: PointerButton? = null
    private var start = Offset.Zero
    private var last = Offset.Zero
    private var dragging = false

    // Whether the button held went down on a sketch's point, so the drag moves the point rather than the view.
    private var draggingPoint = false

    // Whether the button held went down on an end of the line an image is scaled by, so the drag moves that end.
    private var draggingEnd = false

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

    // What was selected before the last single click, which a double click's first click changes (regression case 292).
    private var selectedBefore: Selection = Selection.Empty

    // How far apart in time and place two clicks make a double click, as the pointer's own configuration says.
    private var configuration: ViewConfiguration? = null
    private val wheelZoom = WheelZoom(session)

    /**
     * A step of the pointer: hover, press, drag, release and the wheel, its moves and turns once a frame (pointerSteps),
     * so the pointer's event rate costs nothing.
     */
    fun on(scope: PointerSteps, step: PointerStep) {
        ViewportTrace.saw(step.kind, step.consumed, held != null, dragging)
        configuration = scope.viewConfiguration
        lastAt = step.uptimeMillis
        val at = step.position
        if (step.kind == StepKind.HELD_STILL) {
            heldStill = true
            val sketch = actions.sketch()
            if (sketch == null) session.listThrough(picture(), start, colors()) else session.listInSketch(sketch, start, colors())
            return
        }
        followCtrl(step)
        // Alt held while a part is dragged lets it pass through others, while it is held.
        passing = step.keyboardModifiers.isAltPressed
        // Ctrl held while a part free of joints is dragged turns it, while it is held.
        turning = step.keyboardModifiers.isCtrlPressed
        when (step.kind) {
            StepKind.PRESS -> if (held == null && !step.consumed) {
                pressedAt = step.uptimeMillis
                pressed(buttonOf(step), at)
            }
            // Coming onto the model from over a panel is a move onto it; one a handle took is over the handle.
            StepKind.MOVE, StepKind.ENTER -> moved(at, scope.dragSlop(step.type), scope.size.height, step.consumed)
            StepKind.RELEASE -> held?.takeIf { step.button == null || it == step.button }?.let { button ->
                released(button, at, step.keyboardModifiers.addsToSelection, step.uptimeMillis, scope.viewConfiguration)
            }
            // A notch zooms as far on every platform: the browser reports pixels, the desktop notches. The notches of
            // every event in a frame zoom once, about where the pointer last was.
            StepKind.SCROLL -> zoom(step, at, scope.size.width, scope.size.height)
            StepKind.EXIT -> {
                actions.hover(null)
                session.view.pointer = null
            }
            else -> Unit
        }
    }

    /**
     * How long after a primary press it is held still enough to list everything under it, while it may be: in a sketch
     * only a round's list is offered, and a drag a press there began holds it no less still.
     */
    fun holdMillis(scope: PointerSteps): Long? {
        val sketch = actions.sketch()
        val waiting = held == PointerButton.Primary && !dragging && !heldStill && (sketch != null || !draggingPoint)
        return scope.viewConfiguration.longPressTimeoutMillis.takeIf { waiting }
    }

    // Which button was pressed, from the buttons held where the event does not say, as the browser's may not.
    private fun buttonOf(step: PointerStep): PointerButton = step.button ?: when {
        step.buttons.isSecondaryPressed -> PointerButton.Secondary
        step.buttons.isTertiaryPressed -> PointerButton.Tertiary
        else -> PointerButton.Primary
    }

    /** Whether Ctrl is held, as the pointer's step over the model says, for a handle waiting for a target. */
    private fun followCtrl(step: PointerStep) {
        val over = step.kind != StepKind.EXIT && step.kind != StepKind.SCROLL
        if (over) session.view.reaching?.planes = step.keyboardModifiers.isCtrlPressed
    }

    private fun pressed(button: PointerButton, at: Offset) {
        held = button
        start = at
        last = at
        dragging = false
        draggingPoint = button == PointerButton.Primary && actions.sketch()?.grab(at) == true
        boxing = button == PointerButton.Primary && !draggingPoint && actions.sketch()?.boxesFrom(at) == true
        // With a line to draw on an image, the primary button draws, as in a sketch.
        val scaling = session.view.images.scaling.takeIf { button == PointerButton.Primary }
        draggingEnd = scaling?.grab(picture().reaches.first, awayFrom(at)) == true
        sketching = button == PointerButton.Primary && (actions.sketch() != null || scaling != null)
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
        OrbitStarts.log?.pressed()
    }

    /**
     * The pointer moved to [at], once a frame at most: where it is, what it is over and what it drags follow it, a drag
     * moving by all the pointer went since the frame before. A turn of the view starts from nothing where the pointer
     * left the [slop] about where it was pressed, however far past it the frame's moves took it: the way within the
     * slop never turns it.
     */
    private fun moved(at: Offset, slop: Float, height: Int, onHandle: Boolean) {
        val button = held
        val away = (at - start).getDistance()
        if (button != null && !dragging && away > slop) {
            dragging = true
            session.view.held.close()
            if (button == PointerButton.Primary) last = start + (at - start) * (slop / away)
            if (movingView) OrbitStarts.log?.leftDeadZone()
        }
        session.view.pointer = at
        when {
            // Over a handle, the model under it is not what the pointer is on.
            button == null && (onHandle || session.view.overHandle != null) -> actions.hover(null)
            button == null -> hovered(at)
            dragging -> {
                dragOn(button, at, height)
                last = at
            }
            else -> last = at
        }
    }

    /** What the pointer at [at], no button held, is over: lit, or where a waiting handle would go. */
    private fun hovered(at: Offset) {
        session.view.hoverPicks++
        session.view.images.scaling?.let {
            it.pointer = spotAt(at)
            return actions.hover(null)
        }
        session.view.reaching?.let {
            it.pointer = at
            it.toward = picture().reachAt(it.handle, at, it.planes)
        }
        session.view.tool?.takeIf { it.waiting }?.let { it.aimed = picture().aim.placeAt(at) }
        if (hoverWaiting(at)) return
        actions.sketch()?.hover(at) ?: run {
            // On a point of a selected sketch, the point is lit; else inside a region of one, the region is; not the model
            // behind it (report 633, CON-03).
            val waits = session.awaitsSketches
            val point = if (waits) null else sketchPointUnder(at)
            val region = when {
                waits -> waitingRegionAt(at)
                point != null -> null
                else -> picture().aim.let { selectedRegionUnder(session, it.camera, it.size, at) }
            }
            if (session.view.sketchPointHovered != point) session.view.sketchPointHovered = point
            if (session.view.regionHovered != region) session.view.regionHovered = region
            actions.hover(if (region == null && point == null) picture().pickAt(at, hovering = true) else null)
        }
    }

    /**
     * A drag on to [at]: what it went down on in a sketch follows it, or a box is drawn from where it began; in a sketch
     * the primary button does nothing else; a part picked whole that it went down on follows it as its joints let it;
     * else, or with another button, the view moves.
     */
    private fun dragOn(button: PointerButton, at: Offset, height: Int) {
        when {
            draggingEnd -> spotAt(at)?.let { session.view.images.scaling?.dragTo(it) }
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
        if (boxing) {
            if (dragging) actions.sketch()?.boxed(start, at, adding)
            boxing = false
        }
        val onEnd = draggingEnd
        endDrag()
        // A press held still and let go where it went down is a click as any other, to every tool (regression case 394);
        // the list of what was under it stays open, to pick something else there.
        // A list that chooses what the press is (regression case 630) waits for its choice: letting go clicks nothing.
        val choosing = heldStill && session.view.through?.chooses == true
        heldStill = false
        if (!dragging && !choosing && !onEnd) clicked(button, at, adding, time, configuration)
        session.view.held.letGo()
        held = null
    }

    /** Ends the drag under way where it stands: a point or a part moved is one edit, a view moved looks at its middle. */
    private fun endDrag() {
        val movedView = movingView
        if (draggingEnd) {
            if (dragging) session.scaleEndDropped()
            draggingEnd = false
        }
        if (draggingPoint) {
            actions.sketch()?.drop()
            draggingPoint = false
        }
        // A part dragged is one edit; one only pressed on, a click.
        draggingPart?.let {
            session.view.partDragSays = null
            session.view.partDragSnap = null
            if (it.begun) session.endGesture()
            if (dragging) it.snapped?.let { snapped -> session.offerJoint(it.part, snapped) }
        }
        // A view turned or moved looks at what is at its middle, whatever point the drag left the camera turning about.
        if (movedView) session.lookingAtMiddle(picture().aim)
        draggingPart = null
    }

    /**
     * A second finger came down: what the first began ends where it stands, and is no click. A box or an arc being drawn
     * is given up.
     */
    fun giveWay() {
        lastClickAt = null
        grabbed = null
        if (held == null) return
        session.view.sketch.box = null
        session.view.sketch.arcing = null
        boxing = false
        endDrag()
        session.view.held.close()
        session.view.held.letGo()
        heldStill = false
        held = null
    }

    /** The last finger of a pinch has left: the view looks at what is at its middle, as after any drag. */
    fun fingersLeft() {
        grabbed = null
        session.lookingAtMiddle(picture().aim)
    }

    /**
     * The view pinched: two fingers move and zoom it with what was between them as they came down staying there; a
     * touchpad zooms it as the wheel does, towards what is under the pointer.
     */
    fun pinched(pinch: PinchStep) {
        // As with the wheel, a cap pushed moves the view already.
        if (actions.flying()) return
        val aim = aimNow(picture().aim.size)
        if (!pinch.fingers) {
            session.view.camera = wheelZoom.step(aim, 0f, -ln(pinch.zoom), pinch.at)
            return
        }
        session.view.viewSteps++
        val depth = grabbed ?: depthAt(aim, pinch.at - pinch.moved)
        session.view.camera = aim.camera.pinched(pinch, aim.size.first, aim.size.second, depth)
        grabbed = depth / pinch.zoom
    }

    /** How far along [aim]'s view what is under [at] lies. */
    private fun depthAt(aim: Aim, at: Offset): Double =
        session.viewPointAt(aim, at)?.let(aim.camera::depthOf)?.takeIf { it > 0 } ?: aim.camera.distance

    private fun clicked(button: PointerButton, at: Offset, adding: Boolean, time: Long, configuration: ViewConfiguration) {
        val starting = session.view.startingHold
        if (starting != null && button == PointerButton.Primary) {
            // The first click sets the distance and applies nothing, wherever it is; what is typed next still goes into it.
            starting.letGo()
            lastClickAt = null
            return
        }
        // Only a click takes the keyboard from the field typed in: turning, moving or zooming the view never does
        // (report 644).
        actions.press()
        val double = doubles(at, time, configuration)
        click(button, at, adding, double)
        lastClickAt = if (double) null else time
        lastClickWhere = at
    }

    private fun drag(button: PointerButton, by: Offset, height: Int) {
        session.view.viewSteps++
        // The first step of the drag that moves the view, once a drag: what its start is logged by.
        if (pivot == null && grabbed == null) OrbitStarts.log?.moved(button == PointerButton.Primary, behindOf(session))
        session.view.camera = if (button == PointerButton.Primary) {
            // About one point for the whole drag, found as it starts.
            val about = pivot ?: picture().let { orbitPivot(session, it.aim, it.pickables, session.view.orbitAbout, start) }
                .also { pivot = it }
            // Turned as the pointer goes, and shown locked where that comes face-on: the drag goes on from where it turned to.
            val turned = (orbiting ?: session.view.camera).orbitedAbout(about, -by.x * ORBIT_RATE, by.y * ORBIT_RATE)
            orbiting = turned
            turned.lockedAbout(about)
        } else {
            val camera = session.view.camera
            val depth = grabbed ?: depthAt(picture().aim, start).also { grabbed = it }
            camera.panned(by.x.toDouble(), by.y.toDouble(), height, depth)
        }
    }

    // The menu is the item's own; on nothing, the void's, as a click on nothing clears the selection. While a tool is open
    // or drawing, what is picked is the tool's, and the menu opens over it with nothing changed.
    private fun menuOn(pick: Pick?, sketching: Boolean, at: Offset) {
        val mode = session.view.sketch
        val drawing = sketching && (mode.tool != SketchTool.SELECT || mode.arming != null)
        if (session.openTool() != null || drawing) return actions.menu(at)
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
                if (clickChanged) session.undo(asTool = true)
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
     * where it took the click. A click on nothing leaves it waiting, but for curves: there a click on one picks it,
     * Shift adds it, a double click takes all joined to it, and a click on nothing is done. The other buttons are never
     * its own: the right one opens the menu, the wait going on under it.
     */
    private fun clickWaiting(button: PointerButton, at: Offset, adding: Boolean, double: Boolean): Boolean {
        if (button != PointerButton.Primary) return false
        val view = session.view
        val reaching = view.reaching
        val face = view.pickingFace
        when {
            view.images.scaling != null -> spotAt(at)?.let { session.scaleClicked(it, picture().reaches.first, awayFrom(at)) }
            // A handle waiting for a click goes first, the innermost layer: a click on the model brings it there.
            reaching != null -> reach(reaching, at)
            view.tool?.waiting == true -> clickMoveWaiting(at)
            // The cut tool takes a plane, a flat face or a sketch's curve clicked as what it cuts with.
            view.toolTakesPicks -> if (!pickedForTool(at, double)) return false
            face != null -> if (pickedFor(face, at)) view.pickingFace = null
            view.pickingForParts != null ->
                picture().pickAt(at)?.let { session.partRepeatPicked(checkNotNull(view.pickingForParts), it) }
            view.pickingCurves != null -> pickedForPath(checkNotNull(view.pickingCurves).feature, at, adding, double)
            view.sketch.placing -> picture().placeAt(at)?.let(session::newSketchAt)
            // With the rings shown, an edge or a construction line clicked is what they rotate about (report 609).
            !double && session.turnsAboutClicked(picture().pickAt(at)) -> Unit
            else -> return false
        }
        return true
    }

    /**
     * A click at [at] for [feature]'s path: on a sketch's curve, it; else, for a path that may run along edges, the
     * model's edge there; on nothing, the path is done.
     */
    private fun pickedForPath(feature: FeatureId, at: Offset, adding: Boolean, double: Boolean) {
        val curve = curveUnder(at)
        val edge = (picture().pickAt(at) as? Pick.OnEdge)?.key?.takeIf { curve == null && session.takesEdges(feature) }
            ?.let(session::pickedEdgeReference)
        val region = if (curve == null && edge == null) {
            picture().aim.let { regionUnder(session, feature, it.camera, it.size, at) }
                ?.let { session.inputAt(feature, Under(null, region = it)) }
        } else {
            null
        }
        when {
            curve != null -> session.pickCurve(curve, adding, double)
            edge != null -> session.pickEdge(feature, edge, adding)
            region != null -> session.toggleInput(feature, region)
            else -> session.stopPickingCurves()
        }
    }

    // Gives [feature], waiting for a face, what is clicked at [at]: a construction plane or line gives a mirror, a cut or a
    // pattern its plane or axis; a face what each takes of one. Whether there was anything there to give.
    private fun pickedFor(feature: FeatureId, at: Offset): Boolean {
        val pick = picture().pickAt(at)
        val pattern = session.part.featureOrNull(feature)?.definition is PatternFeature
        val rotation = session.view.pickingAxisOf
        when {
            // A face rotation's Axis field waiting: an edge, a round face or a construction line sets its axis.
            rotation != null -> session.axisPicked(feature, rotation, pick, picture().faceAt(at))
            pick is Pick.OnDatum -> session.datumPicked(feature, pick.feature)
            // A pattern waiting for its direction takes a straight edge; for anything else the face under it counts.
            pick is Pick.OnEdge && pattern -> session.edgePicked(feature, pick.key)
            else -> picture().faceAt(at)?.let { session.facePicked(feature, it) }
        }
        return pick != null
    }

    /** The spot of the image being scaled by a line that is under [at], and how far others are from there on the screen. */
    private fun spotAt(at: Offset) = picture().aim.let { session.scaleSpot(at, it.camera, it.size) }

    private fun awayFrom(at: Offset) = picture().aim.let { session.scaleSpotAway(at, it.camera, it.size) }

    /** The volume of the face, edge or corner under [at]; null over a datum or nothing. */
    private fun bodyUnder(at: Offset): BodyId? = when (val pick = picture().pickAt(at)) {
        is Pick.OnFace -> pick.key.body
        is Pick.OnEdge -> pick.key.body
        is Pick.OnVertex -> pick.key.body
        is Pick.OnDatum, null -> null
    }?.let(::BodyId)

    /** Gives the move tool what it waits for clicked at [at]: the origin, the line it rotates about, or a point; on nothing, it waits on. */
    private fun clickMoveWaiting(at: Offset) {
        val tool = session.view.tool ?: return
        val place = picture().aim.placeAt(at)
        when {
            tool.waitingFor == Waiting.ORIGIN -> place?.let {
                session.originTo(it.first)
                tool.waitingFor = null
            }
            // The rotate tool takes an edge, a round face or a construction line clicked as the line it rotates about.
            tool.waitingFor == Waiting.AXIS -> if (session.turnAbout(picture().pickAt(at))) tool.waitingFor = null
            tool.waitingFor == Waiting.PIVOT -> place?.let {
                session.pivotTo(it.first)
                tool.waitingFor = null
            }
            tool.pointing -> if (place != null) session.pointPicked(place, bodyUnder(at))
        }
    }

    /**
     * Gives the cut tool, or a construction way open as an operation, what is clicked at [at]: the cut what it cuts with,
     * the operation another pick, added or taken out, in any order; false where the click is not theirs.
     */
    private fun pickedForTool(at: Offset, double: Boolean): Boolean = when {
        session.view.cut != null -> cutterClicked(at)
        // A region clicked is picked alone, for a tool waiting for a sketch; a sketch's curve picks the sketch whole.
        !double && waitingRegionAt(at) != null -> true.also { session.pickWaitingRegion(checkNotNull(waitingRegionAt(at))) }
        !double && session.view.waiting != null && curveUnder(at) != null ->
            true.also { session.view.select(session.besideWaiting(Selection.Feature(checkNotNull(curveUnder(at)).sketch))) }
        !double -> true.also { session.view.constructClicked(picture().pickAt(at)) }
        else -> false
    }

    /** The region a click at [at] picks for a tool waiting for a sketch ([waitingRegionUnder]); null where none waits. */
    private fun waitingRegionAt(at: Offset): Input.Region? {
        if (!session.awaitsSketches) return null
        return picture().let { waitingRegionUnder(session, it.aim.camera, it.aim.size, at, curveUnder(at)) }
    }

    /** Has the open cut tool cut with the sketch's curve, the plane or the flat face clicked at [at]; false where what is there is none. */
    private fun cutterClicked(at: Offset): Boolean {
        val curve = curveUnder(at) ?: return picture().pickAt(at).let { it == null || session.cutWithPick(it) }
        session.cutWith(Cutter.OnProfile(curve.sketch))
        return true
    }

    /**
     * A click on nothing while a tool is open that works on what is selected (a move, a fillet, a chamfer, a cut): it is
     * done with, as Enter does, and closes (deselecting confirms, every tool alike). One waiting
     * for a pick, or a move waiting for a point, still takes the click as that pick.
     */
    private fun confirmedOnNothing(at: Offset): Boolean {
        val tool = session.openTool()?.takeIf { it.applies } ?: return false
        if (session.waitsForPick || session.view.tool?.waiting == true || session.view.reaching != null) return false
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
            button == PointerButton.Secondary -> menuOn(pick, sketching = sketch != null, at)
            button != PointerButton.Primary -> Unit
            // Drawing, every click places a point, however quickly it follows the one before.
            sketch != null && double && session.view.sketch.tool == SketchTool.SELECT && session.view.sketch.arming == null ->
                sketch.pickConnected(at)
            sketch != null -> sketch.click(at, adding)
            // On a point of a selected sketch, that point is picked, as construction ways take points (CON-03).
            !double && clickedSketchPoint(at, adding) -> Unit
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

    /** The point of a selected sketch under [at], within the reach a vertex is picked at. */
    private fun sketchPointUnder(at: Offset): SketchPointAt? =
        picture().let { picture -> selectedSketchPointUnder(session, picture.aim.camera, picture.aim.size, at, picture.reaches.first) }

    /** Picks the point of a selected sketch at [at], with [adding] added or taken out; false where there is none. */
    private fun clickedSketchPoint(at: Offset, adding: Boolean): Boolean {
        val point = sketchPointUnder(at) ?: return false
        selectedBefore = session.view.selection
        session.pickSketchPoint(point, adding)
        return true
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
        val drawn = picture.pickables.edgesOf(key.body)
        val start = picture.pickables.drawn(key) ?: return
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
            it is Input.Edge || it is Input.Edges || it is Input.Face || it is Input.Profile ||
                it is Input.Volume
        }
        input?.let { session.toggleInput(checkNotNull(feature), it) }
        return input != null
    }

    /** Brings [waiting]'s size to what is clicked at [at]; a click on nothing, or on what it cannot reach, waits on. */
    private fun reach(waiting: Reaching, at: Offset) {
        // A ring of the move tool waits for the line to rotate about: an edge, a round face, a construction line.
        if (waiting.handle.ring) {
            if (session.turnAbout(picture().pickAt(at))) session.view.reaching = null
            return
        }
        picture().reachAt(waiting.handle, at, waiting.planes)?.let { session.bringTo(waiting, it) }
    }

    private fun zoom(step: PointerStep, at: Offset, width: Int, height: Int) {
        // 3DxWare turns a cap tilted in an app it has no profile for into wheel notches too: the cap moves the view already.
        if (actions.flying()) return
        session.view.camera = wheelZoom.step(aimNow(width to height), step.notches, 0f, at)
    }

    /** What the pointer is aimed at in a view of [size] as the camera is now, which may be newer than the picture's. */
    private fun aimNow(size: Pair<Int, Int>): Aim {
        val aim = picture().aim
        val camera = session.view.camera
        return if (aim.camera == camera && aim.size == size) aim else Aim(aim.scene, aim.picking, camera, size, aim.snap, aim.snaps)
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
    easeView(session, session.view.camera.turnedTo(direction, right))

/** Eases [session]'s view from where it looks now to look as [to] does, round the vertical the shorter way. */
private suspend fun easeView(session: Session, to: Camera) {
    val from = session.view.camera
    val yaw = ((to.yaw - from.yaw) % FULL_TURN + FULL_TURN + PI) % FULL_TURN - PI
    animate(0f, 1f, animationSpec = tween(TURN_MILLIS, easing = FastOutSlowInEasing)) { t, _ ->
        session.view.camera = from.copy(yaw = from.yaw + yaw * t, pitch = from.pitch + (to.pitch - from.pitch) * t)
    }
    // Exactly there at the end, so a view turned to a face looks straight at it and, with ortho faces, is parallel.
    session.view.camera = from.copy(yaw = to.yaw, pitch = to.pitch, turnedToFace = to.turnedToFace)
}

/**
 * Whether the handles shown stay whole wherever they stand and whatever the view menu says: a picked face's (report 305),
 * and the open tool's, as Scale's, which stands at the origin inside the volume it scales and is what its drag needs.
 */
private val Session.handlesStay: Boolean get() = view.selection is Selection.Faces || view.tool != null

/**
 * [handlesShown] found for what is selected and made, whichever way the view looks: of a size's two sides, the one
 * turned most to the eye is chosen as the view turns ([FoundHandles.facing]), and nothing else is found again.
 */
internal fun handlesFound(session: Session): FoundHandles? {
    if (session.view.sketch.feature != null) return null
    // The line drawn on an image is what is dragged while it is scaled by one.
    if (session.view.images.scaling != null) return null
    // While the move tool waits for a click on the model, point to point, a centre or an axis, its handle is not the
    // input and would only be in the way of the click: none is shown or picked until the wait ends.
    if (session.view.tool?.waiting == true) return null
    // The move tool open shows its own handle, whatever is picked, until it is applied or cancelled.
    // A size a locked parameter gives does not drag, whichever handle sets it.
    val locked = session.lockedParameters()
    session.toolHandles()?.let { (move, handles) ->
        return FoundHandles(
            move,
            handles.map {
                listOf(it) to listOf(it.lockedBy(locked))
            },
            shownEmpty = true,
        ).takeIf { handles.isNotEmpty() }
    }
    fun of(id: FeatureId) = sizeHandlesOf(session, id)
    // A move handle dragged open stays on what was picked as it opened, whatever is picked after, until applied or cancelled.
    return when (val selection = session.view.tool?.picked?.takeIf { it != Selection.Empty } ?: session.view.selection) {
        // A feature shows the handles of its sizes; the starts of its sides show when they are picked, but for a cut or
        // an intersection, whose faces are not there to pick, which shows them all.
        is Selection.Feature ->
            // Of a size's two sides, the one turned most to the eye of those that drag: a sketched extrusion's start,
            // which its sketch moves, never hides its depth's end, from wherever it is seen.
            selection.id to of(selection.id).filter { it.drags }.groupBy(::sizeLabelOf).values.toList() +
                (placeHandles(session, selection.id) + movedFaceHandles(session, selection.id)).map { listOf(it) }
        is Selection.Faces -> selection.faces.singleOrNull()?.let { face ->
            if (session.view.faceRings) null to session.faceRingsOf(face) else faceHandles(session, face, ::of)
        }.let { it ?: facesHandles(session, selection.faces, locked, ::of) }?.alone()
        // An element, or a part among the document's parts, by its location, along its own axes from its origin.
        is Selection.Element, is Selection.Part -> (null to session.locationHandlesOf(session.moversOf(selection))).alone()
        else -> null
        // A handle that cannot drag is not shown: it would only be in the way.
    }?.let { (maker, sides) ->
        FoundHandles(maker, sides.map { it to it.map { handle -> handle.lockedBy(locked).ownedIn(session, maker) } })
    }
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
    is Target.Size, is Target.Origin, is Target.Wall, is Target.SketchSize, is Target.SketchPoint, is Target.SketchRadius,
    is Target.Half,
    -> Target.Of(feature, this)
    is Target.Control -> Target.Of(feature, this)
    Target.Grow -> null
    is Target.Parameter, is Target.Of, is Target.FaceMove, is Target.Along, is Target.Spin, is Target.Location,
    is Target.Rotation, is Target.FaceSpin, is Target.Run,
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

/** The handle that moves [faces] together along their normals, as picking them shows it, with the feature whose numbers it sets; null where none can. */
internal fun facesMoveHandle(session: Session, faces: List<FaceKey>): Pair<FeatureId?, Handle>? =
    facesHandles(session, faces, session.lockedParameters()) { sizeHandlesOf(session, it) }
        ?.let { (maker, handles) -> handles.firstOrNull()?.let { maker to it } }

/** The handles of [feature]'s sizes, of its sides and of its script's roles, from every side. */
private fun sizeHandlesOf(session: Session, feature: FeatureId): List<Handle> = session.part.featureOrNull(feature)?.let {
    val scope = session.evaluation.frameOf(it.element)
    val values = session.evaluation.parameters.inScope
    // What its numbers place, as it is made, stands where its own location and rotation take what it makes.
    val motion = session.ownMotionOf(feature)?.takeIf { motion -> motion != OwnMotion.NONE }
    (
        handlesOf(
            it,
            values,
            session.evaluation.sketches,
            session.sweptBy(feature),
            scope,
            session.lockedParameters(),
        ) { sketch ->
            sketchOf(session, sketch)
        } + ballHandlesOf(it, values, null, scope)
        ).map { handle -> motion?.let(handle::carried) ?: handle } +
        madeHandlesOf(
            it,
            values,
            session.view.shown,
            session.evaluation.turnOf(feature),
            session.evaluation.pathLengthOf(feature),
            (session.evaluation.outcomes[feature] as? FeatureOutcome.Done)?.held.orEmpty(),
        )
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
 * The move handle a feature picked shows: a volume's location,
 * else, for what makes none, as a plane or a cut, the arrows at the origin it is drawn from.
 */
private fun placeHandles(session: Session, feature: FeatureId): List<Handle> =
    // Opened in its own context, or picking curves for it, what it picks is under the pointer, never a move handle.
    // Construction as it was made is moved by the numbers it was made with, its location once it has one.
    locationHandles(session, feature).takeUnless { session.constructionAsMade(feature) }.orEmpty()
        .takeIf { session.view.operation != feature && session.view.pickingCurves == null }.orEmpty()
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
private fun faceHandles(session: Session, face: FaceKey, of: (FeatureId) -> List<Handle>): Pair<FeatureId?, List<Handle>>? = when {
    toolOf(face.body) != null -> madeFaceHandles(session, face, face.name, of)
    session.seenMakerOf(face) == null -> outsideFaceHandles(session, face)
    else -> session.childFacesOf(face).let { names ->
        names.singleOrNull()?.let { madeFaceHandles(session, face, it, of) } ?: childrenFaceHandles(session, face, names, of)
    }
}

/**
 * The handle of [face], made in an element locked, or its contents, against the edit context open: it moves alone, after
 * that element; none of what is in the element is its to set.
 */
private fun outsideFaceHandles(session: Session, face: FaceKey): Pair<FeatureId?, List<Handle>>? {
    val moving = session.part.faceMoving(face.name, null, session::mayChange)?.let(session.part::feature)
    return faceMoveOf(session, face, session.view.shown.meshOf(face), moving, null)?.let { (moving?.id) to listOf(it) }
}

/**
 * The handle of [face], one face of a composite that several of its children's faces, [names], make: it moves each of
 * them, by what each is made with, all in one change; where one of them has nothing to change, [face] moves alone, whole.
 */
private fun childrenFaceHandles(
    session: Session,
    face: FaceKey,
    names: List<FaceName>,
    of: (FeatureId) -> List<Handle>,
): Pair<FeatureId?, List<Handle>>? {
    val moving = session.part.faceMoving(face.name, null, session::mayChange)
    val each = if (moving == null) names.mapNotNull { pullOf(session, face, it, of) } else emptyList()
    return if (each.size == names.size) null to listOf(pulledTogether(each)) else outsideFaceHandles(session, face)
}

/** The handle that moves child's face [name] of [face] by changing what is there, naming the feature it sets; null where none does. */
private fun pullOf(session: Session, face: FaceKey, name: FaceName, of: (FeatureId) -> List<Handle>): Pair<Handle, FeatureId?>? {
    val (maker, handles) = madeFaceHandles(session, face, name, of) ?: return null
    val pull = handles.singleOrNull() ?: return null
    val adds = (pull.moves as? Moves.Numbers)?.terms?.any { it.number is Target.FaceMove } ?: true
    return (if (maker == null) pull else pull.naming(maker))?.takeUnless { adds }?.let { it to maker }
}

/** The handles of [face], [name] where it was made, as the feature that made it sizes it, else a face move of it. */
private fun madeFaceHandles(
    session: Session,
    face: FaceKey,
    name: FaceName,
    of: (FeatureId) -> List<Handle>,
): Pair<FeatureId?, List<Handle>>? {
    val original = session.part.originalOf(name)
    if (original != name) return copyHandles(session, face, original, of)
    // A face of a file's solid a blend row holds is the row's, though named after the solid.
    val maker = session.evaluation.heldBlends[name] ?: makerOf(name)
    val mesh = session.view.shown.meshOf(face)
    // A tool volume's face is the cut's to size, never a face of the model to press or pull.
    val tool = toolOf(face.body) != null
    // Any face of a piece a split left, and a piece of a face a cut split in two, move alone (reports 22, 59, 250, 258); the walls one cut leaves in
    // several bodies, and a face a cut only trimmed, are their makers' to size.
    val derived = BodyId(face.body) in session.evaluation.derived
    val split = baseOf(name).value != name.value
    // A face a later feature only trimmed, as the hole notches the plate's top, is still its maker's: dragging it
    // edits that size, never adding an element where one already defines the face (report 281).
    val alone = !(derived || split)
    // A ball's surface, in however many pieces, is sized by its radius.
    // A fillet's or a chamfer's face, however a later feature cut or split it, is sized by the blend's own size, the one
    // its inspector sets, never pressed or pulled on its own: one handle, the one nearest where the face shows.
    val blend = session.part.featureOrNull(maker)?.definition is BlendFeature
    val made = ownHandlesOn(face, of(maker), blend).map { it.sizingRun(session, face) }
    val sized = session.ballFaceHandles(face, maker, mesh)
        ?: handlesMoving(face, made, mesh).filter { it.drags }.takeIf { tool || alone || blend }.orEmpty().let { found ->
            val middle = mesh?.let { middleOf(face.face, it) }
            if (blend && middle != null) listOfNotNull(found.minByOrNull { it.at.distanceTo(middle) }) else found
        }
    if (sized.isNotEmpty() || tool || blend) return maker to sized
    return movedAloneHandles(session, face, name, mesh, BodyId(face.body).takeIf { derived })
}

/** This handle of a blend's size setting that of the run of [face] alone, where a Fillet element holds that among others of a file's. */
private fun Handle.sizingRun(session: Session, face: FaceKey): Handle {
    val terms = (moves as? Moves.Numbers)?.terms?.takeIf { all -> all.any { it.number is Target.Size || it.own is Target.Size } }
    val run = terms?.let { session.evaluation.filletRunOf(face.face) } ?: return this
    val its = { target: Target -> if (target is Target.Size) Target.Run(run) else target }
    return copying(moves = Moves.Numbers(terms.map { it.copy(number = its(it.number), own = it.own?.let(its)) }))
}

/**
 * The handle of [face], on its own body [on] where that is a piece a cutting plane left, that moves it alone: the face
 * move of it, an extension or a cut, the one it has edited from then on; or, for a flat face of a solid read from a
 * file that no face move moves, the face's own place, held by the solid ([placingHandleOf]).
 */
private fun movedAloneHandles(
    session: Session,
    face: FaceKey,
    name: FaceName,
    mesh: FaceMesh?,
    on: BodyId?,
): Pair<FeatureId?, List<Handle>>? {
    val moving = (
        session.part.faceMoving(
            name,
            on,
            session::mayChange,
        ) ?: session.part.faceMoving(face.name, on, session::mayChange)
        )?.let(session.part::feature)
    // A flat face its own volume holds the place of is carried along by that volume, not pressed or pulled into a row of
    // its own, until a face move moves it (Model: a face moved is not an element).
    val placed = moving == null && placedBySolid(session, face, name, on)
    val level = when {
        moving != null -> moving.element
        placed -> session.part.featureOrNull(makerOf(name))?.element
        else -> session.faceMoveLevel(name)
    }
    val pressing = faceMoveOf(session, face, mesh, moving, on, pressed = !placed, at = if (placed) name else face.name, level = level)
        ?: return null
    val handle = (if (placed) placingHandleOf(session, name, on, pressing) else null) ?: pressing
    val stop = session.blendStop(name, on, moving, handle) {
        session.view.beforeMoves.of(session.evaluation, session.part, BeforeMoves.Asked(name, BodyId(face.body), moving?.id, level))
            ?: session.view.shown.body(face.body)?.body
    }
    return (moving?.id) to listOf(handle.stoppedAt(stop))
}

/**
 * This handle, moving a face alone, kept short of [stop], where a fillet or chamfer after the face fails: as it is where
 * nothing stops it, and until the stop is known ([blendStop]).
 */
private fun Handle.stoppedAt(stop: ClosedFloatingPointRange<Double>?): Handle {
    val free = stop?.let { it.start == Double.NEGATIVE_INFINITY && it.endInclusive == Double.POSITIVE_INFINITY }
    if (stop == null || free == true) return this
    val within = reach ?: UNSTOPPED
    return copying(reach = maxOf(within.start, stop.start)..minOf(within.endInclusive, stop.endInclusive))
}

/**
 * Whether [face], [name] where it was made, is a flat face whose own volume holds its place ([placingHandleOf]): pulled,
 * it changes a size that volume already has, but where that is locked away in an element not open ([mayChange]).
 */
private fun placedBySolid(session: Session, face: FaceKey, name: FaceName, on: BodyId?): Boolean = face.isOn(Plane::class) &&
    session.locationHolder(FaceReference(name.value), on)?.definition.let { it != null && it !is FaceMoveFeature }

/**
 * The handle that carries flat [face] along its normal as [pressing], the handle of a new extension or cut of it, would:
 * its own volume, a solid read from a file or any other, holds the face's location (Model: attributes), so a plain pull
 * changes that volume's own face and adds nothing (reports 470, 166). Its length is how far the face stands from where the file put it,
 * so it drags back past there as an extension's does, and is its distance, typed where its handle is tapped. A round
 * face keeps [pressing], which changes its radius; and so does a face the solid cannot hold the place of. Null where
 * neither holds.
 */
private fun placingHandleOf(session: Session, name: FaceName, on: BodyId?, pressing: Handle): Handle? {
    val reference = FaceReference(name.value)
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
 * the copy, so dragging any copy edits the original and every copy follows. They are the original
 * maker's sizes that move it, else the face move of the original face where the copies follow one; none otherwise.
 */
private fun copyHandles(
    session: Session,
    face: FaceKey,
    original: FaceName,
    of: (FeatureId) -> List<Handle>,
): Pair<FeatureId?, List<Handle>>? {
    val mesh = session.view.shown.meshOf(face) ?: return null
    val standing = middleOf(face.face, mesh) ?: return null
    val (middle, normal) = face.drawnAt(standing) to face.drawnAlong(face.face.normalAt(standing))
    val source = session.view.drawing.own.firstNotNullOfOrNull { session.view.shown.keyNamed(it.id, original) }
    val maker = makerOf(original)
    val sized = source?.let { key ->
        val sourceMesh = session.view.shown.meshOf(key)
        val sourceMiddle = sourceMesh?.let { middleOf(key.face, it) }
        handlesMoving(key, of(maker), sourceMesh).filter { it.drags && it.axis == null }.mapNotNull { handle ->
            sourceMiddle?.let { at -> handle.movedTo(middle, normal * sign(key.drawnAlong(key.face.normalAt(at)) dot handle.direction)) }
        }
    }.orEmpty()
    if (sized.isNotEmpty()) return maker to sized
    // A face moved on the original shows on the copies only where they repeat its whole volume as it is edited.
    val followed = session.part.followedOriginalOf(face.name) ?: return null
    val moving = session.part.faceMoving(followed, may = session::mayChange)?.let(session.part::feature)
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
    return among.filter { it.name.value == definition.face.value }
        .mapNotNull { face ->
            val mesh = session.view.shown.meshOf(face)
            faceMoveOf(session, face, mesh, pressing, on)
        }
}

/**
 * The press-pull handle of [face], [moving] the press-pull that moves it, its reach as far as the faces round it allow
 * where the move applies: on the body as the features before it leave it, so a blend or anything else after it follows
 * the move rather than limiting it (report 311). Where a drag of it is [pressed], a move of the face, what its next
 * moves keep is made ready aside while the pointer is on the handle or holds it ([FaceMovesReady]).
 */
private fun faceMoveOf(
    session: Session,
    face: FaceKey,
    mesh: FaceMesh?,
    moving: Feature?,
    on: BodyId?,
    moves: FaceName = face.name,
    pressed: Boolean = true,
    at: FaceName = face.name,
    level: ElementId? = if (moving == null) session.faceMoveLevel(moves) else moving.element,
): Handle? {
    val values = session.evaluation.parameters.inScope
    val shown = session.view.shown.body(face.body)?.body ?: return null
    val before = session.view.beforeMoves.of(
        session.evaluation,
        session.part,
        BeforeMoves.Asked(at, BodyId(face.body), moving?.id, level),
    )
    // Before the move its face is where it started; as shown, the move has taken it its distance already.
    val written = (moving?.definition as? FaceMoveFeature)?.distance?.let { lengthOf(it, values) } ?: 0.0
    val distance = if (before != null) 0.0 else written
    // Unknown while it is worked out aside (report 378): the handle drags freely until then. It is worked out only once
    // the pointer is on a handle, never for a pick alone (report 552).
    val held = session.view.dragging != null
    val wanted = held || session.view.overHandle != null
    // Asked before the reach, so the drag's first step does not wait behind the reach's trial moves.
    if (wanted && pressed && before != null) session.view.faceMovesReady.ahead(before, at, written)
    val reach = session.view.faceReach.of(before ?: shown, if (before != null) at else face.name, distance, held, wanted)
        ?: Double.NEGATIVE_INFINITY..Double.POSITIVE_INFINITY
    return faceMoveHandleOf(face, mesh, moving, values, reach, on, moves)
}

/** The move handle at [feature]'s origin, where it has one. */
private fun originHandles(session: Session, feature: FeatureId): List<Handle> {
    val found = session.part.featureOrNull(feature) ?: return emptyList()
    val values = session.evaluation.parameters.inScope
    // Its origin is written in its own coordinates, carried by its own location and rotation from where its scope stands.
    val scope = session.evaluation.frameOf(found.element).let { place ->
        session.ownMotionOf(feature)?.takeIf { it.growth == 1.0 }?.let { it.carry after place } ?: place
    }
    // A plane's arrow stands where the plane is drawn, about the model's middle, wherever its origin is.
    val plane = session.evaluation.datums[feature] as? DatumGeometry.Plane ?: return originHandlesOf(found, values, scope)
    val centre = DatumReach.of(session).centreOf(plane)
    return originHandlesOf(found, values, scope).map { it.movedTo(centre) }
}

/** The sizes of what the open sketch's tool, or Scale by dimension, would draw next, live as the pointer moves, in the sketch's plane. */
internal fun drawingSizes(session: Session): List<Annotation> =
    if (session.view.images.scaling != null) listOfNotNull(session.scaleLineDrawn()) else sketchedSizes(session)

private fun sketchedSizes(session: Session): List<Annotation> {
    val mode = session.view.sketch
    val solved = mode.feature?.let { session.evaluation.sketches[it] } ?: return emptyList()
    if (typesInSpace(session) && mode.drawingInput != null) {
        val start = inModel(solved, checkNotNull(mode.chainedFrom))
        val aim = mode.spaceAim
        val end = mode.drawingInput?.first?.let { aim?.atLength(start, it.value)?.at } ?: aim?.at ?: start
        return listOf(Annotation.Span(start, end, null, Units.onModel.length(start.distanceTo(end))))
    }
    val frame = solved.frame
    return liveSizes(mode).map { size ->
        if (size.angle) {
            val vertex = lifted(frame, size.from)
            val arm = lifted(frame, size.to) - vertex
            if (arm.length == 0.0) {
                Annotation.Note(vertex, size.text)
            } else {
                Annotation.Angle(vertex, frame.x, arm.normalized(), arm.length * HALF, size.text)
            }
        } else if (size.radius) {
            Annotation.Radius(lifted(frame, size.from), lifted(frame, size.to), size.text)
        } else {
            val away = size.away?.let { lifted(frame, size.from + it) - lifted(frame, size.from) }
            Annotation.Span(lifted(frame, size.from), lifted(frame, size.to), away, size.text)
        }
    }
}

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

/** The middle of [key] ([faceMiddle]) where the view draws it: its volume read through its placement. */
internal fun Session.drawnMiddle(key: FaceKey): Vec3 = view.shown.asDrawn(key).drawnAt(faceMiddle(key))

// Planes whose normals' cross product is this short are parallel; half is half.
private const val PARALLEL = 1e-9
private const val HALF = 0.5

private const val ORBIT_RATE = 0.008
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
    private var snaps: SnapTrees? = null

    /** How many times picking structures have been made for a scene. */
    var made = 0
        private set

    fun pickingOf(scene: Scene): Picking = picking?.takeIf { it.first === scene }?.second
        ?: Picking(scene, picking?.second).also {
            picking = scene to it
            made++
        }

    /** The scene's snap trees, each body's kept from the last scene's while it is drawn as it was. */
    fun snapsOf(scene: Scene): SnapTrees = snaps?.takeIf { it.scene === scene }
        ?: SnapTrees(scene, snaps).also { snaps = it }

    fun pickablesOf(scene: Scene): Pickables = pickables?.takeIf { it.first === scene }?.second
        ?: Pickables(scene, pickables?.second).also {
            pickables = scene to it
            made++
        }

    /** Unloads idle pick details on the last scene's [Pickables], keeping its wrapper and body trees intact. */
    fun unloadIdle(keepOpen: Boolean = false): Int = pickables?.second?.unloadIdle?.invoke(keepOpen) ?: 0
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

/**
 * The last steps of the pointer the viewport was handed, with what it held as each came: what a check that drove a drag
 * says when the drag did nothing, so the next look starts from what the viewport saw. Kept in fixed slots, nothing made.
 */
object ViewportTrace {
    private val kinds = IntArray(TRACE_STEPS)
    private val flags = IntArray(TRACE_STEPS)
    private var next = 0

    internal fun saw(kind: StepKind, consumed: Boolean, holding: Boolean, dragging: Boolean) {
        kinds[next % TRACE_STEPS] = kind.ordinal
        flags[next % TRACE_STEPS] = (if (consumed) TAKEN else 0) or (if (holding) HOLDING else 0) or (if (dragging) DRAGGING else 0)
        next++
    }

    /** The steps handed last, oldest first, each with what was taken (c), held (h) or dragged (d) as it came. */
    fun last(): String = (maxOf(0, next - TRACE_STEPS) until next).joinToString(" ") { at ->
        val flag = flags[at % TRACE_STEPS]
        StepKind.entries[kinds[at % TRACE_STEPS]].name + listOf("c" to TAKEN, "h" to HOLDING, "d" to DRAGGING)
            .filter { (_, bit) -> flag and bit != 0 }.joinToString("") { it.first }.let { if (it.isEmpty()) "" else "/$it" }
    }
}

private const val TRACE_STEPS = 24
private const val TAKEN = 1
private const val HOLDING = 2
private const val DRAGGING = 4
