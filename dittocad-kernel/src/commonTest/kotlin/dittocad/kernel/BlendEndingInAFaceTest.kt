package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Ease
import dittocad.kernel.blend.EasedStretch
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * NIST CTC-02's slot (report 405): a wall's top edge that runs on smoothly into the top edge of a round turning
 * outwards, blended alone. Past the edge's end its line lies across the top face, the body under it: the blend cuts
 * no groove along the face beyond, but runs out round the round, its size easing to nothing with no step.
 */
class BlendEndingInAFaceTest {
    /** An L, 10 high, its inside corner rounded 5: the wall along y = 10 runs on at x = 15 into the round. */
    private fun bracket(): Body {
        val path = listOf(
            Segment.LineTo(Vec2(40.0, 0.0)),
            Segment.LineTo(Vec2(40.0, 10.0)),
            Segment.LineTo(Vec2(15.0, 10.0)),
            Segment.ArcTo(Vec2(10.0, 15.0), Vec2(15.0, 15.0), false),
            Segment.LineTo(Vec2(10.0, 30.0)),
            Segment.LineTo(Vec2(0.0, 30.0)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)), Frame.WORLD, HIGH, "bracket").orThrow()
    }

    /** The top edge of the wall along y = 10, from the round at x = 15 out to the end at x = 40. */
    private fun wallTop(body: Body): List<Edge> = body.edges.filter { edge ->
        edge.curve is Line && abs(edge.midpoint.z - HIGH) < 1e-9 && abs(edge.midpoint.y - 10.0) < 1e-9
    }.also { assertEquals(1, it.size, "one top edge of the wall") }

    @Test
    fun aBlendOfTheWallsTopEdgeAloneEndsWhereTheEdgeDoes() {
        val body = bracket()
        val before = checkedProperties(body).volume
        listOf(0.5, 1.0, 3.0).forEach { size ->
            listOf(true, false).forEach { round ->
                val made = (
                    if (round) {
                        Blends.fillet(
                            body,
                            wallTop(body),
                            size,
                            "f",
                        )
                    } else {
                        Blends.chamfer(body, wallTop(body), size, "f")
                    }
                    ).orThrow()
                val what = "a ${if (round) "fillet" else "chamfer"} of $size"
                val outs = made.faces.count { (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled }
                assertEquals(1, outs, "$what: its run-out round the round")
                val section = if (round) size * size * (1 - PI / 4) else size * size / 2
                val taken = before - checkedProperties(made).volume
                assertTrue(
                    taken > section * LONG && taken < section * (LONG + EasedStretch.lengthFor(Ease(size, 0.0, LONG))),
                    "$what takes $taken",
                )
            }
        }
    }

    private companion object {
        const val HIGH = 10.0

        /** The wall's top edge, from the round to the end. */
        const val LONG = 25.0
    }
}
