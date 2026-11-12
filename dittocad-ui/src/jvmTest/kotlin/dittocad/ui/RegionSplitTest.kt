package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Report 316: an extrusion of separate regions split into one per region is a composed element holding an extrusion
 * per region side by side, each picking its own region, and what read the faces and the volume it made reads them still.
 */
class RegionSplitTest {
    private fun squares(): SketchFeature {
        val first = lines(listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 10.0, 0.0 to 10.0), closed = true)
        val second = lines(listOf(30.0 to 0.0, 40.0 to 0.0, 40.0 to 10.0, 30.0 to 10.0), closed = true, from = first.nextId)
        return SketchFeature(
            first.copy(points = first.points + second.points, curves = first.curves + second.curves, nextId = second.nextId),
        )
    }

    @Test
    fun anExtrusionSplitIntoOnePerRegionIsAComposedElementOfExtrusions() {
        val (withSketch, sketch) = Part().adding("squares", squares())
        val (extruded, extrusion) = withSketch.adding("pads", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm"))
        val session = Session(extruded, "split")
        val regions = session.regionsIn(ProfileDefinition.Sketched(sketch))
        assertEquals(2, regions.size)
        // A chamfer of the second pad's top edge, and a cut through both pads, read what the extrusion made.
        val top = session.evaluation.bodies.values.flatMap { it.faces }.map { it.name.value }.filter { it.endsWith(".top") }
        assertEquals(listOf("${extrusion.value}.r0.top", "${extrusion.value}.r1.top"), top.sorted())
        val edge = EdgeReference(FaceReference("${extrusion.value}.r1.side0"), FaceReference("${extrusion.value}.r1.top"))
        val (chamfered, chamfer) = session.part.adding("chamfer", BlendFeature(listOf(edge), "1 mm", BlendShape.CHAMFER))
        val cut = ExtrudeFeature(
            ProfileDefinition.Rectangle("50 mm", "2 mm"),
            "-10 mm",
            origin = listOf("-5 mm", "4 mm", "10 mm"),
            operation = Operation.Cut(TargetScope(include = listOf(BodyId(extrusion.value)))),
        )
        session.change(chamfered.adding("slot", cut).first)
        assertEquals(emptyList(), session.evaluation.problems)

        session.splitByRegions(extrusion)

        val element = session.part.elements.single()
        assertEquals("pads", element.name)
        val pads = session.part.features.filter { it.element == element.id }
        assertEquals(listOf("pads 1", "pads 2"), pads.map { it.name })
        assertEquals(
            regions.map(::listOf),
            pads.map { ((it.definition as ExtrudeFeature).profile as ProfileDefinition.Sketched).regions },
            "each picks its own region of the sketch",
        )
        assertEquals(extrusion, pads.first().id, "the first keeps its id, so what links to it keeps linking")
        val second = pads.last().id
        val blend = session.part.feature(chamfer).definition as BlendFeature
        assertEquals(EdgeReference(FaceReference("${second.value}.side0"), FaceReference("${second.value}.top")), blend.edges.single())
        val slot = session.part.features.single { it.name == "slot" }.definition as ExtrudeFeature
        assertEquals(pads.map { BodyId(it.id.value) }, assertNotNull(slot.operation.targets).include, "the cut still cuts both")
        assertEquals(emptyList(), session.evaluation.problems)
        assertTrue(session.evaluation.bodies.keys.containsAll(pads.map { BodyId(it.id.value) }), "a volume each")
        session.undo()
        assertEquals(extruded.features.size + 2, session.part.features.size, "one undo step")
        assertTrue(session.part.elements.isEmpty())
    }
}
