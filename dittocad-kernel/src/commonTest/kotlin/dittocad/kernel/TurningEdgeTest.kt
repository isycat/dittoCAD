package dittocad.kernel

import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertTrue

private const val DEEP = 30.0
private const val HIGH = 10.0
private val BEZIER = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)

/**
 * A face moved asks nothing of an edge its move leaves where it is. An edge that turns back on its way, as a file's
 * curves between scalloped flanks do, runs at its middle against the way from its start to its end, which is how an
 * edge whose corners a move has taken past each other is known: its corners stand where they stood, and it has not closed.
 */
class TurningEdgeTest {
    /** A block whose front wall is drawn along an S that at its middle runs back the way it came. */
    private fun block(): Body {
        val turn = BSplineCurve(3, BEZIER, listOf(Vec3.ZERO, Vec3(16.0, 6.0, 0.0), Vec3(-6.0, -6.0, 0.0), Vec3(10.0, 0.0, 0.0)))
        val path = listOf(
            Segment.LineTo(Vec2(0.0, 0.0)),
            Segment.CurveTo(Vec2(10.0, 0.0), turn),
            Segment.LineTo(Vec2(20.0, 0.0)),
            Segment.LineTo(Vec2(20.0, -DEEP)),
            Segment.LineTo(Vec2(-10.0, -DEEP)),
            Segment.LineTo(Vec2(-10.0, 0.0)),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(-10.0, 0.0), path)), Frame.WORLD, HIGH, "s").orThrow()
    }

    @Test
    fun aFaceMovedFindsNoChangeAtAnEdgeElsewhereThatTurnsBackOnItsWay() {
        val block = block()
        val back = block.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).y < -0.5 }
        listOf(1.0, -1.0).forEach { sign ->
            val move = FaceMoves.moverOf(block, back.name, sign, Tolerance.DEFAULT)(0.005)
            assertTrue(Resurfacing(block, move, Tolerance.DEFAULT).meetsAsItDid(), "the faces meet as they did, the back moved $sign")
        }
    }
}
