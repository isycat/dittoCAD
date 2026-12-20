package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.instancing
import kotlin.test.Test
import kotlin.test.assertEquals

/** Everything inside a composite element, its instances' volumes too, inherits the part's colour, as loose volumes do (regression case 488). */
class CompositeColourTest {
    @Test
    fun everyVolumeInsideACompositeSharesOneColour() {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val (held, composite) = Part().addingElement("bracket")
        val (inner, lug) = held.addingElement("lug", composite)
        val (outer, plate) = inner.addingElement("plate", composite)
        val (lugged, _) = outer.adding("lug block", block, element = lug)
        val (plated, _) = lugged.adding("plate block", block.copy(origin = listOf("20 mm", "0 mm", "0 mm")), element = plate)
        val (instanced, _) = plated.instancing(lug, "lug 2", listOf("0 mm", "30 mm", "0 mm"))
        val (part, loose) = instanced.adding("loose", block.copy(origin = listOf("60 mm", "0 mm", "0 mm")))
        val session = Session(part, "bracket")
        val inside = session.evaluation.bodies.keys.filter { it != BodyId.of(loose) }
        assertEquals(3, inside.size, "two blocks and the instance's")
        val colours = session.evaluation.bodies.keys.map { checkNotNull(session.scene.body(it.value)).color }.toSet()
        assertEquals(setOf(session.painting.partColour), colours, "inside the composite and loose alike, the part's colour")
    }
}
