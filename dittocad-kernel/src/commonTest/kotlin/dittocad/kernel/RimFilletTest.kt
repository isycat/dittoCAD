package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A top rim filleted by the radius of the rounded uprights it ends on, where the rim's ball stays put round each corner. */
class RimFilletTest {
    private fun block() = box(40.0, 30.0, 20.0, name = "box")

    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    private fun topEdges(body: Body) = (0..3).flatMap { edge(body, "box.top", "box.side$it") }

    /**
     * A block's upright edges filleted 3 mm, then its top rim by the same 3 mm: the commonest of orders, refused as "the
     * radius is too large for these edges: the blend runs past 8 edges beside it". Round each quarter circle the top
     * ends on, the ball's centre stays on the upright's axis, so the fillet there is an eighth of a ball, between the
     * straight edges' fillets. It is the solid the two fillets make as one feature: the rounded column, less the rim's
     * section along the straight 116 mm, less at each corner a quarter column 3 high but for its eighth of a ball.
     * Shelled with walls thicker than the fillets, its hollow is the block's own.
     */
    @Test
    fun aRimFilletedByAsMuchAsTheUprightsItEndsOnRoundsTheirCornersWithBalls() {
        val body = block()
        val uprights = (0..3).flatMap { edge(body, "box.side$it", "box.side${(it + 1) % 4}") }
        val r = 3.0
        val column = Blends.fillet(body, uprights, r, "u").orThrow()
        val rim = column.faceNamed(FaceName("box.top"))!!.edges
        assertEquals(8, rim.size, "four straight edges and four quarter circles")
        val rounded = Blends.fillet(column, rim, r, "r").orThrow()
        val expected = (1200.0 - (4 - PI) * r * r) * 20.0 - (1 - PI / 4) * r * r * 116.0 - 4 * PI * r * r * r / 12
        assertNear(expected, checkedProperties(rounded).volume, what = "uprights, then the top rim, by 3")
        val atOnce = Blends.fillet(body, uprights + topEdges(body), r, "f").orThrow()
        assertNear(expected, checkedProperties(atOnce).volume, what = "uprights and top rim as one blend")
        assertEquals(4, rounded.faces.count { it.surface is Sphere }, "a ball at each corner")
        val shelled = Shells.shell(rounded, 3.5, emptySet(), "s").orThrow()
        assertNear(expected - 33.0 * 23.0 * 13.0, checkedProperties(shelled).volume, what = "shelled 3.5")
    }

