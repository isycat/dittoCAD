package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CANNOT_CARRY_SECTION
import dittocad.kernel.blend.CANNOT_TURN_ARC
import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAnalytic
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.ChamferAttempts
import dittocad.kernel.blend.ChamferCurveSweep
import dittocad.kernel.blend.ChamferSweepWork
import dittocad.kernel.blend.LEAVES_NOTHING
import dittocad.kernel.blend.OUTSIDE_PART
import dittocad.kernel.blend.PAST_ITS_FACES
import dittocad.kernel.blend.RolledChamfer
import dittocad.kernel.blend.RuledWedge
import dittocad.kernel.blend.RuledWedgeWork
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.StandingEndsWork
import dittocad.kernel.blend.TurnBack
import dittocad.kernel.blend.isLiftableBySideJoin
import dittocad.kernel.blend.isUnliftableByPieceSplit
import dittocad.kernel.blend.turnedBackLast
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BALL_DOES_NOT_FIT
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies skip-whole cuts on refused blends:
 * - pre-checking [pastItsFaces] before `blended`/`inside` at 10 vs 1,000 unrelated boxes,
 * - pre-cut [StandingEnds] in [ChamferAnalytic],
 * - deduplicating [ChamferCurveSweep] `runOut` and stopped planar bevel tries,
 * - gating unliftable refusals out of side-join and piece-split retries,
 * - seeing a [RuledWedge] whose rails turn back, which the chamfer cuts only after every other way.
 */
class BlendThrownAwayCutsTest {
    private val fit = Tolerance.DEFAULT

