package dittocad.kernel.topology

import dittocad.kernel.Alone
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The surfaces and curves of a volume moved where an assembly places it are moved as each is first read, and let go at
 * rest but those of the parts in use: moved again, the same, when next read. The RC buggy's placed parts held about
 * 150 MB of them at rest, read by its collision search and by nothing after it.
 */
@Alone
class MovedLetGoJvmTest {
    private val box = Solids.box(Vec3(30.0, 20.0, 10.0), "box").orThrow()

    private fun placed(x: Double) = box.transformed(Transform.translation(Vec3(x, 0.0, 0.0)))

    @Test
    fun movedSurfacesAndCurvesAreLetGoAtRestButThoseOfWhatIsKept() {
        val (used, unused) = placed(100.0) to placed(200.0)
        val before = unused.faces.map { it.surface } to unused.edges.map { it.curve }
        used.faces.forEach { it.surface }
        used.edges.forEach { it.curve }
        assertTrue(unused.faces.all { it.surfaceKnown } && unused.edges.all { it.curveKnown }, "moved as read")
        AtRest.forgetAllBut { listOf(used) }
        assertFalse(unused.faces.any { it.surfaceKnown } || unused.edges.any { it.curveKnown }, "let go at rest")
        assertTrue(used.faces.all { it.surfaceKnown } && used.edges.all { it.curveKnown }, "what is kept stays")
        assertEquals(before, unused.faces.map { it.surface } to unused.edges.map { it.curve }, "moved again, the same")
        AtRest.forgetAllBut { emptyList() }
        assertFalse(used.faces.any { it.surfaceKnown }, "kept before, let go once no longer kept")
    }
}