    /**
     * An L-shaped block's six uprights filleted 2 mm, then its top rim by the same: five corners turn outwards and
     * take a ball each, and the sixth, inside the L's elbow, turns inwards, where the rim's fillet goes a quarter of
     * the way round the upright's axis, 4 mm out. The cut gives that arc its own part of the turn and stops the
     * straight fillets where they run on into it; their ends lie on one plane through the axis, which cuts the arc's
     * torus in the very circle the straight fillet ends on. The solid is the rounded column, less the rim's section
     * along its 116 mm of straight edge, less each outward corner's quarter column but for its eighth of a ball, less
     * the section turned a quarter round the elbow; and it is the one both fillets make as one blend.
     */
    @Test
    fun anLShapedBlocksRimFilletedByItsUprightsRadiusTurnsItsElbowToo() {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(20.0, 15.0), Vec2(20.0, 30.0), Vec2(0.0, 30.0))
        val body = Solids.extrude(Profile.polygon(outline), Frame.WORLD, 20.0, "p").orThrow()
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        val r = 2.0
        val section = (1 - PI / 4) * r * r
        val column = Blends.fillet(body, uprights, r, "u").orThrow()
        assertNear((900.0 - 4 * section) * 20.0, checkedProperties(column).volume, what = "the column: five corners less, one more")
        val rim = column.faceNamed(FaceName("p.top"))!!.edges
        assertEquals(12, rim.size, "six straight edges and six quarter circles")
        val rounded = Blends.fillet(column, rim, r, "r").orThrow()
        val elbow = PI / 2 * (2 * r * section - r * r * r / 6)
        val expected = (900.0 - 4 * section) * 20.0 - section * 116.0 - 5 * PI * r * r * r / 12 - elbow
        assertNear(expected, checkedProperties(rounded).volume, what = "uprights, then the top rim, by 2")
        val top = body.faceNamed(FaceName("p.top"))!!.edges
        assertNear(expected, checkedProperties(Blends.fillet(body, uprights + top, r, "f").orThrow()).volume, what = "as one blend")
        assertEquals(5, rounded.faces.count { it.surface is Sphere }, "a ball at each outward corner")
        assertEquals(1, rounded.faces.count { it.surface is Torus && it.name.value.startsWith("r[") }, "one torus round the elbow")
    }

    /**
     * Prisms whose corners are not square, over a hexagon, a parallelogram and a 30-40-50 triangle: uprights filleted
     * 2 mm, then the top rim by the same. Each rounded corner takes its piece of a ball, a sixth of a turn wide at the
     * hexagon's and up to 143 degrees at the triangle's sharpest. Past a blunt corner a straight fillet's section would
     * run on under the next edge, so it stops where it runs on into the corner's arc, as at an L's elbow. Each solid
     * is the one both fillets make as one blend.
     */
    @Test
    fun aRimFilletedByItsUprightsRadiusRoundsCornersThatAreNotSquare() {
        val prism = { points: List<Vec2> -> Solids.extrude(Profile.polygon(points), Frame.WORLD, 20.0, "p").orThrow() }
        val shapes = mapOf(
            "the hexagon" to prism((0 until 6).map { Vec2(20.0 * cos(it * PI / 3), 20.0 * sin(it * PI / 3)) }),
            "the parallelogram" to prism(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0))),
            "the triangle" to prism(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0))),
        )
        shapes.forEach { (what, body) ->
            val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
            val column = Blends.fillet(body, uprights, 2.0, "u").orThrow()
            val rounded = Blends.fillet(column, column.faceNamed(FaceName("p.top"))!!.edges, 2.0, "r").orThrow()
            val atOnce = Blends.fillet(body, uprights + body.faceNamed(FaceName("p.top"))!!.edges, 2.0, "f").orThrow()
            assertNear(checkedProperties(atOnce).volume, checkedProperties(rounded).volume, what = "$what: uprights, then the rim")
            assertEquals(uprights.size, rounded.faces.count { it.surface is Sphere }, "$what has a ball at each corner")
        }
    }

    /**
     * A 30-40-50 triangle's prism with its top rim filleted 1 mm, offset in by half that, as a shell's hollow of walls
     * half as thick as the fillet (refused before as an offset that "closes faces up"): the triangle moved in is the
     * same triangle smaller about its incentre, 10 mm from each side, and the rim's fillet has half its radius left.
     * The fillets' ends at the sharp corners lie on ellipses, each found again between its moved ends the right way round.
     */
    @Test
    fun aTrianglesFilletedRimOffsetsInByHalfItsRadius() {
        val triangle = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0))
        val prism = { points: List<Vec2>, height: Double -> Solids.extrude(Profile.polygon(points), Frame.WORLD, height, "p").orThrow() }
        val rimmed = { body: Body, radius: Double -> Blends.fillet(body, body.faceNamed(FaceName("p.top"))!!.edges, radius, "r").orThrow() }
        val whole = rimmed(prism(triangle, 20.0), 1.0)
        listOf(0.25, 0.5, 0.6).forEach { by ->
            val smaller = triangle.map { Vec2(10.0, 10.0) + (it - Vec2(10.0, 10.0)) * ((10.0 - by) / 10.0) }
            val expected = checkedProperties(rimmed(prism(smaller, 20.0 - 2 * by), 1.0 - by)).volume
            assertNear(expected, checkedProperties(Shells.offset(whole, -by).orThrow()).volume, what = "in by $by")
        }
    }

    /**
     * The same rim filleted 2 and 3.2 mm, offset in until a twentieth to three tenths of a millimetre is left of the
     * fillet (refused: "where two faces' offsets meet near an edge was not found", for nearly every size from 2 mm up).
     * Two fillets that meet at a corner meet in one of the two curves their cylinders cross in; with little radius
     * left the two curves lie close together, and the edge was looked for on the wrong one.
     */
    @Test
    fun aTrianglesFilletedRimOffsetsInUntilLittleIsLeftOfItsRadius() {
        val triangle = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0))
        val prism = { points: List<Vec2>, height: Double -> Solids.extrude(Profile.polygon(points), Frame.WORLD, height, "p").orThrow() }
        val rimmed = { body: Body, radius: Double -> Blends.fillet(body, body.faceNamed(FaceName("p.top"))!!.edges, radius, "r").orThrow() }
        listOf(2.0, 3.2).forEach { radius ->
            val whole = rimmed(prism(triangle, 20.0), radius)
            listOf(0.3, 0.2, 0.1, 0.05).forEach { left ->
                val by = radius - left
                val smaller = triangle.map { Vec2(10.0, 10.0) + (it - Vec2(10.0, 10.0)) * ((10.0 - by) / 10.0) }
                val expected = checkedProperties(rimmed(prism(smaller, 20.0 - 2 * by), left)).volume
                assertNear(expected, checkedProperties(Shells.offset(whole, -by).orThrow()).volume, what = "rim $radius in by $by")
            }
        }
    }

    /**
     * A rim blended by more than its uprights' radius: no ball of that size rolls round a corner's arc, so the blends
     * either side of each corner ease down to the uprights' radius as they come to it and close over the arc in the
     * ball of that radius ([dittocad.kernel.blend.EasedCorner]), two eased stretches a corner, with no crease (refused
     * once: "the radius is too large for these edges: the blend runs past 8 edges beside it"; then mitred, creasing the
     * uprights' rounding). Each takes more than the blend just as wide as the uprights' radius. A block's volumes are
     * held by the sweep's closed form ([MatrixSubsetTest]), the stretches' smoothness by [EasedCornerTest].
     */
    @Test
    fun aRimBlendedByMoreThanItsUprightsRadiusEasesDownToItAtItsCorners() {
        val shapes = mapOf(
            "block" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(0.0, 30.0)),
            "hexagon" to (0 until 6).map { Vec2(20.0 * cos(it * PI / 3), 20.0 * sin(it * PI / 3)) },
            "triangle" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0)),
        )
        shapes.forEach { (what, points) ->
            val sharp = Solids.extrude(Profile.polygon(points), Frame.WORLD, 20.0, "p").orThrow()
            val uprights = sharp.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
            listOf(0.5 to 0.75, 1.0 to 1.5, 1.0 to 3.0, 2.0 to 2.1).forEach { (radius, size) ->
                val column = Blends.fillet(sharp, uprights, radius, "u").orThrow()
                listOf(true, false).forEach { round ->
                    assertEases(column, "$what uprights $radius", 2 * points.size, size to radius, round)
                }
            }
        }
    }

    /** [column]'s rim blended by the first of [sizes], a fillet where [round], eases at each of its [corners], taking more than the second. */
    private fun assertEases(column: Body, what: String, corners: Int, sizes: Pair<Double, Double>, round: Boolean) {
        val rim = column.faceNamed(FaceName("p.top"))!!.edges
        val blend = { s: Double -> (if (round) Blends.fillet(column, rim, s, "r") else Blends.chamfer(column, rim, s, "r")).orThrow() }
        val case = "$what, ${if (round) "fillet" else "chamfer"} ${sizes.first}"
        val made = blend(sizes.first)
        assertEquals(
            corners,
            made.faces.count {
                (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled
            },
            "$case: eased stretches",
        )
        assertTrue(
            checkedProperties(made).volume < checkedProperties(blend(sizes.second)).volume,
            "$case takes more than one of ${sizes.second}",
        )
    }

    /**
     * A corner's arc blended alone by more than its own radius is not built: nothing runs on past it to swallow it.
     * It is refused by the edge that is too tight and that edge's radius, the size to stay within, where it said only
     * that the radius was too large for these edges.
     */
    @Test
    fun aCornersArcBlendedAloneByMoreThanItsRadiusNamesItselfAsTooTight() {
        val body = block()
        val uprights = (0..3).flatMap { edge(body, "box.side$it", "box.side${(it + 1) % 4}") }
        val column = Blends.fillet(body, uprights, 2.0, "u").orThrow()
        val arc = column.faceNamed(FaceName("box.top"))!!.edges.first { it.curve !is Line }
        val refused = (Blends.fillet(column, listOf(arc), 3.0, "r") as Outcome.Failed).failure
        val tight = "is larger than the radius of 2 mm that the edge between "
        assertTrue(refused.message.startsWith("the radius of 3 mm $tight"), refused.message)
        assertTrue(refused.message.endsWith("turns round, and the blend could not be carried past that corner"), refused.message)
        assertEquals("use a radius of 2 mm or less, or round that corner by more first", refused.fix.toString())
        val chamfer = (Blends.chamfer(column, listOf(arc), 3.0, "c") as Outcome.Failed).failure
        assertTrue(chamfer.message.startsWith("the distance of 3 mm $tight"), chamfer.message)
    }

    /**
     * The same triangle with its uprights filleted 1 mm and its rim 0.5 mm, shelled open through its top (refused
     * before: "two surfaces meet in too intricate a curve"). Round each corner the rim's fillet lies on a torus as wide
     * as its tube, which closes to a point on its axis, and the opening's walls stand over the hollow's flat top,
     * cutting across those tori. The hollow is the triangle smaller about its incentre, with what radii are left, built
     * afresh here. The shell is the body less that hollow, less the hollow's flat top carried up through the wall
     * above it: the triangle 1 mm in from each side, 9 mm about its incentre, grown by what the corners keep, 0.5 mm
     * until the walls are thicker than the rim's fillet and the hollow's top reaches its sides.
     */
    @Test
    fun aTrianglesRoundedRimShellsOpenThroughItsTop() {
        val rounded = { inset: Double ->
            val points = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0))
                .map { Vec2(10.0, 10.0) + (it - Vec2(10.0, 10.0)) * ((10.0 - inset) / 10.0) }
            val body = Solids.extrude(Profile.polygon(points), Frame.WORLD, 20.0 - 2 * inset, "p").orThrow()
            val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
            val column = Blends.fillet(body, uprights, 1.0 - inset, "u").orThrow()
            if (inset < 0.5) Blends.fillet(column, column.faceNamed(FaceName("p.top"))!!.edges, 0.5 - inset, "r").orThrow() else column
        }
        val whole = rounded(0.0)
        listOf(0.25, 0.5, 0.75).forEach { walls ->
            val hollow = checkedProperties(rounded(walls)).volume
            assertNear(hollow, checkedProperties(Shells.offset(whole, -walls).orThrow()).volume, what = "hollow $walls")
            val corners = 1.0 - maxOf(walls, 0.5)
            val top = 600.0 * 0.81 + 120.0 * 0.9 * corners + PI * corners * corners
            val shell = Shells.shell(whole, walls, setOf(FaceName("p.top")), "s").orThrow()
            assertNear(checkedProperties(whole).volume - hollow - top * walls, checkedProperties(shell).volume, what = "walls $walls")
        }
    }

    /**
     * A rim filleted by its uprights' radius at sizes from 0.2 to 4 mm, a tenth apart, on prisms with square, blunt
     * and sharp corners, against the closed form: the rounded column, less the fillet's section along the straight
     * runs, less round the corners, which turn a whole turn in all, a column of the radius as high as the radius but
     * for its half ball. Each corner's cutter was a box's corner less a whole ball, and each straight fillet's ended on
     * the plane through the one point where that ball touches the top: 9 to 23 of these 39 sizes were refused on each
     * shape ("the radius is too large for these edges: the blend runs past 8 edges beside it"), 1.1 mm on the block
     * among them. The rim is now cut by one cutter, the fillet's section carried once round it (blend `RimSweep`).
     */
    @Test
    fun aRimFilletedByItsUprightsRadiusBuildsAtEverySize() {
        val shapes = mapOf(
            "block" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(0.0, 30.0)),
            "hexagon" to (0 until 6).map { Vec2(20.0 * cos(it * PI / 3), 20.0 * sin(it * PI / 3)) },
            "parallelogram" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0)),
            "triangle" to listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0)),
        )
        shapes.forEach { (what, points) ->
            val next = { i: Int -> points[(i + 1) % points.size] }
            val turns = points.indices.map { i ->
                val (one, two) = (next(i) - points[i]) to (next((i + 1) % points.size) - next(i))
                atan2(one.x * two.y - one.y * two.x, one.x * two.x + one.y * two.y)
            }
            val outline = points.indices.sumOf { i -> points[i].x * next(i).y - next(i).x * points[i].y } / 2
            val perimeter = points.indices.sumOf { i -> (next(i) - points[i]).length }
            val body = Solids.extrude(Profile.polygon(points), Frame.WORLD, 20.0, "p").orThrow()
            val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
            (2..40).map { it / 10.0 }.forEach { r ->
                val column = Blends.fillet(body, uprights, r, "u").orThrow()
                val rounded = Blends.fillet(column, column.faceNamed(FaceName("p.top"))!!.edges, r, "r").orThrow()
                val level = outline - turns.sumOf { r * r * (tan(it / 2) - it / 2) }
                val straight = perimeter - turns.sumOf { 2 * r * tan(it / 2) }
                val expected = level * 20.0 - straight * r * r * (1 - PI / 4) - PI * r * r * r / 3
                assertNear(expected, checkedProperties(rounded).volume, what = "$what by $r")
            }
        }
    }
}
