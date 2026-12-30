package dittocad.kernel

import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.ChamferCurveSweep
import dittocad.kernel.blend.ChamferSweepWork
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.StandingEnds
import dittocad.kernel.blend.StandingEndsWork
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChamferSweepShareWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun hermitesThroughEvaluatesEachEndpointAndDerivativeOnce() {
        val seenPoints = LinkedHashSet<Double>()
        val seenDerivs = LinkedHashSet<Double>()
        var pointCalls = 0
        var derivCalls = 0
        val point = { t: Double ->
            pointCalls++
            assertTrue(seenPoints.add(t), "point($t) was evaluated twice")
            Vec3(cos(t), sin(t), t)
        }
        val deriv = { t: Double ->
            derivCalls++
            assertTrue(seenDerivs.add(t), "derivative($t) was evaluated twice")
            Vec3(-sin(t), cos(t), 1.0)
        }
        val fitted = hermitesThrough(listOf(point to deriv), 0.0, 2.0, fit.linear).single()
        val spans = (fitted.points.size - 1) / 3
        assertTrue(spans >= 4)
        assertEquals(spans + 1, derivCalls)
        assertEquals(seenPoints.size, pointCalls)
        for (i in 0..40) {
            val t = 2.0 * i / 40.0
            assertTrue(fitted.point(t).distanceTo(Vec3(cos(t), sin(t), t)) <= fit.linear * 2.0)
        }
    }

    @Test
    fun chamferSweepSharesSetbackContactsBetweenFullAndTightModes() {
        val length = 8.0
        val box = Solids.box(Vec3(length, 4.0, 4.0), "box").orThrow()
        val edge = box.edges.single { it.midpoint == Vec3(length / 2.0, 0.0, 0.0) }
        val curve = edge.curve.asSpline(edge.start, edge.end, fit.linear)
        val pick = Edge(curve, curve.from, curve.to, edge.startVertex, edge.endVertex)
        val walls = box.facesOn(edge).associateWith { face ->
            val loops = face.loops.map { loop ->
                Loop(loop.coedges.map { if (it.edge === edge) Coedge(pick, it.forward) else it })
            }
            listOf(face.withLoops(loops))
        }
        val stock = carriedBody(box, walls, emptyList())
        val ask = ChamferAsk(stock, listOf(pick), emptySet(), Section.Flat(0.5), "bevel", fit)
        val sweep = ChamferCurveSweep(CarriedChamferContext(ask, pick, stock.facesOn(pick)))

        val beforeFull = ChamferSweepWork.contactSolves
        val fullWedge = assertNotNull(sweep.straightWedge { 0.0 })
        val fullSolves = ChamferSweepWork.contactSolves - beforeFull
        assertTrue(fullSolves > 0)

        val beforeTight = ChamferSweepWork.contactSolves
        val tightWedge = assertNotNull(sweep.onwardWedges?.wedge?.invoke(0.0, 0.0))
        val tightSolves = ChamferSweepWork.contactSolves - beforeTight
        assertEquals(0L, tightSolves)
        assertNotEquals(fullWedge.properties.volume, tightWedge.properties.volume)
        assertTrue(BodyCheck.findings(fullWedge).isEmpty())
        assertTrue(BodyCheck.findings(tightWedge).isEmpty())
    }

    private fun standingChecks(count: Int, coplanarGap: Boolean): Pair<List<String>, Long> {
        val size = 0.5
        val length = 8.0
        val box = Solids.box(Vec3(length, 4.0, 4.0), "box").orThrow()
        val edge = box.edges.single { it.midpoint == Vec3(length / 2.0, 0.0, 0.0) }
        val curve = edge.curve.asSpline(edge.start, edge.end, fit.linear)
        val pick = Edge(curve, curve.from, curve.to, edge.startVertex, edge.endVertex)
        val walls = box.facesOn(edge).associateWith { face ->
            val loops = face.loops.map { loop ->
                Loop(loop.coedges.map { if (it.edge === edge) Coedge(pick, it.forward) else it })
            }
            listOf(face.withLoops(loops))
        }
        val far = List(count) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(20.0 + 2.0 * i, 10.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val gapWall = if (coplanarGap) {
            Solids.box(Vec3(1.0, 1.0, 1.0), "gap", Frame(Vec3(length, 10.0, 0.0), Vec3.X, Vec3.Y)).orThrow().faces
        } else {
            emptyList()
        }
        val stock = carriedBody(Body(box.faces + far.flatMap { it.faces } + gapWall), walls, emptyList())
        val ask = ChamferAsk(stock, listOf(pick), emptySet(), Section.Flat(size), "bevel", fit)
        val ctx = CarriedChamferContext(ask, pick, stock.facesOn(pick))
        val sweep = ChamferCurveSweep(ctx)
        val wedge = assertNotNull(sweep.straightWedge { 0.0 })
        assertTrue(BodyCheck.findings(wedge).isEmpty())
        val before = StandingEndsWork.faceChecks
        val stands = StandingEnds(ctx).of(stock, wedge)
        return stands to (StandingEndsWork.faceChecks - before)
    }

    @Test
    fun standingEndsFaceChecksStayConstantAcrossUnrelatedBoxes() {
        val (stands10, checks10) = standingChecks(10, coplanarGap = false)
        val (stands1000, checks1000) = standingChecks(1_000, coplanarGap = false)
        assertEquals(stands10, stands1000)
        assertTrue(checks10 > 0)
        assertEquals(checks10, checks1000)
        val (standsGap, _) = standingChecks(10, coplanarGap = true)
        assertEquals(stands10, standsGap)
    }
}
