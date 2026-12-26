package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A top blended by more than the uprights under it are rounded: no ball of the blend's size rolls round an upright. The
 * blend keeps its size up to the corner, and the upright's round rolls on between its two sides
 * ([dittocad.kernel.blend.UprightsUnder]): one face at each corner, smooth to both, and under a fillet to the upright too.
 * What a fillet takes runs on from the upright's size as it grows past it.
 */
class LargerRimCornerTest {
    private val block = box(40.0, 30.0, 20.0)
    private val boxed: Body = Blends.fillet(block, uprights(block), UPRIGHT, "upright").orThrow()

    /** A block with a hole cut half into one side, the hole's two upright edges rounded: the top's blend runs along the hole's rim too. */
    private val bitten: Body = Booleans.subtract(
        box(40.0, 30.0, 20.0),
        cylinder(5.0, 40.0, Frame.WORLD.copy(origin = Vec3(20.0, 0.0, -10.0))),
    )
        .orThrow()
        .let { cut ->
            Blends.fillet(
                cut,
                uprights(cut).filter {
                    it.curve is Line && abs(it.midpoint.y) < 1e-6 && it.midpoint.x in 10.0..30.0
                },
                UPRIGHT,
                "upright",
            ).orThrow()
        }

    private fun level(body: Body, z: Double): List<Edge> =
        body.edges.filter { edge -> listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - z) < 1e-6 } }

    private fun uprights(body: Body): List<Edge> = body.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }

    private fun fillet(body: Body, size: Double) = Blends.fillet(body, level(body, 20.0), size, "top").orThrow()

    private fun chamfer(body: Body, size: Double) = Blends.chamfer(body, level(body, 20.0), size, "top").orThrow()

    @Test
    fun aBoxsTopFilletKeepsItsSizeWithOneFaceAtEachRoundedCorner() = assertOneFaceEach(fillet(boxed, TOP), corners = 4)

    @Test
    fun aBoxsTopChamferKeepsItsSizeWithOneRoundAtEachCorner() {
        val made = chamfer(boxed, TOP)
        assertOneRoundEach(made, corners = 4)
        assertNear(24_000.0 - 70.0 * TOP * TOP + 4 * TOP * TOP * TOP / 3 - 4 * rounds(20.0), checkedProperties(made).volume)
    }

    /** The front side and its corners' arcs picked, the sides beside them not: the front's chamfer runs to the walls, and the rounds on up beside it. */
    @Test
    fun aChamferOfOneSideAndItsCornersArcsKeepsItsSizeToTheWalls() {
        val front = level(boxed, 20.0).filter { it.midpoint.y < UPRIGHT }
        val made = Blends.chamfer(boxed, front, TOP, "top").orThrow()
        val sharp = Blends.chamfer(block, level(block, 20.0).filter { it.midpoint.y < UPRIGHT }, TOP, "top").orThrow()
        val byHand = Blends.fillet(sharp, uprights(sharp), UPRIGHT, "upright").orThrow()
        assertNear(checkedProperties(byHand).volume, checkedProperties(made).volume)
        assertEquals(2, made.faces.count { it.name.value.startsWith("top[") && it.surface is Cylinder })
    }

    /** A part with such corners is hollowed as any other is. */
    @Test
    fun aBlockChamferedPastItsUprightsSizeShells() =
        listOf(emptySet(), setOf(FaceName("box.top")), setOf(FaceName("box.bottom"))).forEach { open ->
            listOf(UPRIGHT / 2, UPRIGHT * 1.5).forEach { walls ->
                checkedProperties(Shells.shell(chamfer(boxed, TOP), walls, open, "s").orThrow())
            }
        }

    @Test
    fun aTopFilletKeepsItsSizeAlongTheRimOfAHalfHole() = assertOneFaceEach(fillet(bitten, TOP), corners = 2)

    @Test
    fun aTopChamferKeepsItsSizeAlongTheRimOfAHalfHole() = assertOneRoundEach(chamfer(bitten, TOP), corners = 2)

    /** Leaning uprights: the arc a round's top ends on is an ellipse's there. Each corner's point is where the two fillets' far sides meet. */
    @Test
    fun aTaperedBoxsTopBlendKeepsItsSizeToo() {
        val low = LoftSection.Planar(Profile.rectangle(90.0, 60.0, Vec2(0.0, 0.0)), Frame.WORLD)
        val high = LoftSection.Planar(Profile.rectangle(78.0, 48.0, Vec2(6.0, 6.0)), Frame.WORLD.copy(origin = Vec3.Z * 24.0))
        val tapered = Solids.loft(listOf(low, high), "tapered").orThrow()
        for ((upright, rim) in listOf(1.0 to 3.0, 3.0 to 8.0)) {
            val rounded = Blends.fillet(tapered, uprights(tapered), upright, "upright").orThrow()
            val made = Blends.fillet(rounded, level(rounded, 24.0), rim, "top").orThrow()
            assertOneFaceEach(made, corners = 4)
            assertOneRoundEach(Blends.chamfer(rounded, level(rounded, 24.0), rim, "top").orThrow(), corners = 4)
            // The side leans in 6 over 24: the fillet's contact on the top lies its size times the tangent of half the turn in.
            val inward = 6.0 + rim * tan(atan2(24.0, 6.0) / 2)
            val tip = Vec3(inward, inward, 24.0)
            assertTrue(made.edges.any { it.startVertex.position.distanceTo(tip) < 1e-6 }, "$upright under $rim: a point at $tip")
        }
    }

    /** A millionth of a mm past the uprights' size the fillet takes under 0.0002 mm³ more: the corner's face grows out of the ball there. */
    @Test
    fun whatAFilletTakesRunsOnPastTheUprightsSize() = listOf(boxed, bitten).forEach { body ->
        val (at, past) = listOf(UPRIGHT, UPRIGHT + STEP).map { checkedProperties(fillet(body, it)).volume }
        assertTrue(at - past in 0.0..RUNS_ON, "from $at to $past")
    }

    /** The uprights' chain, the bottom's fillets and balls of the same size, stays as it was under a larger top. */
    @Test
    fun aLargerTopLeavesTheBottomOfTheSameChainAsItWas() {
        val under = Blends.fillet(boxed, level(boxed, 0.0), UPRIGHT, "bottom").orThrow()
        val taken = { body: Body -> checkedProperties(body).volume - checkedProperties(fillet(body, TOP)).volume }
        assertEquals(taken(boxed), taken(under), 1e-6)
        assertEquals(emptyList(), under.faces.map(Face::name) - fillet(under, TOP).faces.mapTo(HashSet(), Face::name))
    }

    /** A pocket's floor blended by more than its uprights: the same face at each corner, mirrored. */
    @Test
    fun aPocketsLargerFloorBlendKeepsItsSizeToTheCorners() {
        val pocket = Booleans.subtract(block, box(30.0, 20.0, 12.0, Vec3(5.0, 5.0, 8.0), "cut")).orThrow()
        val inside = uprights(pocket).filter { edge -> pocket.facesOn(edge).all { it.name.value.startsWith("cut") } }
        val rounded = Blends.fillet(pocket, inside, UPRIGHT, "upright").orThrow()
        assertOneFaceEach(Blends.fillet(rounded, level(rounded, 8.0), TOP, "top").orThrow(), corners = 4)
        val chamfered = Blends.chamfer(rounded, level(rounded, 8.0), TOP, "top").orThrow()
        assertOneRoundEach(chamfered, corners = 4)
        val air = 7_200.0 - 50.0 * TOP * TOP + 4 * TOP * TOP * TOP / 3 - 4 * rounds(12.0)
        assertNear(24_000.0 - air, checkedProperties(chamfered).volume)
    }

    @Test
    fun aLargerBlendTakesMore() = listOf(boxed, bitten).forEach { body ->
        listOf(::fillet, ::chamfer).forEach { blend ->
            val volumes = listOf(1.2, 1.5, 2.0, 3.0).map { checkedProperties(blend(body, it)).volume }
            assertTrue(volumes.zipWithNext().all { (smaller, larger) -> larger < smaller }, "$volumes")
        }
    }

    /**
     * [body] is valid and nothing in it eases; each of its [corners] has one face between the two blends, running on
     * without a turn over all three of its edges.
     */
    private fun assertOneFaceEach(body: Body, corners: Int) {
        checkedProperties(body)
        assertEquals(emptyList(), body.faces.filter { (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled }.map { it.name })
        val between = body.faces.filter { it.name.value.startsWith("top[top[") }
        assertEquals(corners, between.size, "corner faces of ${body.faces.map { it.name.value }}")
        between.forEach { face ->
            assertEquals(3, face.edges.size, "${face.name}'s edges")
            assertEquals(3, face.edges.count { edge -> runsOn(body, face, edge) }, "${face.name}'s smooth edges")
        }
    }

    private fun runsOn(body: Body, face: Face, edge: Edge): Boolean {
        val other = body.faces.single { it !== face && edge in it.edges }
        return listOf(0.1, 0.5, 0.9).map { edge.curve.point(edge.start + (edge.end - edge.start) * it) }
            .all { p -> (outward(face, p) - outward(other, p)).length < 1e-6 }
    }

    /** [body] is valid with nothing in it eased; each of its [corners] has one round between the chamfers, smooth to both. */
    private fun assertOneRoundEach(body: Body, corners: Int) {
        checkedProperties(body)
        assertEquals(emptyList(), body.faces.filter { (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled }.map { it.name })
        val between = body.faces.filter { it.name.value.startsWith("top[top[") }
        assertEquals(corners, between.size, "corner faces of ${body.faces.map { it.name.value }}")
        between.forEach { face -> assertEquals(2, face.edges.count { edge -> runsOn(body, face, edge) }, "${face.name}'s smooth edges") }
    }

    /** What the rounds at a square corner [height] high take under a chamfer of [TOP]. */
    private fun rounds(height: Double) = MatrixSweep.roundsTaken(PI / 4, UPRIGHT, height, TOP)

    private fun outward(face: Face, p: Vec3): Vec3 = face.surface.normal(face.surface.parameters(p)) * (if (face.forward) 1.0 else -1.0)

    private companion object {
        const val UPRIGHT = 1.0
        const val TOP = 3.0
        const val STEP = 1e-6
        const val RUNS_ON = 2e-4
    }
}
