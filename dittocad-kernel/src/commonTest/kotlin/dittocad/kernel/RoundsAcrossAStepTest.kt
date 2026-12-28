package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 5.0
private const val THIN = 3.55
private const val STEP = 20.0
private const val TOP = 50.0
private const val DEPTH = 30.0
private const val NEAR = 1e-9
private const val MESHED = 0.01
private const val REFERENCE_RADIUS = 4.0
private const val REFERENCE_VOLUME = 2389.7904506007785
private val REFERENCE_AREAS =
    listOf(39.59192141686537, 58.326087194445805, 73.09019809325989, 78.53981633974483, 377.36562740558435, 580.8364969445402)

/**
 * Fillets on both edges of a step, the convex one and the concave one, larger together than the step is wide: a thin
 * shaft standing on a wider one, 1.45 mm between them, both circles of the shoulder picked in one fillet. The rounds
 * run into each other across the shoulder, each touching its own wall and the other round, and leave nothing of the
 * shoulder: an S in section. The concave round rests on the shoulder where it has room there and on the shoulder's rim
 * where it has none, and the convex round touches it: the solid another modeller makes of the same pick, 2389.790450600
 * mm3 for rounds of 4 on a 5 shaft 20 long under a 3.55 one 20 long. Below half the step's width each is the ordinary
 * round of its edge.
 *
 * It was refused past the step's width, each round's cut running past the other edge, and between half the width and the
 * width it left the concave round hanging over a groove under the shoulder's plane. A convex round as large as the wide
 * shaft's own radius or larger was refused as a ball that does not fit inside the shaft: its centre lies on the axis or
 * across it, and only the stretch of it between the two walls is the round.
 */