    private fun withUnrelatedBoxes(body: Body, count: Int): Body {
        val extras = (0 until count).flatMap { index ->
            val at = Frame(Vec3(100.0 + (index % 25) * 6.0, (index / 25) * 6.0, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(2.0, 2.0, 2.0), "u$index", at).orThrow().faces
        }
        return Body(body.faces + extras)
    }

    private fun splitEdgeAtMidpoint(body: Body, edge: Edge): Triple<Body, Edge, Edge> {
        val mid = Vertex(edge.midpoint)
        val tMid = (edge.start + edge.end) / 2.0
        val first = Edge(edge.curve, edge.start, tMid, edge.startVertex, mid)
        val second = Edge(edge.curve, tMid, edge.end, mid, edge.endVertex)
        val updated = body.facesOn(edge).associateWith { face ->
            val loops = face.loops.map { loop ->
                val coedges = loop.coedges.flatMap { use ->
                    when {
                        use.edge !== edge -> listOf(use)
                        use.forward -> listOf(Coedge(first, true), Coedge(second, true))
                        else -> listOf(Coedge(second, false), Coedge(first, false))
                    }
                }
                Loop(coedges)
            }
            listOf(face.withLoops(loops))
        }
        return Triple(carriedBody(body, updated, emptyList()), first, second)
    }

    @Test
    fun pastItsFacesPreCheckSkipsBlendedAndScalesIndependentlyOfUnrelatedBoxes() {
        val base = box(40.0, 30.0, 5.0, Vec3.ZERO, "base")
        val stepped = Booleans.union(base, box(10.0, 30.0, 3.0, Vec3(30.0, 0.0, 5.0), "step")).orThrow()
        val outerEdge = stepped.edges.single { it.curve is Line && abs(it.midpoint.z - 8.0) < 1e-9 && abs(it.midpoint.x - 40.0) < 1e-9 }
        val stepEdge = stepped.edges.single { it.curve is Line && abs(it.midpoint.z - 8.0) < 1e-9 && abs(it.midpoint.x - 30.0) < 1e-9 }

        val counts = listOf(10, 1_000).map { extra ->
            val body = withUnrelatedBoxes(stepped, extra)
            val skipsBefore = BlendWork.pastFacesSkips
            val ballsBefore = BlendWork.balls
            val boolsBefore = Booleans.runs
            val sideBefore = BlendWork.sideJoinRetries
            val failed = assertIs<Outcome.Failed>(Blends.filletMade(body, listOf(outerEdge), 500.0, "f"))
            assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
            assertTrue(PAST_ITS_FACES in failed.failure.message, failed.failure.message)
            listOf(
                BlendWork.pastFacesSkips - skipsBefore,
                BlendWork.balls - ballsBefore,
                Booleans.runs - boolsBefore,
                BlendWork.sideJoinRetries - sideBefore,
            )
        }
        assertTrue(counts[0][0] >= 1L, "pastItsFaces pre-check must fire")
        assertEquals(0L, counts[0][1], "doomed fillet must roll no balls")
        assertEquals(0L, counts[0][2], "doomed fillet must run no Booleans")
        assertEquals(0L, counts[0][3], "pastItsFaces must trigger no side-join retry")
        assertEquals(counts[0], counts[1], "work must stay identical between 10 and 1,000 unrelated boxes")

        // Valid fillet and thin-plate fillet passing onto wide underside stay intact.
        val made = assertIs<Outcome.Done<Body>>(Blends.filletMade(stepped, listOf(stepEdge), 1.5, "f")).value
        assertTrue(BodyCheck.findings(made).isEmpty())
        val plate = box(10.0, 10.0, 0.1, Vec3.ZERO, "plate")
        val plateEdge = plate.edges.single { it.curve is Line && abs(it.midpoint.z - 0.1) < 1e-9 && abs(it.midpoint.x) < 1e-9 }
        val thinMade = assertIs<Outcome.Done<Body>>(Blends.filletMade(plate, listOf(plateEdge), 0.5, "f")).value
        assertTrue(BodyCheck.findings(thinMade).isEmpty())
    }

    @Test
    fun chamferAnalyticSkipsCutWhenEndStandsAndPreservesValidChamfer() {
        val stock = Solids.box(Vec3(20.0, 10.0, 10.0), "box").orThrow()
        val frontCorners = stock.edges.filter {
            it.curve is Line && abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z - 5.0) < 1e-9
        }
        val rounded = Blends.filletMade(stock, frontCorners, 2.0, "fil").orThrow()
        // Continuous side wings overlap the corner fillets so the carried (false, false) prism forms one walled lump.
        val withLeft = Booleans.union(rounded, box(13.6, 9.9, 10.0, Vec3(-12.0, 0.1, 0.0), "left")).orThrow()
        val withWings = Booleans.union(withLeft, box(13.6, 9.9, 10.0, Vec3(18.4, 0.1, 0.0), "right")).orThrow()
        val straight = withWings.edges.single {
            it.curve is Line && it.midpoint.distanceTo(Vec3(10.0, 0.0, 10.0)) < 1e-9
        }
        val line = straight.curve as Line
        val ask = ChamferAsk(withWings, listOf(straight), emptySet(), Section.Flat(0.5), "ch", fit)
        val ctx = CarriedChamferContext(ask, straight, withWings.facesOn(straight))

        // Unchained straight edge running smoothly into rounded corners at both ends leaves standing caps on the stopped pass.
        val skipsBefore = StandingEndsWork.analyticSkips
        val analytic = ChamferAnalytic(ctx)
        assertNull(analytic.applyLine(withWings, line))
        assertTrue(StandingEndsWork.analyticSkips > skipsBefore, "StandingEnds must skip doomed stopped analytic line cut")
        assertTrue(analytic.triedStoppedPlanarLine, "stopped planar line pass must be recorded for planar bevel dedup")

        val bevelSkipsBefore = ChamferSweepWork.duplicateBevelSkips
        assertNull(ChamferCurveSweep(ctx).applyPlanarBevel(withWings, line, skipStoppedFull = true))
        assertTrue(ChamferSweepWork.duplicateBevelSkips > bevelSkipsBefore, "duplicate stopped planar bevel must be skipped")

        // Valid chamfer on the unrounded box keeps exact removed volume (0.5 * 1^2 * 20 = 10).
        val fullEdge = stock.edges.single {
            it.curve is Line && abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z - 10.0) < 1e-9
        }
        val chamfered = assertIs<Outcome.Done<Body>>(Blends.chamfer(stock, listOf(fullEdge), 1.0, "ch")).value
        assertNear(1990.0, checkedProperties(chamfered).volume, 1e-6, "valid chamfer volume")
    }

    @Test
    fun sideJoinAndPieceSplitGatesRejectUnliftableRefusals() {
        val unliftable = listOf(
            Failure(FailureKind.INVALID_INPUT, "the chamfer of 500 mm is too large: $PAST_ITS_FACES 3 mm"),
            Failure(FailureKind.INVALID_INPUT, "the fillet of 500 mm is too large: the blend would reach 490 mm $OUTSIDE_PART"),
            Failure(FailureKind.INVALID_INPUT, "the chamfer $LEAVES_NOTHING"),
            Failure(FailureKind.UNSUPPORTED_GEOMETRY, "two faces turn so far that a $CANNOT_CARRY_SECTION"),
            Failure(FailureKind.UNSUPPORTED_GEOMETRY, "the chamfer $CANNOT_TURN_ARC faces"),
            Failure(FailureKind.INVALID_INPUT, BALL_DOES_NOT_FIT),
        )
        unliftable.forEach { failure ->
            assertFalse(failure.isLiftableBySideJoin(), "must not retry side-join on: ${failure.message}")
        }
        assertTrue(
            Failure(FailureKind.UNSUPPORTED_GEOMETRY, "a blend end missed a split side").isLiftableBySideJoin(),
            "generic unsupported refusal stays liftable by side-join",
        )
        assertTrue(Failure(FailureKind.INVALID_INPUT, BALL_DOES_NOT_FIT).isUnliftableByPieceSplit())
        assertTrue(Failure(FailureKind.INVALID_INPUT, "edge lies $PAST_ITS_FACES 3 mm").isUnliftableByPieceSplit())
        assertFalse(Failure(FailureKind.UNSUPPORTED_GEOMETRY, "a blend end missed a split corner").isUnliftableByPieceSplit())

        val stock = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val topEdge = stock.edges.single {
            it.curve is Line && abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z - 10.0) < 1e-9
        }
        val (splitStock, first, second) = splitEdgeAtMidpoint(stock, topEdge)
        val boolsBefore = Booleans.runs
        val failed = assertIs<Outcome.Failed>(Blends.filletMade(splitStock, listOf(first, second), 500.0, "f"))
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
        assertTrue(PAST_ITS_FACES in failed.failure.message, failed.failure.message)
        assertEquals(boolsBefore, Booleans.runs, "split-piece pastItsFaces fillet must short-circuit with zero Booleans")
    }

    @Test
    fun aWedgeWhoseRailsTurnBackIsCutOnlyOnASecondPass() {
        val stock = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val edge = stock.edges.single {
            it.curve is Line && abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z - 10.0) < 1e-9
        }
        val ask = ChamferAsk(stock, listOf(edge), emptySet(), Section.Flat(1.0), "ch", fit)
        val wedge = RuledWedge(CarriedChamferContext(ask, edge, stock.facesOn(edge)))
        val knots = listOf(0.0, 0.0, 1.0, 1.0)

        // Rail 1 runs back along X while rails 0 and 2 run on: the ruled sides beside it turn over.
        val folded = listOf(
            BSplineCurve(1, knots, listOf(Vec3(0.0, 0.0, 9.0), Vec3(10.0, 0.0, 9.0))),
            BSplineCurve(1, knots, listOf(Vec3(10.0, 1.0, 10.0), Vec3(0.0, 1.0, 10.0))),
            BSplineCurve(1, knots, listOf(Vec3(0.0, -1.0, 11.0), Vec3(10.0, -1.0, 11.0))),
        )
        val before = RuledWedgeWork.reversedNormals
        assertTrue(wedge.reversesNormal(folded))
        assertTrue(RuledWedgeWork.reversedNormals > before)
        // Held back, it is cut only on a second pass, where the first made nothing; a way answers here only when it cuts.
        val held = CarriedChamferContext(ask, edge, stock.facesOn(edge))
        val heldWedge = RuledWedge(held)
        var passes = 0
        val pass = { rails: List<BSplineCurve> ->
            passes++
            outcomeOf { heldWedge.shape(0.0, 1.0, rails) }
            held.turnBack.takeIf { it == TurnBack.CUT }
        }
        val retries = ChamferSweepWork.turnedBackRetries
        assertEquals(TurnBack.CUT, held.turnedBackLast { pass(folded) })
        assertEquals(2 to retries + 1, passes to ChamferSweepWork.turnedBackRetries)

        // A corner of no width at u = 0 does not turn back, nor does a narrow taper.
        val pinched = listOf(
            BSplineCurve(1, knots, listOf(Vec3(0.0, 0.0, 10.0), Vec3(10.0, 0.0, 9.0))),
            BSplineCurve(1, knots, listOf(Vec3(0.0, 0.0, 10.0), Vec3(10.0, 1.0, 10.0))),
            BSplineCurve(1, knots, listOf(Vec3(0.0, 0.0, 10.0), Vec3(10.0, -1.0, 11.0))),
        )
        assertFalse(wedge.reversesNormal(pinched))
        val tapered = listOf(
            BSplineCurve(1, knots, listOf(Vec3(0.0, 0.0, 9.9), Vec3(10.0, 0.0, 9.0))),
            BSplineCurve(1, knots, listOf(Vec3(0.0, 0.1, 10.0), Vec3(10.0, 1.0, 10.0))),
            BSplineCurve(1, knots, listOf(Vec3(0.0, -0.1, 10.1), Vec3(10.0, -1.0, 11.0))),
        )
        assertFalse(wedge.reversesNormal(tapered))
        passes = 0
        assertNull(held.turnedBackLast { pass(tapered) })
        assertEquals(1, passes)
        assertNotNull(wedge.shape(0.0, 1.0, tapered))
    }

    private fun foldedRails(): List<BSplineCurve> {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        return listOf(
            BSplineCurve(1, knots, listOf(Vec3(0.0, 0.0, 9.0), Vec3(10.0, 0.0, 9.0))),
            BSplineCurve(1, knots, listOf(Vec3(8.0, 1.0, 10.0), Vec3(1.0, 1.0, 10.0))),
            BSplineCurve(1, knots, listOf(Vec3(0.0, -1.0, 11.0), Vec3(10.0, -1.0, 11.0))),
        )
    }

    @Test
    fun onlyTheDeferredWedgeRunsAgain() {
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val edge = box.edges.single { it.midpoint == Vec3(5.0, 0.0, 10.0) }
        val rails = foldedRails()
        for (count in listOf(10, 1_000)) {
            val stock = withUnrelatedBoxes(box, count)
            val ask = ChamferAsk(stock, listOf(edge), emptySet(), Section.Flat(1.0), "ch", fit)
            val ctx = CarriedChamferContext(ask, edge, stock.facesOn(edge))
            val before = ChamferSweepWork.turnedBackRetries
            val visits = mutableListOf<String>()
            val result = ChamferAttempts(ChamferCurveSweep(ctx)).cut { ways ->
                ways.swept {
                    visits += "run out"
                    it.runOutOfRun(stock, edge.curve)
                } ?: ways.swept {
                    visits += "wedge"
                    val wedge = it.ruled.shape(0.0, 1.0, rails)
                    if (ctx.turnBack == TurnBack.CUT) assertNotNull(wedge) else assertNull(wedge)
                    null
                } ?: ways.independent {
                    visits += "rolled"
                    RolledChamfer(ctx, it).applyTo(stock)
                } ?: ways.swept {
                    visits += "rims"
                    it.endedAtRims(stock, edge.curve)
                }
            }
            assertEquals(listOf("run out", "wedge", "rolled", "rims", "wedge"), visits)
            assertEquals(1L, ChamferSweepWork.turnedBackRetries - before)
            assertNull(result)
        }
    }

    @Test
    fun aLaterCutCanRunWhenTheReleasedWedgeAvoidsAnEarlierFailure() {
        val stock = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val edge = stock.edges.single { it.midpoint == Vec3(5.0, 0.0, 10.0) }
        val ask = ChamferAsk(stock, listOf(edge), emptySet(), Section.Flat(1.0), "ch", fit)
        val ctx = CarriedChamferContext(ask, edge, stock.facesOn(edge))
        val rails = foldedRails()
        val cuts = mutableListOf<TurnBack>()
        val result = ChamferAttempts(ChamferCurveSweep(ctx)).cut { ways ->
            ways.swept { pass ->
                if (pass.ruled.shape(0.0, 1.0, rails) == null) {
                    val failure: Outcome<Nothing> = outcomeOf {
                        pass.fullCuts.cut { fail(FailureKind.UNSUPPORTED_GEOMETRY, "not met", listOf(edge.midpoint)) }
                    }
                    assertIs<Outcome.Failed>(failure)
                }
                null
            } ?: ways.swept { pass ->
                outcomeOf {
                    pass.fullCuts.cut {
                        cuts += ctx.turnBack
                        ChamferAnalytic(ctx).applyLine(stock, assertIs<Line>(edge.curve))
                    }
                }.orNull()
            }
        }
        assertEquals(listOf(TurnBack.CUT), cuts)
        val made = assertNotNull(result)
        assertTrue(BodyCheck.wholeSince(made, listOf(stock), fit))
        assertNear(995.0, checkedProperties(made).volume, 1e-6, "released cut volume")
    }

    @Test
    fun carriedChamferRunsRunOutAtMostOncePerLine() {
        val stock = Solids.box(Vec3(20.0, 10.0, 10.0), "box").orThrow()
        val rightFront = stock.edges.single {
            it.curve is Line && abs(it.midpoint.x - 20.0) < 1e-9 && abs(it.midpoint.y) < 1e-9
        }
        val rounded = Blends.filletMade(stock, listOf(rightFront), 2.0, "fil").orThrow()
        val e1 = rounded.edges.single { it.curve is Line && abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z - 10.0) < 1e-9 }
        val e2 = rounded.edges.single { it.curve is Line && abs(it.midpoint.x) < 1e-9 && abs(it.midpoint.z - 10.0) < 1e-9 }
        val shared = listOf(e1.startVertex, e1.endVertex).single { it === e2.startVertex || it === e2.endVertex }
        val ask = ChamferAsk(rounded, listOf(e1, e2), setOf(shared), Section.Flat(5.0), "ch", fit)
        val ctx = CarriedChamferContext(ask, e1, rounded.facesOn(e1))
        val before = ChamferSweepWork.runOutCalls
        ctx.applyTo(rounded)
        assertEquals(1L, ChamferSweepWork.runOutCalls - before, "applyTo must not run runOut twice on one line")
    }
}
