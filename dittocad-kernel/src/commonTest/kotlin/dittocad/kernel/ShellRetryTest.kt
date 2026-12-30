package dittocad.kernel

import dittocad.kernel.construct.ShellNames
import dittocad.kernel.construct.ShellTools
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShellRetryTest {
    private val stock = box(2.0, 2.0, 2.0)
    private val wall = box(1.0, 1.0, 1.0, name = "wall")

    @Test
    fun aChangedWallOrHandledFaceRequiresAnotherTrim() {
        val first = stock.faces.first()
        val last = stock.faces.last()
        for (missing in listOf(false, true)) {
            val tools = ShellTools()
            tools.forFace(first) { if (missing) null else listOf(first) to wall }
            assertTrue(tools.unchanged(stock, stock, emptySet()))
            assertFalse(tools.unchanged(stock, wall, emptySet()))
            assertFalse(tools.unchanged(stock, stock, setOf(first)))
            tools.forFace(last) { listOf(first, last) to wall }
            assertFalse(tools.unchanged(stock, stock, emptySet()))
        }
    }

    @Test
    fun anUnchangedRetryBuildsNoToolsAndLeavesLaterNamesAlone() {
        val deep = Body(stock.faces.map { Face(it.surface, it.forward, it.loops, FaceName("a~b~${it.name}")) })
        val reference = ShellNames("h")
        reference.compact(deep)
        val expected = reference.compact(deep).faces.map { it.name }
        for (count in listOf(10, 1_000)) {
            val tools = ShellTools()
            val extras = (1..count).map { box(1.0, 1.0, 1.0, Vec3.X * (-2.0 * it), "part$it").faces.first() }
            extras.forEach { face -> tools.forFace(face) { listOf(face) to wall } }
            val names = ShellNames("h")
            assertTrue(tools.unchanged(stock, stock, emptySet()))
            names.reserve(deep.faces.size)
            assertEquals(expected, names.compact(deep).faces.map { it.name })
        }
    }
}