class RoundsAcrossAStepTest {
    private val section = Profile.polygon(
        listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE, STEP), Vec2(THIN, STEP), Vec2(THIN, TOP), Vec2(0.0, TOP)),
    )
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
    private val shaft = Solids.revolve(section, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
    private val bar = Solids.extrude(section, frame, DEPTH, "bar").orThrow()

    private fun between(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b)).single()

    /** The rounds of the shaft's shoulder: the convex one's torus, then the concave one's. */
    private fun rounds(made: Body): Pair<Torus, Torus> {
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertEquals(6, made.faces.size, "two ends, two walls and two rounds: nothing of the shoulder")
        // A contact followed centre by centre is divided as finely as the centres' circle bends: 61,032 chords for a
        // round a tenth of a millimetre short of the shaft's radius.
        assertTrue(made.edges.all { it.curve is Circle }, "every edge a circle about the axis")
        val convex = made.facesCalled(FaceName("fillet[shaft.side1|shaft.side2]")).single().surface as Torus
        val concave = made.facesCalled(FaceName("fillet[shaft.side2|shaft.side3]")).single().surface as Torus
        return convex to concave
    }

    /** Each round touches its wall, they touch each other, and the circle they share lies in the shoulder's plane. */
    private fun assertAnS(made: Body, round: Double, fill: Double) {
        val (convex, concave) = rounds(made)
        assertEquals(round, convex.minor, NEAR, "the convex round's radius")
        assertEquals(fill, concave.minor, NEAR, "the concave round's radius")
        assertEquals(WIDE - round, convex.major, NEAR, "the convex round touches the wide wall")
        assertEquals(THIN + fill, concave.major, NEAR, "the concave round touches the thin wall")
        val (low, high) = convex.frame.origin.z to concave.frame.origin.z
        assertEquals(round + fill, hypot(concave.major - convex.major, high - low), NEAR, "the rounds touch each other")
        assertEquals(STEP + rise(fill), high, NEAR, "the concave round rests on the shoulder, or on its rim where it reaches past it")
    }

    /**
     * How far above the shoulder the centre of a concave round of [fill] lies: its radius where it rests on the shoulder,
     * and where the shoulder is narrower than that, as far as leaves it touching the shoulder's rim.
     */
    private fun rise(fill: Double): Double = (WIDE - THIN).let { width ->
        if (fill <=
            width
        ) {
            fill
        } else {
            sqrt(fill * fill - (fill - width) * (fill - width))
        }
    }

    /** `∫ (c + s √(r² - t²))² dt` up to [t]: a turned arc's volume over π, its circle [r] wide and centred [c] off the axis. */
    private fun turned(c: Double, s: Double, r: Double, t: Double): Double =
        (c * c + r * r) * t - t * t * t / 3 + c * s * (t * sqrt(r * r - t * t) + r * r * asin(t / r))

    /** The shaft's volume with an S of [round] and [fill] across its shoulder, each arc turned about the axis. */
    private fun volumeWith(round: Double, fill: Double): Double {
        val high = STEP + rise(fill)
        val apart = sqrt((round + fill) * (round + fill) - (THIN + fill - WIDE + round).let { it * it })
        val (below, above) = apart * round / (round + fill) to apart * fill / (round + fill)
        return PI * (
            WIDE * WIDE * (high - apart) + turned(WIDE - round, 1.0, round, below) +
                turned(THIN + fill, -1.0, fill, above) + THIN * THIN * (TOP - high)
            )
    }

    private fun meshVolume(body: Body): Double = Tessellator().mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
            (p dot (q cross w)) / 6
        }
    }

    @Test
    fun aRoundLargerThanTheShaftItRunsRoundIsMade() {
        val edges = listOf(between(shaft, "shaft.side1", "shaft.side2"), between(shaft, "shaft.side2", "shaft.side3"))
        val sizes = listOf(4.9 to 4.9, 5.0 to 5.0, 6.0 to 6.0, 8.0 to 8.0, 20.0 to 20.0, 8.0 to 2.0, 8.0 to 0.5, 2.0 to 8.0, 6.0 to 9.0)
        sizes.forEach { (round, fill) ->
            val made = Blends.filletEach(shaft, mapOf(edges[0] to round, edges[1] to fill), "fillet").orThrow()
            assertAnS(made, round, fill)
            val volume = volumeWith(round, fill)
            assertEquals(volume, made.properties.volume, NEAR * volume, "the turned S's volume, rounds of $round and $fill")
            assertTrue(abs(meshVolume(made) / volume - 1) < MESHED, "its mesh faces outward all over, rounds of $round and $fill")
        }
        listOf(5.0, 8.0).forEach { radius ->
            assertAnS(Blends.filletMade(shaft, edges, radius, "fillet").orThrow(), radius, radius)
            assertAnS(Blends.fillet(shaft, edges, radius, "fillet").orThrow(), radius, radius)
        }
    }

    @Test
    fun roundsOfFourAreTheSolidAnotherModellerMakes() {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE, STEP), Vec2(THIN, STEP), Vec2(THIN, 2 * STEP), Vec2(0.0, 2 * STEP)),
        )
        val short = Solids.revolve(outline, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
        val edges = listOf(between(short, "shaft.side1", "shaft.side2"), between(short, "shaft.side2", "shaft.side3"))
        val made = Blends.filletMade(short, edges, REFERENCE_RADIUS, "fillet").orThrow()
        assertEquals(REFERENCE_VOLUME, made.properties.volume, NEAR, "the volume")
        val areas = made.faces.map { abs(it.measure.area) }.sorted()
        REFERENCE_AREAS.zip(areas).forEach { (theirs, ours) -> assertEquals(theirs, ours, NEAR * theirs, "each face's area") }
    }

    @Test
    fun roundsLargerThanTheStepRunIntoEachOther() {
        listOf(0.75, 1.0, 1.45, 2.0, 3.0).forEach { radius ->
            val edges = listOf(between(shaft, "shaft.side1", "shaft.side2"), between(shaft, "shaft.side2", "shaft.side3"))
            assertAnS(Blends.filletMade(shaft, edges, radius, "fillet").orThrow(), radius, radius)
            assertAnS(Blends.fillet(shaft, edges, radius, "fillet").orThrow(), radius, radius)
        }
    }

    /**
     * Where the shoulder slopes, or a wall tapers, the leant face runs between rims that are not square. Cut back along
     * such a rim it came out as two splines, and rounds of 3 and 1, or any on a shoulder cut under, were not made.
     */
    @Test
    fun roundsRunIntoEachOtherAcrossASlopingShoulderAndBetweenTaperingWalls() {
        val turned = mapOf(
            "a shoulder sloping up" to listOf(Vec2(WIDE, STEP), Vec2(THIN, STEP + 1.0), Vec2(THIN, TOP)),
            "a shoulder cut under" to listOf(Vec2(WIDE, STEP), Vec2(THIN, STEP - 0.5), Vec2(THIN, TOP)),
            "a thin wall tapering" to listOf(Vec2(WIDE, STEP), Vec2(THIN, STEP), Vec2(THIN - 1.0, TOP)),
            "a wide wall tapering" to listOf(Vec2(WIDE, STEP), Vec2(THIN, STEP), Vec2(THIN, TOP)),
        )
        turned.forEach { (what, upper) ->
            val foot = if (what == "a wide wall tapering") WIDE + 2.0 else WIDE
            val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(foot, 0.0)) + upper + Vec2(0.0, TOP))
            val solid = Solids.revolve(outline, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
            val edges = listOf(between(solid, "shaft.side1", "shaft.side2"), between(solid, "shaft.side2", "shaft.side3"))
            listOf(2.0 to 2.0, 8.0 to 8.0, 3.0 to 1.0, 1.0 to 3.0).forEach { (round, fill) ->
                val made = Blends.filletEach(solid, mapOf(edges[0] to round, edges[1] to fill), "fillet").orThrow()
                val (convex, concave) = rounds(made)
                assertEquals(round, convex.minor, NEAR, "$what: the convex round's radius")
                assertEquals(fill, concave.minor, NEAR, "$what: the concave round's radius")
                made.edges.filter { made.facesOn(it).size == 2 && made.facesOn(it).any { face -> face.surface is Torus } }.forEach { edge ->
                    val (one, other) = made.facesOn(edge).map { it.normalAt(edge.midpoint) }
                    assertEquals(0.0, (one - other).length, NEAR, "$what, rounds of $round and $fill: smooth across every edge of a round")
                }
            }
        }
    }

    @Test
    fun roundsOfDifferentRadiiRunIntoEachOther() {
        listOf(3.0 to 1.0, 1.0 to 3.0, 0.5 to 1.2).forEach { (round, fill) ->
            val radii = mapOf(between(shaft, "shaft.side1", "shaft.side2") to round, between(shaft, "shaft.side2", "shaft.side3") to fill)
            assertEquals(1, Blends.passingAcross(shaft, radii).size, "the rounds pass each other on the shoulder")
            assertAnS(Blends.filletEach(shaft, radii, "fillet").orThrow(), round, fill)
        }
    }

    @Test
    fun anEarlierOutsideRoundKeepsItsCentre() {
        val outer = between(shaft, "shaft.side1", "shaft.side2")
        val inner = between(shaft, "shaft.side2", "shaft.side3")
        listOf(1.0 to 1.0, 2.0 to 2.0, 3.0 to 1.0, 1.0 to 3.0).forEach { (round, fill) ->
            val radii = mapOf(inner to fill, outer to round)
            val made = Blends.filletEach(shaft, radii, "fillet", outsideFirst = setOf(outer)).orThrow()
            val (convex, concave) = rounds(made)
            assertEquals(round, convex.minor, NEAR)
            assertEquals(WIDE - round, convex.major, NEAR)
            assertEquals(STEP - rise(round), convex.frame.origin.z, NEAR)
            assertEquals(fill, concave.minor, NEAR)
            assertEquals(THIN + fill, concave.major, NEAR)
            val distance = hypot(concave.major - convex.major, concave.frame.origin.z - convex.frame.origin.z)
            assertEquals(round + fill, distance, NEAR)
            assertAnS(Blends.filletEach(shaft, radii, "fillet").orThrow(), round, fill)
        }
    }

    @Test
    fun neitherShelfRoundReadsDistantSolids() {
        fun work(count: Int): List<Long> {
            val away = (1..count).flatMap { index ->
                box(WIDE, WIDE, WIDE, Vec3(index * TOP, 0.0, 0.0), "away$index").faces
            }
            val body = Body(shaft.faces + away)
            val outer = between(body, "shaft.side1", "shaft.side2")
            val inner = between(body, "shaft.side2", "shaft.side3")
            val radii = mapOf(outer to 2.0, inner to 1.0)
            fun both() {
                Blends.filletMade(body, listOf(outer), 2.0, "outer").orThrow()
                Blends.filletEach(body, radii, "fillet", outsideFirst = setOf(outer)).orThrow()
            }
            both()
            val reads = FaceReads.faces
            val checks = CheckWork.faces
            both()
            return listOf(FaceReads.faces - reads, CheckWork.faces - checks)
        }
        assertEquals(work(10), work(1_000))
    }

    @Test
    fun roundsWithRoomOnTheShoulderAreEachItsOwn() {
        val edges = listOf(between(shaft, "shaft.side1", "shaft.side2"), between(shaft, "shaft.side2", "shaft.side3"))
        assertEquals(emptyList(), Blends.passingAcross(shaft, edges.associateWith { 0.7 }), "side by side on the shoulder")
        val made = Blends.filletMade(shaft, edges, 0.7, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        assertTrue(made.facesCalled(FaceName("shaft.side2")).single().surface is Plane, "the shoulder between the rounds")
    }

    @Test
    fun roundsAcrossAStraightStepRunIntoEachOther() {
        listOf(1.0, 2.0, 3.0).forEach { radius ->
            val edges = listOf(between(bar, "bar.side1", "bar.side2"), between(bar, "bar.side2", "bar.side3"))
            val made = Blends.filletMade(bar, edges, radius, "fillet").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
            assertEquals(emptyList(), made.facesCalled(FaceName("bar.side2")), "nothing of the step's face")
            val convex = made.facesCalled(FaceName("fillet[bar.side1|bar.side2]")).single().surface as Cylinder
            val concave = made.facesCalled(FaceName("fillet[bar.side2|bar.side3]")).single().surface as Cylinder
            val apart = (concave.frame.origin - convex.frame.origin).let { it - convex.frame.z * (it dot convex.frame.z) }
            assertEquals(radius, convex.radius, NEAR, "the convex round's radius")
            assertEquals(radius, concave.radius, NEAR, "the concave round's radius")
            assertEquals(2 * radius, apart.length, NEAR, "the rounds touch each other")
            assertEquals(STEP + rise(radius), concave.frame.origin.z, NEAR, "the concave round rests on the step, or on its rim")
        }
    }
}
