package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A shell opened through a flat face whose neighbours do not stand square to it: the hollow's walls go on along their
 * own surfaces to the opened face, the walls as thick there as everywhere, and nothing is cut beyond the opened face
 * where the body goes on past it. The hollow was carried out by the straight prism of its face behind the opening,
 * twice the walls long, right only between walls square to the opened face and a body that ends at it: beside leaning
 * walls the shell came out a sound body of the wrong shape (a block's sides drafted 5°, walls 2 mm, opened at the top:
 * a hollow of 14784.96 mm³ against 14765.5), and thinner than asked under a chamfer round the opening. Each shell here
 * is the body less its hollow in closed form.
 */
class ShellOpeningTest {
    private fun prism(points: List<Vec2>): Body = Solids.extrude(Profile.polygon(points), Frame.WORLD, HEIGHT, "p").orThrow()

    private fun opened(body: Body, walls: Double, face: String): Double =
        checkedProperties(Shells.shell(body, walls, setOf(FaceName(face)), "s").orThrow()).volume

    /** The volume between levels [from] and [to] of a shape whose level at height z has the area [slice], a quadratic: Simpson's rule. */
    private fun between(from: Double, to: Double, slice: (Double) -> Double): Double =
        (to - from) / 6 * (slice(from) + 4 * slice((from + to) / 2) + slice(to))

    /**
     * A 40 × 30 × 20 block, its sides drafted about its bottom so it narrows upwards, opened at its top: the hollow's
     * walls lie the walls' thickness in from the tilted sides, measured square to them, all the way up to the top.
     */
    @Test
    fun aBlockWithDraftedSidesOpensAtItsTopBetweenWallsThatKeepTheirLean() {
        listOf(5.0, 15.0).forEach { degrees ->
            val t = tan(degrees * PI / 180)
            val sides = (0..3).map { FaceName("box.side$it") }.toSet()
            val drafted = Shells.draft(box(40.0, 30.0, HEIGHT), sides, degrees * PI / 180, Frame.WORLD).orThrow()
            listOf(1.0, 2.0).forEach { walls ->
                val inset = walls * sqrt(1 + t * t)
                val outside = between(0.0, HEIGHT) { z -> (40 - 2 * z * t) * (30 - 2 * z * t) }
                val hollow = between(walls, HEIGHT) { z -> (40 - 2 * inset - 2 * z * t) * (30 - 2 * inset - 2 * z * t) }
                assertNear(outside - hollow, opened(drafted, walls, "box.top"), what = "drafted $degrees°, walls $walls")
            }
        }
    }

