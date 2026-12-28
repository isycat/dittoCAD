// It checks solids where they stand ([InPart]).
// It checks where bodies are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.desktop

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.add
import dittocad.ui.dragPickedFace
import dittocad.ui.frame
import dittocad.ui.update
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode

/** Steps a face is dragged in, and a pocket moved across a ball in. */
private const val EDIT_STEPS = 5

// The ball's pocket, in the ball's radii: its own radius, how far off the ball's axis it starts, how far down from the
// top it reaches, and how far across it moves each step (half its radius, as stepDragBench moves its pocket).
private const val POCKET_RADIUS = 0.25
private const val POCKET_OFF_AXIS = 0.5
private const val POCKET_FLOOR = 0.5
private const val POCKET_STRIDE = 0.125

/** How near, in the ball's radii, a point of the ball's face must be to where a principal direction meets the ball. */
private const val ON_FACE = 0.2

/** Decimals a size the check writes into the document is given, in millimetres. */
private const val DECIMALS = 4

/** How much a volume must change, as a share of it, for an edit to count as having changed it. */
private const val CHANGED = 1e-9

private const val FACE_DRAG = "face-drag"
private const val BALL_CUT = "ball-cut"
private const val SKETCH_BAR = "sketch-bar"
private const val PATTERN_PARTS_EDIT = "pattern-parts"
private const val ROTATE_VOLUME = "rotate-volume"
private const val TURN_FACE_TWICE = "turn-face-twice"
private const val ROTATE_FACE_ABOUT_EDGE = "rotate-face-about-edge"
private const val ROTATE_ABOUT_PIVOT = "rotate-about-pivot"
private const val MOVE_ELEMENT_WITH_ROTATED_FACE = "move-element-with-rotated-face"
private const val PARALLEL_LINK = "parallel-link"
private const val MOVE_FACE = "move-face"
private const val MOVE_PAST_CUTTER = "move-past-cutter"
private const val FACE_SIZES = "face-sizes"
private const val PART_DRAG = "part-drag"
private const val FLOWS_WALK = "flows-walk"
private const val SHOTS = "shots"
private const val DELETE_LINKED = "delete-linked"

/** Where the view stands and what it draws, said where the model is not drawn. */
private fun UiRun.seenNow(): String {
    val session = workspace.front ?: return "no part opened"
    val camera = session.view.camera
    val scene = session.view.drawing.scene.bodies
    val bounds = scene.map { it.placed(it.body.bounds) }.reduceOrNull(Aabb::union)
    return "${scene.size} bodies drawn in $bounds, the camera at ${camera.target} from ${camera.eye} turned ${camera.turn}, " +
        "in a part ${session.view.inPart}, ${session.document.parts.size} parts"
}

/** The model seen whole, as Zoom to fit shows it: an edit leaves the view framed on what it edited, which may be small. */
internal fun UiRun.framedWhole() {
    val session = workspace.front ?: return
    step("framing everything") {
        session.view.select(Selection.Empty)
        session.view.frame()
    }
}

