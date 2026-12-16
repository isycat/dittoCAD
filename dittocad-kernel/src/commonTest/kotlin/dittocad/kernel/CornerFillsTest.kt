package dittocad.kernel

import dittocad.kernel.construct.CornerFills
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * The wedge a shell's walls keep at an edge between two faces, built from the faces' surfaces moved in and the curve
 * where those meet, with no cross-section of the edge: between faces square to each other it is the square the two
 * moved-in surfaces leave at the edge, run along it.
 */
class CornerFillsTest {
    @Test
    fun theWedgeBetweenSquareFacesIsTheSquareTheirOffsetsLeave() {
        val body = Solids.extrude(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, 0.0),
                    listOf(Vec2(SIDE, 0.0), Vec2(SIDE, SIDE), Vec2(0.0, SIDE), Vec2(0.0, 0.0)).map { Segment.LineTo(it) },
                ),
            ),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            LENGTH,
            "p",
        ).orThrow()
        val near = Tolerance.DEFAULT.linear
        val top = body.faces.single { it.bounds.minZ > SIDE - near }
        val side = body.faces.single { it.bounds.minX > SIDE - near }
        val edge = top.loops.flatMap { it.coedges }.map { it.edge }.single { e -> side.loops.any { l -> l.coedges.any { it.edge === e } } }
        val wedge = CornerFills(WALL, Tolerance.DEFAULT).fill(edge, inward(top, edge), inward(side, edge), "wedge")
        assertNear(WALL * WALL * LENGTH, checkedProperties(assertNotNull(wedge)).volume, what = "the wedge at the block's top edge")
    }

    /** [f]'s surface moved [WALL] in and [e], a line, moved square onto it. */
    private fun inward(f: Face, e: Edge): CornerFills.Side {
        val line = e.curve as Line
        val normal = f.normalAt(line.origin)
        return CornerFills.Side(
            f,
            f.surface.offset(-WALL * (if (f.forward) 1.0 else -1.0)),
            Line(line.origin - normal * WALL, line.direction),
            -WALL,
            -1.0,
        )
    }

    private companion object {
        const val SIDE = 10.0
        const val LENGTH = 10.0
        const val WALL = 0.5
    }
}
