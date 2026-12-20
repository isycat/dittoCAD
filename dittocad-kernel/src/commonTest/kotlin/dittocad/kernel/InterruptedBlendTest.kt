package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Blends along edges that cuts and earlier blends interrupt or end (the reference reports of 2026-11-11). */
class InterruptedBlendTest {
    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    /** A 40 × 20 × 20 block with a slot 10 wide and 5 deep cut down through its front face from the top, its lower end half round. */
    private fun slotted(): Body {
        val block = Solids.box(Vec3(40.0, 20.0, 20.0), "F1").orThrow()
        val square = Solids.box(Vec3(10.0, 5.0, 17.0), "F2", Frame(Vec3(15.0, 0.0, 8.0), Vec3.X, Vec3.Y)).orThrow()
        val round = Solids.cylinder(5.0, 5.0, "F3", Frame(Vec3(20.0, 0.0, 8.0), Vec3.Z, Vec3.X)).orThrow()
        return Booleans.subtract(Booleans.subtract(block, square).orThrow(), round).orThrow()
    }

    private val slot = 10.0 * 5.0 * 12.0 + PI * 25.0 / 2 * 5.0

    /**
     * The top front edge is in two pieces, one each side of the slot. Chamfered 2 mm, each piece's chamfer stops at the
     * slot's wall: two faces, taking a triangle of 2 by 2 along the 30 mm of edge left.
     */
    @Test
    fun aChamferAlongAnEdgeASlotInterruptsStopsAtTheSlotsWalls() {
        val body = slotted()
        assertNear(40.0 * 20.0 * 20.0 - slot, checkedProperties(body).volume, relative = 1e-9, what = "the slotted block")
        val pieces = edge(body, "F1.top", "F1.side0")
        assertEquals(2, pieces.size, "the edge's pieces")
        val chamfered = Blends.chamfer(body, pieces, 2.0, "F4").orThrow()
        assertNear(40.0 * 20.0 * 20.0 - slot - 2.0 * 30.0, checkedProperties(chamfered).volume, relative = 1e-9, what = "less the chamfer")
        assertEquals(2, chamfered.faces.count { it.name.value.startsWith("F4") }, "one chamfer face each side of the slot")
    }

    /**
     * Chamfered by more than the slot is deep, the chamfer passes behind the slot: one face, bridging it above its back
     * wall, and the slot's walls end on it. It takes its triangle along the whole 40 mm, less what the slot had taken.
     */
    @Test
    fun aChamferWiderThanTheSlotIsDeepPassesBehindItAndCutsItsWalls() {
        val body = slotted()
        val chamfered = Blends.chamfer(body, edge(body, "F1.top", "F1.side0"), 8.0, "F4").orThrow()
        val shared = 10.0 * (8.0 * 5.0 - 5.0 * 5.0 / 2)
        assertNear(
            40.0 * 20.0 * 20.0 - slot - 32.0 * 40.0 + shared,
            checkedProperties(chamfered).volume,
            relative = 1e-9,
            what = "less the chamfer",
        )
    }

