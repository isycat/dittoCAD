package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A top rim chamfered round rounded uprights, up to the uprights' own radius: round each corner the chamfer is a piece
 * of a cone about the upright's axis, which at the radius holds its apex, where the chamfer's edge on the top has closed
 * to the corner's centre (refused before as "the distance is too large for these edges: the blend runs past 8 edges").
 */
class RimChamferTest {
    private fun prism(points: List<Vec2>) = Solids.extrude(Profile.polygon(points), Frame.WORLD, HEIGHT, "p").orThrow()

    /**
     * The volume of a convex prism [HEIGHT] high on [points], its uprights filleted [radius] and its top rim chamfered
     * [distance], by Pappus: each corner turning by θ loses `r²(tan(θ/2) − θ/2)` of its outline to the fillet; the rim
     * loses the chamfer's triangle, `d²/2`, along its straight runs, and round the corners, which turn a whole turn in
     * all, the same triangle turned about the uprights' axes, its centroid `r − d/3` out.
     */
    private fun expected(points: List<Vec2>, radius: Double, distance: Double): Double {
        val next = { i: Int -> points[(i + 1) % points.size] }
        val turns = points.indices.map { i ->
            val (one, two) = (next(i) - points[i]) to (next((i + 1) % points.size) - next(i))
            atan2(one.x * two.y - one.y * two.x, one.x * two.x + one.y * two.y)
        }
        val outline = points.indices.sumOf { i -> points[i].x * next(i).y - next(i).x * points[i].y } / 2
        val perimeter = points.indices.sumOf { i -> (next(i) - points[i]).length }
        val rounded = outline - turns.sumOf { radius * radius * (tan(it / 2) - it / 2) }
        val straight = perimeter - turns.sumOf { 2 * radius * tan(it / 2) }
        val section = distance * distance / 2
        return rounded * HEIGHT - straight * section - 2 * PI * (radius - distance / 3) * section
    }

    private fun chamfered(body: Body, radius: Double, distance: Double): Body {
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val rounded = Blends.fillet(body, uprights, radius, "u").orThrow()
        return Blends.chamfer(rounded, rounded.faceNamed(FaceName("p.top"))!!.edges, distance, "c").orThrow()
    }

    private val block = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(0.0, 30.0))

    private val hexagon = (0 until 6).map { Vec2(20.0 * cos(it * PI / 3), 20.0 * sin(it * PI / 3)) }

    private val triangle = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0))

    @Test
    fun aBlocksRimChamferedByItsUprightsRadiusEndsEachCornersConeAtItsApex() {
        listOf(1.0, 2.0).forEach { r ->
            val body = chamfered(prism(block), r, r)
            assertNear(expected(block, r, r), checkedProperties(body).volume, 1e-9, "radius $r")
            val cones = body.faces.filter { it.surface is Cone }
            assertTrue(cones.size == 4 && cones.all { face -> face.edges.size == 3 }, "each corner's cone ends at its apex: $cones")
        }
    }

    @Test
    fun aHexagonsOrATrianglesRimChamferedByItsUprightsRadiusToo() {
        assertNear(expected(hexagon, 1.0, 1.0), checkedProperties(chamfered(prism(hexagon), 1.0, 1.0)).volume, 1e-9, "hexagon")
        assertNear(expected(triangle, 2.0, 2.0), checkedProperties(chamfered(prism(triangle), 2.0, 2.0)).volume, 1e-9, "triangle")
        assertNear(expected(triangle, 2.0, 1.0), checkedProperties(chamfered(prism(triangle), 2.0, 1.0)).volume, 1e-9, "triangle by 1")
    }

    /**
     * The same over sizes from 0.2 to 4 mm on prisms with square, blunt and sharp corners. Each corner's cutter was a
     * box's corner less a whole cone, the boxes' shared edge running along the cone's axis through its point: built so,
     * of the 39 sizes a tenth apart 9 to 17 were refused on each shape ("the distance is too large for these edges:
     * the blend runs past 8 edges beside it"), 0.7, 1.7 and 2.5 mm on the block among them. All 39 build now on each
     * shape; a third of them are kept here, with those three.
     */
    @Test
    fun aRimChamferedByItsUprightsRadiusBuildsAtEverySize() {
        val parallelogram = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0))
        val sizes = (2..40 step 3).map { it / 10.0 } + listOf(0.7, 2.5)
        mapOf("block" to block, "hexagon" to hexagon, "parallelogram" to parallelogram, "triangle" to triangle).forEach { (what, shape) ->
            sizes.forEach { r ->
                assertNear(expected(shape, r, r), checkedProperties(chamfered(prism(shape), r, r)).volume, 1e-9, "$what by $r")
            }
        }
    }

    /**
     * Such a block offset in, as a shell's hollow: each corner's cone sinks below the top, so the corner splits in two,
     * the two flat chamfers beside it now meeting each other down to the cone's apex. A convex body offset in by a and
     * then by b is the body offset in by a + b, which here goes through other corners and splits. Moved in past the
     * fillets, the block is a smaller box with a narrower chamfer round its sharp rim, `3√2 − 4` wide by 3 in from 2.
     */
    @Test
    fun aBlockWithItsRimChamferedByItsUprightsRadiusOffsetsInPastItsCones() {
        val body = chamfered(prism(block), 2.0, 2.0)
        val inward = { b: Body, by: Double -> Shells.offset(b, -by).orThrow() }
        listOf(0.25 to 0.25, 0.5 to 1.0, 1.0 to 0.5).forEach { (a, b) ->
            val once = checkedProperties(inward(body, a + b)).volume
            assertNear(once, checkedProperties(inward(inward(body, a), b)).volume, 1e-12, "in by $a then $b")
        }
        val left = 3 * sqrt(2.0) - 4
        val sharp = 34.0 * 24.0 * 14.0 - 2 * (34.0 + 24.0) * left * left / 2 + 4 * left * left * left / 3
        assertNear(sharp, checkedProperties(inward(body, 3.0)).volume, 1e-12, "in by 3")
        val walls = checkedProperties(Shells.shell(body, 0.5, emptySet(), "s").orThrow()).volume
        assertNear(checkedProperties(body).volume - checkedProperties(inward(body, 0.5)).volume, walls, 1e-12, "walls 0.5 thick")
    }

    private companion object {
        const val HEIGHT = 20.0
    }
}
