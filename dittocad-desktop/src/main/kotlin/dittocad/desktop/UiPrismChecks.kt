package dittocad.desktop

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchTool
import dittocad.ui.newSketch
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val PRISM_ON_FACE_CHECK = "prism-on-face"

/**
 * `prism-on-face` (SK-04, SK-05): a new document's box, its top picked and Add prism, Enter: a hexagonal prism stands
 * on the top at its middle, linked to it. The box made 10 mm taller, the prism rises with the top. Then a new sketch,
 * the polygon tool, its centre clicked and "12, 6, 15" typed with Enter: a hexagon whose corners are 12 mm out, held
 * at 15 degrees by an angle dimension.
 */
internal fun UiRun.prismOnFace(): String {
    val (session, box) = boxDocument()
    val top = step("the box's top") { topOf(session, box) } ?: fail("$name: the box has no top")
    val (low, high) = step("the box's size") { bodyOf(session, box).bounds.let { it.min to it.max } }
    step("the top picked") { session.view.select(Selection.Faces(listOf(top))) }
    val count = step("the features") { session.part.features.size }
    if (!step("Add prism") { workspace.runCommand(Commands.ADD_PRISM) }) fail("$name: Add prism is not offered for a top")
    if (step("a tool open") { session.view.tool } != null) key(KeyEvent.VK_ENTER, '\n', "Enter, the prism made")
    if (!settles("the prism made") { session.part.features.size == count + 1 }) fail("$name: Add prism made nothing")
    settled(session, "the prism made").takeIf { it.isNotEmpty() }?.let { fail("$name: the prism: ${it.joinToString("; ")}") }
    val prism = step("the prism") { session.part.features.last().id }
    val profile = step("its profile") { (session.part.feature(prism).definition as? ExtrudeFeature)?.profile }
    if (profile !is ProfileDefinition.Polygon) fail("$name: Add prism made $profile, not a polygon swept")
    if (!tied(session, prism)) fail("$name: the prism on the top is linked to nothing")
    val middle = Vec3((low.x + high.x) / 2, (low.y + high.y) / 2, high.z)
    stands(session, prism, middle, "made")
    step("the box made 10 mm taller") {
        session.changeDocument(
            session.document.updatingPart(session.part.id) { p ->
                p.updating(box.creator) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = TALLER)) }
            },
        )
    }
    settled(session, "the box made taller").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    stands(session, prism, middle + Vec3(0.0, 0.0, RISE), "the box made taller")
    val angle = polygonTyped(session)
    return "Add prism on a box's top stood a hexagonal prism on its middle and rose with it as the box grew 10 mm; a " +
        "sketch polygon typed \"$TYPED\" held its first corner at $angle"
}

/** Fails unless [prism]'s base is at [base], its volume rising out of it, as it stands [stage]. */
private fun UiRun.stands(session: Session, prism: FeatureId, base: Vec3, stage: String) {
    val (bottom, centroid) = step("the prism, $stage") {
        val body = session.evaluation.bodies[BodyId.of(prism)] ?: fail("$name: $stage, the prism makes no volume")
        body.bounds.min.z to MassProperties.of(body).centroid
    }
    val offBase = Vec3(centroid.x, centroid.y, bottom) - base
    if (offBase.length > CLOSE || centroid.z <= base.z) {
        fail("$name: $stage, the prism's base is at $bottom and its middle at $centroid, not standing on $base")
    }
}

/** A new sketch, the polygon tool, its centre clicked at the origin and [TYPED] typed: the angle it holds. */
private fun UiRun.polygonTyped(session: Session): String {
    step("a new sketch") {
        session.view.select(Selection.Empty)
        session.newSketch()
    }
    val sketch = step("the sketch open") { session.view.sketch.feature } ?: fail("$name: a new sketch did not open")
    settles("the view turned to the sketch") { session.view.turning == null }
    step("the polygon tool") { session.view.sketch.use(SketchTool.POLYGON) }
    val centre = pixelOf(session, Vec3(0.0, 0.0, 0.0)) ?: fail("$name: the sketch's origin is out of view")
    val corner = pixelOf(session, Vec3(CORNER_OUT, CORNER_OUT / 2, 0.0)) ?: fail("$name: the corner is out of view")
    clickAt(centre, "the polygon's centre")
    clickAt(corner, "the polygon's corner, its size typed", over = {
        TYPED.forEach { char -> key(KeyEvent.getExtendedKeyCodeForChar(char.code), char, "typing $char") }
        key(KeyEvent.VK_ENTER, '\n', "Enter, the polygon placed as typed")
    })
    key(KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED, "Escape, the next polygon let go")
    val drawn = { step("the sketch") { (session.part.feature(sketch).definition as? SketchFeature)?.sketch } }
    if (!settles("the polygon drawn") { drawn()?.curves?.count { it is SketchCurve.Line && !it.construction } == SIDES }) {
        fail("$name: \"$TYPED\" typed drew ${drawn()?.curves?.size} curves, not a hexagon")
    }
    val held = drawn()?.constraints?.filterIsInstance<SketchConstraint.Angle>()?.singleOrNull()
        ?: fail("$name: the hexagon typed with an angle holds no angle")
    if (held.value != ANGLE) fail("$name: the hexagon holds ${held.value}, not $ANGLE")
    val conflicting = step("the sketch solved") { session.evaluation.sketches[sketch]?.conflicting }
    if (!conflicting.isNullOrEmpty()) fail("$name: the hexagon's constraints conflict: $conflicting")
    return held.value
}

private const val TYPED = "12, 6, 15"
private const val ANGLE = "15 deg"
private const val SIDES = 6
private const val CORNER_OUT = 15.0
private const val TALLER = "30 mm"
private const val RISE = 10.0
private const val CLOSE = 1e-6
