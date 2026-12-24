package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.OutwardShells
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.boundsHollow
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Offsets that move every face along its normal, and shells hollowed by them, against hand-worked volumes. */
class ShellTest {
    private fun block() = box(40.0, 30.0, 20.0)

    @Test
    fun aBlockOrACylinderOffsetGrowsOrShrinksByItsDistanceOnEverySide() {
        assertNear(44.0 * 34.0 * 24.0, checkedProperties(Shells.offset(block(), 2.0).orThrow()).volume, what = "out by 2")
        assertNear(36.0 * 26.0 * 16.0, checkedProperties(Shells.offset(block(), -2.0).orThrow()).volume, what = "in by 2")
        assertNear(
            PI * 11.0 * 11.0 * 32.0,
            checkedProperties(Shells.offset(cylinder(10.0, 30.0), 1.0).orThrow()).volume,
            what = "a cylinder out by 1",
        )
        assertNear(PI * 9.0 * 9.0 * 28.0, checkedProperties(Shells.offset(cylinder(10.0, 30.0), -1.0).orThrow()).volume, what = "in by 1")
    }

    /**
     * A frustum turned from a trapezoid, radius 10 at its foot and 6 at its top 8 up: its side moves out by d along its
     * normal, so its radius at each height grows by d/cos of its half-angle, and its ends move out by d.
     */
    @Test
    fun aFrustumsSideMovesAlongItsSlantedNormal() {
        val (bottom, top, height, d) = listOf(10.0, 6.0, 8.0, 1.0)
        val trapezoid = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(bottom, 0.0)),
                    Segment.LineTo(Vec2(top, height)),
                    Segment.LineTo(Vec2(0.0, height)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val frustum = Solids.revolve(
            trapezoid,
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "f",
        ).orThrow()
        val slope = (top - bottom) / height
        val grow = d * sqrt(1.0 + slope * slope)
        // ∫ π (r(z))² dz from -d to height + d, r(z) = bottom + grow + slope z.
        val radius = { z: Double -> bottom + grow + slope * z }
        val integral = { z: Double -> PI * radius(z) * radius(z) * radius(z) / (3 * slope) }
        assertNear(
            integral(height + d) - integral(-d),
            checkedProperties(Shells.offset(frustum, d).orThrow()).volume,
            what = "the frustum out by 1",
        )
    }

    @Test
    fun aBlockShelledKeepsItsWallsAndOpensWhereAFaceIsTakenOff() {
        val closed = Shells.shell(block(), 2.0, emptySet(), "s").orThrow()
        assertNear(40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 16.0, checkedProperties(closed).volume, what = "a closed shell")
        assertEquals(2, closed.shells.size, "the outside and the hollow's walls")
        val open = Shells.shell(block(), 2.0, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 18.0, checkedProperties(open).volume, what = "open at the top")
        assertEquals(1, open.shells.size)
        val rim = open.faces.single { it.name == FaceName("box.top") }
        assertEquals(2, rim.loops.size, "the top is left a rim round the opening")
        assertTrue(
            open.faces.any {
                it.name == FaceName("s.box.bottom")
            },
            "the hollow's floor is named after the shell and the face below it",
        )
    }

    /** Walls grown outward: the body is their hollow, open flush through a flat face that stays; a thickness below nothing is still refused. */
    @Test
    fun aBlockOrACylinderShelledOutwardIsTheHollowOfWallsGrownRoundIt() {
        val open = checkedProperties(OutwardShells.shell(block(), 1.0, setOf(FaceName("box.top")), "s").orThrow()).volume
        assertNear(42.0 * 32.0 * 21.0 - 40.0 * 30.0 * 20.0, open, what = "walls round a block, open at the top")
        val closed = checkedProperties(OutwardShells.shell(block(), 1.0, emptySet(), "s").orThrow()).volume
        assertNear(42.0 * 32.0 * 22.0 - 40.0 * 30.0 * 20.0, closed, what = "walls all round a block")
        val post = cylinder(10.0, 30.0)
        val top = post.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val cup = checkedProperties(OutwardShells.shell(post, 1.0, setOf(top.name), "s").orThrow()).volume
        assertNear(PI * (121.0 * 31.0 - 100.0 * 30.0), cup, what = "a cup round a cylinder")
        val sleeve = checkedProperties(
            OutwardShells.shell(
                post,
                1.0,
                post.faces.filter {
                    it.surface is Plane
                }.map { it.name }.toSet(),
                "s",
            ).orThrow(),
        ).volume
        assertNear(PI * (121.0 - 100.0) * 30.0, sleeve, what = "a sleeve round a cylinder, open at both ends")
        assertIs<Outcome.Failed>(Shells.shell(block(), -1.0, setOf(FaceName("box.top")), "s"))
    }

    @Test
    fun aBoxWithRoundedUprightEdgesShellsIntoWallsOfOneThicknessRoundTheCorners() {
        val (r, t) = 5.0 to 2.0
        val body = block()
        val upright = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, upright, r, "f").orThrow()
        val area = { w: Double, l: Double, radius: Double -> w * l - (4 - PI) * radius * radius }
        val shelled = Shells.shell(rounded, t, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(
            area(40.0, 30.0, r) * 20.0 - area(40.0 - 2 * t, 30.0 - 2 * t, r - t) * (20.0 - t),
            checkedProperties(shelled).volume,
            what = "the hollow's corners rounded at r − t",
        )
    }

    private fun uprights(body: Body) =
        (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }

    private fun rim(body: Body, end: String) = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.$end"), FaceName("box.side$it")) }

