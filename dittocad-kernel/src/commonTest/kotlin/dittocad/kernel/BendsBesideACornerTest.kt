package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

private const val DEGREE = 6
private const val TALL = 6.0
private const val REACH = 0.05

/**
 * A wall swept straight up from an outline of one piece of high degree with one tight corner in it, as each turn of a
 * coil a file sweeps. The bends were read only at the spread a search for a nearest point starts from, a few to the
 * piece and millimetres apart, so the corner stood for the wall millimetres either side of it: where a plane met the
 * wall, the whole of it was searched in cells as small as the corner asks (a public motor encoder's cuts took 43 to
 * 150 s and more). Read no wider apart than the corner's own radius, the corner stands for the wall beside it alone.
 */
class BendsBesideACornerTest {
    private val outline = listOf(
        Vec3(0.0, 0.0, 0.0),
        Vec3(3.0, 0.0, 0.0),
        Vec3(5.9, 0.0, 0.0),
        Vec3(6.0, 0.0, 0.0),
        Vec3(6.0, 0.1, 0.0),
        Vec3(6.0, 3.0, 0.0),
        Vec3(6.0, 6.0, 0.0),
    )
    private val wall = BSplineSurface(
        DEGREE,
        1,
        List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 },
        listOf(0.0, 0.0, 1.0, 1.0),
        outline.map { listOf(it, it + Vec3.Z * TALL) },
    )

    @Test
    fun aTightCornerStandsForTheWallBesideItAlone() {
        val corner = wall.point(Vec2(0.5, 0.5))
        val atCorner = wall.curvatureBound(corner, REACH)
        val beside = listOf(0.3, 0.7).map { wall.point(Vec2(it, 0.5)) }
        beside.forEach { p ->
            val bound = wall.curvatureBound(p, REACH)
            val away = p.distanceTo(corner)
            assertTrue(bound < atCorner / 2, "$away mm from a corner that bends $atCorner, the wall is taken to bend $bound")
        }
    }
}
