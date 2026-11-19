package dittocad.desktop

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.blendHalvesOf
import dittocad.ui.change
import dittocad.ui.dragPickedFace
import dittocad.ui.facesOf
import dittocad.ui.relinkHalf
import dittocad.ui.unlinkHalf

internal const val FILLET_HALVES_CHECK = "fillet-halves"

/**
 * `fillet-halves`: a new document's box filleted along a top edge, then a slot cut right through it across the fillet.
 * The fillet forks into two halves, both linked; one unlinked, dragging its face changes only its own radius, and
 * dragging the other half's face changes the fillet's; linked again, the half keeps its radius stored. The fillet's
 * own definition is never split (owner, 2026-11-19).
 */
internal fun UiRun.filletHalves(): String {
    val (session, box) = boxDocument()
    val fillet = step("a 4 mm fillet on a top edge, then a slot through the box across it") {
        val edge = EdgeReference(FaceReference("${box.creator.value}.side0"), FaceReference("${box.creator.value}.top"))
        val (filleted, id) = session.part.adding("Fillet", BlendFeature(listOf(edge), RADIUS))
        val slot = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "60 mm"),
            "-30 mm",
            origin = listOf("28 mm", "-10 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        session.change(filleted.adding("Slot", slot).first)
        id
    }
    settled(session, "the fillet and the slot").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val halves = step("reading the fillet's halves") { session.blendHalvesOf(fillet) }
    if (halves.size != 2 ||
        !halves.all { it.linked }
    ) {
        fail("$name: the slot left ${halves.size} halves, linked ${halves.map { it.linked }}")
    }
    step("unlinking the first half") { session.unlinkHalf(halves.first()) }
    drag(session, fillet, 0, "the unlinked half")
    if (session.blend(fillet).size != RADIUS) fail("$name: dragging the unlinked half changed the fillet: ${session.blend(fillet)}")
    val own = session.blend(fillet).forks.single().size
    if (own == RADIUS) fail("$name: dragging the unlinked half left its radius at $own")
    drag(session, fillet, 1, "the linked half")
    if (session.blend(fillet).size == RADIUS) fail("$name: dragging the linked half left the fillet's radius at $RADIUS")
    if (session.blend(fillet).forks.single().size != own) fail("$name: the linked half's drag changed the unlinked half")
    step("linking the first half again") { session.relinkHalf(session.blendHalvesOf(fillet).first()) }
    settled(session, "the half linked again").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val fork = session.blend(fillet).forks.single()
    if (!fork.linked || fork.size != own) fail("$name: linked again, the half did not keep its radius: $fork")
    val round = roundCutter(session, fillet)
    return "a slot forked the fillet in two linked halves; unlinked, one took $own of its own while the other set the " +
        "fillet's to ${session.blend(fillet).size}; linked again it kept $own. $round"
}

/**
 * The slot made a round cutter wider than the box, whose one wall bounds both halves: they are still told apart, and one
 * unlinked and dragged changes only its own radius.
 */
private fun UiRun.roundCutter(session: Session, fillet: FeatureId): String {
    step("the slot made a round cutter wider than the box") {
        val slot = session.part.features.first { it.name == "Slot" }
        val round = ExtrudeFeature(
            ProfileDefinition.Circle("25 mm"),
            "-30 mm",
            origin = listOf("30 mm", "20 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        session.change(session.part.updating(slot.id) { it.copy(definition = round) })
    }
    settled(session, "the round cutter").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val halves = step("reading the halves the round cutter left") { session.blendHalvesOf(fillet) }
    if (halves.size != 2 || halves.map { it.at }.toSet().size != 2) fail("$name: the round cutter left halves ${halves.map { it.at }}")
    val unlinked =
        halves.firstOrNull { !it.linked } ?: halves.first().also { first -> step("unlinking a half") { session.unlinkHalf(first) } }
    val before = session.blend(fillet)
    drag(session, fillet, session.blendHalvesOf(fillet).indexOfFirst { it.at == unlinked.at }, "the round cutter's unlinked half")
    val after = session.blend(fillet)
    if (after.size != before.size) fail("$name: dragging the round cutter's unlinked half changed the fillet: $after")
    if (after.sizeAt(unlinked.at) ==
        before.sizeAt(unlinked.at)
    ) {
        fail("$name: dragging the round cutter's unlinked half left it at ${after.sizeAt(unlinked.at)}")
    }
    return "A round cutter whose one wall bounds both halves still forked it in two, ${halves.map { it.at.value }}, the unlinked " +
        "one dragged to ${after.sizeAt(unlinked.at)} alone"
}

private fun Session.blend(id: FeatureId) = part.feature(id).definition as BlendFeature

/** Picks a face of half [index] of [fillet] and drags it a millimetre out. */
private fun UiRun.drag(session: Session, fillet: FeatureId, index: Int, what: String) {
    step("dragging a face of $what") {
        val faces = session.facesOf(session.blendHalvesOf(fillet)[index]).faces
        session.view.select(Selection.Faces(listOf(faces.first())))
        if (!session.dragPickedFace(1.0)) fail("$name: a face of $what did not drag")
    }
    settled(session, "$what dragged").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
}

private const val RADIUS = "4 mm"