    /**
     * Report 347: a sketch extruded, its edges filleted, then shelled, whole or with a face taken off, was refused with
     * "an offset that closes a curved face up ... is not built yet". A fillet no larger than the walls are thick closes
     * up inside the hollow: its two faces meet there in a sharp edge, as they would had the edge never been rounded, so
     * the hollow is the block's own, 3 in from every side, whatever was rounded outside: the upright edges, the top
     * rim, or every edge with a ball at each corner; at a radius of 2 under walls of 3, and at 3, where it just closes.
     */
    @Test
    fun aFilletNoLargerThanTheWallsCloseUpIntoTheHollowsSharpEdges() {
        val block = block()
        val rounded = { radius: Double ->
            mapOf(
                "the upright edges" to uprights(block),
                "the top rim" to rim(block, "top"),
                "every edge" to uprights(block) + rim(block, "top") + rim(block, "bottom"),
            ).mapValues { (_, edges) -> Blends.fillet(block, edges, radius, "f").orThrow() }
        }
        listOf(2.0, 3.0).forEach { radius ->
            rounded(radius).forEach { (what, body) ->
                val outside = checkedProperties(body).volume
                val closed = Shells.shell(body, 3.0, emptySet(), "s").orThrow()
                assertNear(outside - 34.0 * 24.0 * 14.0, checkedProperties(closed).volume, what = "$what rounded $radius, shelled whole")
                assertEquals(2, closed.shells.size, "the outside and the hollow's walls")
                val walls = closed.faces.count { it.name.value.startsWith("s.") }
                assertEquals(6, walls, "the hollow of $what rounded $radius has six flat walls")
                val open = Shells.shell(body, 3.0, setOf(FaceName("box.bottom")), "s").orThrow()
                assertNear(outside - 34.0 * 24.0 * 17.0, checkedProperties(open).volume, what = "$what rounded $radius, open below")
            }
        }
    }