    /**
     * A 30-40-50 triangle's prism opened through its long side: the hollow's two other walls run on to that side, so
     * the hollow is the triangle between them and the long side itself, the walls' thickness in from the short sides.
     */
    @Test
    fun aTrianglesPrismOpensThroughItsLongSideBetweenTheWallsThatMeetItAslant() {
        val body = prism(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0)))
        listOf(1.0, 2.0).forEach { walls ->
            // The corner at (walls, walls), its legs ending on the line 3x + 4y = 120.
            val legs = (120 - 7 * walls) / 3 * (120 - 7 * walls) / 4
            assertNear(600.0 * HEIGHT - legs / 2 * (HEIGHT - 2 * walls), opened(body, walls, "p.side1"), what = "walls $walls")
        }
    }

    /**
     * A hexagon's prism, 20 mm to each corner, opened through a side: the sides either side of it lean 30° towards each
     * other beyond it, so the opening narrows through the wall. The hollow is the smaller hexagon and that narrowing
     * strip.
     */
    @Test
    fun aHexagonsPrismOpensThroughASideBetweenWallsThatClose() {
        val body = prism((0 until 6).map { Vec2(20.0 * cos(it * PI / 3), 20.0 * sin(it * PI / 3)) })
        val apothem = 10.0 * sqrt(3.0)
        listOf(1.0, 2.0).forEach { walls ->
            val inner = apothem - walls
            val strip = walls * (2 * inner / sqrt(3.0)) - walls * walls / sqrt(3.0)
            val hollow = (2 * sqrt(3.0) * inner * inner + strip) * (HEIGHT - 2 * walls)
            assertNear(2 * sqrt(3.0) * apothem * apothem * HEIGHT - hollow, opened(body, walls, "p.side1"), what = "walls $walls")
        }
    }

    /**
     * A post 10 mm in radius and 30 mm tall drafted 10° into a cone's frustum, opened at its top: the hollow is the
     * cone moved in, its radius the walls' thickness over the slope's cosine less at every level, up to the top.
     */
    @Test
    fun aConesFrustumOpensAtItsTopAlongTheConeMovedIn() {
        val angle = 10 * PI / 180
        val post = Shells.draft(cylinder(10.0, 30.0), setOf(FaceName("cylinder.side0")), angle, Frame.WORLD).orThrow()
        listOf(0.5, 1.0).forEach { walls ->
            val outside = between(0.0, 30.0) { z -> PI * (10 - z * tan(angle)).let { it * it } }
            val hollow = between(walls, 30.0) { z -> PI * (10 - walls / cos(angle) - z * tan(angle)).let { it * it } }
            assertNear(outside - hollow, opened(post, walls, "cylinder.top"), what = "walls $walls")
        }
    }

    /**
     * A block's top rim chamfered 1 mm, opened at the top: the wall under the chamfer is as thick as the rest, measured
     * square to the chamfer, so the hollow's sides give way to the chamfers' inner faces `1 + walls (√2 − 1)` below
     * the top and the opening lies `1 + walls √2` in from each side. Each level of the hollow is a rectangle, its
     * volume Simpson's rule over the upright part and over the part under the chamfers.
     */
    @Test
    fun aBlockWithAChamferedRimOpensAtItsTopUnderWallsAsThickBesideTheChamfer() {
        val body = box(40.0, 30.0, HEIGHT)
        val rim = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side$it")) }
        val chamfered = Blends.chamfer(body, rim, 1.0, "c").orThrow()
        val outside = 40.0 * 30.0 * HEIGHT - (2 * (40.0 + 30.0) * 0.5 - 4.0 / 3)
        assertNear(outside, checkedProperties(chamfered).volume, what = "the block, its rim chamfered")
        listOf(0.5, 2.0).forEach { walls ->
            val foot = HEIGHT - 1.0 - walls * (sqrt(2.0) - 1)
            val inset = { z: Double -> if (z <= foot) walls else walls + (z - foot) }
            val slice = { z: Double -> (40 - 2 * inset(z)) * (30 - 2 * inset(z)) }
            val hollow = between(walls, foot, slice) + between(foot, HEIGHT, slice)
            assertNear(outside - hollow, opened(chamfered, walls, "box.top"), what = "walls $walls")
        }
    }

    /**
     * An L-shaped block opened through the face of its step that runs into the inner corner: the upright arm goes on
     * past that face, so the hollow ends on the face's plane and the arm's wall beside it keeps its end. The hollow
     * is the L moved in and the slot through the wall behind the face, 20 mm long.
     */
    @Test
    fun anLShapedBlockOpensThroughItsStepWithoutCuttingIntoTheArmBesideIt() {
        val body = prism(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(20.0, 15.0), Vec2(20.0, 30.0), Vec2(0.0, 30.0)))
        listOf(0.5, 2.0).forEach { walls ->
            val hollow = (40 - 2 * walls) * (15 - 2 * walls) + 15.0 * (20 - 2 * walls) + 20.0 * walls
            assertNear(900.0 * HEIGHT - hollow * (HEIGHT - 2 * walls), opened(body, walls, "p.side2"), what = "walls $walls")
        }
    }

    /**
     * A block opened through a side that a 3 mm fillet along its bottom edge runs smoothly into and a 1 mm chamfer
     * along its top edge leans beside (refused for a while, and before that built with the wall under the chamfer too
     * thin). Beside the fillet the hollow leaves straight, from where the fillet moved in ends; under the chamfer the
     * wall is as thick as the rest, square to the chamfer. The hollow's section is the same all along the side: the
     * rectangle behind the opened face, less the corner the chamfer's inner face takes, `1 + walls (√2 − 1)` each way,
     * less the strip under the fillet's end and what the fillet moved in leaves of its square.
     */
    @Test
    fun aSideOpenedBesideAFilletAndAChamferKeepsItsWallUnderTheChamfer() {
        val body = box(40.0, 30.0, HEIGHT)
        val rounded = Blends.fillet(body, Blends.edgesBetween(body, FaceName("box.bottom"), FaceName("box.side0")), 3.0, "f").orThrow()
        val both = Blends.chamfer(rounded, Blends.edgesBetween(rounded, FaceName("box.top"), FaceName("box.side0")), 1.0, "c").orThrow()
        val outside = 40.0 * 30.0 * HEIGHT - 40.0 * 9.0 * (1 - PI / 4) - 40.0 * 0.5
        assertNear(outside, checkedProperties(both).volume, what = "the block, one edge rounded and one chamfered")
        listOf(0.5, 1.0, 2.0).forEach { walls ->
            val corner = 1.0 + walls * (sqrt(2.0) - 1)
            val left = 3.0 - walls
            val section = (30.0 - walls) * (HEIGHT - 2 * walls) - corner * corner / 2 - walls * left - left * left * (1 - PI / 4)
            assertNear(outside - section * (40.0 - 2 * walls), opened(both, walls, "box.side0"), what = "walls $walls")
        }
    }

    /**
     * A hexagon's prism with the top edge of one side filleted 3 mm, opened through that side: the fillet runs smoothly
     * into it, and the sides either side lean beside it, 30° towards each other beyond it. At a distance y in from the
     * opened side the hollow is `s + 2 (y − walls) / √3` wide, s the smaller hexagon's side, so the hollow is the smaller
     * hexagon and the narrowing strip through the wall, less what the fillet keeps: the strip's own width under the
     * fillet's end, and what the fillet moved in leaves of its square, each weighed by that width.
     */
    @Test
    fun aHexagonsSideOpenedBesideItsFilletedTopEdgeKeepsTheWallsOfTheSidesThatLean() {
        val body = prism((0 until 6).map { Vec2(20.0 * cos(it * PI / 3), 20.0 * sin(it * PI / 3)) })
        val rounded = Blends.fillet(body, Blends.edgesBetween(body, FaceName("p.top"), FaceName("p.side1")), 3.0, "f").orThrow()
        val apothem = 10.0 * sqrt(3.0)
        // What a fillet of radius r leaves of its square, and that weighed by the distance from the side it rounds.
        val sliver = { r: Double -> r * r * (1 - PI / 4) }
        val weighed = { r: Double -> r * r * r * (5.0 / 6 - PI / 4) }
        val outside = 2 * sqrt(3.0) * apothem * apothem * HEIGHT - (20.0 * sliver(3.0) + 2 / sqrt(3.0) * weighed(3.0))
        assertNear(outside, checkedProperties(rounded).volume, what = "the hexagon, one top edge rounded")
        listOf(0.5, 1.0, 2.0).forEach { walls ->
            val inner = apothem - walls
            val side = 2 * inner / sqrt(3.0)
            val strip = walls * side - walls * walls / sqrt(3.0)
            val left = 3.0 - walls
            val kept = left * strip + side * sliver(left) + 2 / sqrt(3.0) * weighed(left)
            val hollow = (2 * sqrt(3.0) * inner * inner + strip) * (HEIGHT - 2 * walls) - kept
            assertNear(outside - hollow, opened(rounded, walls, "p.side1"), what = "walls $walls")
        }
    }

    /**
     * A block with its uprights filleted 2 mm and its top rim chamfered 1 mm, opened through a side: the uprights'
     * fillets run smoothly into it and the rim's chamfer leans beside it. Opening it takes from the shell closed all
     * round only the way out through that wall, between where the fillets end, 2 mm in from each corner: its section
     * the wall's thickness deep, up to the chamfer's inner face, which rises a millimetre for each one in.
     */
    @Test
    fun aSideOpenedBetweenRoundedUprightsUnderAChamferedRimTakesOnlyItsWayOut() {
        val body = box(40.0, 30.0, HEIGHT)
        val uprights = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, uprights, 2.0, "u").orThrow()
        val chamfered = Blends.chamfer(rounded, rounded.faceNamed(FaceName("box.top"))!!.edges, 1.0, "c").orThrow()
        listOf(0.5, 1.0).forEach { walls ->
            val closed = checkedProperties(Shells.shell(chamfered, walls, emptySet(), "s").orThrow()).volume
            val wayOut = walls * (HEIGHT - 1.0 - walls * (sqrt(2.0) + 1)) + walls * walls / 2
            assertNear(closed - (40.0 - 2 * 2.0) * wayOut, opened(chamfered, walls, "box.side0"), what = "walls $walls")
        }
    }

    /**
     * A block with its uprights filleted and its top rim chamfered, opened at the top. Each level of the block and of
     * its hollow is a rectangle with rounded corners, the corners' arcs about the uprights' axes: under the chamfers'
     * foot the sides stand the walls in and the corners keep what radius the walls leave them; above it the sides come
     * in a millimetre for each one up and the corners lose as much, the chamfers' cones narrowing, until the corners
     * are sharp where a cone's inner face has come to its point and the two chamfers beside it meet each other (walls
     * no thinner than the top's own corner radius over √2 were refused: "the offsets of the faces round a corner do
     * not meet at one point"). Each stretch between those levels is a quadratic in the height: Simpson's rule.
     */
    @Test
    fun aRoundedBlockWithAChamferedRimOpensAtItsTopPastWhereItsCornersConesClose() {
        val sizes = listOf(Triple(1.0, 0.5, listOf(0.3, 0.4, 0.5, 0.6)), Triple(2.0, 1.0, listOf(0.5, 1.0, 1.5)))
        sizes.forEach { (radius, chamfer, thicknesses) ->
            val body = box(40.0, 30.0, HEIGHT)
            val uprights = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
            val rounded = Blends.fillet(body, uprights, radius, "u").orThrow()
            val chamfered = Blends.chamfer(rounded, rounded.faceNamed(FaceName("box.top"))!!.edges, chamfer, "c").orThrow()

            // The volume from the level [from] up to the top of the shape whose sides stand [walls] in below the foot.
            fun above(from: Double, walls: Double): Double {
                val foot = HEIGHT - chamfer - walls * (sqrt(2.0) - 1)
                val slice = { z: Double ->
                    val inset = walls + maxOf(0.0, z - foot)
                    val corner = maxOf(0.0, radius - inset)
                    (40 - 2 * inset) * (30 - 2 * inset) - (4 - PI) * corner * corner
                }
                val levels = (listOf(from, foot, foot + radius - walls, HEIGHT)).filter { it in from..HEIGHT }.distinct().sorted()
                return levels.zipWithNext().sumOf { (low, high) -> between(low, high, slice) }
            }
            val outside = above(0.0, 0.0)
            assertNear(outside, checkedProperties(chamfered).volume, what = "uprights $radius, rim chamfered $chamfer")
            thicknesses.forEach { walls ->
                val what = "uprights $radius, chamfer $chamfer, walls $walls"
                assertNear(outside - above(walls, walls), opened(chamfered, walls, "box.top"), what = what)
            }
        }
    }

    /**
     * What cannot be opened says why: a cone's frustum whose top is 1.96 mm in radius has nothing behind its top under
     * walls of 2 mm, the cone moved in coming to its point below the top.
     */
    @Test
    fun aShellThatCannotOpenSaysWhatIsInTheWay() {
        val post = Shells.draft(cylinder(10.0, 30.0), setOf(FaceName("cylinder.side0")), 15 * PI / 180, Frame.WORLD).orThrow()
        val closed = assertIs<Outcome.Failed>(Shells.shell(post, 2.0, setOf(FaceName("cylinder.top")), "s")).failure
        assertEquals("walls this thick leave nothing behind cylinder.top to open it into", closed.message)
    }

    /**
     * A block 40 by 30 by 20 drilled through with a hole of radius 5, the edges of its top all chamfered, opened at the
     * top. Every edge of it is convex, so the hollow is where each face's offset leaves it: in from the sides and the
     * foot, out from the hole, and below the chamfers moved in. Under walls of 3 mm the wall under the hole's chamfer
     * runs into the walls under the rim's near the top, and the hollow falls into two there. At each height its section
     * is a rectangle less a disc about the hole, the disc cut where it runs past the rectangle's long sides.
     */
    @Test
    fun aHollowThatFallsInTwoUnderItsTopIsMade() {
        val drilled = Booleans.subtract(
            box(40.0, 30.0, HEIGHT),
            cylinder(HOLE, 30.0, Frame(Vec3(20.0, 15.0, -5.0), Vec3.X, Vec3.Y), "hole"),
        ).orThrow()
        listOf(1.0 to 3.0, 1.0 to 2.5, 2.6 to 3.0, 2.6 to 1.5).forEach { (chamfer, walls) ->
            val chamfered = Blends.chamfer(drilled, drilled.faceNamed(FaceName("box.top"))!!.edges, chamfer, "c").orThrow()
            val shelled = checkedProperties(Shells.shell(chamfered, walls, setOf(FaceName("box.top")), "s").orThrow()).volume
            assertNear(
                chamfered.properties.volume - drilledHollow(chamfer, walls),
                shelled,
                relative = 1e-7,
                what = "chamfer $chamfer, walls $walls",
            )
        }
    }

    /** The hollow of [aHollowThatFallsInTwoUnderItsTopIsMade]'s block, by Simpson's rule up each stretch of its height. */
    private fun drilledHollow(chamfer: Double, walls: Double): Double {
        val slant = walls * sqrt(2.0)
        val area = { z: Double ->
            val inside = maxOf(walls, z - (HEIGHT - chamfer) + slant)
            val r = maxOf(HOLE + walls, z - (HEIGHT - chamfer) + HOLE + slant)
            val (w, h) = (20.0 - inside) to (15.0 - inside)
            4 * w * h - if (r <= h) PI * r * r else 2 * (h * sqrt(r * r - h * h) + r * r * asin(h / r))
        }
        // Where the chamfers moved in start to narrow the rectangle and widen the disc, and where the disc reaches the long sides.
        val bends = HEIGHT - chamfer - slant + walls
        val reaches = HEIGHT - chamfer - slant + (15.0 - HOLE) / 2
        val levels = listOf(walls, bends, reaches, HEIGHT).filter { it in walls..HEIGHT }.distinct().sorted()
        val steps = 2000
        return levels.zipWithNext().sumOf { (low, high) ->
            val step = (high - low) / steps
            step / 3 * (0..steps).sumOf { k ->
                area(low + k * step) * if (k == 0 || k == steps) {
                    1.0
                } else if (k % 2 == 1) {
                    4.0
                } else {
                    2.0
                }
            }
        }
    }

    private companion object {
        const val HEIGHT = 20.0
        const val HOLE = 5.0
    }
}
