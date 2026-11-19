package dittocad.desktop

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.change

internal const val INHERITED_MATERIAL_CHECK = "inherited-material"

/**
 * `inherited-material`: a new document, a box made in it, then a second box in a group of the part and a third loose:
 * none has a material of its own, so all three are drawn in one colour, the part's, never one generated for each.
 */
internal fun UiRun.inheritedMaterial(): String {
    val (session, _) = boxDocument()
    step("a second box in a group, a third loose") {
        val (grouped, group) = session.part.addingElement("group")
        val box = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("60 mm", "0 mm", "0 mm"))
        val (held, _) = grouped.adding("held", box, element = group)
        session.change(held.adding("loose", box.copy(origin = listOf("90 mm", "0 mm", "0 mm"))).first)
    }
    settled(session, "the three boxes").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val colours = step("reading the boxes' colours") { session.scene.bodies.map { it.color } }
    if (colours.size != BOXES) fail("$name: $BOXES boxes made ${colours.size} volumes")
    if (colours.toSet().size != 1) fail("$name: boxes with no material of their own are drawn in different colours: $colours")
    return "three boxes with no material of their own, one in a group, all drawn in the part's colour ${colours.first()}"
}

private const val BOXES = 3
