package dittocad.model

import dittocad.code.units.Quantity
import dittocad.model.document.Part
import dittocad.model.evaluation.Locating
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Where a part's elements stand, asked again and again for the same part read with the same parameters, as each handle
 * drawn asks on each frame: the part's elements are placed once, and placed anew only for another part or other
 * parameters.
 */
class LocatingTest {
    @Test
    fun aPartsElementsArePlacedOnceForTheSamePartAndParameters() {
        val (one, outer) = Part().addingElement("outer")
        val (part, inner) = one.addingElement("inner", outer)
        val parameters = emptyMap<String, Quantity>()
        val made = Locating.placementsMade
        val frames = List(10) { Locating.frameOf(part, if (it % 2 == 0) inner else outer, parameters) }
        assertEquals(made + 1, Locating.placementsMade, "placed once for ten askings")
        assertEquals(Locating.frameOf(part, inner, HashMap(parameters)), frames[0], "placed anew alike")
        assertEquals(made + 2, Locating.placementsMade, "other parameters: placed anew")
        Locating.frameOf(part.addingElement("more").first, inner, parameters)
        assertEquals(made + 3, Locating.placementsMade, "another part: placed anew")
    }
}
