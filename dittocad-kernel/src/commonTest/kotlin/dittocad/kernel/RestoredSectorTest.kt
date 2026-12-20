package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test

class RestoredSectorTest {
    private val radius = 4.0
    private val height = 3.0
    private val fillet = 0.1
    private val distance = -0.5
    private val angle = PI / 12

    private fun roundedSector(outer: Double): Body {
        val x = outer * cos(angle)
        val y = outer * sin(angle)
        val centre = Vec2(0.0, 0.0)
        val start = Vec2(x, -y)
        val arc = Segment.ArcTo(Vec2(x, y), centre, true)
        val path = ProfileLoop.Path(start, listOf(arc, Segment.LineTo(centre), Segment.LineTo(start)))
        val stock = Solids.extrude(Profile(path), Frame.WORLD, height, "sector").orThrow()
        val rails = stock.edges.filter { it.midpoint.x > 0 && it.midpoint.z == height / 2 }
        val rounded = Blends.fillet(stock, rails, fillet, "side").orThrow()
        val edge = rounded.edges.single { (it.curve as? Circle)?.radius == outer && it.midpoint.z == height }
        return Blends.fillet(rounded, listOf(edge), fillet, "top", chain = true).orThrow()
    }

    @Test
    fun bothRoundsFollowTheChangedRadiusOfTheSector() {
        val blank = roundedSector(radius)
        val picked = blank.faces.single { (it.surface as? Cylinder)?.radius == radius }
        val after = Shells.moveFace(blank, picked.name, distance).orThrow()
        val expected = roundedSector(radius + distance)
        assertNear(checkedProperties(expected).volume, checkedProperties(after).volume)
    }
}