/**
 * The edits `--ui-check <png> --ui-edit <edit> ... <file>` makes on each file, in the window off-screen, each through the
 * session's own commands as the window makes them, every step waited on until its evaluation has come and its frame
 * drawn:
 *
 * - `face-drag:<volume>/<face>:<mm>`: the face named so (the volume as the elements panel names it, the face as the
 *   file's import names it) picked, and its press-pull handle dragged [EDIT_STEPS] steps of `<mm>` each.
 * - `ball-cut`: the first volume of the document with a sphere face (on the RC buggy, a bearing with its balls) entered,
 *   a round pocket cut into its largest ball off the ball's axis, and the pocket moved across it towards the pole in
 *   [EDIT_STEPS] steps ([ballCut]).
 * - `sketch-bar`: a new sketch opened, its bar showing Extrude, Cut, Revolve and Sweep, Sweep dimmed with no path
 *   ([sketchBar]).
 * - `pattern-parts`: a part's face picked and a straight edge of another part added, then Pattern parts: copies made
 *   along the edge with no click awaited ([patternParts]).
 * - `rotate-volume`: a box made in a new document, its row clicked in the tree, R, an edge clicked, 90 typed and Enter:
 *   the box turned a quarter about the edge ([rotateVolume]).
 * - `turn-face-twice`: a box made in a new document, its top clicked, R and a ring turned, twice: no Turn row in the
 *   tree, one turn folded into the box ([turnFaceTwice]).
 * - `rotate-face-about-edge`: a box made in a new document, its top clicked, R, an edge of the top clicked and the ring
 *   turned: one rotation about that edge in the box, no element added ([rotateFaceAboutEdge]).
 * - `rotate-about-pivot`: a box made in a new document, its row clicked, R, Pick pivot, a top corner clicked, a quarter
 *   about Z and Enter: the corner kept, the box across, nothing added ([rotateAboutPivot]).
 * - `move-element-with-rotated-face`: a box made in an element, its top rotated by a ring, the element moved along X:
 *   the top keeps its tilt and moves with it ([moveElementWithRotatedFace]).
 * - `parallel-link`: a box's top tilted by its ring, then made parallel to the bottom: level again by a parallel link and
 *   no row; the bottom tilted, the top turns with it ([parallelLink]).
 * - `move-face`: a box's top clicked, M: the move tool on the face; its arrow along Z dragged, Enter: the top stands
 *   higher, the box's own face location, nothing added ([moveFace]).
 * - `face-sizes`: a box made in a new document, its side towards the viewer clicked: its sizes drawn ([faceSizes]).
 * - `assembly-reports`: on an assembly with collisions, instances and assemblies, what the window shows for reports 618–625
 *   and 639: the warnings, the inspector's marks, links and shared settings, and Ctrl on a face adding a part ([assemblyReports]).
 * - `suppress-several`: two boxes in a new document suppressed and unsuppressed together, one step each ([suppressSeveral]).
 * - `part-drag`: a part not picked dragged, Escape mid-drag, dragged again and undone ([partDrag]).
 * - `delete-linked`: linked parts, their sources, held parts and assemblies of them deleted and undone ([deleteLinked]).
 * - `hold-menus`: L opens the line tool and R chooses its method; L on two corners makes the line; the line's hold menu
 *   lists the method and Create line from ..., lit; C held and let go unused shows the circle's menu ([holdMenus]).
 * - `stands-as-filed`: an assembly file opened looked at whole: each solid drawn where the file places it, within a
 *   millionth of a millimetre, and the view upright ([standsAsFiled]).
 * - `placed-part`: on an assembly file, a part whose file solid is placed turned, edited where it is drawn: a face pulled
 *   and turned, a sketch on it extruded and cut, shelled, drafted, a plane on it, a round sized and deleted, rounds of two
 *   parts joined, the part sent to a slicer; each landing on the face as drawn ([placedPart]).
 * - `live-imports`: a .dittocad and a STEP file imported kept linked, each refreshed as its file is written; the source
 *   moved, its failure card and the file found again; the import made independent ([liveImports]).
 * - `shots`: pictures of the model framed whole and close up, at twice the density ([shots]).
 * - `flows-walk`: everyday flows on the file opened, each written as ok or a gap, never stopping the check ([flowsWalk]).
 * - `split-circle`: a file whose rim is written as two half circles opened: the rim is one closed circle ([splitCircle]).
 * - `parameter-lock`: a box whose depth is a parameter, thickness, in a new document: a closed lock on thickness and the
 *   top does not drag; a click on the lock opens it and the top drags, thickness following ([parameterLock]).
 * - `assembly-parameters`: a box in an assembly that gives a parameter: the assembly picked shows its own parameter and
 *   the document's, each with a lock, and Add parameter; a click opens the lock; the box follows it ([assemblyParameters]).
 * - `loft-profiles`: three discs in a new document lofted through, two clicked and the middle one added ([loftProfiles]).
 * - `loft-follows`: a loft's square profile rounded in its sketch, which the loft follows ([loftFollows]).
 * - `numbers-sketch`, `numbers-unlinked`, `numbers-scaled`, `numbers-palette`, `numbers-reopened`: every number the
 *   window shows is a plain decimal, as a sketch point is dragged, a construction point and plane unlinked, a volume
 *   scaled by its handle, parameters listed in the palette, and a file saved and opened again (UiNumberChecks.kt).
 *
 * After every step of an edit of a volume it must stand ([valid]): not refused, no problem new to the part, the volume
 * there, nothing wrong by [BodyCheck] that it did not have before, its volume changed, every face meshed and the model
 * drawn. Each edit's line is printed as `UI edit: ...`; the last frame is written to [picture].
 */
