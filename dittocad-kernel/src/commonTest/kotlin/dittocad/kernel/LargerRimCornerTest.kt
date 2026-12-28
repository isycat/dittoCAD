package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A wide blend keeps the requested size as the corner shrinks to a point or carries its whole arc. */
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
    fun aBoxsTopFilletKeepsItsSizeWithOneFaceAtEachRoundedCorner() = assertTorusCorners(fillet(boxed, TOP), 20.0, Vec3.Z)

    @Test
    fun aBoxsTopChamferClosesEachRoundToAPoint() {
        val made = chamfer(boxed, TOP)
        assertConeCorners(made, 20.0, Vec3.Z)
        assertNear(24_000.0 - 70.0 * TOP * TOP + 4 * TOP * TOP * TOP / 3 - 4 * rounds(20.0), checkedProperties(made).volume)
    }

    @Test
    fun anEvenCornerKeepsItsArcAndItsWallIsMeasuredAlongItsNormal() {
        val rim = level(boxed, 20.0)
        listOf(UPRIGHT / 2, UPRIGHT, TOP).forEach { size ->
            val even = Blends.chamfer(boxed, rim, size, "top", corner = BlendCorner.EVEN).orThrow()
            val sharp = 24_000.0 - 70.0 * size * size + 4 * size * size * size / 3
            assertNear(sharp - (4 - PI) * UPRIGHT * UPRIGHT * 20.0, checkedProperties(even).volume)
            val x = UPRIGHT + size / 2 - UPRIGHT / sqrt(2.0)
            val outside = Vec3(x, x, 20.0 - size / 2)
            assertEquals(Containment.BOUNDARY, even.locate(outside, Tolerance.DEFAULT))
            val thickness = minOf(size, UPRIGHT) / 4
            val shell = Shells.shell(even, thickness, emptySet(), "shell").orThrow()
            checkedProperties(shell)
            // The arc tangent is (1, −1, 0) and the arc moves along (1, 1, 1).
            val inward = Vec3(1.0, 1.0, -2.0).normalized() * thickness
            assertEquals(Containment.INSIDE, shell.locate(outside + inward / 2.0, Tolerance.DEFAULT))
            assertEquals(Containment.BOUNDARY, shell.locate(outside + inward, Tolerance.DEFAULT))
            assertEquals(Containment.OUTSIDE, shell.locate(outside + inward * 1.5, Tolerance.DEFAULT))
        }
    }

    /** The front side and its corners' arcs picked, the sides beside them not: the front's chamfer runs to the walls, and the rounds on up beside it. */
    @Test
    fun aChamferOfOneSideAndItsCornersArcsKeepsItsSizeToTheWalls() {
        val front = level(boxed, 20.0).filter { it.midpoint.y < UPRIGHT }
        val made = Blends.chamfer(boxed, front, TOP, "top", corner = BlendCorner.EVEN).orThrow()
        checkedProperties(Blends.chamfer(boxed, front, TOP, "top").orThrow())
        val sharp = Blends.chamfer(block, level(block, 20.0).filter { it.midpoint.y < UPRIGHT }, TOP, "top").orThrow()
        val evenCorners = (4 - PI) * UPRIGHT * UPRIGHT * 20.0
        assertNear(checkedProperties(sharp).volume - evenCorners, checkedProperties(made).volume)
        assertEquals(2, made.faces.count { it.name.value.startsWith("upright[") && it.surface is BSplineSurface })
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
    fun aTopChamferKeepsItsSizeAlongTheRimOfAHalfHole() {
        val made = Blends.chamfer(bitten, level(bitten, 20.0), TOP, "top", corner = BlendCorner.EVEN).orThrow()
        assertOneRoundEach(made, corners = 2, flat = false)
    }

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
            val even = Blends.chamfer(rounded, level(rounded, 24.0), rim, "top", corner = BlendCorner.EVEN).orThrow()
            assertOneRoundEach(even, corners = 4)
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
        assertTorusCorners(Blends.fillet(rounded, level(rounded, 8.0), TOP, "top").orThrow(), 8.0, -Vec3.Z)
        val chamfered = Blends.chamfer(rounded, level(rounded, 8.0), TOP, "top").orThrow()
        assertConeCorners(chamfered, 8.0, -Vec3.Z)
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
        val between = body.faces.filter { face ->
            val torus = face.surface as? Torus
            face.name.value.startsWith("top[top[") || (torus != null && torus.major < 0.0)
        }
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

    /**
     * [body] is valid with nothing in it eased; each of its [corners] has one face of the upright's fillet between the
     * chamfers, smooth to both, meeting the upright's round along one whole arc.
     */
    private fun assertOneRoundEach(body: Body, corners: Int, flat: Boolean = true) {
        checkedProperties(body)
        assertEquals(emptyList(), body.faces.filter { (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled }.map { it.name })
        val between = body.faces.filter { it.name.value.startsWith("upright[top[") || it.name.value.contains("|top[") }
        assertEquals(corners, between.size, "corner faces of ${body.faces.map { it.name.value }}")
        between.forEach { face ->
            assertEquals(2, face.edges.count { edge -> runsOn(body, face, edge) }, "${face.name}'s smooth edges")
            val upright = body.faces.single { it !== face && it.surface is Cylinder && it.edges.any(face.edges::contains) }
            if (flat) assertEquals(4, upright.edges.size, "${upright.name}'s edges, one of them the corner's foot")
        }
    }

    @Test
    fun anEvenFilletCarriesEachArcAlongTheMeetingOfTheTwoSideFillets() {
        val rim = level(boxed, 20.0)
        listOf(UPRIGHT / 2, UPRIGHT, TOP).forEach { size ->
            val even = Blends.fillet(boxed, rim, size, "top", corner = BlendCorner.EVEN).orThrow()
            val made = Blends.filletMade(boxed, rim, size, "top", corner = BlendCorner.EVEN).orThrow()
            val sharp = 24_000.0 - 140 * size * size * (1 - PI / 4) + 4 * size * size * size * (5.0 / 3 - PI / 2)
            val expected = sharp - (4 - PI) * UPRIGHT * UPRIGHT * 20.0
            val inset = size * (1 - 1 / sqrt(2.0))
            val x = inset + UPRIGHT * (1 - 1 / sqrt(2.0))
            val middle = Vec3(x, x, 20.0 - inset)
            listOf(even, made).forEach { body ->
                assertNear(expected, checkedProperties(body).volume)
                assertEquals(Containment.BOUNDARY, body.locate(middle, Tolerance.DEFAULT))
                val arcs = level(body, 20.0).mapNotNull { it.curve as? Circle }
                assertEquals(4, arcs.size)
                arcs.forEach { assertNear(UPRIGHT, it.radius) }
            }
        }
    }

    private fun assertTorusCorners(body: Body, level: Double, toward: Vec3) {
        checkedProperties(body)
        assertEquals(emptyList(), body.faces.filter { (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled }.map { it.name })
        val corners = body.faces.filter { it.surface is Torus }
        assertEquals(4, corners.size)
        corners.forEach { face ->
            val torus = face.surface as Torus
            assertNear(UPRIGHT - TOP, torus.major)
            assertNear(TOP, torus.minor)
            val foot = face.edges.mapNotNull { it.curve as? Circle }.single { abs(it.radius - UPRIGHT) <= Tolerance.DEFAULT.linear }
            assertNear(level - toward.z * TOP, foot.frame.origin.z)
            val apex = foot.frame.origin + toward * sqrt(UPRIGHT * (2 * TOP - UPRIGHT))
            assertEquals(3, face.edges.size)
            assertEquals(3, face.edges.count { runsOn(body, face, it) }, "${face.name}'s smooth edges")
            val vertices = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            val tip = vertices.single { it.position.distanceTo(apex) <= Tolerance.DEFAULT.linear }
            val seam = body.edgesEnding(tip).single { it !in face.edges }
            assertEquals(2, body.facesOn(seam).count { it.surface is Cylinder })
            assertNear(level, (if (seam.startVertex === tip) seam.endVertex else seam.startVertex).position.z)
        }
    }

    private fun assertConeCorners(body: Body, level: Double, toward: Vec3) {
        checkedProperties(body)
        assertEquals(emptyList(), body.faces.filter { (it.surface as? Pipe)?.spine is EasedSpine || it.surface is Ruled }.map { it.name })
        val corners = body.faces.filter { it.surface is Cone }
        assertEquals(4, corners.size)
        corners.forEach { face ->
            val cone = face.surface as Cone
            val arc = face.edges.single { it.curve is Circle }.curve as Circle
            assertNear(UPRIGHT, arc.radius)
            assertNear(level - toward.z * TOP, arc.frame.origin.z)
            val apex = arc.frame.origin + toward * UPRIGHT
            assertNear(apex, cone.frame.origin - cone.frame.z * (cone.radius / cone.slope))
            assertEquals(3, face.edges.size)
            assertEquals(2, face.edges.count { runsOn(body, face, it) }, "${face.name}'s smooth edges")
            val tip = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().single { it.position.distanceTo(apex) < 1e-7 }
            val seam = body.edgesEnding(tip).single { it !in face.edges }
            assertTrue(seam.curve is Line)
            assertNear(level, (if (seam.startVertex === tip) seam.endVertex else seam.startVertex).position.z)
        }
    }

    private fun rounds(height: Double) = MatrixSweep.roundsTaken(PI / 4, UPRIGHT, height, TOP)

    private fun outward(face: Face, p: Vec3): Vec3 = face.surface.normal(face.surface.parameters(p)) * (if (face.forward) 1.0 else -1.0)

    private companion object {
        const val UPRIGHT = 1.0
        const val TOP = 3.0
        const val STEP = 1e-6
        const val RUNS_ON = 2e-4
    }
}
