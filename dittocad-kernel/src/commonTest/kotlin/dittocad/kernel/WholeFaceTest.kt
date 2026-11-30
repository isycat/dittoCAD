package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.area
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.isWhole
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A sphere is one face. A ball is one whole face of its sphere with no edge, a ring one whole face of its torus, and
 * neither shows a seam: a seam is the surface's parameters' alone. Cut, a ball keeps one face of its sphere for each
 * region the cut leaves of it, however its pieces were cut, and a dome holds its pole.
 */
class WholeFaceTest {
    private val radius = 5.0
    private val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    private fun turned(profile: Profile, angle: Double = TWO_PI, name: String = "ball"): Body =
        Solids.revolve(profile, Frame.WORLD, upright, angle, name).orThrow()

    private val half = Profile(
        ProfileLoop.Path(
            Vec2(0.0, -radius),
            listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -radius))),
        ),
    )

    private val ball = turned(half)

    private val volume = 4.0 / 3 * PI * radius * radius * radius

    private fun spheres(body: Body) = body.faces.filter { it.surface is Sphere }

    private fun meshArea(body: Body): Double = Tessellator(chordTolerance = 0.001).mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (a, b, c) = (0..2).map { face.positions[face.triangles[t + it]] }
            ((b - a) cross (c - a)).length / 2
        }
    }

    @Test
    fun aBallIsOneWholeFaceWithNoEdge() {
        assertSolid(ball, volume, 4 * PI * radius * radius, faces = 1)
        val face = ball.faces.single()
        assertTrue(face.isWhole && face.surface is Sphere && ball.edges.isEmpty() && ball.vertices.isEmpty(), "one face, no seam")
        assertTrue(abs(meshArea(ball) - 4 * PI * radius * radius) <= 4 * PI * radius * radius * 1e-3, "its mesh covers it")
    }

    @Test
    fun aRingIsOneWholeFaceWithNoEdge() {
        val ring = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), name = "ring")
        assertSolid(ring, 2 * PI * 10.0 * PI * 9.0, 4 * PI * PI * 10.0 * 3.0, faces = 1)
        assertTrue(ring.faces.single().let { it.isWhole && it.surface is Torus } && ring.edges.isEmpty(), "one face, no seam")
        val tube = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0), listOf(ProfileLoop.Round(Vec2(10.0, 0.0), 2.0))), name = "tube")
        assertSolid(tube, 2 * PI * 10.0 * PI * 5.0, 4 * PI * PI * 10.0 * 5.0, faces = 2, shells = 2)
        assertTrue(tube.faces.all { it.isWhole }, "a hollow ring: its outside and its inside, each one whole face")
    }

    @Test
    fun aDomeAndAHalfBallEachHaveOneFaceOfTheirSphere() {
        val quarter = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(radius, 0.0)),
                    Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val dome = turned(quarter, name = "dome")
        assertSolid(dome, volume / 2, 3 * PI * radius * radius, faces = 2)
        assertEquals(1, spheres(dome).size, "the dome holds its pole")
        val halfBall = turned(half, PI, "half")
        assertSolid(halfBall, volume / 2, 2 * PI * radius * radius + PI * radius * radius, faces = 3)
        assertEquals(1, spheres(halfBall).size, "the half ball's round side")
    }

    @Test
    fun aCutBallKeepsOneFaceOfItsSphereForEachRegionLeft() {
        val cuts = listOf(
            box(10.0, 4.0, 4.0, Vec3(1.0, -2.0, -2.0)) to 1,
            box(4.0, 10.0, 4.0, Vec3(-2.0, -11.0, -2.0)) to 1,
            box(4.0, 20.0, 4.0, Vec3(-2.0, -10.0, -2.0)) to 1,
            box(20.0, 20.0, 20.0, Vec3(0.0, -10.0, -10.0)) to 1,
            box(2.0, 20.0, 20.0, Vec3(-1.0, -10.0, -10.0)) to 2,
        )
        cuts.forEach { (tool, regions) ->
            val cut = Booleans.subtract(ball, tool).orThrow()
            checkedProperties(cut)
            assertEquals(regions, spheres(cut).size, "${tool.bounds}: ${spheres(cut).map { it.name }}")
            val added = Booleans.union(ball, tool).orThrow()
            checkedProperties(added)
            assertEquals(regions, spheres(added).size, "${tool.bounds} added: ${spheres(added).map { it.name }}")
        }
    }

    @Test
    fun aCutRingKeepsOneFaceOfItsTorusForEachRegionLeft() {
        val ring = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), name = "ring")
        val cuts = listOf(
            box(2.0, 2.0, 2.0, Vec3(9.0, 2.0, -1.0)) to 1,
            box(2.0, 2.0, 2.0, Vec3(12.0, -1.0, -1.0)) to 1,
            box(2.0, 2.0, 2.0, Vec3(6.0, -1.0, -1.0)) to 1,
            box(10.0, 10.0, 2.0, Vec3(5.0, -5.0, -1.0)) to 1,
            box(30.0, 10.0, 2.0, Vec3(-15.0, -5.0, -1.0)) to 2,
        )
        cuts.forEach { (tool, regions) ->
            listOf(Booleans.subtract(ring, tool).orThrow(), Booleans.union(ring, tool).orThrow()).forEach { cut ->
                checkedProperties(cut)
                val tori = cut.faces.filter { it.surface is Torus }
                assertEquals(regions, tori.size, "${tool.bounds}: ${tori.map { it.name }}")
                assertTrue(abs(meshArea(Body(tori)) - tori.sumOf { it.area() }) < 1e-2 * tori.sumOf { it.area() }, "its mesh covers it")
            }
        }
    }

    @Test
    fun aRingTurnedPartWayIsOneFaceOfItsTorus() {
        val bent = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), PI, "bent")
        assertSolid(bent, PI * 10.0 * PI * 9.0, 2 * PI * PI * 10.0 * 3.0 + 2 * PI * 9.0, faces = 3)
        assertEquals(1, bent.faces.count { it.surface is Torus }, "one face round the tube")
    }

    /** The same half-turn ring cut by planes leaning 15, 30, 45 and 60 degrees from each of the axis planes, off the tube's middle too (KX-01). */
    @Test
    fun aRingTurnedPartWayIsCutByLeaningPlanesIntoSoundPieces() {
        val bent = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), PI, "bent")
        val whole = PI * 10.0 * PI * 9.0
        listOf(15.0, 30.0, 45.0, 60.0).forEach { degrees ->
            val lean = degrees * PI / 180.0
            listOf(0.0, 1.5).forEach { shift ->
                listOf(Vec3.X to Vec3.Y, Vec3.Y to Vec3.X).forEach { (about, base) ->
                    // A slab 30 by 30 by 2, turned by [lean] about [about], its middle a [shift] off the origin.
                    val turnedX = base * kotlin.math.cos(lean) + (about cross base) * kotlin.math.sin(lean)
                    val turnedY = about
                    val z = turnedX cross turnedY
                    val tool = Solids.box(
                        Vec3(30.0, 30.0, 2.0),
                        "slab",
                        Frame(z * (shift - 1.0) - turnedX * 15.0 - turnedY * 15.0, turnedX, turnedY),
                    ).orThrow()
                    val cut = Booleans.subtract(bent, tool).orThrow()
                    val kept = Booleans.intersect(bent, tool).orThrow()
                    assertTrue(
                        abs(checkedProperties(cut).volume + checkedProperties(kept).volume - whole) < 1e-6 * whole,
                        "$degrees degrees about $about, $shift off: the pieces make the bend",
                    )
                }
            }
        }
    }

    @Test
    fun aRingTurnedPartWayIsCutAcrossAndAlongIntoSoundPieces() {
        val bent = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), PI, "bent")
        val whole = PI * 10.0 * PI * 9.0
        // Across its middle, through its axis; across near one end; along it, through the middle of its tube.
        listOf(
            box(30.0, 30.0, 2.0, Vec3(-15.0, -15.0, -1.0)),
            box(2.0, 30.0, 30.0, Vec3(-1.0, -15.0, -15.0)),
            box(30.0, 2.0, 30.0, Vec3(-15.0, -1.0, -15.0)),
        ).forEach { tool ->
            val cut = Booleans.subtract(bent, tool).orThrow()
            val kept = Booleans.intersect(bent, tool).orThrow()
            assertTrue(
                abs(checkedProperties(cut).volume + checkedProperties(kept).volume - whole) < 1e-6 * whole,
                "${tool.bounds}: the pieces make the bend",
            )
        }
    }

    @Test
    fun aBallABooleanDoesNotCutStaysOneWholeFace() {
        val apart = Booleans.union(ball, box(2.0, 2.0, 2.0, Vec3(4.0, 4.0, 4.0))).orThrow()
        assertSolid(apart, volume + 8.0, 4 * PI * radius * radius + 24.0, faces = 7, shells = 2)
        assertTrue(spheres(apart).single().isWhole, "the ball is whole still")
    }

    @Test
    fun aBallsFaceAnswersToTheNamesOfThePiecesItWasMadeIn() {
        val face = ball.faces.single()
        listOf("ball.side0", "ball.side0~1", "ball.side0~2", "ball.side0~3").forEach { name ->
            assertNotNull(ball.faceNamed(FaceName(name)), name)
        }
        val ring = turned(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), name = "ring")
        assertEquals(ring.faces.single(), ring.faceNamed(FaceName("ring.side1")), "a ring's second half")
        assertEquals(FaceName("ball.side0"), face.name)
    }
}
