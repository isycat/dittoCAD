package dittocad.desktop

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.ShellFeature
import dittocad.ui.Change
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchCommands
import dittocad.ui.SketchTool
import dittocad.ui.dragTo
import dittocad.ui.sketchOf
import dittocad.viewport.FaceKey
import java.awt.event.KeyEvent
import kotlin.math.abs
import kotlin.reflect.KClass

internal const val ENCLOSURE_CHECK = "enclosure"

/**
 * `enclosure` (milestone M5's exit: a shelled, drafted, patterned enclosure built in the window): a new document's box.
 * Its four sides picked, Draft; its top picked, Shell: an open box with sloped walls, less than half the box's volume.
 * A circle drawn by clicks in a sketch on the shelled floor and Cut: a hole through the floor, after the shell it builds
 * on; the hole picked, Pattern: the floor holds three holes. The enclosure picked, Mirror: a second one,
 * as big. Each made by its command and Enter, with nothing wrong and the model drawn.
 */
internal fun UiRun.enclosure(): String {
    val (session, box) = boxDocument()
    val whole = step("the box's volume") { volumeOf(session, box) }
    picked(session, Selection.Faces(SIDES.map { faceOf(session, box, it) }))
    made(session, Commands.DRAFT, DraftFeature::class)
    val drafted = step("the drafted volume") { volumeOf(session, box) }
    if (drafted >= whole) fail("$name: drafted, the box is $drafted mm³, not less than $whole")
    picked(session, Selection.Faces(listOf(faceOf(session, box, TOP))))
    made(session, Commands.SHELL, ShellFeature::class)
    val shelled = step("the shelled volume") { volumeOf(session, box) }
    if (shelled >= drafted / 2) fail("$name: shelled, the box is $shelled mm³ of $drafted")
    val hole = holeInFloor(session, box)
    val holed = step("the volume with one hole") { volumeOf(session, box) }
    if (holed >= shelled) fail("$name: the hole cut nothing from the shelled floor: $holed mm³, order ${session.evaluation.order}")
    picked(session, Selection.Feature(hole))
    made(session, Commands.PATTERN, PatternFeature::class)
    val patterned = step("the volume with the holes") { volumeOf(session, box) }
    val oneHole = shelled - holed
    if (abs(holed - patterned - (COPIES - 1) * oneHole) > oneHole * SAME_SHARE) {
        fail("$name: patterned, the floor lost ${holed - patterned} mm³, not ${COPIES - 1} more holes of $oneHole")
    }
    picked(session, Selection.Body(box))
    val bodies = step("the volumes") { session.evaluation.solids.size }
    made(session, Commands.MIRROR, MirrorFeature::class)
    val image = step("the mirrored volume") {
        (session.evaluation.bodies.keys - box).maxByOrNull { volumeOf(session, it) }?.let { volumeOf(session, it) }
    }
    if (step("the volumes") { session.evaluation.bodies.size } != bodies + 1 || image == null ||
        abs(image - patterned) > patterned * SAME_SHARE
    ) {
        fail("$name: mirrored, the volumes are ${session.evaluation.bodies.size} and the image is $image mm³, not $patterned")
    }
    if (!drawn(pictured("the frame of the enclosures"))) fail("$name: the enclosures are not drawn")
    return "a box drafted, shelled open at the top, its floor holed and the hole patterned, then mirrored: " +
        "${"%.0f".format(patterned)} mm³ each, nothing wrong"
}

/** The floor the shell left in [box] picked, Sketch on it, a circle drawn there by two clicks, and Cut: the cut. */
private fun UiRun.holeInFloor(session: Session, box: BodyId): FeatureId {
    val floor = step("the shelled floor") {
        bodyOf(session, box).faces.filter { face ->
            face.surface is Plane && face.edges.map { it.startVertex.position.z }.let { zs -> zs.all { abs(it - zs.first()) < FLAT } }
        }.map { it to it.edges.first().startVertex.position.z }.filter { it.second > FLAT }.minByOrNull { it.second }?.first
    } ?: fail("$name: the shelled box has no floor")
    picked(session, Selection.Faces(listOf(FaceKey(box.value, floor))))
    if (!step("Sketch on it") { workspace.runCommand(SketchCommands.SKETCH_ON) }) fail("$name: Sketch on it is not offered for the floor")
    val sketch = step("the sketch") { session.view.sketch.feature } ?: fail("$name: Sketch on it opened no sketch")
    settles("the view turned to the sketch") { session.view.turning == null }
    val middle = step("the floor's middle") {
        floor.edges.map { it.startVertex.position }.let { points -> points.reduce { a, b -> a + b } / points.size.toDouble() }
    }
    step("the circle tool") { session.view.sketch.use(SketchTool.CIRCLE) }
    listOf(middle, middle + Vec3(HOLE_RADIUS, 0.0, 0.0)).forEach { at ->
        clickAt(pixelOf(session, at) ?: fail("$name: the floor is out of view"), "the floor, with the circle tool")
    }
    if (!settles("the circle drawn") { sketchOf(session, sketch)?.curves?.size == 1 }) {
        fail("$name: two clicks with the circle tool drew ${sketchOf(session, sketch)?.curves?.size} curves")
    }
    step("closing the sketch, picking it") {
        session.view.sketch.open(null)
        session.view.select(Selection.Feature(sketch))
    }
    made(session, SketchCommands.CUT, ExtrudeFeature::class)
    val cut = step("the cut") { session.part.features.last().id }
    val order = step("the order") { session.evaluation.order }
    val shell = step("the shell") { session.part.features.first { it.definition is ShellFeature }.id }
    if (order.indexOf(cut) < order.indexOf(shell)) fail("$name: the hole on the shelled floor is ordered before the shell: $order")
    return cut
}

/** [selection] picked. */
private fun UiRun.picked(session: Session, selection: Selection) = step("picking $selection") { session.view.select(selection) }

/**
 * [command] run on what is picked, [typed] into its tool as its sizes would be (a size starts at 0), and the tool
 * confirmed by Enter: one feature more, of [kind], nothing wrong.
 */
internal fun UiRun.made(session: Session, command: String, kind: KClass<out FeatureDefinition>, typed: List<Change> = emptyList()) {
    val count = step("the features") { session.part.features.size }
    if (!step(command) { workspace.runCommand(command) }) fail("$name: $command is not offered for ${session.view.selection}")
    if (typed.isNotEmpty()) step("typing $typed") { session.dragTo(session.part.features.last().id, typed) }
    if (step("a tool open") { session.view.tool } != null) key(KeyEvent.VK_ENTER, '\n', "Enter, $command confirmed")
    if (!settles("$command made") { session.part.features.size == count + 1 && session.view.tool == null }) {
        fail("$name: $command made nothing")
    }
    settled(session, "$command made").takeIf { it.isNotEmpty() }?.let { fail("$name: $command: ${it.joinToString("; ")}") }
    val made = step("what $command made") { session.part.features.last().definition }
    if (!kind.isInstance(made)) fail("$name: $command made ${made::class.simpleName}")
}

private fun UiRun.faceOf(session: Session, box: BodyId, face: String): FaceKey = step("the box's $face") {
    FaceKey(box.value, bodyOf(session, box).faces.single { it.name == FaceName("${box.value}.$face") })
}

private fun volumeOf(session: Session, body: BodyId) = session.evaluation.solids[body]?.let { MassProperties.of(it).volume } ?: 0.0

private val SIDES = (0..3).map { "side$it" }
private const val TOP = "top"
private const val HOLE_RADIUS = 3.0
private const val FLAT = 1e-9
private const val COPIES = 3
private const val SAME_SHARE = 1e-6
