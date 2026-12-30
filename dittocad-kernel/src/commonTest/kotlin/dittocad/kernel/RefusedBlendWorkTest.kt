package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CANNOT_CARRY_SECTION
import dittocad.kernel.blend.CANNOT_TURN_ARC
import dittocad.kernel.blend.CarriedChamfer
import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.ChamferAnalytic
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.RollingBall
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.isOfLooseEdges
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.UNMET_CORNER
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.editedOn
import dittocad.kernel.topology.laidBeside
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Refused chamfers, fillets, and resizes must not repeat identical cuts, rebuilds, or loose-edge retries, and their
 * work must scale only with the local solid, independent of unrelated solids in the document.
 */
class RefusedBlendWorkTest {
    private fun steppedBlock(): Body {
        val base = Solids.box(Vec3(BASE_X, BASE_Y, BASE_Z), "base").orThrow()
        val wall = Solids.box(
            Vec3(WALL_X, BASE_Y, WALL_Z),
            "wall",
            Frame(Vec3(0.0, 0.0, BASE_Z), Vec3.X, Vec3.Y),
        ).orThrow()
        val stepped = Booleans.union(base, wall, Tolerance.DEFAULT).orThrow()
        val topEdge = stepped.edges.single {
            it.curve is Line && abs(it.midpoint.x - WALL_X) < NEAR && abs(it.midpoint.z - (BASE_Z + WALL_Z)) < NEAR
        }
        return Blends.fillet(stepped, listOf(topEdge), 1.0, "topr", Tolerance.DEFAULT).orThrow()
    }