internal fun UiRun.edited(picture: File, edits: List<String>) {
    val first = open()
    if (!drawn(first)) fail("$name: the model is not drawn")
    val said = edits.map { edit ->
        val session = workspace.front ?: fail("$name: no part opened")
        when {
            edit.startsWith("$FACE_DRAG:") -> faceDrag(session, edit.removePrefix("$FACE_DRAG:"))
            edit == BALL_CUT -> ballCut(session)
            edit == SKETCH_BAR -> sketchBar(session)
            edit == PATTERN_PARTS_EDIT -> patternParts(session)
            edit in OWN_MODEL_CHECKS -> OWN_MODEL_CHECKS.getValue(edit)(this)
            edit == ASSEMBLY_REPORTS -> assemblyReports(session)
            edit == PART_DRAG -> partDrag(session)
            edit == FLOWS_WALK -> flowsWalk(session)
            edit == DELETE_LINKED -> deleteLinked(session)
            edit == STANDS_AS_FILED -> standsAsFiled(session)
            edit == PLACED_PART -> placedPart(session)
            else -> fail(
                "unknown --ui-edit $edit: $FACE_DRAG:<volume>/<face>:<mm>, $BALL_CUT, $SKETCH_BAR, $PATTERN_PARTS_EDIT, " +
                    "$ASSEMBLY_REPORTS, $PART_DRAG, $FLOWS_WALK, $DELETE_LINKED, $STANDS_AS_FILED, $PLACED_PART, " +
                    OWN_MODEL_CHECKS.keys.joinToString(),
            )
        }.also { println("UI edit: $name $it") }
    }
    framedWhole()
    // The model's picture is drawn off the window's thread, a few frames after the view is framed on a large model.
    if (!settles("the model drawn after the edits") { drawn(pictured("the frame after the edits")) }) {
        fail("$name: the model is not drawn after the edits (${seenNow()})")
    }
    val last = frame("the frame after the edits")
    picture.parentFile?.mkdirs()
    picture.writeBytes(checkNotNull(last.encodeToData(EncodedImageFormat.PNG)) { "no PNG encoder" }.bytes)
    println("UI check: $name made ${said.size} edits")
    close()
}

/** What an edit is checked against: [body] as it was, [original], its volume [start], and the part's [problems]. */
private class Before(val body: BodyId, val original: Body, val start: Double, val problems: Set<String>)

/** A face picked by name and its press-pull handle dragged in steps; what was done, for the check's line. */
private fun UiRun.faceDrag(session: Session, spec: String): String {
    val (where, by) = spec.split(':').let { it.getOrNull(0).orEmpty() to it.getOrNull(1)?.toDoubleOrNull() }
    val volume = where.substringBefore('/')
    val faceName = where.substringAfter('/', "")
    if (volume.isEmpty() || faceName.isEmpty() || by == null) fail("--ui-edit $FACE_DRAG:$spec: give <volume>/<face>:<mm>")
    val (part, body) = step("finding volume $volume") { volumeNamed(session, volume) }
        ?: fail("$name: no volume named $volume")
    val before = entered(session, part, body)
    repeat(EDIT_STEPS) { i ->
        step("picking $where") {
            val face = bodyOf(session, body).faces.firstOrNull { it.name.value == faceName || it.name.value.endsWith(".$faceName") }
                ?: fail("$name: $volume has no face $faceName (step ${i + 1})")
            session.view.select(Selection.Faces(listOf(FaceKey(body.value, face))))
        }
        frame("the frame with $where picked")
        if (!step("face drag step ${i + 1} of $EDIT_STEPS") { session.dragPickedFace(by) }) {
            fail("$name: $where shows no press-pull handle to drag (step ${i + 1})")
        }
        valid(session, before, "$where dragged ${"%.2f".format((i + 1) * by)} mm")
    }
    val end = step("measuring $volume") { MassProperties.of(bodyOf(session, body)).volume }
    return "dragged $where $EDIT_STEPS steps of $by mm, volume ${"%.3f".format(before.start)} to ${"%.3f".format(end)} mm³, " +
        "whole and meshed each step"
}