    /**
     * The reference block: a slot 10 wide down the whole height of the front face, 5 deep to where its back wall turns half
     * round, which splits the front face in two. The top front edge's two pieces chamfered, each stops at the slot's wall.
     */
    @Test
    fun aChamferAlongAnEdgeAFullHeightSlotInterruptsStopsAtTheSlotsWalls() {
        val block = Solids.box(Vec3(40.0, 20.0, 20.0), "F1").orThrow()
        val square = Solids.box(Vec3(10.0, 10.0, 30.0), "F2", Frame(Vec3(15.0, -5.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val round = Solids.cylinder(5.0, 30.0, "F3", Frame(Vec3(20.0, 5.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.subtract(Booleans.subtract(block, square).orThrow(), round).orThrow()
        val through = (10.0 * 5.0 + PI * 25.0 / 2) * 20.0
        assertNear(40.0 * 20.0 * 20.0 - through, checkedProperties(body).volume, relative = 1e-9, what = "the slotted block")
        val pieces = edge(body, "F1.top", "F1.side0")
        assertEquals(2, pieces.size, "the edge's pieces")
        listOf(1.0, 2.0, 4.0).forEach { d ->
            val chamfered = Blends.chamfer(body, pieces, d, "F4").orThrow()
            assertNear(
                40.0 * 20.0 * 20.0 - through - d * d / 2 * 30.0,
                checkedProperties(chamfered).volume,
                relative = 1e-9,
                what = "less a chamfer of $d",
            )
            assertEquals(2, chamfered.faces.count { it.name.value.startsWith("F4") }, "one chamfer face each side of the slot")
            val filleted = Blends.fillet(body, pieces, d, "F4").orThrow()
            assertNear(
                40.0 * 20.0 * 20.0 - through - (1 - PI / 4) * d * d * 30.0,
                checkedProperties(filleted).volume,
                relative = 1e-9,
                what = "less a fillet of $d",
            )
        }
    }

    /**
     * The sample model's block, 15 mm taller: a half-round notch of radius 8 down its side splits the top edge there in
     * two pieces of 12 mm, each ending on the notch's wall. Chamfered, each piece stops at the wall, and one wider than the notch is deep passes behind it.
     */
    @Test
    fun aChamferAlongAnEdgeARoundNotchInterruptsStopsAtTheNotchsWall() {
        val block = Solids.box(Vec3(40.0, 40.0, 35.0), "F1", Frame(Vec3(70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val hole = Solids.cylinder(8.0, 50.0, "F2", Frame(Vec3(70.0, 20.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.subtract(block, hole).orThrow()
        val top = body.faces.single { it.name == FaceName("F1.top") }
        val pieces = top.edges.filter { it.curve is Line && abs(it.midpoint.x - 70.0) < 1e-9 }
        assertEquals(2, pieces.size, "the edge's pieces")
        val notched = checkedProperties(body).volume
        listOf(2.0, 5.2, 12.0).forEach { d ->
            // At a across the top from the edge the chamfer is d − a deep, along the 40 mm less the notch's chord there.
            val taken = simpson(0.0, d) { across -> (d - across) * (40.0 - if (across < 8.0) 2 * sqrt(64.0 - across * across) else 0.0) }
            val chamfered = Blends.chamfer(body, pieces, d, "F4").orThrow()
            assertNear(notched - taken, checkedProperties(chamfered).volume, relative = 1e-6, what = "less a chamfer of $d")
        }
    }

    /**
     * The reference steps on the sample model: the notch stops 5 mm below the top, so the top edge there is whole. A chamfer
     * of more than 5 mm reaches down into the notch's end, and one of 12 mm past its sides: both take the chamfer's
     * triangle along the 40 mm, less what of it the notch had already taken.
     */
    @Test
    fun aChamferReachingDownIntoANotchThatStopsBelowItsEdgeIsCutThroughIt() {
        val block = Solids.box(Vec3(40.0, 40.0, 35.0), "F1", Frame(Vec3(70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val hole = Solids.cylinder(8.0, 40.0, "F2", Frame(Vec3(70.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.subtract(block, hole).orThrow()
        val whole = edge(body, "F1.top", "F1.side3")
        assertEquals(1, whole.size, "the edge is whole")
        val notched = checkedProperties(body).volume
        listOf(2.0, 5.2, 12.0, 20.0).forEach { d ->
            val taken = simpson(0.0, d) { across ->
                val chord = if (across < 8.0) 2 * sqrt(64.0 - across * across) else 0.0
                (d - across) * 40.0 - chord * (d - across - 5.0).coerceAtLeast(0.0)
            }
            val chamfered = Blends.chamfer(body, whole, d, "F4").orThrow()
            assertNear(notched - taken, checkedProperties(chamfered).volume, relative = 1e-6, what = "less a chamfer of $d")
        }
    }

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val n = 20000
        val h = (to - from) / n
        return h / 3 * (f(from) + f(to) + (1 until n).sumOf { (if (it % 2 == 1) 4 else 2) * f(from + it * h) })
    }

    /** The same edge filleted: each piece's fillet stops at the slot's wall. */
    @Test
    fun aFilletAlongAnEdgeASlotInterruptsStopsAtTheSlotsWalls() {
        val body = slotted()
        val filleted = Blends.fillet(body, edge(body, "F1.top", "F1.side0"), 2.0, "F4").orThrow()
        assertNear(
            40.0 * 20.0 * 20.0 - slot - (4.0 - PI) * 30.0,
            checkedProperties(filleted).volume,
            relative = 1e-9,
            what = "less the fillet",
        )
    }

    /**
     * A box's front top edge chamfered, then its right top edge, which now ends on the first chamfer's face: the second
     * runs on to the front, and the two share d³ / 3 at the corner, as when both are made at once.
     */
    @Test
    fun aChamferOnAnEdgeThatEndsOnAnEarlierChamferMeetsIt() {
        val box = Solids.box(Vec3(40.0, 20.0, 20.0), "F1").orThrow()
        val d = 2.0
        val first = Blends.chamfer(box, edge(box, "F1.top", "F1.side0"), d, "F2").orThrow()
        val second = Blends.chamfer(first, edge(first, "F1.top", "F1.side1"), d, "F3").orThrow()
        assertNear(
            40.0 * 20.0 * 20.0 - d * d / 2 * (40.0 + 20.0) + d * d * d / 3,
            checkedProperties(second).volume,
            relative = 1e-9,
            what = "the box less two chamfers meeting at a corner",
        )
        // And with sizes that differ either way round, chamfers and fillets in every pairing: each takes its section
        // along its edge, and what both sections hold at the corner is taken once.
        val kinds = listOf(true to true, true to false, false to true, false to false)
        listOf(1.0 to 3.0, 3.0 to 1.0, 2.0 to 2.0).forEach { sizes -> kinds.forEach { rounded -> assertBothTaken(box, sizes, rounded) } }
    }

    private fun blend(body: Body, edges: List<Edge>, size: Double, rounded: Boolean, name: String): Body =
        (if (rounded) Blends.fillet(body, edges, size, name) else Blends.chamfer(body, edges, size, name)).orThrow()

    private fun reach(size: Double, rounded: Boolean): (Double) -> Double =
        if (rounded) round(size) else { depth -> (size - depth).coerceAtLeast(0.0) }

    private fun assertBothTaken(box: Body, sizes: Pair<Double, Double>, rounded: Pair<Boolean, Boolean>) {
        val one = blend(box, edge(box, "F1.top", "F1.side0"), sizes.first, rounded.first, "F2")
        val two = blend(one, edge(one, "F1.top", "F1.side1"), sizes.second, rounded.second, "F3")
        val (reachA, reachB) = reach(sizes.first, rounded.first) to reach(sizes.second, rounded.second)
        val sections = simpson(0.0, sizes.first, reachA) * 40.0 + simpson(0.0, sizes.second, reachB) * 20.0
        val shared = simpson(0.0, minOf(sizes.first, sizes.second)) { depth -> reachA(depth) * reachB(depth) }
        val what = "sizes $sizes, rounded $rounded"
        assertNear(40.0 * 20.0 * 20.0 - sections + shared, checkedProperties(two).volume, relative = 1e-6, what = what)
    }

    /** The mesh holds the solid's volume, no triangle of it faces against its face, and its normals are the surfaces' own. */
    private fun assertMeshAgrees(body: Body) {
        val mesh = Tessellator().mesh(body).orThrow()
        val corners = { face: FaceMesh, t: Int -> (0..2).map { face.triangles[t + it] } }
        val meshVolume = mesh.faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = corners(face, t).map(face.positions::get)
                (p dot (q cross w)) / 6
            }
        }
        assertNear(body.properties.volume, meshVolume, relative = 2e-3, what = "the mesh's volume")
        mesh.faces.forEach { face ->
            (face.triangles.indices step 3).forEach { t ->
                val ids = corners(face, t)
                val (p, q, w) = ids.map(face.positions::get)
                val across = (q - p) cross (w - p)
                val outward = face.face.normalAt((p + q + w) / 3.0)
                assertTrue(across.length == 0.0 || (across.normalized() dot outward) > 0.0, "a triangle of ${face.face.name} faces inward")
                ids.forEach { id ->
                    val agreement = face.normals[id].normalized() dot face.face.normalAt(face.positions[id])
                    assertTrue(agreement > NORMALS_AGREE, "a normal of ${face.face.name} is off its surface's: $agreement")
                }
            }
        }
    }

    private fun round(size: Double) = { depth: Double ->
        if (depth <
            size
        ) {
            size - sqrt(size * size - (depth - size) * (depth - size))
        } else {
            0.0
        }
    }

    /**
     * The reference box: one top edge filleted 2 mm, then three edges that meet at the next corner, one of them ending on
     * that fillet, filleted at any radius, less than it, the same or more. The three take what they take of a whole box,
     * a ball rounding their corner, and where the one runs over the earlier fillet's end what both hold is taken once.
     */
    @Test
    fun threeFilletsAtACornerBesideAnEarlierFilletAreMadeAtAnyRadius() {
        val box = Solids.box(Vec3(60.0, 40.0, 20.0), "F1").orThrow()
        val whole = 60.0 * 40.0 * 20.0
        val three = { body: Body ->
            edge(body, "F1.top", "F1.side1") + edge(body, "F1.top", "F1.side2") + edge(body, "F1.side1", "F1.side2")
        }
        val first = Blends.fillet(box, edge(box, "F1.top", "F1.side0"), 2.0, "F2").orThrow()
        listOf(1.0, 1.99, 2.0, 3.0).forEach { r ->
            val alone = whole - checkedProperties(Blends.fillet(box, three(box), r, "F3").orThrow()).volume
            val shared = simpson(0.0, minOf(2.0, r)) { depth -> round(2.0)(depth) * round(r)(depth) }
            val both = Blends.fillet(first, three(first), r, "F3").orThrow()
            assertNear(
                whole - (4.0 - PI) * 60.0 - alone + shared,
                checkedProperties(both).volume,
                relative = 1e-6,
                what = "three fillets of $r",
            )
            assertMeshAgrees(both)
        }
    }

    /**
     * another app's box: two uprights filleted 1 mm, then the top edge between them filleted less, the same and 3 mm, more
     * than its neighbours. The top fillet runs the edge's whole line; each upright had already taken its corner of it.
     */
    @Test
    fun aTopFilletLargerThanTheUprightFilletsAtItsEndsIsMade() {
        val box = Solids.box(Vec3(60.0, 40.0, 20.0), "F1").orThrow()
        val uprights = Blends.fillet(box, edge(box, "F1.side0", "F1.side1") + edge(box, "F1.side1", "F1.side2"), 1.0, "F2").orThrow()
        val rounded = checkedProperties(uprights).volume
        listOf(0.5, 1.0, 3.0).forEach { r ->
            val top = Blends.fillet(uprights, edge(uprights, "F1.top", "F1.side1"), r, "F3").orThrow()
            val shared = simpson(0.0, minOf(1.0, r)) { across -> round(1.0)(across) * round(r)(across) }
            assertNear(
                rounded - (1 - PI / 4) * r * r * 40.0 + 2 * shared,
                checkedProperties(top).volume,
                relative = 1e-6,
                what = "a top fillet of $r",
            )
            assertMeshAgrees(top)
        }
        // And every top edge at once, over the same uprights, larger than them: it builds, checks and meshes.
        val all = (0..3).flatMap { edge(uprights, "F1.top", "F1.side$it") }
        assertMeshAgrees(Blends.fillet(uprights, all, 3.0, "F3").orThrow().also(::checkedProperties))
    }

    /** An upright filleted under two filleted top edges, and two top edges over a filleted upright, less than them, the same and more. */
    @Test
    fun filletsAcrossEarlierFilletsOfAnotherRadiusAreMadeEitherWayRound() {
        val box = Solids.box(Vec3(60.0, 40.0, 20.0), "F1").orThrow()
        val tops = { body: Body -> edge(body, "F1.top", "F1.side0") + edge(body, "F1.top", "F1.side1") }
        val topped = Blends.fillet(box, tops(box), 5.0, "F2").orThrow()
        val upright = Blends.fillet(box, edge(box, "F1.side0", "F1.side1"), 5.0, "F2").orThrow()
        listOf(3.0, 5.0, 8.0).forEach { r ->
            assertMeshAgrees(Blends.fillet(topped, edge(topped, "F1.side0", "F1.side1"), r, "F3").orThrow().also(::checkedProperties))
            assertMeshAgrees(Blends.fillet(upright, tops(upright), r, "F3").orThrow().also(::checkedProperties))
        }
    }

    /** The upright edge below two chamfered top edges, and the top edge between two chamfered uprights: each ends on chamfers at both ends. */
    @Test
    fun aChamferOnAnEdgeBetweenTwoEarlierChamfersMeetsBoth() {
        val box = Solids.box(Vec3(40.0, 20.0, 20.0), "F1").orThrow()
        val tops = Blends.chamfer(box, edge(box, "F1.top", "F1.side0") + edge(box, "F1.top", "F1.side1"), 2.0, "F2").orThrow()
        checkedProperties(Blends.chamfer(tops, edge(tops, "F1.side0", "F1.side1"), 2.0, "F3").orThrow())
        val uprights = Blends.chamfer(box, edge(box, "F1.side0", "F1.side1") + edge(box, "F1.side0", "F1.side3"), 2.0, "F2").orThrow()
        checkedProperties(Blends.chamfer(uprights, edge(uprights, "F1.top", "F1.side0"), 2.0, "F3").orThrow())
    }

    /**
     * The area left of the notched plate's outline at a height where the top or bottom chamfer has come [inset] in from
     * every side and out from the notch, the four upright corners and the notch's two corners chamfered [d]: strips
     * along x, each from the highest of its lower bounds to the lowest of its upper ones.
     */
    private fun chamferedOutline(d: Double, inset: Double): Double {
        val turn = 2 * asin(d / 16.0)
        val (footX, footY) = 20.0 - 8.0 * cos(turn) to 40.0 - 8.0 * sin(turn)
        val slope = (footY - 40.0) / (footX - (12.0 - d))
        val steps = 20000
        val width = 40.0 / steps
        return (0 until steps).sumOf { i ->
            val x = (i + 0.5) * width
            val across = minOf(x, 40.0 - x)
            val fromNotch = abs(x - 20.0)
            val underNotch = if (fromNotch < 8.0 + inset) 40.0 - sqrt((8.0 + inset) * (8.0 + inset) - fromNotch * fromNotch) else 40.0
            val underCorner = if (across > 12.0 - d && across < footX) 40.0 + (across - (12.0 - d)) * slope else 40.0
            val low = maxOf(inset, d - across)
            val high = minOf(40.0 - inset, 40.0 - d + across, underNotch, underCorner)
            if (across < inset) 0.0 else (high - low).coerceAtLeast(0.0) * width
        }
    }

    /**
     * Report 287: the notched plate (40 by 40 by 20, a hole of radius 8 through one side) with every edge chamfered. At
     * each of the notch's four corners two straight chamfers and the notch's own, round its arc, meet. What is left is
     * the outline at each height, the top and bottom chamfers closing in over their own depth.
     */
    @Test
    fun everyEdgeOfTheNotchedPlateIsChamferedTheNotchsArcMeetingTheStraightOnesAtItsCorners() {
        val plate = Booleans.subtract(
            box(40.0, 40.0, 20.0),
            cylinder(8.0, 30.0, Frame.WORLD.copy(origin = Vec3(20.0, 40.0, -5.0))),
        ).orThrow()
        listOf(1.0, 2.0, 4.0).forEach { d ->
            // The outline's area by the midpoint rule over the chamfers' depth, top and bottom alike.
            val layers = 400
            val closing = 2 * (0 until layers).sumOf { chamferedOutline(d, d - (it + 0.5) * d / layers) } * d / layers
            val expected = chamferedOutline(d, 0.0) * (20.0 - 2 * d) + closing
            val chamfered = Blends.chamfer(plate, plate.edges, d, "F3").orThrow()
            assertNear(expected, checkedProperties(chamfered).volume, relative = 1e-5, what = "every edge chamfered $d")
            assertMeshAgrees(chamfered)
        }
    }

    /**
     * A plate with a hole of radius 5 whose rim is 2 mm from the plate's side, the rim's top filleted. A radius under
     * 2 leaves a strip of the top beside it; at 2 exactly the fillet touches the side at one point, and past it the side
     * cuts the fillet short. What a whole fillet takes is its section, the corner square less the quarter disc, turned
     * round the hole (Pappus); cut short it takes less than that, and more than the radius before did.
     */
    @Test
    fun aFilletRoundAHolesRimReachesAndPassesThePlatesSide() {
        val hole = cylinder(5.0, 20.0, Frame.WORLD.copy(origin = Vec3(7.0, 20.0, -5.0)))
        val plate = Booleans.subtract(box(40.0, 40.0, 10.0), hole).orThrow()
        val rim = plate.edges.filter { it.curve is Circle && it.midpoint.z > 9.0 }
        val whole = 16000.0 - PI * 250.0
        val taken = { r: Double -> 2 * PI * (r * r * (5.0 + r / 2) - PI * r * r / 4 * (5.0 + r - 4 * r / (3 * PI))) }
        listOf(1.0, 2.0).forEach { r ->
            val filleted = Blends.fillet(plate, rim, r, "F3").orThrow()
            assertNear(whole - taken(r), checkedProperties(filleted).volume, relative = 1e-9, what = "the rim filleted $r")
            assertMeshAgrees(filleted)
        }
        listOf(3.0, 4.0).forEach { r ->
            val filleted = Blends.fillet(plate, rim, r, "F3").orThrow()
            val volume = checkedProperties(filleted).volume
            assertTrue(volume > whole - taken(r) && volume < whole - taken(r - 1.0), "the rim filleted $r past the side leaves $volume")
            assertMeshAgrees(filleted)
        }
    }

    /**
     * Report 287's plate: a block 40 × 40 × 20 with a hole of radius 4 through it whose rim is 2 mm from the block's
     * side, the rim's top and the side's top edge filleted 1 mm, at once and one after the other either way. The two
     * fillets touch at the one point where each meets the top, which is left pinched there; each takes what it takes
     * alone, the side's its section along the edge and the rim's its section turned round the hole (Pappus). Half a
     * millimetre leaves a strip of the top between them, and a millimetre and a half runs them into each other.
     */
    @Test
    fun filletsOfAHolesRimAndThePlatesEdgeThatTouchAtOnePointAreBothMade() {
        val hole = cylinder(4.0, 30.0, Frame(Vec3(6.0, 20.0, -5.0), Vec3.X, Vec3.Y), "F2")
        val plate = Booleans.subtract(box(40.0, 40.0, 20.0, name = "F1"), hole).orThrow()
        val rimOf = { body: Body -> body.edges.filter { edge -> (edge.curve as? Circle)?.radius == 4.0 && edge.midpoint.z > 19.9 } }
        val sideOf = { body: Body ->
            body.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).all { it.position.x == 0.0 && it.position.z == 20.0 } }
        }
        val whole = 32000.0 - PI * 320.0
        val rim = { r: Double -> 2 * PI * (r * r * (4.0 + r / 2) - PI * r * r / 4 * (4.0 + r - 4 * r / (3 * PI))) }
        val side = { r: Double -> (1 - PI / 4) * r * r * 40.0 }
        val made = { r: Double ->
            val rimFirst = Blends.fillet(plate, rimOf(plate), r, "F3").orThrow()
            val sideFirst = Blends.fillet(plate, sideOf(plate), r, "F3").orThrow()
            listOf(
                Blends.fillet(plate, rimOf(plate) + sideOf(plate), r, "F3").orThrow(),
                Blends.fillet(rimFirst, sideOf(rimFirst), r, "F4").orThrow(),
                Blends.fillet(sideFirst, rimOf(sideFirst), r, "F4").orThrow(),
            )
        }
        listOf(0.5, 1.0).forEach { r ->
            made(r).forEach { filleted ->
                assertNear(whole - rim(r) - side(r), checkedProperties(filleted).volume, relative = 1e-9, what = "both filleted $r")
                assertMeshAgrees(filleted)
            }
        }
        made(1.5).forEach { filleted ->
            val volume = checkedProperties(filleted).volume
            assertTrue(volume > whole - rim(1.5) - side(1.5) && volume < whole - rim(1.0) - side(1.0), "both filleted 1.5 leave $volume")
            assertMeshAgrees(filleted)
        }
    }

    /**
     * A step 10 tall on half a block, a slot 6 wide cut across its foot, 5 into the block either side of the foot: the
     * foot, a concave edge, is in two pieces of 12. A blend of it wider than the slot is deep is added, its section
     * along each piece and ending square on the slot's walls: a triangle of 6 by 6 for a chamfer, the square less a
     * quarter disc for a fillet, along 24 mm.
     */
    @Test
    fun aConcaveBlendWiderThanTheSlotAcrossItsEdgeIsDeepEndsOnTheSlotsWalls() {
        val stepped = Booleans.union(box(40.0, 30.0, 20.0, name = "base"), box(20.0, 30.0, 10.0, Vec3(0.0, 0.0, 20.0), "step")).orThrow()
        val slotted = Booleans.subtract(stepped, box(10.0, 6.0, 20.0, Vec3(15.0, 12.0, 15.0), "slot")).orThrow()
        val before = 24000.0 + 6000.0 - 6.0 * (5.0 * 5.0 + 5.0 * 15.0)
        assertNear(before, checkedProperties(slotted).volume, relative = 1e-9, what = "the slotted step")
        val foot = edge(slotted, "base.top", "step.side1")
        assertEquals(2, foot.size, "the foot's pieces")
        listOf(5.0, 6.0).forEach { d ->
            val chamfered = Blends.chamfer(slotted, foot, d, "F4").orThrow()
            assertNear(before + d * d / 2 * 24.0, checkedProperties(chamfered).volume, relative = 1e-9, what = "the foot chamfered $d")
            assertEquals(2, chamfered.faces.count { it.name.value.startsWith("F4") }, "one chamfer face each side of the slot")
            assertMeshAgrees(chamfered)
            val filleted = Blends.fillet(slotted, foot, d, "F4").orThrow()
            val added = (1 - PI / 4) * d * d * 24.0
            assertNear(before + added, checkedProperties(filleted).volume, relative = 1e-9, what = "the foot filleted $d")
            val others = filleted.faces.map { it.name }.filterNot { it.value.startsWith("F4") }
            assertEquals(slotted.faces.map { it.name }.toSet(), others.toSet(), "the body's faces keep their names")
            assertMeshAgrees(filleted)
        }
        // With the step's top front edge, convex, in the same blend: one cut away and the other added.
        val both = foot + edge(slotted, "step.top", "step.side1")
        val mixed = Blends.chamfer(slotted, both, 4.0, "F4").orThrow()
        // The foot gains its triangle along 24 mm and the top edge loses the same.
        assertNear(before, checkedProperties(mixed).volume, relative = 1e-9, what = "foot and top chamfered 4")
        assertMeshAgrees(mixed)
    }

    /** The edges of [body] that end at [corner]. */
    private fun edgesAt(body: Body, corner: Vec3) =
        body.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(corner) < 1e-6 } }

    /**
     * Three fillets at a corner that is not square, on prisms 20 tall over a triangle of 60 degree corners and over a
     * parallelogram with a sharp and a blunt one. Cut away, with a ball between three planes that are not square, each
     * corner is the solid the sweep makes of it. Then the corners under an earlier fillet of the top front edge, where
     * the upright edge ends on that fillet and the sweep finds no corner to build: they are made by the cut.
     */
    @Test
    fun threeFilletsAtACornerThatIsNotSquareAreCutWithABallBetweenItsFaces() {
        val prism = { points: List<Vec2> -> Solids.extrude(Profile.polygon(points), Frame.WORLD, 20.0, "p").orThrow() }
        val triangle = prism(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(20.0, 20.0 * sqrt(3.0))))
        val parallelogram = prism(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0)))
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(40.0, 0.0, 0.0))
        val cut = { body: Body, edges: List<Edge>, radius: Double ->
            checkNotNull(SectionCut.of(body, edges, Section.Round(radius), "F2", Tolerance.DEFAULT)).result()
        }
        listOf(triangle, parallelogram).forEach { body ->
            corners.forEach { corner ->
                val swept = checkedProperties(Blends.fillet(body, edgesAt(body, corner), 3.0, "F2").orThrow()).volume
                val made = cut(body, edgesAt(body, corner), 3.0)
                assertNear(swept, checkedProperties(made).volume, relative = 1e-9, what = "the corner at $corner, cut and swept")
                assertMeshAgrees(made)
            }
            val front = body.edges.filter { edge ->
                listOf(edge.startVertex, edge.endVertex).all { it.position.y == 0.0 && it.position.z == 20.0 }
            }
            val once = Blends.fillet(body, front, 2.0, "F2").orThrow()
            val before = checkedProperties(once).volume
            val plain = checkedProperties(body).volume
            val under = corners.filter { corner ->
                // Where the sweep makes a solid of it, that solid is not yet checked here: see the kernel's handover.
                Blends.fillet(once, edgesAt(once, corner), 2.0, "F3").orNull() != null
            }
            assertEquals(corners, under, "both corners under the earlier fillet are filleted")
            corners.forEach { corner ->
                val made = cut(once, edgesAt(once, corner), 2.0)
                val alone = checkedProperties(cut(body, edgesAt(body, corner), 2.0)).volume
                // The corner's fillets take what they take of the plain prism, less the part of the upright's fillet
                // the earlier fillet had already taken.
                val taken = before - checkedProperties(made).volume
                assertTrue(taken > 0.0 && taken <= plain - alone, "the corner at $corner takes $taken of ${plain - alone}")
                assertMeshAgrees(made)
            }
        }
    }

    /**
     * A prism 20 tall over a parallelogram, its top front edge filleted 2 mm, then the three edges at the blunt bottom
     * corner under it. The upright's fillet ends on the earlier one where their contacts on the front face cross: the
     * two cylinders touch there, and the curve they meet in leaves that point in a loop that comes back to it. The
     * sweep once laid the fillet's end the long way round the loop, a solid 515 mm³ short that every check passed. The
     * cut makes the same corner another way: the two agree.
     */
    @Test
    fun aFilletEndingWhereItTouchesAnEarlierOneRunsTheNearWayRoundTheirCurve() {
        val base = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(60.0, 30.0), Vec2(20.0, 30.0))
        val prism = Solids.extrude(Profile.polygon(base), Frame.WORLD, 20.0, "p").orThrow()
        val front = prism.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.y == 0.0 && it.position.z == 20.0 }
        }
        val once = Blends.fillet(prism, front, 2.0, "F2").orThrow()
        val corner = edgesAt(once, Vec3(40.0, 0.0, 0.0))
        listOf(2.0, 2.5, 3.0).forEach { radius ->
            val made = Blends.fillet(once, corner, radius, "F3").orThrow()
            val cut = checkNotNull(SectionCut.of(once, corner, Section.Round(radius), "F3", Tolerance.DEFAULT)).result()
            val expected = checkedProperties(cut).volume
            val blends = cut.faces.map { it.name.value }.filter { it.startsWith("F3") }
            assertTrue(blends.none { "~" in it || "past" in it }, "the cut's blend faces are named for their faces alone: $blends")
            assertNear(expected, checkedProperties(made).volume, relative = 1e-9, what = "the corner filleted $radius")
            assertMeshAgrees(made)
        }
        // On to twice the earlier fillet's radius: what the fillets take grows evenly, by 8 mm³ more each half millimetre.
        val volumes = listOf(2.0, 2.5, 3.0, 3.5, 4.0).map { checkedProperties(Blends.fillet(once, corner, it, "F3").orThrow()).volume }
        val steps = volumes.zipWithNext { larger, smaller -> larger - smaller }
        steps.zipWithNext { first, second -> second - first }.forEach { growth ->
            assertNear(8.0, growth, relative = 0.05, what = "the growth of what the fillets take")
        }
    }

    /**
     * The blunt bottom corner of a prism over a parallelogram, under a fillet of the top front edge, filleted by twice
     * that fillet's radius and more. The corner's ball touches each face at one point, and the circles that bound its
     * face touch the faces there too. Such a touching point was once placed a ten-millionth of a millimetre off, a
     * second vertex beside the true one, and the cut failed with "the result would meet itself along 5 edges". Over
     * three slants of the prism the cut makes the corner, and the solid the blend gives is the cut's.
     */
    @Test
    fun aBluntCornersFilletsOfTwiceAnEarlierFilletsRadiusAreCut() {
        val slants = listOf(10.0, 20.0, 40.0)
        slants.forEach { slant ->
            val base = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0 + slant, 30.0), Vec2(slant, 30.0))
            val prism = Solids.extrude(Profile.polygon(base), Frame.WORLD, 20.0, "p").orThrow()
            val front = prism.edges.filter { edge ->
                listOf(edge.startVertex, edge.endVertex).all { it.position.y == 0.0 && it.position.z == 20.0 }
            }
            val once = Blends.fillet(prism, front, 2.0, "F2").orThrow()
            val before = checkedProperties(once).volume
            val corner = edgesAt(once, Vec3(40.0, 0.0, 0.0))
            val taken = listOf(4.0, 5.0).map { radius ->
                val cut = checkNotNull(SectionCut.of(once, corner, Section.Round(radius), "F3", Tolerance.DEFAULT)).result()
                val volume = checkedProperties(cut).volume
                assertMeshAgrees(cut)
                val made = checkedProperties(Blends.fillet(once, corner, radius, "F3").orThrow()).volume
                assertNear(volume, made, relative = 1e-9, what = "the corner of the prism slanted $slant filleted $radius")
                before - volume
            }
            assertTrue(taken[0] > 0.0 && taken[1] > taken[0], "the larger fillets take more of the prism slanted $slant: $taken")
        }
    }

    /**
     * The sharp bottom corner of prisms over parallelograms of three slants, its three edges filleted. The corner's ball
     * leaves a notch in each face beside it, one side of the notch level with the fillet's contact on that face. Asked
     * whether a point of the contact lay in the face, the scan through it ran along that side: the side's ends were
     * stored a rounding apart across the scan while its line lay wholly to one side, the crossing between them was
     * lost, and the point was called outside. The face was then not cut along the contact, and the cut failed as "leaves
     * nothing of the volume", "a shell is inside out" or "do not pair into closed shells". Each corner is now made,
     * takes more the larger its radius, and is the solid the blend gives; so is the sharpest at 7.5 mm, whose ball
     * takes the middle of the 40 mm front edge and leaves its far end to be rounded.
     */
    @Test
    fun aSharpCornersThreeFilletsAreCutWhateverTheRadius() {
        val radii = mapOf(10.0 to listOf(2.0, 3.0), 20.0 to listOf(2.5, 4.0), 40.0 to listOf(1.0, 2.0, 4.0, 7.5))
        radii.forEach { (slant, sizes) ->
            val base = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0 + slant, 30.0), Vec2(slant, 30.0))
            val prism = Solids.extrude(Profile.polygon(base), Frame.WORLD, 20.0, "p").orThrow()
            val corner = edgesAt(prism, Vec3(0.0, 0.0, 0.0))
            val taken = sizes.map { radius ->
                val cut = checkNotNull(SectionCut.of(prism, corner, Section.Round(radius), "F3", Tolerance.DEFAULT)).result()
                val volume = checkedProperties(cut).volume
                assertMeshAgrees(cut)
                val made = checkedProperties(Blends.fillet(prism, corner, radius, "F3").orThrow()).volume
                assertNear(volume, made, relative = 1e-9, what = "the sharp corner of the prism slanted $slant filleted $radius")
                24000.0 - volume
            }
            assertTrue(taken.first() > 0.0 && taken == taken.sorted(), "larger fillets take more of the prism slanted $slant: $taken")
        }
    }

    private companion object {
        /** The least cosine between a mesh's normal and its surface's at the same point. */
        const val NORMALS_AGREE = 0.99
    }
}
