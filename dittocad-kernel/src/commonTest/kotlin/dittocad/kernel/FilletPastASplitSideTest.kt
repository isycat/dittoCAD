package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block with a rounded upright corner, the edges between its walls and the round split just under the top, as a file
 * leaves them where a smaller fillet of the rim was taken off: a fillet of the rim that reaches past the splits makes the
 * solid it makes with those edges whole.
 */
class FilletPastASplitSideTest {
    @Test
    fun aFilletReachingPastTheSplitsOfTheEdgesBesideItIsAsWithThemWhole() = assertPast(RADIUS)

    @Test
    fun aFilletThatStaysShortOfTheSplitsIsAsWithThemWhole() = assertPast(SPLIT / 2)

    private fun assertPast(radius: Double) {
        val whole = checkedProperties(filleted(block(), radius)).volume
        assertNear(whole, checkedProperties(filleted(split(), radius)).volume, what = "the volume filleted past the splits:")
    }

    private fun filleted(body: Body, radius: Double): Body {
        val top = body.faces.single { (it.surface as? Cylinder)?.radius == DOME }
        val rim = top.edges.filter { edge -> edge.midpoint.let { it.x < 1e-9 || it.y < 1e-9 || it.x + it.y < ROUND } }
        assertEquals(3, rim.size, "the two walls' edges with the top and the round's")
        return Blends.filletMade(body, rim, radius, "rim").orThrow()
    }

    private fun split(): Body = listOf(Vec2(ROUND, 0.0), Vec2(0.0, ROUND)).fold(block()) { body, at ->
        val side = body.edges.single { it.midpoint.distanceTo(Vec3(at.x, at.y, it.midpoint.z)) < 1e-9 && it.curve is Line }
        val high = abs(side.startVertex.position.z - side.endVertex.position.z)
        val under = if (side.startVertex.position.z > side.endVertex.position.z) SPLIT / high else 1 - SPLIT / high
        body.splitAt(side, listOf(under))
    }

    private fun block(): Body {
        val outline = ProfileLoop.Path(
            Vec2(ROUND, 0.0),
            listOf(
                Segment.LineTo(Vec2(WIDE, 0.0)),
                Segment.LineTo(Vec2(WIDE, WIDE)),
                Segment.LineTo(Vec2(0.0, WIDE)),
                Segment.LineTo(Vec2(0.0, ROUND)),
                Segment.ArcTo(Vec2(ROUND, 0.0), Vec2(ROUND, ROUND), true),
            ),
        )
        val upright = Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 2 * HIGH, "block").orThrow()
        val along = Solids.cylinder(DOME, 4 * WIDE, "dome", Frame(Vec3(-WIDE, WIDE / 2, HIGH - DOME), Vec3.Y, Vec3.Z)).orThrow()
        return Booleans.intersect(upright, along).orThrow()
    }

    private companion object {
        const val WIDE = 30.0
        const val HIGH = 10.0
        const val DOME = 60.0
        const val ROUND = 5.0
        const val SPLIT = 0.4
        const val RADIUS = 1.0
    }
}
