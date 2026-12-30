package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.CutterChecks
import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.carriedCuts
import dittocad.kernel.blend.cutterFolds
import dittocad.kernel.blend.foldsCutter
import dittocad.kernel.blend.ranked
import dittocad.kernel.blend.showsCutter
import dittocad.kernel.blend.stopAtWall
import dittocad.kernel.blend.withoutCutterFolds
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.SMOOTH_NORMALS
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.TrieWork
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Fillets must not leave a flat side of their own cutter folded back at 180 degrees as a paper-thin fin, while a
 * clean flat end that meets its neighbours at an angle without a fold stays accepted. The fold check reads only the
 * faces the fillet added, so its work does not grow with unrelated solids.
 */
class CutterFinTest {
    /** A rounded-corner pocket with a circular bore through its floor at [clearance] from the pocket's side wall. */
    private fun pocketWithBore(clearance: Double): Body {
        val block = Solids.box(Vec3(BLOCK_X, BLOCK_Y, BLOCK_Z), "block").orThrow()
        val cutBox = Solids.box(
            Vec3(POCKET_X, POCKET_Y, BLOCK_Z),
            "cut",
            Frame(Vec3(POCKET_ORIGIN_X, POCKET_ORIGIN_Y, POCKET_FLOOR_Z), Vec3.X, Vec3.Y),
        ).orThrow()
        val vertical = cutBox.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }
        val pocketCut = Blends.fillet(cutBox, vertical, CORNER_RADIUS, "c").orThrow()
        val pocketed = Booleans.subtract(block, pocketCut, Tolerance.DEFAULT).orThrow()
        val boreCentre = Vec3(POCKET_ORIGIN_X + clearance + BORE_RADIUS, POCKET_ORIGIN_Y + POCKET_Y / 2.0, -1.0)
        val bore = Solids.cylinder(BORE_RADIUS, POCKET_FLOOR_Z + 2.0, "bore", Frame(boreCentre, Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(pocketed, bore, Tolerance.DEFAULT).orThrow()
    }

    /** A plate with round ends whose single straight top edge keeps flat cutter ends when cut without walls. */
    private fun roundEndedPlate(): Body = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                Vec2(-PLATE_HALF, -PLATE_ROUND),
                listOf(
                    Segment.LineTo(Vec2(PLATE_HALF, -PLATE_ROUND)),
                    Segment.ArcTo(Vec2(PLATE_HALF, PLATE_ROUND), Vec2(PLATE_HALF, 0.0), counterclockwise = true),
                    Segment.LineTo(Vec2(-PLATE_HALF, PLATE_ROUND)),
                    Segment.ArcTo(Vec2(-PLATE_HALF, -PLATE_ROUND), Vec2(-PLATE_HALF, 0.0), counterclockwise = true),
                ),
            ),
        ),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Y),
        PLATE_THICK,
        "plate",
    ).orThrow()

    /** A ball seated in a bearing race's groove whose groove-to-ball fillet ends on clean flat ends without a fold. */
    private fun ballInRace(): Body {
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val rim = TRACK + 1.0
        val far = TRACK + 2.0
        val depth = sqrt(GROOVE * GROOVE - 1.0)
        val start = Vec2(rim, -2.0)
        val profile = Profile(
            ProfileLoop.Path(
                start,
                listOf(
                    Segment.LineTo(Vec2(rim, -depth)),
                    Segment.ArcTo(Vec2(rim, depth), Vec2(TRACK, 0.0), true),
                    Segment.LineTo(Vec2(rim, 2.0)),
                    Segment.LineTo(Vec2(far, 2.0)),
                    Segment.LineTo(Vec2(far, -2.0)),
                    Segment.LineTo(start),
                ),
            ),
        )
        val ring = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2.0 * PI, "race").orThrow()
        val ball = Face(Sphere(Frame(Vec3.Y * TRACK, Vec3.X, Vec3.Y), BALL), true, emptyList(), FaceName("ball"))
        return Booleans.union(ring, Body(listOf(ball))).orThrow()
    }

    /** The new edges of [after] relative to [before] where the two faces turn back on each other at 180 degrees. */
    private fun newFolds(before: Body, after: Body): Int = after.facesSince(before)
        .asSequence().flatMap { it.edges.asSequence() }.distinct()
        .count { edge ->
            !before.holds(edge) && after.facesOn(edge).let { pair ->
                pair.size == 2 && (pair[0].normalAtMiddleOf(edge) + pair[1].normalAtMiddleOf(edge)).length <= SMOOTH_NORMALS
            }
        }

    private fun pocketWall(body: Body): FaceName = body.faces.single { face ->
        face.name.value.startsWith("cut.side") && face.normalAt(face.edges.first().midpoint).x > 0.5
    }.name

    private fun pocketFloorCorner(body: Body) = Blends.edgesBetween(body, pocketWall(body), FaceName("cut.bottom"))

    @Test
    fun filletMadeIntoATangentBoreRefusesTheCutterFin() {
        val stock = pocketWithBore(clearance = 0.0)
        val edges = pocketFloorCorner(stock)
        assertTrue(edges.isNotEmpty(), "pocket floor edge beside the bore")
        // Confirm the carried cut leaves a 180-degree cutter side bridging the bore.
        val raw = assertNotNull(CarriedCut.of(stock, edges, Section.Round(FILLET_RADIUS), "f", Tolerance.DEFAULT, trimmed = false))
        assertTrue(raw.foldsCutter(stock, "f"), "raw carried cut should exhibit the cutter-side fold")
        assertTrue(raw.cutterFolds(stock, "f").isNotEmpty())
        val refused = assertIs<Outcome.Failed>(Blends.filletMade(stock, edges, FILLET_RADIUS, "f"))
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, refused.failure.kind)
        assertTrue("folded back" in refused.failure.message)
        assertIs<Outcome.Failed>(Blends.filletEach(stock, edges.associateWith { FILLET_RADIUS }, "f"))
    }

    @Test
    fun draggingAWallSoItsFilletCrossesABoreLeavesNoFin() {
        val stock = pocketWithBore(clearance = ROOMY_CLEARANCE)
        val wall = pocketWall(stock)
        val filleted = Blends.filletMade(stock, pocketFloorCorner(stock), FILLET_RADIUS, "f").orThrow()
        assertEquals(0, newFolds(stock, filleted), "initial fillet beside bore has no fold")
        val moved = Shells.moveFace(filleted, wall, DRAG_INTO_BORE)
        when (moved) {
            is Outcome.Done -> assertEquals(0, newFolds(filleted, moved.value), "dragged fillet must not leave a 180-degree fin")
            is Outcome.Failed -> assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, moved.failure.kind)
        }
    }

    @Test
    fun cleanFlatEndsWithoutAFoldAreStillAccepted() {
        val plate = roundEndedPlate()
        val straight = plate.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y - PLATE_ROUND) <= 1e-9 && abs(edge.midpoint.z - PLATE_THICK) <= 1e-9
        }
        val cut = CarriedCut.of(plate, listOf(straight), Section.Round(1.0), "round", Tolerance.DEFAULT, trimmed = false)
        val flatEnded = assertNotNull(cut)
        assertTrue(flatEnded.showsCutter(plate, "round"), "flat cutter ends stay where no wall trims them")
        assertFalse(flatEnded.foldsCutter(plate, "round"), "clean flat cutter ends are not folded")
        val checks = CutterChecks(plate, "round")
        assertFalse(checks.folded(flatEnded))
        val reads = FaceReads.faces to TrieWork.entries
        assertSame(flatEnded, checks.checked(flatEnded))
        assertEquals(reads, FaceReads.faces to TrieWork.entries)
        assertSame(flatEnded, flatEnded.withoutCutterFolds(plate, "round"), "clean flat ends are not refused")

        val race = ballInRace()
        val groove = race.edges.first { edge ->
            race.facesOn(edge).let { on -> on.any { it.surface is Sphere } && on.any { it.surface is Torus } }
        }
        val made = assertIs<Outcome.Done<Body>>(Blends.filletMade(race, listOf(groove), RACE_FILLET, "round")).value
        assertEquals(2, made.facesSince(race).count { it.surface is Plane }, "both clean flat ends stay")
        assertFalse(made.foldsCutter(race, "round"))
        assertEquals(0, newFolds(race, made))
    }

    /**
     * A channel extruded along X whose concave inside round meets a slightly drafted wall smoothly, trimmed across X by a
     * slanted plane so the plane-to-round edge has both a plain carried cut (closing cleanly via MadeUpEnds.off) and a
     * stepped fallback.
     */
    private fun slantedFilletedChannel(): Body {
        val draftRad = CHANNEL_DRAFT_DEG * PI / HALF_TURN_DEG
        val topX = CHANNEL_STEP_Y + (CHANNEL_HEIGHT - CHANNEL_FLOOR_Z) * sin(draftRad) / cos(draftRad)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(CHANNEL_WIDTH, 0.0)),
                    Segment.LineTo(Vec2(CHANNEL_WIDTH, CHANNEL_HEIGHT)),
                    Segment.LineTo(Vec2(topX, CHANNEL_HEIGHT)),
                    Segment.LineTo(Vec2(CHANNEL_STEP_Y, CHANNEL_FLOOR_Z)),
                    Segment.LineTo(Vec2(0.0, CHANNEL_FLOOR_Z)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val channel = Solids.extrude(
            profile,
            Frame(Vec3(-CHANNEL_HALF_LEN, 0.0, 0.0), Vec3.Y, Vec3.Z),
            2.0 * CHANNEL_HALF_LEN,
            "channel",
        ).orThrow()
        val insideCorner = channel.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y - CHANNEL_STEP_Y) < 1e-6 && abs(edge.midpoint.z - CHANNEL_FLOOR_Z) < 1e-6
        }
        val rounded = Blends.fillet(channel, listOf(insideCorner), CHANNEL_ROUND, "root").orThrow()
        val slantRad = CHANNEL_SLANT_DEG * PI / HALF_TURN_DEG
        val cutNormal = Vec3(cos(slantRad), 0.0, -sin(slantRad))
        val cutFrame = Frame.fromZ(Vec3.ZERO, cutNormal)
        val sliceBox = Solids.box(
            Vec3(SLICE_SIZE, SLICE_SIZE, SLICE_SIZE),
            "slant",
            Frame(
                cutFrame.origin - cutFrame.x * (SLICE_SIZE / 2.0) - cutFrame.y * (SLICE_SIZE / 2.0),
                cutFrame.x,
                cutFrame.y,
            ),
        ).orThrow()
        return Booleans.subtract(rounded, sliceBox, Tolerance.DEFAULT).orThrow()
    }

    private fun slantedEdge(stock: Body) = stock.edges.single { edge ->
        val on = stock.facesOn(edge)
        on.size == 2 &&
            on.any { it.surface is Cylinder && it.name.value.startsWith("root[") } &&
            on.any { it.surface is Plane && it.name.value.startsWith("slant.") }
    }

    @Test
    fun aRunBetweenCurvedWallsNeedsNoClosuresToRuleOutAStop() {
        val plate = roundEndedPlate()
        val fit = Tolerance.DEFAULT
        val straight = plate.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y - PLATE_ROUND) <= fit.linear && abs(edge.midpoint.z - PLATE_THICK) <= fit.linear
        }
        val picks = listOf(straight)
        val raw = assertNotNull(CarriedCut.of(plate, picks, Section.Round(1.0), "round", fit, trimmed = false))

        fun measured(unrelated: Int): Long {
            val others = Body(otherFaces(unrelated))
            val stock = carriedBody(others, emptyMap(), plate.faces)
            val cut = carriedBody(others, emptyMap(), raw.faces)
            val checks = CutterChecks(stock, "round")
            assertTrue(straight in stock.edgesEnding(straight.startVertex))
            assertTrue(checks.shows(cut))
            var closures = 0
            val close = { made: Body ->
                closures++
                made
            }
            val before = FaceReads.faces
            val stop = stock.stopAtWall(picks) { error("Neither end has a planar wall") }
            assertTrue(checks.ranked(cut, cut, true, close, stop).isEmpty())
            assertEquals(listOf(stock), checks.ranked(cut, stock, true, close, stop))
            assertEquals(listOf(stock), checks.ranked(stock, cut, true, close, stop))
            assertEquals(0, closures)
            return FaceReads.faces - before
        }
        assertEquals(measured(SMALL_DOC), measured(LARGE_DOC))
    }

    @Test
    fun onlyCandidatesThatCanReplaceTheFilletAreClosedForComparison() {
        val channel = slantedFilletedChannel()
        val edge = slantedEdge(channel)
        for (count in listOf(SMALL_DOC, LARGE_DOC)) {
            val others = (1..count).flatMap { i ->
                val at = Frame(Vec3(100.0 + i * 3.0, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", at).orThrow().faces
            }
            val stock = Body(channel.faces + others)
            val checks = CutterChecks(stock, "f")
            val picks = listOf(edge)
            val cuts = checks.carriedCuts(picks, FILLET_RADIUS, Tolerance.DEFAULT, trimmed = false)
            assertEquals(2, cuts.size)
            assertTrue(cuts.all(checks::shows))
            val clean = Blends.fillet(stock, picks, FILLET_RADIUS, "f").orThrow()
            assertFalse(checks.shows(clean))
            val ends = MadeUpEnds(stock, picks, FILLET_RADIUS, "f", Tolerance.DEFAULT)
            var closures = 0
            val close = { cut: Body ->
                closures++
                ends.off(cut)
            }
            val (plain, rolled) = cuts
            assertTrue(checks.ranked(plain, rolled, trimmed = true, close).isEmpty())
            assertEquals(listOf(clean), checks.ranked(plain, clean, trimmed = true, close))
            assertEquals(listOf(clean), checks.ranked(clean, rolled, trimmed = true, close))
            assertEquals(0, closures)
            assertEquals(cuts, checks.ranked(plain, rolled, trimmed = false, close))
            assertEquals(2, closures)
        }
    }

    @Test
    fun cleanlyClosedCarriedCutBeatsSteppedFallback() {
        val stock = slantedFilletedChannel()
        val edge = slantedEdge(stock)
        val cuts = CutterChecks(stock, "f").carriedCuts(listOf(edge), FILLET_RADIUS, Tolerance.DEFAULT, trimmed = false)
        assertTrue(cuts.isNotEmpty(), "carried cut candidates produced on slanted plane-to-round edge")
        val made = assertIs<Outcome.Done<Body>>(Blends.filletMade(stock, listOf(edge), FILLET_RADIUS, "f")).value
        assertEquals(emptyList(), BodyCheck.findings(made), "fillet must be sound")
        assertFalse(made.showsCutter(stock, "f"), "cleanly closed carried cut must not leave cutter walls behind")
        assertFalse(made.foldsCutter(stock, "f"), "fillet must not leave a folded cutter side")
        assertEquals(0, newFolds(stock, made), "fillet must not introduce any 180-degree fold")
        val blendFaces = made.facesSince(stock).filter { it.name.value.startsWith("f[") }
        assertEquals(1, blendFaces.size, "single clean pipe fillet face, not a multi-wall stepped fallback")
        assertIs<Pipe>(blendFaces.single().surface)
    }

    @Test
    fun cutterFoldCheckScalesOnlyWithChangedFaces() {
        fun measured(unrelated: Int): Pair<Long, Long> {
            val stock = pocketWithBore(clearance = 0.0)
            val big = Body(stock.faces + otherFaces(unrelated))
            val edges = pocketFloorCorner(big)
            val folded = assertNotNull(CarriedCut.of(big, edges, Section.Round(FILLET_RADIUS), "f", Tolerance.DEFAULT, trimmed = false))
            val readsBefore = FaceReads.faces
            val trieBefore = TrieWork.entries
            assertTrue(folded.foldsCutter(big, "f"))
            return (FaceReads.faces - readsBefore) to (TrieWork.entries - trieBefore)
        }
        assertEquals(measured(SMALL_DOC), measured(LARGE_DOC), "fold check work must not grow with unrelated solids")
        val stock = pocketWithBore(clearance = 0.0)
        val cut = CarriedCut.of(stock, pocketFloorCorner(stock), Section.Round(FILLET_RADIUS), "f", Tolerance.DEFAULT, trimmed = false)
        val raw = assertNotNull(cut)
        assertEquals(comparisonReads(stock, raw, SMALL_DOC), comparisonReads(stock, raw, LARGE_DOC))
    }

    private fun otherFaces(unrelated: Int): List<Face> = (0 until unrelated).flatMap { i ->
        val at = Frame(Vec3(100.0 + i * 3.0, 0.0, 0.0), Vec3.X, Vec3.Y)
        Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", at).orThrow().faces
    }

    private fun comparisonReads(stock: Body, raw: Body, unrelated: Int): Pair<Long, Long> {
        val others = Body(otherFaces(unrelated))
        val big = carriedBody(others, emptyMap(), stock.faces)
        val folded = carriedBody(others, emptyMap(), raw.faces)
        val checks = CutterChecks(big, "f")
        val readsBefore = FaceReads.faces
        val trieBefore = TrieWork.entries
        assertTrue(checks.shows(folded))
        assertTrue(checks.folded(folded))
        val reads = FaceReads.faces to TrieWork.entries
        assertTrue(reads.first > readsBefore, "the first comparison reads changed faces")
        assertTrue(checks.shows(folded))
        assertTrue(checks.folded(folded))
        assertEquals(reads, FaceReads.faces to TrieWork.entries, "repeated comparison reads no faces")
        assertSame(big, checks.checked(big))
        val beforeFinish = FaceReads.faces
        val refusal = assertIs<Outcome.Failed>(outcomeOf { checks.checked(folded) }).failure
        assertEquals(beforeFinish, FaceReads.faces, "final refusal reuses the folded edges of this candidate")
        val direct = assertIs<Outcome.Failed>(outcomeOf { folded.withoutCutterFolds(big, "f") }).failure
        assertEquals(direct.kind, refusal.kind)
        assertEquals(direct.message, refusal.message)
        assertEquals(direct.at, refusal.at)
        assertEquals(direct.faces, refusal.faces)
        assertFalse(CutterChecks(big, "other").folded(folded))
        assertFalse(CutterChecks(folded, "f").folded(folded))
        return (reads.first - readsBefore) to (reads.second - trieBefore)
    }

    private companion object {
        const val BLOCK_X = 12.0
        const val BLOCK_Y = 10.0
        const val BLOCK_Z = 6.0
        const val POCKET_X = 6.0
        const val POCKET_Y = 6.0
        const val POCKET_ORIGIN_X = 4.0
        const val POCKET_ORIGIN_Y = 2.0
        const val POCKET_FLOOR_Z = 1.0
        const val CORNER_RADIUS = 1.5
        const val BORE_RADIUS = 2.5
        const val FILLET_RADIUS = 0.5
        const val ROOMY_CLEARANCE = 0.5
        const val DRAG_INTO_BORE = 0.5
        const val PLATE_HALF = 10.0
        const val PLATE_ROUND = 5.0
        const val PLATE_THICK = 4.0
        const val TRACK = 6.0
        const val GROOVE = 1.28355
        const val BALL = 1.284
        const val RACE_FILLET = 0.5
        const val HALF_TURN_DEG = 180.0
        const val CHANNEL_DRAFT_DEG = 7.0
        const val CHANNEL_SLANT_DEG = 10.0
        const val CHANNEL_WIDTH = 12.0
        const val CHANNEL_HEIGHT = 12.0
        const val CHANNEL_STEP_Y = 5.0
        const val CHANNEL_FLOOR_Z = 3.0
        const val CHANNEL_HALF_LEN = 12.0
        const val CHANNEL_ROUND = 2.0
        const val SLICE_SIZE = 40.0
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
