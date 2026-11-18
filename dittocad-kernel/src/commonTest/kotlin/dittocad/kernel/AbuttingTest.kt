package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.construct.reversed
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Solids that share no volume and meet along whole walls are put together with no Boolean ([Booleans.abutted]), as the
 * body the unions of one after another make: the same faces under the same names, round as many edges and corners.
 */
class AbuttingTest {
    private fun solids(profiles: List<Profile>): List<Body> = profiles.mapIndexed { index, profile ->
        done(Solids.extrude(profile, Frame.WORLD, 5.0, "F1.r$index"))
    }

    private fun done(outcome: Outcome<Body>): Body = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> error(outcome.failure.toString())
    }

    private fun told(body: Body) = listOf(
        body.faces.map { face -> face.name.value to face.origins.map { it.value }.filterNot { '~' in it }.sorted() }.sortedBy { it.first },
        body.faces.map { face -> face.name.value to face.loops.map { it.coedges.size }.sorted() }.sortedBy { it.first },
        body.edges.size,
        body.vertices.size,
        BodyCheck.findings(body),
    )

    private fun assertAsUnited(profiles: List<Profile>) = assertSolidsAsUnited(solids(profiles))

    private fun assertSolidsAsUnited(solids: List<Body>) {
        val united = solids.reduce { sum, next -> done(Booleans.union(sum, next)) }
        val runs = Booleans.runs
        val abutted = assertNotNull(Booleans.abutted(solids))
        assertEquals(runs, Booleans.runs)
        assertEquals(told(united), told(abutted))
    }

    private fun square(x: Double, y: Double, size: Double = 10.0) = Profile.rectangle(size, size, Vec2(x, y))

    @Test
    fun aGridOfNine() = assertAsUnited((0 until 3).flatMap { i -> (0 until 3).map { j -> square(i * 10.0, j * 10.0) } })

    @Test
    fun twoSideBySide() = assertAsUnited(listOf(square(0.0, 0.0), square(10.0, 0.0)))

    @Test
    fun twoCornerToCorner() = assertAsUnited(listOf(square(0.0, 0.0), square(10.0, 10.0)))

    @Test
    fun anIslandInItsHole() = assertAsUnited(
        listOf(Profile(square(0.0, 0.0, 30.0).outer, listOf(square(10.0, 10.0).outer)), square(10.0, 10.0)),
    )

    @Test
    fun aRoundIslandInItsHole() = assertAsUnited(
        listOf(
            Profile(square(0.0, 0.0, 30.0).outer, listOf(ProfileLoop.Round(Vec2(15.0, 15.0), 5.0))),
            Profile.circle(5.0, Vec2(15.0, 15.0)),
        ),
    )

    private fun cells(vararg at: Pair<Int, Int>) = at.map { (i, j) -> square(i * 10.0, j * 10.0) }

    @Test
    fun aGridOfThirtySix() = assertAsUnited((0 until 6).flatMap { i -> (0 until 6).map { j -> square(i * 10.0, j * 10.0) } })

    @Test
    fun threeRoundACorner() = assertAsUnited(cells(0 to 0, 1 to 1, 0 to 1))

    @Test
    fun nineThatMeetCornerToCornerAndRoundAbout() = assertAsUnited(
        cells(
            1 to 1, 2 to 2, 1 to 0, 2 to 0, 3 to 0, 3 to 1, 3 to 2, 3 to 3,
            2 to 3,
        ),
    )

    @Test
    fun eightRoundAHole() = assertAsUnited(cells(0 to 0, 1 to 0, 2 to 0, 2 to 1, 2 to 2, 1 to 2, 0 to 2, 0 to 1))

    @Test
    fun twoApartThenOneBetween() = assertAsUnited(cells(0 to 0, 2 to 0, 1 to 0))

    private val notched = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 10.0), Vec2(0.0, 10.0)))

    @Test
    fun aCornerAlongAWallTouchedAtItsEnd() = assertAsUnited(listOf(notched, square(10.0, 0.0)))

    @Test
    fun aCornerAlongAWallNotTouched() = assertAsUnited(listOf(notched, square(0.0, 10.0)))

    @Test
    fun aCornerAlongAWallMetAtAPointIsLeftToAUnion() =
        assertNull(Booleans.abutted(solids(listOf(notched, Profile.polygon(listOf(Vec2(5.0, 0.0), Vec2(2.0, -5.0), Vec2(8.0, -5.0)))))))

    private fun slice(from: Double, to: Double) = Profile.polygon(
        listOf(Vec2(0.0, 0.0), Vec2(10 * cos(from), 10 * sin(from)), Vec2(10 * cos(to), 10 * sin(to))),
    )

    @Test
    fun fourWedgesThatMeetAtAPoint() = assertAsUnited((0 until 4).map { slice(it * 1.5, it * 1.5 + 1.0) })

    @Test
    fun sixWedgesAllRound() = assertAsUnited((0 until 6).map { slice(it * 1.0, if (it == 5) 0.0 else it * 1.0 + 1.0) })

    private fun sector(from: Vec2, to: Vec2) = Profile(
        ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(Segment.LineTo(from), Segment.ArcTo(to, Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, 0.0))),
        ),
    )

    @Test
    fun fourQuartersOfADisc() {
        val ends = listOf(Vec2(5.0, 0.0), Vec2(0.0, 5.0), Vec2(-5.0, 0.0), Vec2(0.0, -5.0))
        assertAsUnited(ends.indices.map { sector(ends[it], ends[(it + 1) % 4]) })
    }

    private fun half(counterclockwise: Boolean) = Profile(
        ProfileLoop.Path(
            Vec2(-5.0, 0.0),
            listOf(Segment.ArcTo(Vec2(5.0, 0.0), Vec2(0.0, 0.0), counterclockwise), Segment.LineTo(Vec2(-5.0, 0.0))),
        ),
    )

    @Test
    fun twoHalvesOfADisc() = assertAsUnited(listOf(half(true), half(false)))

    @Test
    fun anyCellsOfAGridInAnyOrder() {
        val random = kotlin.random.Random(7)
        val odd = (0 until 300).mapNotNull { round ->
            val picked = (0 until 16).filter { random.nextInt(3) > 0 }.shuffled(random).map { it % 4 to it / 4 }
            val solids = solids(cells(*picked.toTypedArray()))
            val abutted = Booleans.abutted(solids)
            val united = solids.reduce { sum, next -> done(Booleans.union(sum, next)) }
            when {
                abutted == null -> "null"
                told(abutted) != told(united) -> "$round $picked\n${told(united)}\n${told(abutted)}"
                else -> null
            }
        }
        assertEquals(emptyList(), odd.filter { it != "null" }.take(2))
        assertTrue(odd.size < 100, "${odd.size} of 300 left to a union")
    }

    private fun cubic(vararg through: Vec2) = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        through.map {
            Vec3(it.x, it.y, 0.0)
        },
    )

    private val bulge = cubic(Vec2(40.0, 30.0), Vec2(28.0, 38.0), Vec2(12.0, 34.0), Vec2(0.0, 30.0))

    /**
     * Their walls along the one curve run opposite ways: a union of these two refused until the walls were seen to be
     * one surface swept along the same profile. Both the union and the solids abutted make the one solid.
     */
    @Test
    fun aCurvedWallAUnionRefusesIsTakenOut() {
        val solids = solids(
            listOf(
                Profile(
                    ProfileLoop.Path(
                        Vec2(0.0, 0.0),
                        listOf(
                            Segment.LineTo(Vec2(40.0, 0.0)),
                            Segment.LineTo(Vec2(40.0, 30.0)),
                            Segment.CurveTo(Vec2(0.0, 30.0), bulge),
                            Segment.LineTo(Vec2(0.0, 0.0)),
                        ),
                    ),
                ),
                Profile(
                    ProfileLoop.Path(
                        Vec2(0.0, 30.0),
                        listOf(
                            Segment.CurveTo(Vec2(40.0, 30.0), bulge.reversed()),
                            Segment.LineTo(Vec2(40.0, 50.0)),
                            Segment.LineTo(Vec2(0.0, 50.0)),
                            Segment.LineTo(Vec2(0.0, 30.0)),
                        ),
                    ),
                ),
            ),
        )
        val union = assertIs<Outcome.Done<Body>>(Booleans.union(solids[0], solids[1]), "the walls are one surface").value
        assertEquals(emptyList(), BodyCheck.findings(union))
        assertEquals(solids.sumOf { it.properties.volume }, union.properties.volume, 1e-9)
        val abutted = assertNotNull(Booleans.abutted(solids))
        assertEquals(emptyList(), BodyCheck.findings(abutted))
        assertEquals(
            listOf("F1.r0.bottom", "F1.r0.side0", "F1.r0.side1", "F1.r0.side3", "F1.r0.top", "F1.r1.side2"),
            abutted.faces.map { it.name.value }.sorted(),
        )
        assertEquals(solids.sumOf { it.properties.volume }, abutted.properties.volume, 1e-9)
    }

    private fun leaf(turn: Double): Profile {
        val at = { x: Double, y: Double -> Vec2(x * cos(turn) - y * sin(turn), x * sin(turn) + y * cos(turn)) }
        val (out, back) = cubic(at(0.0, 0.0), at(6.0, -4.0), at(14.0, -4.0), at(20.0, 0.0)) to
            cubic(at(20.0, 0.0), at(14.0, 4.0), at(6.0, 4.0), at(0.0, 0.0))
        return Profile(ProfileLoop.Path(at(0.0, 0.0), listOf(Segment.CurveTo(at(20.0, 0.0), out), Segment.CurveTo(at(0.0, 0.0), back))))
    }

    @Test
    fun threeSplineLeavesThatMeetAtAPoint() = assertAsUnited(listOf(leaf(0.0), leaf(2.0), leaf(4.0)))

    @Test
    fun aWallSharedInPartIsLeftToAUnion() = assertNull(Booleans.abutted(solids(listOf(square(0.0, 0.0), square(10.0, 5.0)))))

    /** [profiles] turned [angle] about the y axis of their plane. */
    private fun turned(profiles: List<Profile>, angle: Double): List<Body> = profiles.mapIndexed { index, profile ->
        done(Solids.revolve(profile, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), angle, "F1.r$index"))
    }

    @Test
    fun aGridTurnedAQuarter() = assertSolidsAsUnited(turned(cells(1 to 0, 2 to 0, 1 to 1, 2 to 1), PI / 2))

    @Test
    fun aGridTurnedAllRound() = assertSolidsAsUnited(turned(cells(1 to 0, 2 to 0, 1 to 1, 2 to 1), 2 * PI))

    @Test
    fun cellsAtTheAxisTurnedAllRound() = assertSolidsAsUnited(turned(cells(0 to 0, 1 to 0, 0 to 1), 2 * PI))

    @Test
    fun anyCellsTurned() {
        val random = kotlin.random.Random(11)
        val odd = (0 until 60).mapNotNull { round ->
            val picked = (0 until 9).filter { random.nextInt(3) > 0 }.shuffled(random).map { it % 3 to it / 3 }
            val solids = turned(cells(*picked.toTypedArray()), if (round % 2 == 0) 2 * PI else 2.0)
            val abutted = Booleans.abutted(solids)
            val united = solids.reduce { sum, next -> done(Booleans.union(sum, next)) }
            when {
                abutted == null -> "null"
                told(abutted) != told(united) -> "$round $picked\n${told(united)}\n${told(abutted)}"
                else -> null
            }
        }
        assertEquals(emptyList(), odd.filter { it != "null" }.take(2))
        assertTrue(odd.size < 30, "${odd.size} of 60 left to a union")
    }

    /** [profiles], drawn in the xy plane, carried up 20, round a quarter turn of radius 30 towards x, and 20 on. */
    private fun carried(profiles: List<Profile>): List<Body> {
        val path = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, 20.0)),
                PathPiece.ArcTo(Vec3(30.0, 0.0, 50.0), Vec3(30.0, 0.0, 20.0), Vec3.Y),
                PathPiece.LineTo(Vec3(50.0, 0.0, 50.0)),
            ),
        )
        return profiles.mapIndexed { index, profile -> done(Solids.sweep(profile, Frame.WORLD, path, "F1.r$index")) }
    }

    @Test
    fun aGridCarriedAlongAPath() = assertSolidsAsUnited(carried(cells(0 to 0, 1 to 0, 0 to 1, 1 to 1).map { it }))

    @Test
    fun cellsRoundACornerCarriedAlongAPath() = assertSolidsAsUnited(carried(cells(0 to 0, 1 to 1, 0 to 1)))
}