    /** A half-cylinder cut by a slanted plane whose open top rim is an ellipse between a plane and a cylinder. */
    private fun slantedHalfCylinder(): Body {
        val cyl = Solids.cylinder(CYL_RADIUS, CYL_HEIGHT, "cyl").orThrow()
        val side = listOf(
            -FAR to -FAR,
            FAR to -FAR,
            FAR to CUT_Z + FAR * SLOPE,
            -FAR to CUT_Z - FAR * SLOPE,
        ).map { (x, z) -> Vec2(x, z) }
        val under = Solids.extrude(Profile.polygon(side), Frame(Vec3(0.0, FAR, 0.0), Vec3.X, Vec3.Z), 2 * FAR, "aslant").orThrow()
        val half = Solids.box(Vec3(FAR, 2 * FAR, 2 * FAR), "half", Frame(Vec3(0.0, -FAR, -2.0), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.intersect(Booleans.intersect(cyl, under).orThrow(), half).orThrow()
    }

    private fun withUnrelated(body: Body, count: Int): Body {
        val extras = (0 until count).flatMap { i ->
            val frame = Frame(Vec3(OFFSET_X + i * STEP_X, 0.0, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", frame).orThrow().faces
        }
        return Body(body.faces + extras)
    }

    private fun cornerOff(body: Body, corner: Vertex, off: Double): Body {
        val moved = Vertex(corner.position + Vec3(off, -off, off))
        val movedEdges = body.edges.filter { it.startVertex === corner || it.endVertex === corner }.associateWith { edge ->
            val (from, to) = listOf(edge.startVertex, edge.endVertex).map { if (it === corner) moved else it }
            val line = Line(from.position, (to.position - from.position).normalized())
            Edge(line, 0.0, line.parameter(to.position), from, to)
        }
        return Body(
            body.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> movedEdges[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    @Test
    fun refusedConcaveStraightChamferDoesNotRepeatIdenticalAnalyticCut() {
        fun measured(unrelated: Int): Long {
            val stock = withUnrelated(steppedBlock(), unrelated)
            val edge = stock.edges.single {
                it.curve is Line && abs(it.midpoint.x - WALL_X) < NEAR && abs(it.midpoint.z - BASE_Z) < NEAR
            }
            val ask = ChamferAsk(stock, listOf(edge), emptySet(), Section.Flat(OVERSIZED_CHAMFER), "c", Tolerance.DEFAULT)
            val ctx = CarriedChamferContext(ask, edge, stock.facesOn(edge))
            assertTrue(!ctx.convex, "inside step edge is concave")
            val before = Booleans.runs
            val made = ChamferAnalytic(ctx).applyLine(stock, edge.curve as Line)
            val runs = Booleans.runs - before
            assertNull(made, "oversized concave chamfer sticking past the wall is refused")
            assertTrue(runs in 1L..MAX_CONCAVE_ANALYTIC_RUNS, "applyLine must not repeat identical concave cut, got $runs")
            return runs
        }
        assertEquals(measured(SMALL_DOC), measured(LARGE_DOC), "concave analytic chamfer work must not grow with unrelated solids")
    }

    private fun Body.slantedRim(): Edge = edges.single { edge ->
        val faces = facesOn(edge)
        faces.any { it.name.value.startsWith("aslant") } && faces.any { it.surface is Cylinder && it.name.value.startsWith("cyl") }
    }

    @Test
    fun carriedCutMemoisesIdenticalPipeCutAcrossModes() {
        val stock = slantedHalfCylinder()
        val rim = stock.slantedRim()
        val uses = stock.facesOn(rim).map { face -> face to face.loops.flatMap(Loop::coedges).first { it.edge === rim } }
        val ball = RollingBall(rim, uses, Section.Round(PIPE_RADIUS), "f", Tolerance.DEFAULT)
        assertIs<Pipe>(ball.surface, "slanted plane-cylinder fillet sweeps a pipe")

        val memo = CarriedCut.Companion.CutMemo()
        val curvedSpline = CarriedCut(stock, emptySet(), ball, "f", Tolerance.DEFAULT, CarriedCut.Mode.CURVED_SPLINE, memo = memo)
        val plainSpline = CarriedCut(stock, emptySet(), ball, "f", Tolerance.DEFAULT, CarriedCut.Mode.SPLINE, memo = memo)

        val beforeFirst = Booleans.runs
        val first = outcomeOf { curvedSpline.result(stock) }
        val firstRuns = Booleans.runs - beforeFirst
        assertTrue(firstRuns > 0L, "first mode executes the pipe cut")

        val beforeSecond = Booleans.runs
        val second = outcomeOf { plainSpline.result(stock) }
        val secondRuns = Booleans.runs - beforeSecond
        assertEquals(0L, secondRuns, "identical pipe cut in second mode must hit CutMemo with zero Booleans")
        assertEquals(first is Outcome.Done, second is Outcome.Done, "memoised mode preserves outcome")
        if (first is Outcome.Done && second is Outcome.Done) {
            assertEquals(first.value.faces.size, second.value.faces.size, "memoised mode preserves exact face count")
        }
    }

    /** A plate with an inside rounded corner whose slanted top rim is split by a leaning bar. */
    private fun standingEndBody(): Pair<Body, Edge> {
        val outline = ProfileLoop.Path(
            Vec2(-STAND_WIDE, -STAND_WIDE),
            listOf(
                Segment.LineTo(Vec2(STAND_WIDE, -STAND_WIDE)),
                Segment.LineTo(Vec2(STAND_WIDE, STAND_WIDE)),
                Segment.LineTo(Vec2(STAND_ROUND, STAND_WIDE)),
                Segment.LineTo(Vec2(STAND_ROUND, STAND_ROUND)),
                Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, STAND_ROUND), false),
                Segment.LineTo(Vec2(-STAND_WIDE, 0.0)),
                Segment.LineTo(Vec2(-STAND_WIDE, -STAND_WIDE)),
            ),
        )
        val side = listOf(
            -STAND_FAR to -STAND_FAR,
            STAND_FAR to -STAND_FAR,
            STAND_FAR to STAND_HIGH + STAND_FAR * STAND_SLOPE,
            -STAND_FAR to STAND_HIGH - STAND_FAR * STAND_SLOPE,
        ).map { (x, z) -> Vec2(x, z) }
        val under = Solids.extrude(Profile.polygon(side), Frame(Vec3(0.0, STAND_FAR, 0.0), Vec3.X, Vec3.Z), 2 * STAND_FAR, "aslant")
            .orThrow()
        val plate = Booleans.intersect(Solids.extrude(Profile(outline), Frame.WORLD, 2 * STAND_HIGH, "plate").orThrow(), under).orThrow()
        fun Body.plateRims() = edges.filter { edge ->
            val faces = facesOn(edge)
            faces.any { it.name.value.startsWith("aslant") } && faces.any { it.surface is Cylinder && it.name.value.startsWith("plate") }
        }
        val way = Vec3(0.0, 1.0, BAR_TILT).normalized()
        val bar = Solids.box(
            Vec3(BAR_SIZE, BAR_SIZE, 2 * BAR_SIZE),
            "bar",
            Frame.fromZ(plate.plateRims().single().midpoint - way * BAR_SIZE, way),
        ).orThrow()
        val stock = Booleans.union(plate, bar).orThrow()
        return stock to stock.plateRims().maxBy { it.midpoint.x }
    }

    @Test
    fun refusedStandingEndChamferOnOneFreeEndScalesIndependently() {
        val (stock, rim) = standingEndBody()

        fun measured(unrelated: Int): Long {
            val model = withUnrelated(stock, unrelated)
            val before = Booleans.runs
            val made = CarriedChamfer.of(model, listOf(rim), Section.Flat(RIM_CHAMFER), "bevel", Tolerance.DEFAULT)
            assertNull(made, "bevel standing in the bar at one free end is refused")
            return Booleans.runs - before
        }
        assertEquals(measured(SMALL_DOC), measured(LARGE_DOC), "refused standing-end chamfer must not grow with unrelated solids")
    }

    @Test
    fun looseBodySkipsSecondTryForSectionRefusals() {
        val looseBox = Solids.box(Vec3(BOX_SIZE, BOX_SIZE, BOX_SIZE), "loose", Frame.WORLD).orThrow()
            .let { box -> cornerOff(box, box.vertices.first { it.position.z == BOX_SIZE }, LOOSE_OFF) }
        val looseTop = looseBox.faceNamed(FaceName("loose.top"))!!
        fun triesFor(message: String): Int {
            var tries = 0
            looseBox.editedOn(listOf(looseTop), Tolerance.DEFAULT, Failure::isOfLooseEdges) {
                tries++
                outcomeOf<Body> { fail(FailureKind.UNSUPPORTED_GEOMETRY, message) }
            }
            return tries
        }
        assertEquals(1, triesFor("the faces beside the edges turn so far towards each other that the chamfer's $CANNOT_CARRY_SECTION"))
        assertEquals(1, triesFor("the chamfer $CANNOT_TURN_ARC loose.top and loose.side0"))
        assertEquals(2, triesFor(UNMET_CORNER))
    }

    @Test
    fun looseBodySkipsSecondTryWhenLooserToleranceWasUnread() {
        val looseBox = Solids.box(Vec3(BOX_SIZE, BOX_SIZE, BOX_SIZE), "loose", Frame.WORLD).orThrow()
            .let { box -> cornerOff(box, box.vertices.first { it.position.z == BOX_SIZE }, LOOSE_OFF) }
        fun cleanBox() = Solids.box(
            Vec3(BOX_SIZE / 2, BOX_SIZE / 2, BOX_SIZE / 2),
            "clean",
            Frame(Vec3(BOX_SIZE * 3, 0.0, 0.0), Vec3.X, Vec3.Y),
        ).orThrow()

        fun unreadTries(unrelated: Int): Int {
            val body = withUnrelated(Body(looseBox.faces + cleanBox().faces), unrelated)
            val cleanTop = body.faceNamed(FaceName("clean.top"))!!
            assertSame(body, body.laidBeside(listOf(cleanTop), Tolerance.DEFAULT).body, "no edge beside clean.top is loose")
            var tries = 0
            val out = body.editedOn(listOf(cleanTop), Tolerance.DEFAULT) {
                tries++
                outcomeOf<Body> { fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET_CORNER) }
            }
            assertIs<Outcome.Failed>(out)
            return tries
        }
        assertEquals(1, unreadTries(SMALL_DOC), "refusal without reading looser tolerance must not retry")
        assertEquals(1, unreadTries(LARGE_DOC), "unread-tolerance skip must hold with 1,000 unrelated boxes")

        val combined = Body(looseBox.faces + cleanBox().faces)
        val cleanTop = combined.faceNamed(FaceName("clean.top"))!!
        var readTries = 0
        val retried = combined.editedOn(listOf(cleanTop), Tolerance.DEFAULT) { near ->
            readTries++
            if (near.tolerance.over(near.body).linear < LOOSE_OFF) {
                Outcome.Done(near.body)
            } else {
                outcomeOf { fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET_CORNER) }
            }
        }
        assertIs<Outcome.Done<Body>>(retried)
        assertEquals(2, readTries, "refusal after reading looser over-tolerance still retries at tighter local fit")
    }

    @Test
    fun refusedBlendsAndResizesScaleIndependentlyOfUnrelatedSolids() {
        val block = Solids.box(Vec3(BOX_SIZE, BOX_SIZE, BASE_Z), "b").orThrow()
        val edge = Blends.edgesBetween(block, FaceName("b.top"), FaceName("b.side0"))
        val filleted = Blends.filletMade(block, edge, INITIAL_RADIUS, "r").orThrow()
        val roundFace = filleted.faces.single { it.surface is Cylinder }.name

        fun measured(unrelated: Int): Triple<Long, Long, Long> {
            val stock = withUnrelated(filleted, unrelated)
            val sharpEdge = Blends.edgesBetween(stock, FaceName("b.bottom"), FaceName("b.side0"))
            val rail = Blends.edgesBetween(stock, roundFace, FaceName("b.top"))
            val boolsBefore = Booleans.runs
            val closingsBefore = RoundWork.closings
            val ballsBefore = BlendWork.balls
            assertIs<Outcome.Failed>(Blends.chamfer(stock, sharpEdge, TOO_LARGE, "c"))
            assertIs<Outcome.Failed>(Blends.filletMade(stock, rail, TOO_LARGE, "f"))
            assertIs<Outcome.Failed>(Rounds.resize(stock, setOf(roundFace), TOO_LARGE, alone = true))
            return Triple(
                Booleans.runs - boolsBefore,
                RoundWork.closings - closingsBefore,
                BlendWork.balls - ballsBefore,
            )
        }
        assertEquals(measured(SMALL_DOC), measured(LARGE_DOC), "refused blend and resize work must not grow from 10 to 1,000 boxes")
    }

    private companion object {
        const val BASE_X = 10.0
        const val BASE_Y = 6.0
        const val BASE_Z = 2.0
        const val WALL_X = 4.0
        const val WALL_Z = 3.0
        const val OVERSIZED_CHAMFER = 2.5
        const val MAX_CONCAVE_ANALYTIC_RUNS = 4L
        const val STAND_WIDE = 9.0
        const val STAND_ROUND = 6.0
        const val STAND_HIGH = 4.0
        const val STAND_FAR = 20.0
        const val STAND_SLOPE = 0.1
        const val CYL_RADIUS = 5.0
        const val CYL_HEIGHT = 10.0
        const val FAR = 12.0
        const val CUT_Z = 5.0
        const val SLOPE = 0.2
        const val PIPE_RADIUS = 1.0
        const val BAR_SIZE = 3.0
        const val BAR_TILT = 0.4
        const val RIM_CHAMFER = 0.5
        const val BOX_SIZE = 10.0
        const val LOOSE_OFF = 1e-5
        const val INITIAL_RADIUS = 0.5
        const val TOO_LARGE = 15.0
        const val NEAR = 1e-6
        const val OFFSET_X = 100.0
        const val STEP_X = 3.0
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
