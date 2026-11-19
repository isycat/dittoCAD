package dittocad.desktop

import dittocad.exchange.step.Colour
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Material
import dittocad.model.document.ProfileDefinition
import dittocad.ui.change
import dittocad.viewport.Rgb

internal const val INHERITED_MATERIAL_CHECK = "inherited-material"
internal const val DEFAULT_MATERIAL_CHECK = "default-material"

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

/**
 * `default-material`: a box with no material of its own is drawn in the default material, #7673c6, 60% metallic and 30%
 * rough; given a glow three times its colour, it is drawn so, and a saved file keeps the intensity (owner, 2026-11-19).
 */
internal fun UiRun.defaultMaterial(): String {
    val (session, _) = boxDocument()
    val body = step("the box as drawn") { session.scene.bodies.single() }
    if (body.color !=
        Rgb(DEFAULT_RED, DEFAULT_GREEN, DEFAULT_BLUE)
    ) {
        fail("$name: a box with no material is drawn in ${body.color}, not #7673c6")
    }
    if (body.finish.metallic != DEFAULT_METALLIC || body.finish.roughness != DEFAULT_ROUGHNESS) {
        fail("$name: a box with no material is ${body.finish}, not 60% metallic and 30% rough")
    }
    val glowing = Material(Colour(DEFAULT_RED, DEFAULT_GREEN, DEFAULT_BLUE), emissive = Colour(40, 0, 0), emissiveIntensity = GLOW)
    step("a glow three times its colour") {
        session.change(session.part.copy(features = session.part.features.map { it.copy(material = glowing) }))
    }
    settled(session, "glowing")
    val finish = step("the glowing box as drawn") { session.scene.bodies.single().finish }
    if (finish.glowIntensity != GLOW) fail("$name: a glow of intensity $GLOW is drawn at ${finish.glowIntensity}")
    val kept = step("saving and reading the file") { DocumentFormat.decode(DocumentFormat.encode(Document.of(session.part))) }
    val material = kept.parts.single().features.firstNotNullOfOrNull { it.material }
    if (material?.emissiveIntensity != GLOW) fail("$name: the file kept a glow intensity of ${material?.emissiveIntensity}")
    return "a box with no material drawn in #7673c6, 60% metallic, 30% rough; a glow three times its colour drawn and kept"
}

private const val DEFAULT_RED = 0x76
private const val DEFAULT_GREEN = 0x73
private const val DEFAULT_BLUE = 0xc6
private const val DEFAULT_METALLIC = 0.6
private const val DEFAULT_ROUGHNESS = 0.3
private const val GLOW = 3.0
