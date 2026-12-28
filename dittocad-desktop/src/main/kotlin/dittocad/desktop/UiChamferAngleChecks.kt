package dittocad.desktop

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.ui.Selection
import dittocad.ui.change

internal const val CHAMFER_ANGLE_CHECK = "chamfer-angle"

/**
 * `chamfer-angle`: a box's edge chamfered 5 mm, picked, Angle clicked in its inspector and 30 typed: the second
 * distance follows from the angle, 5 mm · tan 30°, one undo takes it back.
 */
internal fun UiRun.chamferAngle(): String {
    val (session, box) = boxDocument()
    val chamfer = step("the box's top edge chamfered") {
        val maker = box.creator.value
        val edge = EdgeReference(FaceReference("$maker.side0"), FaceReference("$maker.top"))
        val (part, id) = session.part.adding(CHAMFER, BlendFeature(listOf(edge), "$FIRST mm", BlendShape.CHAMFER))
        session.change(part)
        session.view.select(Selection.Feature(id))
        id
    }
    settled(session, "the chamfer made").takeIf { it.isNotEmpty() }?.let { fail("$name: the chamfer: ${it.joinToString("; ")}") }
    fun second() = step("the second distance") { (session.part.feature(chamfer).definition as BlendFeature).second }
    val before = second()
    var last: Any? = null
    settles("$ANGLE offered, standing still") {
        val now = boundsOfText(INSPECTOR_PANEL, ANGLE)
        (now != null && now == last).also { last = now }
    }
    val angle = step(ANGLE) { boundsOfText(INSPECTOR_PANEL, ANGLE) }
        ?: fail("$name: the chamfer offers no $ANGLE, its inspector shows ${inspectorTexts()}")
    clickAt(angle.center, ANGLE)
    typeInto(ANGLE, TYPED_ANGLE)
    settled(session, "the angle typed").takeIf { it.isNotEmpty() }?.let { fail("$name: the angle typed: ${it.joinToString("; ")}") }
    val set = second()
    if (set == before || set.isBlank()) fail("$name: $TYPED_ANGLE typed as the angle left the second distance at \"$set\"")
    val shown = pictured("the chamfer by its angle").let { step("the sizes shown") { inspectorTexts() } }
    step("undoing the angle") { session.undo() }
    if (second() != before) fail("$name: one undo left the second distance at ${second()}, not $before")
    step("redoing the angle") { session.redo() }
    settled(session, "the angle set again")
    return "a chamfer of $FIRST mm set to $TYPED_ANGLE° in its inspector: its second distance is $set, one undo took it back; shown $shown"
}

private const val CHAMFER = "Chamfer"
private const val ANGLE = "Angle"
private const val FIRST = 5
private const val TYPED_ANGLE = "30"