/**
 * A round pocket cut into a ball and moved across it towards its pole; what was done, for the check's line. The ball is
 * the largest sphere face, by its mesh, of the first volume of the document that has one (on the RC buggy, a bearing's
 * ball, as stepDragBench's solid 1 picks it). The pocket goes in along whichever of the six principal directions meets
 * the ball on that face, as a principal plane's extrusion can.
 */
private fun UiRun.ballCut(session: Session): String {
    val (part, body) = step("finding a volume with a ball") {
        session.document.parts.firstNotNullOfOrNull { part ->
            session.resultOf(part.id).evaluation.solids.entries
                .firstOrNull { (_, solid) -> solid.faces.any { it.surface is Sphere } }
                ?.let { part.id to it.key }
        }
    } ?: fail("$name: no volume has a sphere face")
    val before = entered(session, part, body)
    val (ball, way) = step("finding where the ball is met along a principal direction") {
        val mesh = session.scene.body(body.value)?.mesh ?: fail("$name: ${body.value} is not drawn")
        val face = mesh.faces.filter { it.face.surface is Sphere }.maxBy { it.triangles.size }
        val sphere = face.face.surface as Sphere
        val reach = sphere.radius * ON_FACE
        Pocketing.entries.map { way -> way to face.positions.minOf { (it - (sphere.frame.origin + way.into * -sphere.radius)).length } }
            .filter { it.second <= reach }.minByOrNull { it.second }?.let { sphere to it.first }
            ?: fail("$name: the ball of ${body.value} (radius ${sphere.radius}) is met on no principal direction")
    }
    val r = ball.radius

    // Its floor half the radius in from the ball's outside, along [way.into]; the tool reaches a radius out past the ball.
    fun at(step: Int): List<String> {
        val floor = ball.frame.origin + way.into * (-r * POCKET_FLOOR) + way.across * (r * (POCKET_OFF_AXIS - step * POCKET_STRIDE))
        val start = if (way.forward) floor + way.into * (-r) else floor
        return listOf(mm(start.x), mm(start.y), mm(start.z))
    }
    val cut = step("cutting a pocket into the ball") {
        session.add(
            "Ball cut",
            ExtrudeFeature(
                ProfileDefinition.Circle(mm(r * POCKET_RADIUS)),
                mm(r),
                plane = way.plane,
                origin = at(0),
                operation = Operation.Cut(TargetScope(TargetMode.LISTED, listOf(body))),
            ),
        )
    }
    valid(session, before, "a pocket cut into the ball", made = cut)
    for (i in 1 until EDIT_STEPS) {
        step("moving the pocket, step $i") {
            session.update(cut) { feature ->
                feature.copy(definition = (feature.definition as ExtrudeFeature).copy(origin = at(i)))
            }
        }
        valid(session, before, "the pocket moved ${mm(i * POCKET_STRIDE * r)} across the ball", made = cut)
    }
    val end = step("measuring ${body.value}") { MassProperties.of(bodyOf(session, body)).volume }
    return "cut a pocket of radius ${mm(r * POCKET_RADIUS)} into the ball (radius ${mm(r)}) of ${partName(session, part)} " +
        "${way.name.lowercase()} and moved it $EDIT_STEPS steps towards the pole, volume ${"%.4f".format(before.start)} to " +
        "${"%.4f".format(end)} mm³, whole and meshed each step"
}

private fun partName(session: Session, part: PartId) = session.document.partsById[part]?.name ?: part.value

/**
 * A pocket along a principal direction: the direction it goes [into] the ball, the principal plane whose extrusion makes
 * it, whether that plane's normal, along which its extrusion runs, is [into] itself ([forward]: XY's normal is +Z, XZ's -Y,
 * YZ's +X), and the plane's first
 * axis, which the pocket moves [across].
 */
private enum class Pocketing(val into: Vec3, val plane: SketchPlane, val forward: Boolean, val across: Vec3) {
    DOWN(-Vec3.Z, SketchPlane.XY, false, Vec3.X),
    UP(Vec3.Z, SketchPlane.XY, true, Vec3.X),
    ALONG_Y(Vec3.Y, SketchPlane.XZ, false, Vec3.X),
    BACK_Y(-Vec3.Y, SketchPlane.XZ, true, Vec3.X),
    ALONG_X(Vec3.X, SketchPlane.YZ, true, Vec3.Y),
    BACK_X(-Vec3.X, SketchPlane.YZ, false, Vec3.Y),
}

