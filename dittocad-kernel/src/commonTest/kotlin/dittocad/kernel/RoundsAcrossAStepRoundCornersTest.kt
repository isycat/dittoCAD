package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val BROAD = 20.0
private const val HIGH = 10.0
private const val INSET = 1.45
private const val CORNER = 4.0
private const val NEAR = 1e-9
private const val SMOOTH = 1e-6
private const val MESHED = 0.01

/**
 * Fillets on both edges of a step that runs on round corners: a boss standing on a base, set in 1.45 mm all round, with
 * every edge of the shoulder between them picked in one fillet larger than half that. The shoulder is one face between
 * a chain of convex edges and a chain of concave ones; the rounds run into each other across each piece of it as across
 * a step of one edge either side, and leave nothing of it.
 *
 * The same where the shoulder turns a corner and ends at the body's sides.
 *
 * It was refused as soon as the rounds passed each other, as a face left bounding no area or as fillets over the tops
 * of walls that do not meet at one corner.
 */
class RoundsAcrossAStepRoundCornersTest {
    private fun upright(body: Body) = body.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }

    private fun slab(name: String, inset: Double, from: Double) =
        box(LONG - 2 * inset, BROAD - 2 * inset, HIGH, Vec3(inset, inset, from), name)

    private val sharp = Booleans.union(slab("base", 0.0, 0.0), slab("boss", INSET, HIGH)).orThrow()
    private val rounded = Booleans.union(
        slab("base", 0.0, 0.0).let { Blends.fillet(it, upright(it), CORNER, "outside").orThrow() },
        slab("boss", INSET, HIGH).let { Blends.fillet(it, upright(it), CORNER - INSET, "inside").orThrow() },
    ).orThrow()

    /** The edges of [body] that lie at [height]: both chains of its shoulder. */
    private fun shoulder(body: Body, height: Double = HIGH): List<Edge> = body.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all {
            abs(it.z - height) <
                NEAR
        }
    }

    private fun rounds(made: Body) = made.faces.filter { it.name.value.startsWith("fillet") }

    private fun assertSound(made: Body, faces: Int) {
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertEquals(faces, made.faces.size, "the walls, the ends and the rounds: nothing of the shoulder")
        assertEquals(made.properties.volume, meshVolume(made), made.properties.volume * MESHED, "the mesh holds the solid's volume")
    }

    private fun meshVolume(body: Body): Double = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    /** How many edges of a round of [made] its two faces do not meet smoothly along. */
    private fun creases(made: Body): Int = made.edges.count { edge ->
        val faces = made.facesOn(edge)
        faces.any { it in rounds(made) } && (faces[0].normalAt(edge.midpoint) - faces[1].normalAt(edge.midpoint)).length > SMOOTH
    }

    @Test
    fun roundsRunIntoEachOtherAllRoundABossWithRoundedCorners() {
        // The last is larger than the base's corners turn: its ball's centre lies across each corner's axis.
        for (radius in listOf(1.0, 2.0, 3.0, CORNER + 2.0)) {
            val made = Blends.filletMade(rounded, shoulder(rounded), radius, "fillet").orThrow()
            // Eight walls of each of base and boss, two ends, and a round along each of sixteen edges.
            assertSound(made, faces = 34)
            assertEquals(0, creases(made), "smooth all round at $radius")
            assertEquals(
                8,
                rounds(made).count {
                    (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < NEAR } == true
                },
                "straight rounds",
            )
            assertEquals(
                8,
                rounds(made).count {
                    (it.surface as? Torus)?.minor?.let { r -> abs(r - radius) < NEAR } == true
                },
                "corner rounds",
            )
            assertEquals(turned(radius) + straight(radius), made.properties.volume - rounded.properties.volume, SMOOTH, "volume at $radius")
        }
    }

    @Test
    fun roundsRunIntoEachOtherAllRoundABossWithSharpCorners() {
        for (radius in listOf(1.0, 2.0, 3.0)) {
            val made = Blends.filletMade(sharp, shoulder(sharp), radius, "fillet").orThrow()
            // Four walls of each of base and boss, two ends, and a round along each of eight edges.
            assertSound(made, faces = 18)
            assertEquals(8, creases(made), "the rounds meet at a crease up each corner, as the walls do")
            assertEquals(
                8,
                rounds(made).count {
                    (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < NEAR } == true
                },
                "straight rounds",
            )
        }
    }

    @Test
    fun roundsRunIntoEachOtherRoundACornerBetweenTwoWalls() {
        // The boss stands flush with two of the base's sides: the shoulder turns one corner and ends at those sides.
        val flush = Booleans.union(slab("base", 0.0, 0.0), box(LONG - INSET, BROAD - INSET, HIGH, Vec3(0.0, 0.0, HIGH), "boss")).orThrow()
        val chains = shoulder(flush).filter { it.midpoint.x > NEAR && it.midpoint.y > NEAR }
        assertEquals(4, chains.size, "two convex edges and two concave ones")
        for (radius in listOf(1.0, 3.0, CORNER + 2.0)) {
            val made = Blends.filletMade(flush, chains, radius, "fillet").orThrow()
            // Six walls, two ends, and a round along each of four edges.
            assertSound(made, faces = 12)
            assertEquals(
                4,
                rounds(made).count {
                    (it.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < NEAR } == true
                },
                "straight rounds",
            )
        }
    }

    @Test
    fun roundsThatLieSideBySideAreTheOrdinaryOnes() {
        val made = Blends.filletMade(rounded, shoulder(rounded), INSET / 2 - SMOOTH, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertEquals(35, made.faces.size, "the shoulder is left between the rounds")
    }

    private val section = { wide: Double ->
        Profile.polygon(
            listOf(
                Vec2(0.0, 0.0),
                Vec2(wide, 0.0),
                Vec2(wide, HIGH),
                Vec2(wide - INSET, HIGH),
                Vec2(wide - INSET, 2 * HIGH),
                Vec2(
                    0.0,
                    2 * HIGH,
                ),
            ),
        )
    }
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)

    /** What rounds of [radius] take from the four corners together: a shaft of the corners' radii with the same shoulder. */
    private fun turned(radius: Double): Double {
        val shaft = Solids.revolve(section(CORNER), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
        val made = Blends.filletMade(shaft, shoulder(shaft), radius, "fillet").orThrow()
        return made.properties.volume - shaft.properties.volume
    }

    /** What rounds of [radius] take along the straight sides together: a straight step as long as they are. */
    private fun straight(radius: Double): Double {
        val length = 2 * (LONG - 2 * CORNER) + 2 * (BROAD - 2 * CORNER)
        val bar = Solids.extrude(section(BROAD), frame, length, "bar").orThrow()
        val along = shoulder(bar).filter { abs(it.startVertex.position.x - it.endVertex.position.x) < NEAR }
        assertTrue(along.size == 2, "the step's two edges")
        val made = Blends.filletMade(bar, along, radius, "fillet").orThrow()
        return made.properties.volume - bar.properties.volume
    }
}
