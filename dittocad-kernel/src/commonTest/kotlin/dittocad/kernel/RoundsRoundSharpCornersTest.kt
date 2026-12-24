package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Rounds on both edges of a step round sharp corners, where its width or the radii differ from side to side. */
class RoundsRoundSharpCornersTest {
    /** A 30 x 20 x 10 block with a sharp-cornered boss 10 high of [size], its corner at [at]. */
    private fun stepped(at: Pair<Double, Double>, size: Pair<Double, Double>): Body {
        val base = Solids.box(Vec3(30.0, 20.0, 10.0), "base", Frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
        val on = Frame(Vec3(at.first, at.second, 10.0), Vec3.X, Vec3.Y)
        return Booleans.union(base, Solids.box(Vec3(size.first, size.second, 10.0), "boss", on).orThrow()).orThrow()
    }

    /** [body] with its step's convex edges rounded by [long] along x and [short] along y, and its concave ones by [inner]. */
    private fun rounded(body: Body, long: Double, short: Double, inner: Double, flush: Set<String> = emptySet()): Body {
        val beside = { edge: Edge -> body.facesOn(edge).map { it.name.value } }
        val radii = body.edges.filter { "base.top" in beside(it) && beside(it).none(flush::contains) }.associateWith { edge ->
            val way = edge.endVertex.position - edge.startVertex.position
            if (beside(edge).any { it.startsWith("boss") }) {
                inner
            } else if (abs(way.x) > abs(way.y)) {
                long
            } else {
                short
            }
        }
        return Blends.filletEach(body, radii, "fillet").orThrow()
    }

    private fun assertSound(body: Body) {
        assertEquals(emptyList(), BodyCheck.findings(body))
        val meshed = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { at ->
                val (a, b, c) = (0..2).map { face.positions[face.triangles[at + it]] }
                (a dot (b cross c)) / 6
            }
        }
        assertEquals(body.properties.volume, meshed, body.properties.volume * 1e-4)
    }

    /** How far out from the wall a side is at each height above the step's face, [width] wide: rounds of [round] and [inner] in touch. */
    private class Section(val width: Double, val round: Double, val inner: Double) {
        val centre: Double = -round + sqrt((round + inner) * (round + inner) - (inner - width + round) * (inner - width + round))
        val touch: Double = centre - (centre + round) * inner / (round + inner)

        fun at(height: Double): Double = when {
            height >= centre -> 0.0
            height >= touch -> inner - sqrt(inner * inner - (height - centre) * (height - centre))
            height >= -round -> width - round + sqrt(round * round - (height + round) * (height + round))
            else -> width
        }
    }

    @Test
    fun roundsOfDifferentRadiiMeetWhereTheirSidesCutEachOther() {
        val made = rounded(stepped(2.0 to 2.0, 26.0 to 16.0), long = 1.0, short = 1.3, inner = 1.5)
        assertSound(made)
        // Eight rounds and the ten flat faces beside them, nothing made up at the corners.
        assertEquals(18, made.faces.size)
        assertEquals(8, made.faces.count { it.surface is Cylinder })
        // Each level of it is a rectangle.
        val (long, short) = Section(2.0, 1.0, 1.5) to Section(2.0, 1.3, 1.5)
        val levels = listOf(-10.0, -1.3, -1.0, short.touch, long.touch, short.centre, long.centre, 10.0)
        val count = 20_000
        val volume = levels.zipWithNext().sumOf { (low, high) ->
            (0 until count).sumOf { i ->
                val u = (i + 0.5) / count
                val height = low + (high - low) * u * u * (3 - 2 * u)
                (26 + 2 * short.at(height)) * (16 + 2 * long.at(height)) * (high - low) * 6 * u * (1 - u) / count
            }
        }
        assertEquals(volume, made.properties.volume, 1e-4)
    }

    @Test
    fun roundsRunIntoEachOtherRoundABossSetInUnevenly() {
        val body = stepped(1.0 to 1.5, 27.0 to 17.7)
        listOf(1.0 to 0.6, 2.0 to 2.0, 4.0 to 0.75).forEach { (outer, inner) ->
            val made = rounded(body, outer, outer, inner)
            assertSound(made)
            assertEquals(8, made.faces.count { it.surface is Cylinder }, "rounds of $outer and $inner")
        }
    }

    @Test
    fun aSideWithRoomKeepsItsPartOfTheStep() {
        val body = stepped(1.0 to 1.5, 27.0 to 17.7)
        // Rounds that only touch on the narrowest side, and leave the step's face on the others: of one radius and of two.
        listOf(Triple(0.5, 0.5, 0.5), Triple(0.3, 0.6, 0.4)).forEach { (long, short, inner) ->
            val made = rounded(body, long, short, inner)
            assertSound(made)
            assertEquals(1, made.faces.count { it.name.value.startsWith("base.top") })
        }
        // Two sides of the four, apart from each other.
        val apart = rounded(stepped(2.0 to 2.0, 26.0 to 16.0), long = 1.0, short = 1.3, inner = 0.8)
        assertSound(apart)
        assertEquals(2, apart.faces.count { it.name.value.startsWith("base.top") })
    }

    @Test
    fun roundsRunRoundTheCornerOfAStepThatEndsAtTheSides() {
        val body = stepped(3.0 to 1.5, 27.0 to 18.5)
        val flush = setOf("base.side1", "base.side2")
        listOf(Triple(1.0, 1.0, 1.0), Triple(3.0, 3.0, 3.0), Triple(1.0, 2.0, 1.5)).forEach { (long, short, inner) ->
            val made = rounded(body, long, short, inner, flush)
            assertSound(made)
            assertTrue(made.faces.count { it.surface is Cylinder } == 4)
        }
    }

    @Test
    fun theEndsOfAStepAreRoundedAlongItsRoundsWhenPickedWithThem() {
        val straight = stepped(0.0 to 3.0, 30.0 to 17.0)
        val even = stepped(1.5 to 1.5, 28.5 to 18.5)
        val uneven = stepped(3.0 to 1.5, 27.0 to 18.5)
        listOf(
            straight to setOf("base.side1", "base.side3"),
            even to setOf("base.side1", "base.side2"),
            uneven to setOf("base.side1", "base.side2"),
        )
            .forEach { (body, flush) ->
                val beside = { on: Body, edge: Edge -> on.facesOn(edge).map { it.name.value } }
                val (ends, along) = body.edges.filter { "base.top" in beside(body, it) }.partition { beside(body, it).any(flush::contains) }
                val step = Blends.fillet(body, along, 2.0, "fillet").orThrow()
                val profile = step.edges.filter { edge ->
                    beside(step, edge).let { on ->
                        on.any(flush::contains) &&
                            on.any { it.startsWith("fillet") }
                    }
                }
                val inOrder = Blends.fillet(step, profile, 0.5, "end").orThrow()
                val together = Blends.filletEach(body, along.associateWith { 2.0 } + ends.associateWith { 0.5 }, "fillet").orThrow()
                assertSound(together)
                assertEquals(inOrder.faces.size, together.faces.size)
                assertEquals(inOrder.properties.volume, together.properties.volume, 1e-6)
            }
    }
}