/** [value] millimetres written as a size the document keeps, to [DECIMALS] places. */
private fun mm(value: Double) = "${BigDecimal(value).setScale(DECIMALS, RoundingMode.HALF_UP).toPlainString()} mm"

/** The part and volume named [volume]: an imported solid's feature, or the volume the elements panel names so. */
private fun volumeNamed(session: Session, volume: String): Pair<PartId, BodyId>? = session.document.parts.firstNotNullOfOrNull { part ->
    val features = part.features.filter { it.name == volume && it.definition is ImportedFeature }.map { it.id }.toSet()
    session.resultOf(part.id).evaluation.bodies.keys.firstOrNull { it.creator in features || it.value.substringAfter('/', "") == volume }
        ?.let { part.id to it }
}

/** [part] entered, as a double click on it does, framed on [body], and [body] in it as it stands before any edit. */
private fun UiRun.entered(session: Session, part: PartId, body: BodyId): Before {
    step("entering the part") {
        session.view.enterPart(part)
        // Framed on the volume edited, as a user looks at what they edit: with nothing picked the view frames every
        // part shown, where a small one, as RC_Buggy_2's 13 mm bearing, is lost in its assembly.
        session.view.select(Selection.Body(body))
        session.view.frame()
        session.view.select(Selection.Empty)
    }
    frame("the frame in the part")
    val problems = settled(session, "the part entered")
    val original = step("reading ${body.value}") { bodyOf(session, body) }
    return Before(body, original, step("measuring ${body.value}") { MassProperties.of(original).volume }, problems)
}

internal fun UiRun.bodyOf(session: Session, body: BodyId): Body =
    session.evaluation.solids[body] ?: fail("$name: volume ${body.value} is gone")

/** Frames until the latest edit is evaluated and the window shows it; what the part's problems say then. */
internal fun UiRun.settled(session: Session, what: String): Set<String> {
    val done = settles(what) { !session.evaluating }
    if (!done) fail("$name: $what was not evaluated, and the window has nothing left to do")
    // The evaluation can be handed back between a frame and the look that finds it done: the window has not yet shown
    // it, and its rows and texts still stand as before. A frame more shows the part as evaluated.
    frame("$what, shown")
    return step("reading the part's problems") { session.evaluation.problems.map { it.said.toString() }.toSet() }
}

/**
 * The edit just made, [what], stands: not refused, [made] still in the part where named, no problem the part did not
 * have before, the volume there with nothing wrong by [BodyCheck] that it did not have before, its volume changed,
 * every face of it meshed, and the model drawn.
 */
private fun UiRun.valid(session: Session, before: Before, what: String, made: FeatureId? = null) {
    val problems = settled(session, "$what, evaluated")
    val body = before.body.value
    step("checking $what") {
        session.view.refused?.let { fail("$name: $what was refused: ${it.said}") }
        if (made != null && session.part.featureOrNull(made) == null) fail("$name: $what was not kept")
        (problems - before.problems).takeIf { it.isNotEmpty() }?.let { fail("$name: $what: ${it.joinToString("; ")}") }
        val solid = bodyOf(session, before.body)
        val findings = BodyCheck.findingsSince(solid, listOf(before.original), Tolerance.DEFAULT)
        if (findings.isNotEmpty()) fail("$name: $what left $body not whole: ${findings.take(SAID)}")
        val volume = MassProperties.of(solid).volume
        if (!(volume > 0.0)) fail("$name: $what left $body a volume of $volume mm³")
        if (kotlin.math.abs(volume - before.start) <= CHANGED * before.start) fail("$name: $what did not change $body (volume $volume mm³)")
        val mesh = session.scene.body(body)?.mesh ?: fail("$name: $what left $body with no mesh")
        val meshed = mesh.faces.filter { it.triangles.isNotEmpty() }.map { it.face }.toSet()
        val missing = solid.faces.filterNot { it in meshed }
        if (missing.isNotEmpty()) {
            fail("$name: $what left ${missing.size} of ${solid.faces.size} faces unmeshed: ${missing.take(SAID).map { it.name.value }}")
        }
    }
    if (!drawn(pictured("the frame after $what"))) fail("$name: the model is not drawn after $what")
}