    /**
     * A block's top rim filleted 5 mm, shelled 2 mm and opened at its top. The top runs smoothly into the fillets, which
     * turn away under it: the hollow's rounded ceiling does not reach up through the top, so the opening goes straight
     * up from the flat of the hollow's ceiling, 30 by 20, through the wall. This was refused ("faces that meet smoothly
     * moved by different distances are not built yet").
     */
    @Test
    fun aShellOpensThroughAFlatFaceThatFilletsRunSmoothlyInto() {
        // What fillets of radius r take from the top rim of a w by l block: a section along each edge, less where two cross.
        val taken = { r: Double, w: Double, l: Double -> (1 - PI / 4) * r * r * 2 * (w + l) - 4 * r * r * r * (5.0 / 3 - PI / 2) }
        val block = block()
        val rounded = Blends.fillet(block, rim(block, "top"), 5.0, "f").orThrow()
        val outside = 24000.0 - taken(5.0, 40.0, 30.0)
        assertNear(outside, checkedProperties(rounded).volume, what = "the block with its top rim rounded")
        val hollow = 36.0 * 26.0 * 16.0 - taken(3.0, 36.0, 26.0)
        val closed = Shells.shell(rounded, 2.0, emptySet(), "s").orThrow()
        assertNear(outside - hollow, checkedProperties(closed).volume, what = "shelled whole")
        val open = Shells.shell(rounded, 2.0, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(outside - hollow - 30.0 * 20.0 * 2.0, checkedProperties(open).volume, what = "opened at the top")
        assertEquals(1, open.shells.size, "the hollow opens to the outside")
        assertEquals(4, open.faces.count { "opening" in it.name.value }, "the opening's four walls")
    }

    /**
     * Walls thinner than the fillets: the hollow keeps every fillet, each a wall's thickness smaller. A block with every
     * edge rounded 2 mm and a ball at each corner is the block 4 smaller each way grown by a ball of 2, and its hollow
     * under 1 mm walls the same grown by a ball of 1. The edges where a ball meets its fillets are arcs whose normal
     * turns along them, and were refused ("a smooth edge that turns off its circle's plane"). A can with both rims
     * rounded has edges that close on themselves where the rounding meets its end and its side smoothly, and their
     * one corner was placed beside the edge ("an edge's offset misses its corners' offsets").
     */
    @Test
    fun wallsThinnerThanTheFilletsLeaveAHollowWithSmallerFillets() {
        val grown = { a: Double, b: Double, c: Double, r: Double ->
            a * b * c + 2 * r * (a * b + b * c + a * c) + PI * r * r * (a + b + c) + 4.0 / 3 * PI * r * r * r
        }
        val block = block()
        val rounded = Blends.fillet(block, uprights(block) + rim(block, "top") + rim(block, "bottom"), 2.0, "f").orThrow()
        val outside = grown(36.0, 26.0, 16.0, 2.0)
        assertNear(outside, checkedProperties(rounded).volume, what = "the block rounded all over")
        val hollow = grown(36.0, 26.0, 16.0, 1.0)
        assertNear(outside - hollow, checkedProperties(Shells.shell(rounded, 1.0, emptySet(), "s").orThrow()).volume, what = "its shell")
        val open = Shells.shell(rounded, 1.0, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(outside - hollow - 36.0 * 26.0 * 1.0, checkedProperties(open).volume, what = "its shell opened at the top")
        // What a rim's fillet of radius r takes from a can of radius R: its section turned round the axis.
        val rimTakes = { big: Double, r: Double -> 2 * PI * ((big - r) * (1 - PI / 4) * r * r + r * r * r / 6) }
        val canOf = { big: Double, height: Double, r: Double -> PI * big * big * height - 2 * rimTakes(big, r) }
        val can = cylinder(10.0, 20.0)
        val smooth = Blends.fillet(can, can.edges.filter { it.isClosed }, 2.0, "f").orThrow()
        assertNear(canOf(10.0, 20.0, 2.0), checkedProperties(smooth).volume, what = "the can with its rims rounded")
        val walls = canOf(10.0, 20.0, 2.0) - canOf(9.0, 18.0, 1.0)
        assertNear(walls, checkedProperties(Shells.shell(smooth, 1.0, emptySet(), "s").orThrow()).volume, what = "the can's shell")
        val lidless = Shells.shell(smooth, 1.0, setOf(FaceName("cylinder.top")), "s").orThrow()
        assertNear(walls - PI * 64.0 * 1.0, checkedProperties(lidless).volume, what = "the can's shell opened at the top")
        assertNear(canOf(13.0, 26.0, 5.0), checkedProperties(Shells.offset(smooth, 3.0).orThrow()).volume, what = "the can out by 3")
    }

    /**
     * A block chamfered 1 mm and shelled. A chamfer's face narrows in the hollow by 2 − √2 of the walls' thickness at
     * each end of its section, and closes up once the walls are 1.71 mm: under 1.5 mm walls the hollow keeps chamfers
     * of 0.12 mm, and under 2 or 3 mm its faces meet in sharp edges, the block's own hollow, whether the upright edges,
     * the top rim or all twelve edges with their corners were chamfered. A closed flat face was refused ("an offset that
     * closes faces up or turns them inside out is not built yet").
     */
    @Test
    fun aChamferNarrowerThanTheWallsCanHoldClosesIntoTheHollowsSharpEdges() {
        val block = block()
        val chamfered = mapOf(
            "the upright edges" to uprights(block),
            "the top rim" to rim(block, "top"),
            "every edge" to uprights(block) + rim(block, "top") + rim(block, "bottom"),
        ).mapValues { (_, edges) -> Blends.chamfer(block, edges, 1.0, "c").orThrow() }
        chamfered.forEach { (what, body) ->
            val outside = checkedProperties(body).volume
            mapOf(2.0 to 36.0 * 26.0 * 16.0, 3.0 to 34.0 * 24.0 * 14.0).forEach { (walls, hollow) ->
                val shelled = Shells.shell(body, walls, emptySet(), "s").orThrow()
                assertNear(outside - hollow, checkedProperties(shelled).volume, what = "$what chamfered, walls of $walls")
                assertEquals(6, shelled.faces.count { it.name.value.startsWith("s.") }, "the hollow of $what has six flat walls")
            }
        }
        val uprightOnes = chamfered.getValue("the upright edges")
        val left = 1.0 - 1.5 * (2 - sqrt(2.0))
        assertNear(
            23960.0 - (37.0 * 27.0 - 2 * left * left) * 17.0,
            checkedProperties(Shells.shell(uprightOnes, 1.5, emptySet(), "s").orThrow()).volume,
            what = "walls of 1.5 keep chamfers of $left",
        )
        val open = Shells.shell(uprightOnes, 2.0, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(23960.0 - 36.0 * 26.0 * 18.0, checkedProperties(open).volume, what = "walls of 2, open at the top")
    }

    /**
     * A block's uprights filleted, then its top rim by less, with a piece of a torus turning each corner: shelled with
     * walls between the two radii, the rim's fillets and corner pieces close up and the uprights' stay, so the hollow
     * is a column with rounded uprights and a sharp top. A corner there stands on two faces that touch, the side and
     * the upright's fillet, and starts beside the line they touch on; it was not found ("the offsets of the faces round
     * a corner do not meet at one point"). With thicker walls every fillet closes, a corner piece with them, to the
     * block's own hollow ("closes up a face running smoothly into the faces beside it along 1 edges").
     */
    @Test
    fun aShellBetweenTwoFilletsRadiiClosesTheSmallerAndKeepsTheLarger() {
        val block = block()
        val column = { w: Double, l: Double, r: Double, h: Double -> (w * l - (4 - PI) * r * r) * h }
        listOf(Triple(5.0, 2.0, 3.5), Triple(2.0, 1.0, 1.5)).forEach { (upright, top, walls) ->
            val first = Blends.fillet(block, uprights(block), upright, "u").orThrow()
            val rounded = Blends.fillet(first, first.faceNamed(FaceName("box.top"))!!.edges, top, "r").orThrow()
            val outside = checkedProperties(rounded).volume
            val what = "uprights $upright, rim $top"
            val shelled = Shells.shell(rounded, walls, emptySet(), "s").orThrow()
            val hollow = column(40.0 - 2 * walls, 30.0 - 2 * walls, upright - walls, 20.0 - 2 * walls)
            assertNear(outside - hollow, checkedProperties(shelled).volume, what = "$what, walls of $walls")
            val open = Shells.shell(rounded, walls, setOf(FaceName("box.bottom")), "s").orThrow()
            val through = column(40.0 - 2 * walls, 30.0 - 2 * walls, upright - walls, walls)
            assertNear(outside - hollow - through, checkedProperties(open).volume, what = "$what, walls of $walls, open below")
            val thick = Shells.shell(rounded, 6.0, emptySet(), "s").orThrow()
            assertNear(outside - 28.0 * 18.0 * 8.0, checkedProperties(thick).volume, what = "$what, walls of 6")
        }
    }

    /**
     * A block's uprights filleted 2 mm and its top rim chamfered 1 mm, the chamfer turning each corner on a cone, then
     * shelled. In the hollow the uprights' radius is less by the walls and the chamfer's legs by 2 − √2 of them: walls
     * of 0.5 and 1 leave both, smaller; walls of 2 and 3 close both, to the block's own hollow. The cones' edges are
     * curves that cannot be turned round and may come out running the other way ("an offset edge along a
     * IntersectionCurve found running backwards"); and a cone that ends on a fillet that closes has nothing left to go
     * round and closes with it ("the offsets of the faces round a corner do not meet at one point").
     */
    @Test
    fun aRimChamferedRoundFilletedUprightsShellsAtAnyThickness() {
        val block = block()
        val first = Blends.fillet(block, uprights(block), 2.0, "u").orThrow()
        val body = Blends.chamfer(first, first.faceNamed(FaceName("box.top"))!!.edges, 1.0, "c").orThrow()
        val column = { w: Double, l: Double, r: Double, h: Double -> (w * l - (4 - PI) * r * r) * h }
        // What a rim's chamfer of leg d takes round a column with corners of radius r: its triangle along 124 mm of
        // straight edge and turned once round the corners, its middle a third of a leg in from the wall.
        val rimTakes = { d: Double, r: Double -> d * d / 2 * 124.0 + 2 * PI * d * d / 2 * (r - d / 3) }
        val outside = column(40.0, 30.0, 2.0, 20.0) - rimTakes(1.0, 2.0)
        assertNear(outside, checkedProperties(body).volume, what = "uprights 2, rim chamfered 1")
        listOf(0.5, 1.0).forEach { walls ->
            val leg = 1.0 - walls * (2 - sqrt(2.0))
            val hollow = column(40.0 - 2 * walls, 30.0 - 2 * walls, 2.0 - walls, 20.0 - 2 * walls) - rimTakes(leg, 2.0 - walls)
            val shelled = Shells.shell(body, walls, emptySet(), "s").orThrow()
            assertNear(outside - hollow, checkedProperties(shelled).volume, what = "walls of $walls")
        }
        mapOf(2.0 to 36.0 * 26.0 * 16.0, 3.0 to 34.0 * 24.0 * 14.0).forEach { (walls, hollow) ->
            val shelled = Shells.shell(body, walls, emptySet(), "s").orThrow()
            assertNear(outside - hollow, checkedProperties(shelled).volume, what = "walls of $walls")
            val open = Shells.shell(body, walls, setOf(FaceName("box.bottom")), "s").orThrow()
            val through = (40.0 - 2 * walls) * (30.0 - 2 * walls) * walls
            assertNear(outside - hollow - through, checkedProperties(open).volume, what = "walls of $walls, open below")
        }
        // Uprights 1 and a chamfer of 0.9 under walls of 1.2: the fillets close and the chamfer stays, 0.197 wide, its
        // strips now meeting at sharp corners, where two of them share a third of a leg cubed.
        val slight = Blends.fillet(block, uprights(block), 1.0, "u").orThrow()
        val both = Blends.chamfer(slight, slight.faceNamed(FaceName("box.top"))!!.edges, 0.9, "c").orThrow()
        val leg = 0.9 - 1.2 * (2 - sqrt(2.0))
        val hollow = 37.6 * 27.6 * 17.6 - (leg * leg / 2 * 2 * (37.6 + 27.6) - 4 * leg * leg * leg / 3)
        assertNear(
            checkedProperties(both).volume - hollow,
            checkedProperties(Shells.shell(both, 1.2, emptySet(), "s").orThrow()).volume,
            what = "uprights 1, chamfer 0.9, walls of 1.2",
        )
    }

    /**
     * A block drilled through with a hole of radius 5 and every edge chamfered 1 mm, the hole's rims too, on cones:
     * under walls of 2 or 3 every chamfer closes, the bands round the hole among them, which have no corners to pass
     * each other along an edge. The hollow is the block's own, less the hole's wall, 5 mm and the walls thick.
     */
    @Test
    fun chamfersRoundAHolesRimsCloseUpInTheHollowToo() {
        val drill = cylinder(5.0, 30.0, Frame(Vec3(20.0, 15.0, -5.0), Vec3.X, Vec3.Y), "hole")
        val drilled = Booleans.subtract(block(), drill).orThrow()
        val body = Blends.chamfer(drilled, drilled.edges, 1.0, "c").orThrow()
        val outside = checkedProperties(body).volume
        listOf(2.0, 3.0).forEach { walls ->
            val reach = 5.0 + walls
            val hollow = ((40.0 - 2 * walls) * (30.0 - 2 * walls) - PI * reach * reach) * (20.0 - 2 * walls)
            val shelled = Shells.shell(body, walls, emptySet(), "s").orThrow()
            assertNear(outside - hollow, checkedProperties(shelled).volume, what = "walls of $walls")
        }
    }

    /**
     * A prism over a 30-40-50 triangle, its uprights filleted 2 mm, shelled with thinner walls. A fillet at a corner
     * that is not square touches a slanted side, and where the two meet the floor the corner settled on both within the
     * tolerance but 6e-7 mm along the line they touch on, so the fillet's edge missed it ("closes faces up", "an edge's
     * offset misses its corners' offsets"). The hollow is the triangle drawn in by the walls, about its inscribed
     * circle of 10 mm, with fillets as much smaller; a fillet at a corner of angle a takes r² (cot(a/2) − (π − a)/2).
     */
    @Test
    fun aPrismWithCornersThatAreNotSquareShellsThinnerThanItsFillets() {
        val triangle = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(0.0, 30.0)))
        val prism = Solids.extrude(triangle, Frame.WORLD, 20.0, "p").orThrow()
        val upright = prism.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        val body = Blends.fillet(prism, upright, 2.0, "u").orThrow()
        val corners = listOf(PI / 2, atan2(30.0, 40.0), atan2(40.0, 30.0)).sumOf { 1 / tan(it / 2) - (PI - it) / 2 }
        val section = { walls: Double -> 600.0 * (1 - walls / 10) * (1 - walls / 10) - (2 - walls) * (2 - walls) * corners }
        val outside = section(0.0) * 20.0
        assertNear(outside, checkedProperties(body).volume, what = "the prism with its uprights rounded")
        listOf(0.5, 1.0).forEach { walls ->
            val shelled = Shells.shell(body, walls, emptySet(), "s").orThrow()
            assertNear(outside - section(walls) * (20.0 - 2 * walls), checkedProperties(shelled).volume, what = "walls of $walls")
            val open = Shells.shell(body, walls, setOf(FaceName("p.top")), "s").orThrow()
            assertNear(outside - section(walls) * (20.0 - walls), checkedProperties(open).volume, what = "walls of $walls, open above")
        }
    }

    /**
     * Report 369: a hole's rim chamfered 0.5 mm, then the block shelled, was refused ("an offset that closes faces up or
     * turns them inside out is not built yet"). The chamfer is a band of a cone between two circles. Under walls of
     * 0.5 mm it stays, its legs 0.5 − 0.5 (2 − √2) long, round the hole's wall now 5.5 mm out; under 1 or 2 mm it
     * closes, and the hollow's ceiling meets the hole's wall in a sharp circle. Whole, and opened at the top: there the
     * top stays where it is, so no ceiling closes the band, and the wall under the chamfer is as thick as everywhere,
     * measured square to it: round the hole the hollow keeps off by the hole's wall moved out, up to where the cone
     * moved in leaves it, `walls (√2 − 1)` below the chamfer's foot, and by that cone, a millimetre out for each up,
     * from there to the top.
     */
    @Test
    fun aHolesRimChamferedThenShelledKeepsOrClosesTheChamfersBand() {
        val drill = cylinder(5.0, 30.0, Frame(Vec3(20.0, 15.0, -5.0), Vec3.X, Vec3.Y), "hole")
        val drilled = Booleans.subtract(block(), drill).orThrow()
        val rim = Blends.edgesBetween(drilled, FaceName("box.top"), FaceName("hole.side0"))
        assertEquals(1, rim.size, "the hole's rim on the top")
        val body = Blends.chamfer(drilled, rim, 0.5, "c").orThrow()
        // A chamfer of leg d round a hole of radius r: its triangle turned once round, its middle a third of a leg out.
        val band = { d: Double, r: Double -> 2 * PI * (r + d / 3) * d * d / 2 }
        val outside = (1200.0 - PI * 25.0) * 20.0 - band(0.5, 5.0)
        assertNear(outside, checkedProperties(body).volume, what = "the drilled block, its hole's rim chamfered")
        listOf(0.5, 1.0, 2.0).forEach { walls ->
            val leg = maxOf(0.0, 0.5 - walls * (2 - sqrt(2.0)))
            val floor = (40.0 - 2 * walls) * (30.0 - 2 * walls)
            val reach = 5.0 + walls
            val hollow = (floor - PI * reach * reach) * (20.0 - 2 * walls) - band(leg, reach)
            val shelled = Shells.shell(body, walls, emptySet(), "s").orThrow()
            assertNear(outside - hollow, checkedProperties(shelled).volume, what = "walls of $walls")
            val open = Shells.shell(body, walls, setOf(FaceName("box.top")), "s").orThrow()
            val foot = 19.5 - walls * (sqrt(2.0) - 1)
            val kept = PI * reach * reach * (foot - walls) + PI * ((reach + 20.0 - foot).pow(3) - reach.pow(3)) / 3
            val opened = floor * (20.0 - walls) - kept
            assertNear(outside - opened, checkedProperties(open).volume, what = "walls of $walls, open at the top")
        }
    }

    /**
     * A pin of radius 2 standing 5 on the block is eaten by walls 3 thick: the hollow is the block's alone, and the pin
     * stays solid. A hole of radius 2 through the block is filled by an offset of 3 outwards: the block grown, whole.
     */
    @Test
    fun aPinThinnerThanTheWallsStaysSolidAndAHoleNarrowerThanAnOffsetIsFilled() {
        val pin = cylinder(2.0, 5.0, Frame(Vec3(20.0, 15.0, 20.0), Vec3.X, Vec3.Y), "pin")
        val pinned = Booleans.union(block(), pin).orThrow()
        val shelled = Shells.shell(pinned, 3.0, emptySet(), "s").orThrow()
        assertNear(24000.0 + PI * 4.0 * 5.0 - 34.0 * 24.0 * 14.0, checkedProperties(shelled).volume, what = "the pinned block shelled")
        val drill = cylinder(2.0, 30.0, Frame(Vec3(20.0, 15.0, -5.0), Vec3.X, Vec3.Y), "hole")
        val drilled = Booleans.subtract(block(), drill).orThrow()
        assertNear(46.0 * 36.0 * 26.0, checkedProperties(Shells.offset(drilled, 3.0).orThrow()).volume, what = "the drilled block out by 3")
    }

    /** An offset inwards by more than half a block's height would turn it inside out; one that eats a whole rod leaves nothing. */
    @Test
    fun anOffsetThatTurnsABodyInsideOutOrLeavesNothingIsRefused() {
        val inverted = assertIs<Outcome.Failed>(Shells.offset(box(40.0, 30.0, 10.0), -6.0))
        assertTrue("not built yet" in inverted.failure.message, inverted.failure.message)
        val eaten = assertIs<Outcome.Failed>(Shells.offset(cylinder(2.0, 30.0), -3.0))
        assertEquals(FailureKind.INVALID_INPUT, eaten.failure.kind, eaten.failure.message)
        assertTrue("leaves nothing" in eaten.failure.message, eaten.failure.message)
    }

    /**
     * Two chambers joined by a waist thinner than twice the walls: opening one end leaves the upper chamber open and
     * the lower chamber an enclosed hollow inside the solid.
     */
    @Test
    fun aDumbbellWithAThinWaistSplitsItsHollowIntoTwoShells() {
        val lower = box(20.0, 20.0, 12.0, Vec3(0.0, 0.0, 0.0), "lo")
        val neck = box(4.0, 4.0, 6.0, Vec3(8.0, 8.0, 12.0), "nk")
        val upper = box(20.0, 20.0, 12.0, Vec3(0.0, 0.0, 18.0), "hi")
        val dumbbell = Booleans.union(Booleans.union(lower, neck).orThrow(), upper).orThrow()
        val top = dumbbell.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val shelled = Shells.shell(dumbbell, 2.5, setOf(top.name), "s").orThrow()
        val expected = checkedProperties(dumbbell).volume - 15.0 * 15.0 * 7.0 - 15.0 * 15.0 * 9.5
        assertEquals(2, shelled.shells.size, "one open outer shell and one enclosed lower void")
        assertNear(expected, checkedProperties(shelled).volume, what = "two chambers hollowed past a solid waist")
    }

    private fun roundedRectProfile(halfW: Double, halfH: Double, r: Double): Profile {
        val x = halfW - r
        val y = halfH - r
        return Profile(
            ProfileLoop.Path(
                Vec2(-x, -halfH),
                listOf(
                    Segment.LineTo(Vec2(x, -halfH)),
                    Segment.ArcTo(Vec2(halfW, -y), Vec2(x, -y), counterclockwise = true),
                    Segment.LineTo(Vec2(halfW, y)),
                    Segment.ArcTo(Vec2(x, halfH), Vec2(x, y), counterclockwise = true),
                    Segment.LineTo(Vec2(-x, halfH)),
                    Segment.ArcTo(Vec2(-halfW, y), Vec2(-x, y), counterclockwise = true),
                    Segment.LineTo(Vec2(-halfW, -y)),
                    Segment.ArcTo(Vec2(-x, -halfH), Vec2(-x, -y), counterclockwise = true),
                ),
            ),
        )
    }

    @Test
    fun tiltedSidesSupportTheSplineCornersOfAConvexLoft() {
        val sections = listOf(
            LoftSection.Planar(roundedRectProfile(12.0, 10.0, 0.8), Frame.WORLD),
            LoftSection.Planar(roundedRectProfile(9.0, 7.0, 0.8), Frame(Vec3(0.0, 0.0, 16.0), Vec3.X, Vec3.Y)),
        )
        val loft = Solids.loft(sections, "tilt").orThrow()
        val sides = loft.faces.filter { it.surface is Plane && it.bounds.size.z > Tolerance.DEFAULT.linear }
        assertEquals(4, sides.size)
        assertTrue(loft.faces.any { it.surface is BSplineSurface })
        for (side in sides) {
            assertTrue(side.boundsHollow(loft.faceTree, Tolerance.DEFAULT, loft.faces::get))
        }
    }

    /** A tapered loft with smooth BSpline corner blends shells cleanly both closed and opened at its top. */
    @Test
    fun aCurvedLoftedBsplineSolidShellsClosedAndOpen() {
        val loft = Solids.loft(
            listOf(
                LoftSection.Planar(roundedRectProfile(12.0, 10.0, 3.0), Frame.WORLD),
                LoftSection.Planar(roundedRectProfile(10.0, 8.0, 2.5), Frame(Vec3(0.0, 0.0, 16.0), Vec3.X, Vec3.Y)),
            ),
            "lf",
        ).orThrow()
        assertTrue(loft.faces.any { it.surface is BSplineSurface }, "tapered loft uses BSpline faces")
        val top = loft.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val baseVol = checkedProperties(loft).volume
        val closed = Shells.shell(loft, 1.0, emptySet(), "cl").orThrow()
        val closedVol = checkedProperties(closed).volume
        assertEquals(2, closed.shells.size, "closed shell has outer wall and inner void")
        assertTrue(closedVol > 0.0 && closedVol < baseVol, "closed shell removes cavity volume: $closedVol vs $baseVol")
        val opened = Shells.shell(loft, 1.0, setOf(top.name), "op").orThrow()
        val openVol = checkedProperties(opened).volume
        assertEquals(1, opened.shells.size, "open shell is a single solid")
        assertTrue(openVol > 0.0 && openVol < closedVol, "opening the top removes more volume: $openVol vs $closedVol")
    }

    /**
     * A lofted prism whose convex BSpline corner fillets have a smaller radius than the wall thickness still shells
     * cleanly: the folding corners step to their non-folding depth and leave a sound hollow.
     */
    @Test
    fun aLoftedSolidWithTightConvexBsplineCornersShellsThickerThanItsCorners() {
        val loft = Solids.loft(
            listOf(
                LoftSection.Planar(roundedRectProfile(12.0, 10.0, 0.8), Frame.WORLD),
                LoftSection.Planar(roundedRectProfile(9.0, 7.0, 0.8), Frame(Vec3(0.0, 0.0, 16.0), Vec3.X, Vec3.Y)),
            ),
            "rc",
        ).orThrow()
        val top = loft.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val baseVol = checkedProperties(loft).volume
        val shelled = Shells.shell(loft, 1.5, setOf(top.name), "s").orThrow()
        val vol = checkedProperties(shelled).volume
        assertEquals(1, shelled.shells.size, "open shell is a single solid")
        assertTrue(vol > 0.0 && vol < baseVol, "shell hollows the solid: $vol vs $baseVol")
    }

    /**
     * A bent plate whose top plane and slanted underside meet at an obtuse angle has a convex cylinder fillet along the
     * bend: the global plane clearance check must not skip that fillet when the two global plane normals oppose each
     * other, so the inner cylinder wall of radius `r - thickness` is carved cleanly.
     */
    @Test
    fun anObtuseBentPlateWithBsplineHoleKeepsItsConvexBendFilletWhenShelled() {
        val r = 3.0
        val theta = 15.0 * PI / 180.0
        val sinT = sin(theta)
        val cosT = cos(theta)
        val p1 = Vec2(18.0, 0.0)
        val center = Vec2(18.0, r)
        val p2 = Vec2(18.0 + r * sinT, r - r * cosT)
        val p3 = Vec2(p2.x + 18.0 * cosT, p2.y + 18.0 * sinT)
        val bent = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(p1),
                    Segment.ArcTo(p2, center, counterclockwise = true),
                    Segment.LineTo(p3),
                    Segment.LineTo(Vec2(p3.x, 12.0)),
                    Segment.LineTo(Vec2(0.0, 12.0)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val bar = Solids.extrude(bent, Frame.WORLD, 20.0, "bar").orThrow()
        val hole = Solids.loft(
            listOf(
                LoftSection.Planar(roundedRectProfile(2.2, 2.0, 0.8), Frame(Vec3(8.0, 6.0, -1.0), Vec3.X, Vec3.Y)),
                LoftSection.Planar(roundedRectProfile(1.6, 1.5, 0.8), Frame(Vec3(8.0, 6.0, 21.0), Vec3.X, Vec3.Y)),
            ),
            "hole",
        ).orThrow()
        val body = Booleans.subtract(bar, hole).orThrow()
        assertTrue(body.faces.any { it.surface is BSplineSurface }, "tapered hole adds BSpline faces")
        val openEnd = body.faces.filter { it.surface is Plane }.minBy { it.bounds.center.z }
        val baseVol = checkedProperties(body).volume
        val thickness = 1.0
        val shelled = Shells.shell(body, thickness, setOf(openEnd.name), "s").orThrow()
        val vol = checkedProperties(shelled).volume
        assertEquals(1, shelled.shells.size, "open shell is a single solid")
        assertTrue(vol > 0.0 && vol < baseVol, "shell removes cavity volume: $vol vs $baseVol")
        val hasInnerFillet = shelled.faces.any { face ->
            val cyl = face.surface as? Cylinder
            cyl != null && !face.forward && abs(cyl.radius - (r - thickness)) < 1e-2
        }
        assertTrue(hasInnerFillet, "inner bend cylinder of radius ${r - thickness} must not be skipped by obtuse global planes")
    }

    /**
     * A concave torus fillet around a bore whose inward offset reaches the revolution axis (`minor + thickness == major`,
     * a horn torus) clips cleanly away from the axis instead of failing revolution.
     */
    @Test
    fun aConcaveHornTorusBoreFilletShellsWhenItsOffsetReachesTheAxis() {
        val outer = Solids.loft(
            listOf(
                LoftSection.Planar(roundedRectProfile(8.0, 8.0, 2.0), Frame.WORLD),
                LoftSection.Planar(roundedRectProfile(7.0, 7.0, 2.0), Frame(Vec3(0.0, 0.0, 12.0), Vec3.X, Vec3.Y)),
            ),
            "out",
        ).orThrow()
        val bore = cylinder(1.0, 16.0, Frame(Vec3(0.0, 0.0, -2.0), Vec3.X, Vec3.Y), "bore")
        val drilled = Booleans.subtract(outer, bore).orThrow()
        val topPlane = drilled.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val boreWall = drilled.faces.single { it.surface is Cylinder }
        val rim = Blends.edgesBetween(drilled, topPlane.name, boreWall.name)
        assertEquals(1, rim.size, "top bore rim edge")
        val body = Blends.fillet(drilled, rim, 0.5, "fil").orThrow()
        val bottomPlane = body.faces.filter { it.surface is Plane }.minBy { it.bounds.center.z }
        val baseVol = checkedProperties(body).volume
        val shelled = Shells.shell(body, 1.0, setOf(bottomPlane.name), "s").orThrow()
        val vol = checkedProperties(shelled).volume
        assertEquals(1, shelled.shells.size, "open shell is a single solid")
        assertTrue(vol > 0.0 && vol < baseVol, "horn torus bore fillet shell removes cavity volume: $vol vs $baseVol")
    }

    /** A closed inward shell whose thickness leaves no interior cavity is the solid as it is. */
    @Test
    fun aClosedInwardShellWhoseThicknessConsumesTheBodyIsTheBody() {
        val block = box(2.0, 2.0, 2.0)
        assertSame(block, Shells.shell(block, 2.0, emptySet(), "s").orThrow(), "over-thick closed block shell")
        val ring = Booleans.subtract(
            cylinder(6.0, 6.0),
            cylinder(4.0, 8.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), "bore"),
        ).orThrow()
        assertSame(ring, Shells.shell(ring, 1.5, emptySet(), "s").orThrow(), "over-thick closed ring shell")
    }

    /**
     * Opening a B-spline side face that meets adjacent B-spline faces smoothly shells cleanly via deferred opening
     * without creating a self-tangency along the shared boundary.
     */
    @Test
    fun aBsplineFaceOpenedBesideAnotherSmoothBsplineFaceShellsCleanly() {
        fun camProfile(scale: Double): Profile {
            val d = 4.0 * scale
            val h = 3.0 * scale
            val dist = sqrt(d * d + h * h)
            val rSmall = 3.0 * scale
            val ux = d / dist
            val uy = h / dist
            val pTR = Vec2(d + rSmall * ux, rSmall * uy)
            val pTL = Vec2(-d - rSmall * ux, rSmall * uy)
            val pBL = Vec2(-d - rSmall * ux, -rSmall * uy)
            val pBR = Vec2(d + rSmall * ux, -rSmall * uy)
            return Profile(
                ProfileLoop.Path(
                    pBR,
                    listOf(
                        Segment.ArcTo(pTR, Vec2(d, 0.0), true),
                        Segment.ArcTo(pTL, Vec2(0.0, -h), true),
                        Segment.ArcTo(pBL, Vec2(-d, 0.0), true),
                        Segment.LineTo(pBR),
                    ),
                ),
            )
        }
        val body = Solids.loft(
            listOf(
                LoftSection.Planar(camProfile(1.0), Frame.WORLD),
                LoftSection.Planar(camProfile(1.2), Frame(Vec3(0.0, 0.0, 6.0), Vec3.X, Vec3.Y)),
                LoftSection.Planar(camProfile(0.9), Frame(Vec3(0.0, 0.0, 12.0), Vec3.X, Vec3.Y)),
            ),
            "cam",
        ).orThrow()
        val openBsp = body.faces.filter { it.surface is BSplineSurface }.maxBy { it.bounds.size.length }
        assertTrue(body.facesBeside(openBsp).any { it.surface is BSplineSurface }, "opened face meets adjacent B-spline faces")
        val baseVol = checkedProperties(body).volume
        val shelled = Shells.shell(body, 0.8, setOf(openBsp.name), "s").orThrow()
        val vol = checkedProperties(shelled).volume
        assertEquals(1, shelled.shells.size, "open B-spline shell is a single solid")
        assertTrue(vol > 0.0 && vol < baseVol, "shell removes cavity volume: $vol vs $baseVol")
    }

    /** Opening two faces still hollows when one narrow face closes up under the wall thickness while the other stays open. */
    @Test
    fun aMultiOpenInwardShellFallsBackWhenOneOpenedFaceClosesUp() {
        val trapezoid = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(Segment.LineTo(Vec2(10.0, 0.0)), Segment.LineTo(Vec2(2.0, 16.0)), Segment.LineTo(Vec2(0.0, 16.0))),
            ),
        )
        val frustum = Solids.revolve(
            trapezoid,
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "frustum",
        ).orThrow()
        val planes = frustum.faces.filter { it.surface is Plane }
        val bottom = planes.minBy { it.bounds.center.z }
        val top = planes.maxBy { it.bounds.center.z }
        val baseVol = checkedProperties(frustum).volume
        val shelled = Shells.shell(frustum, 2.5, setOf(bottom.name, top.name), "s").orThrow()
        val vol = checkedProperties(shelled).volume
        assertEquals(1, shelled.shells.size)
        assertTrue(vol > 0.0 && vol < baseVol, "frustum shell removes cavity volume: $vol vs $baseVol")
    }

    private fun newCreases(before: Body, after: Body): List<Double> {
        val oldEdges = before.edges.toSet()
        val fof = after.facesOf
        return after.edges.mapNotNull { edge ->
            if (edge in oldEdges) return@mapNotNull null
            val faces = fof[edge].orEmpty()
            if (faces.size != 2) return@mapNotNull null
            val p = edge.midpoint
            val deg = acos((faces[0].normalAt(p) dot faces[1].normalAt(p)).coerceIn(-1.0, 1.0)) * 180.0 / PI
            deg.takeIf { it in 0.5..10.0 }
        }
    }

    /** An outward shell on a convex cylinder meeting a flat chord clips flat tangent miter fins without introducing creases. */
    @Test
    fun anOutwardShellOnADShapedCylinderClipsFlatMiterFinsCleanly() {
        val dShaft = Booleans.intersect(
            cylinder(10.0, 20.0),
            box(16.0, 24.0, 24.0, Vec3(-10.0, -12.0, -2.0), "clip"),
        ).orThrow()
        val top = dShaft.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val shelled = OutwardShells.shell(dShaft, 1.0, setOf(top.name), "s").orThrow()
        assertTrue(checkedProperties(shelled).volume > 0.0)
        assertEquals(emptyList(), newCreases(dShaft, shelled), "outward D-shaft shell should have no miter creases")
    }

    /** An outward shell on a block pierced by a concave bore intersecting a planar edge leaves no approximate miter creases. */
    @Test
    fun anOutwardShellWithConcaveBoreIntersectingEdgesProducesNoCreases() {
        val base = box(24.0, 20.0, 12.0, Vec3(-12.0, -10.0, 0.0), "blk")
        val bore = Solids.extrude(Profile.circle(5.0), Frame(Vec3(0.0, 8.0, -2.0), Vec3.X, Vec3.Y), 16.0, "bore").orThrow()
        val notched = Booleans.subtract(base, bore).orThrow()
        val top = notched.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val shelled = OutwardShells.shell(notched, 1.0, setOf(top.name), "s").orThrow()
        assertTrue(checkedProperties(shelled).volume > 0.0)
        assertEquals(emptyList(), newCreases(notched, shelled), "outward notched-bore shell should have no miter creases")
    }

    /** An outward shell on a convex boss intersecting a concave bore trims circular miter ends cleanly against the bore core. */
    @Test
    fun anOutwardShellOnABossMeetingAConcaveBoreTrimsCircularMitersCleanly() {
        val boss = Solids.extrude(Profile.circle(4.0), Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y), 10.0, "boss").orThrow()
        val bore = Solids.extrude(Profile.circle(8.0), Frame(Vec3(0.0, 9.5, -2.0), Vec3.X, Vec3.Y), 14.0, "bore").orThrow()
        val cut = Booleans.subtract(boss, bore).orThrow()
        val shelled = OutwardShells.shell(cut, 0.8, emptySet(), "s").orThrow()
        assertTrue(checkedProperties(shelled).volume > 0.0)
        assertEquals(emptyList(), newCreases(cut, shelled), "outward boss-and-bore shell should have no miter creases")
    }
}
