package dittocad.ui

import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Material
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.Rgb
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Volumes with no material of their own inherit the part's colour, however deep they stand in a group, and so do the
 * part's own volumes; only a volume or face the user repainted, or a file painted, keeps its own (owner reports 350
 * and 482).
 */
class GroupColoursTest {
    private fun box(at: String) = ExtrudeFeature(ProfileDefinition.Rectangle("4 mm", "4 mm"), "4 mm", origin = listOf(at, "0 mm", "0 mm"))

    @Test
    fun everyUnpaintedVolumeInheritsThePartsColourAndOnlyRepaintsKeepTheirOwn() {
        val (withGroup, group) = Part().addingElement("group")
        val (withInner, inner) = withGroup.addingElement("inner", group)
        val (withLoose, loose) = withInner.adding("loose", box("0 mm"))
        val (withFirst, first) = withLoose.adding("first", box("10 mm"), element = group)
        val (withSecond, second) = withFirst.adding("second", box("20 mm"), element = inner)
        val (withPainted, painted) = withSecond.adding("painted", box("30 mm"), element = inner)
        val face = Session(Document.of(withPainted), "faces").evaluation.solids.getValue(BodyId.of(second)).faces.first().name
        val part = withPainted.copy(
            features = withPainted.features.map {
                when (it.id) {
                    painted -> it.copy(material = Material(Colour(255, 0, 0)))
                    second -> it.copy(faceMaterials = mapOf(face.value to Material(Colour(0, 255, 0))))
                    else -> it
                }
            },
        )
        val session = Session(Document.of(part), "groups")
        val scene = session.scene
        fun colourOf(feature: dittocad.model.document.FeatureId) = scene.body(BodyId.of(feature).value)!!.color
        val partColour = session.painting.partColour
        assertEquals(partColour, colourOf(first), "a volume in the group inherits the part's colour")
        assertEquals(partColour, colourOf(second), "a volume in an element within the group inherits the part's colour")
        assertEquals(partColour, colourOf(loose), "a volume of the part itself inherits the part's colour")
        assertEquals(Rgb(255, 0, 0), colourOf(painted), "a repainted volume keeps its own colour")
        val secondBody = scene.body(BodyId.of(second).value)!!
        assertEquals(Rgb(0, 255, 0), secondBody.faceColors[face], "a repainted face keeps its own colour")
        assertEquals(setOf(face), secondBody.faceColors.keys, "only the repainted face")
    }

    /**
     * An imported file's solids held in a group keep the colours the file painted them, as a repaint keeps its own: the
     * file's colours were lost in the group's (regression case 482). A solid the file left unpainted inherits the part's colour.
     */
    @Test
    fun importedSolidsInAGroupKeepTheFilesColours() {
        val red = Colour(200, 30, 40)
        val solids = listOf(Vec3(0.0, 0.0, 0.0), Vec3(20.0, 0.0, 0.0), Vec3(40.0, 0.0, 0.0)).mapIndexed { index, at ->
            val block = Solids.box(Vec3(4.0, 4.0, 4.0), "block", Frame(at, Vec3.X, Vec3.Y)).orThrow()
            StepSolid("block $index", block, red.takeIf { index < 2 })
        }
        val text = StepExport.write("blocks", solids, "2026-11-12T00:00:00")
        val part = StepDocuments.read(text, "blocks.step").document.parts.single()
        val session = Session(Document.of(part), "blocks")
        val colours = session.scene.bodies.map { it.color }
        assertEquals(1, colours.count { it == session.painting.partColour }, "the unpainted solid in the part's colour: $colours")
        assertEquals(2, colours.count { it == Rgb(red.red, red.green, red.blue) }, "each painted solid in the file's colour: $colours")
    }
}
