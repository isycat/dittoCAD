package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet deleted from under a later one: the later one comes off and goes back on what is left, and each face it
 * lays back takes the name it had, by the faces it rounds; only the pieces over the deleted fillet go, with it.
 */
class PutBackNamesTest {
    @Test
    fun aRimLaidBackOverACornerDeletedKeepsTheNamesOfItsPieces() {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val uprights = block.edges.filter { edge -> abs(edge.curve.derivative(edge.start).normalized().z) > 0.5 }
        val cornered = Blends.fillet(block, uprights, 6.0, "corner").orThrow()
        val rimmed = Blends.fillet(cornered, cornered.faces.single { it.name == FaceName("block.top") }.edges, 1.0, "rim").orThrow()
        val corner = rimmed.faces.first { it.name.value.startsWith("corner") && it.surface is Cylinder }
        val deleted = Heals.deleteFaces(rimmed, setOf(corner.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(deleted).map { it.message }, "the check")
        val rim = { names: Collection<FaceName> -> names.filter { it.value.startsWith("rim") }.toSet() }
        val was = rim(rimmed.faces.map { it.name })
        val now = rim(deleted.faces.map { it.name })
        assertTrue(now.isNotEmpty() && was.containsAll(now), "every rim face laid back has a name it had: ${now - was}")
        // Over the four straight sides the rim's pieces keep their names; those over the corner deleted go.
        val sides = rimmed.faces.filter { it.name in was && it.surface is Cylinder && !it.name.value.contains("corner") }.map { it.name }
        assertEquals(4, sides.size, "the rim along the four sides")
        assertTrue(now.containsAll(sides), "the rim along the sides keeps its names: ${sides - now}")
        val over = rimmed.faces.filter { it.name in was && it.name.value.contains(corner.name.value) }.map { it.name }
        assertTrue(over.isNotEmpty() && over.none { it in now }, "the rim over the deleted corner goes: ${over.filter { it in now }}")
    }
}