/** How many findings or faces a failure names. */
private const val SAID = 3

/** The checks that build their own model in a new document, by the name --ui-edit gives each. */
private val OWN_MODEL_CHECKS: Map<String, UiRun.() -> String> = mapOf(
    ROTATE_VOLUME to UiRun::rotateVolume,
    TURN_FACE_TWICE to UiRun::turnFaceTwice,
    ROTATE_FACE_ABOUT_EDGE to UiRun::rotateFaceAboutEdge,
    ROTATE_ABOUT_PIVOT to UiRun::rotateAboutPivot,
    MOVE_ELEMENT_WITH_ROTATED_FACE to UiRun::moveElementWithRotatedFace,
    PARALLEL_LINK to UiRun::parallelLink,
    MOVE_FACE to UiRun::moveFace,
    MOVE_PAST_CUTTER to UiRun::movePastCutter,
    FACE_SIZES to UiRun::faceSizes,
    SUPPRESS_SEVERAL to UiRun::suppressSeveral,
    DELETE_SEVERAL to UiRun::deleteSeveral,
    SPLIT_CIRCLE to UiRun::splitCircle,
    PARAMETER_LOCK_CHECK to UiRun::parameterLock,
    ASSEMBLY_PARAMETERS_CHECK to UiRun::assemblyParameters,
    INHERITED_MATERIAL_CHECK to UiRun::inheritedMaterial,
    DEFAULT_MATERIAL_CHECK to UiRun::defaultMaterial,
    LABELS_WHOLE_CHECK to UiRun::labelsWhole,
    SEARCH_CHECK to UiRun::searchAndQuickActions,
    SHOTS to UiRun::shots,
    FILLET_HALVES_CHECK to UiRun::filletHalves,
    FACE_ARROW_CHECK to UiRun::faceArrowForeshortened,
    ARROW_OUTLINE_CHECK to UiRun::faceArrowOutlined,
    HOLD_MENUS to UiRun::holdMenus,
    SEND_TO_SLICER_CHECK to UiRun::sendToSlicer,
    LIVE_IMPORTS to UiRun::liveImports,
    SHADING_CHECK to UiRun::shading,
    INSPECTOR_ORDER_CHECK to UiRun::inspectorOrder,
    TWO_CODE_BLOCKS_CHECK to UiRun::twoCodeBlocks,
    TYPED_LIVE_CHECK to UiRun::typedLive,
    LINK_QUESTION_CHECK to UiRun::linkQuestion,
    SKETCH_TEXT_CHECK to UiRun::sketchText,
    FAILURE_LETTERS_CHECK to UiRun::failureLetters,
    COMPOSITE_ONE_SOLID_CHECK to UiRun::compositeOneSolid,
    FILLET_FACE_INSPECTOR_CHECK to UiRun::filletFaceInspector,
    ADD_PART_PLUS_CHECK to UiRun::addPartPlus,
    CONSTRUCTION_POINT_CHECK to UiRun::constructionPointClick,
    SIDE_FACE_DRAG_CHECK to UiRun::sideFaceDrag,
    TAP_TYPE_CHECK to UiRun::tapType,
    FACE_DRAG_UNDO_CHECK to UiRun::faceDragUndo,
    PIN_JOINT_CHECK to UiRun::pinJoint,
    PIN_STOPS_CHECK to UiRun::pinStops,
    JOINT_OFFER_CHECK to UiRun::jointOffer,
    HINGE_CHECK to UiRun::hinge,
    BALL_JOINT_CHECK to UiRun::ballJoint,
    COLLISION_WARNING_CHECK to UiRun::collisionWarning,
    PART_INSTANCE_CHECK to UiRun::partInstance,
    ASSEMBLY_INSTANCE_CHECK to UiRun::assemblyInstance,
    REBIND_KEY_CHECK to UiRun::rebindKey,
    SAVE_AND_OPEN_CHECK to UiRun::saveAndOpen,
    FLOAT_PANEL_CHECK to UiRun::floatPanel,
    EDIT_IN_PLACE_CHECK to UiRun::editInPlace,
    CUT_REASONS_CHECK to UiRun::cutReasons,
    ROW_PRIORITY_CHECK to UiRun::rowPriority,
    LINE_ALONG_EDGE_CHECK to UiRun::lineAlongEdge,
    SKETCH_ON_FACE_CHECK to UiRun::sketchOnFace,
    REVOLVE_SKETCH_CHECK to UiRun::revolveSketch,
    LOFT_CHECK to UiRun::loftProfiles,
    LOFT_FOLLOWS_CHECK to UiRun::loftFollows,
    NUMBERS_SKETCH_CHECK to UiRun::numbersInSketch,
    NUMBERS_UNLINKED_CHECK to UiRun::numbersUnlinked,
    NUMBERS_SCALED_CHECK to UiRun::numbersScaled,
    NUMBERS_PALETTE_CHECK to UiRun::numbersInPalette,
    NUMBERS_REOPENED_CHECK to UiRun::numbersReopened,
    ENCLOSURE_CHECK to UiRun::enclosure,
    STEP_ROUND_TRIP_CHECK to UiRun::stepRoundTrip,
    DRAWING_VIEWS_CHECK to UiRun::drawingViews,
    DRAWING_SECTION_CHECK to UiRun::drawingSection,
    CORNER_BLENDS_CHECK to UiRun::cornerBlends,
    DRAWING_DETAIL_CHECK to UiRun::drawingDetail,
    CONSTRUCTION_FOLLOWS_CHECK to UiRun::constructionFollows,
    PATH_PATTERN_CHECK to UiRun::pathPattern,
    BACK_AND_TABS_CHECK to UiRun::backAndTabs,
    INHERITED_MARK_CHECK to UiRun::inheritedMark,
    ORBIT_CHOICES_CHECK to UiRun::orbitChoices,
    UNLINK_CHOICES_CHECK to UiRun::unlinkChoices,
    PLANE_SPLIT_CHECK to UiRun::planeSplit,
    MATE_DISTANCE_CHECK to UiRun::mateDistance,
    SKETCH_FREEDOM_CHECK to UiRun::sketchFreedom,
    SPACE_SKETCH_CHECK to UiRun::spaceSketch,
    SKETCH_TYPING_CHECK to UiRun::sketchTyping,
    CHAMFER_ANGLE_CHECK to UiRun::chamferAngle,
    CORNER_CHOICE_CHECK to UiRun::cornerChoice,
    MADE_TYPING_CHECK to UiRun::madeTyping,
    HOLD_LIST_CHECK to UiRun::holdList,
    MENUS_FIT_CHECK to UiRun::menusFit,
    CODE_NAMES_CHECK to UiRun::codeNames,
    RADIUS_ARROW_CHECK to UiRun::radiusArrow,
    SELECTION_GROUPS_CHECK to UiRun::selectionGroups,
    ESCAPE_STEPS_CHECK to UiRun::escapeSteps,
    INFERRED_SAYS_CHECK to UiRun::inferredSays,
    STANDARD_KEYS_CHECK to UiRun::standardKeys,
    TOOL_LIFE_CHECK to UiRun::toolLife,
    MADE_IN_PLACE_CHECK to UiRun::madeInPlace,
    INSPECTOR_RULES_CHECK to UiRun::inspectorRules,
    TWO_FACES_PICKED_CHECK to UiRun::twoFacesPicked,
    LOCKED_ARROW_CHECK to UiRun::lockedArrow,
    VOLUME_NAMES_CHECK to UiRun::volumeNames,
    PARAMETER_HOVER_CHECK to UiRun::parameterHover,
    COMBINE_CHECK to UiRun::combineCommand,
    COMPOSITE_ONE_VOLUME_CHECK to UiRun::compositeOneVolume,
    LOCK_ROWS_CHECK to UiRun::lockRows,
    PASTE_INSTANCE_COPY_CHECK to UiRun::pasteInstanceCopy,
    TANGENT_PICK_CHECK to UiRun::tangentPick,
    ROW_ACROSS_CHECK to UiRun::rowAcross,
    PRISM_ON_FACE_CHECK to UiRun::prismOnFace,
    BALL_ONE_FACE_CHECK to UiRun::ballOneFace,
)
