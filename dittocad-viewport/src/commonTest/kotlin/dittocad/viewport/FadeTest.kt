package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A volume without end is drawn whole where it acts and fades out past it, over its fade's length and no further: no
 * cap or edge stands where its drawing ends, since it has no end there.
 */
class FadeTest {
    // A 10 by 10 prism 100 long up Z from the origin, as a cut's volume running up past everything.
    private val prism = Solids.box(Vec3(10.0, 10.0, 100.0), "prism", Frame.WORLD).orThrow()
    private val mesh = Tessellator().mesh(prism).orThrow()

    private fun heights(points: List<Vec3>) = points.map { it.z }

    @Test
    fun pastWhereItActsItFadesOutOverItsLengthAndEndsThere() {
        val fade = Fade(Vec3.Z, 0.0..20.0, 10.0, before = false, after = true)
        val (drawn, shown) = faded(mesh, listOf(fade))
        assertEquals(drawn.faces.size, shown.size, "how much each face shows")
        val all = drawn.faces.flatMap { it.positions }
        assertEquals(30.0, heights(all).max(), 1e-9, "drawn to its fade's length past where it acts, not to its own end")
        assertEquals(0.0, heights(all).min(), 1e-9, "its profile's end stands where it is")
        drawn.faces.zip(shown).forEach { (face, much) ->
            val middle = heights(face.positions).average()
            if (middle < 20.0) assertEquals(1.0, much, "whole where it acts, at $middle")
            if (middle > 20.0) assertTrue(much < 1.0 && much > 0.0, "fading past where it acts, at $middle: $much")
        }
        // The farther past, the less shown.
        val fading = drawn.faces.zip(shown).filter { it.second < 1.0 }.map { heights(it.first.positions).average() to it.second }
            .sortedBy { it.first }
        assertTrue(fading.size >= Fade.BANDS, "in bands: ${fading.size}")
        fading.zipWithNext().forEach { (near, far) -> assertTrue(far.second <= near.second, "$near then $far") }
        // No cap where the drawing ends: no flat face across the way there shows.
        val capAtEnd = drawn.faces.zip(shown).filter { (face, _) -> heights(face.positions).all { kotlin.math.abs(it - 30.0) < 1e-9 } }
        assertTrue(capAtEnd.all { it.second < 0.01 }, "its far cap does not show: ${capAtEnd.map { it.second }}")
        // Edges stand only where it is whole.
        assertTrue(drawn.edges.flatMap { it.points }.all { it.z <= 20.0 + 1e-9 }, "no edge past where it acts")
        assertTrue(drawn.edges.isNotEmpty(), "its edges where it acts")
        // Whole pieces first: each face and edge is found at the piece where it is whole.
        val firstFading = shown.indexOfFirst { it < 1.0 }
        assertTrue(shown.drop(firstFading).all { it < 1.0 }, "every whole piece before any fading one")
    }

    @Test
    fun runningBothWaysItFadesAtBothEnds() {
        val fade = Fade(Vec3.Z, 40.0..60.0, 5.0, before = true, after = true)
        val (drawn, shown) = faded(mesh, listOf(fade))
        val all = heights(drawn.faces.flatMap { it.positions })
        assertEquals(35.0, all.min(), 1e-9)
        assertEquals(65.0, all.max(), 1e-9)
        assertTrue(drawn.edges.flatMap { it.points }.all { it.z in 40.0 - 1e-9..60.0 + 1e-9 }, "edges where it is whole")
        assertTrue(shown.any { it < 1.0 } && shown.any { it == 1.0 })
    }

    @Test
    fun howMuchShowsGoesSmoothlyFromAllToNone() {
        val fade = Fade(Vec3.Z, 0.0..20.0, 10.0, before = false, after = true)
        assertEquals(1.0, fade.shownAt(10.0))
        assertEquals(1.0, fade.shownAt(20.0))
        assertEquals(0.5, fade.shownAt(25.0), 1e-12)
        assertEquals(0.0, fade.shownAt(30.0))
        assertEquals(1.0, fade.shownAt(-50.0), "an end that does not run on does not fade")
    }
}
