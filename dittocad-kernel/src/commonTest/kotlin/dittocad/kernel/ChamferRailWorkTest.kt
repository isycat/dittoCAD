package dittocad.kernel

import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.ChamferCurveSweep
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.railSections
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
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChamferRailWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun railsAndSlopesShareEachSectionOnceDuringTheFit() {
        val offsets = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        val section = { t: Double -> offsets.map { it + Vec3(cos(t), sin(t), t) } }
        fun rails(at: (Double) -> List<Vec3>) = hermitesThrough(
            offsets.indices.map { i ->
                val position = { t: Double -> at(t)[i] }
                val step = sqrt(fit.linear)
                val slope = { t: Double -> (position(t + step) - position(t - step)) / (2 * step) }
                position to slope
            },
            0.0,
            1.0,
            fit.linear,
        )
        val expected = rails(section)
        val seen = mutableSetOf<Double>()
        val once = railSections { t ->
            assertTrue(seen.add(t), "The section at $t was solved twice")
            section(t)
        }
        val fitted = rails(once)
        assertEquals(expected, fitted)
        assertTrue(fitted.all { it.points.size > it.degree + 1 })
    }

    private fun work(count: Int): Long {
        val size = 0.5
        val length = 8.0
        val box = Solids.box(Vec3(length, 4.0, 4.0), "box").orThrow()
        val edge = box.edges.single { it.midpoint == Vec3(length / 2, 0.0, 0.0) }
        val curve = edge.curve.asSpline(edge.start, edge.end, fit.linear)
        val pick = Edge(curve, curve.from, curve.to, edge.startVertex, edge.endVertex)
        val walls = box.facesOn(edge).associateWith { face ->
            val loops = face.loops.map { loop ->
                Loop(loop.coedges.map { if (it.edge === edge) Coedge(pick, it.forward) else it })
            }
            listOf(face.withLoops(loops))
        }
        val boxes = List(count) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3.X * (20.0 + 2.0 * i), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = carriedBody(Body(box.faces + boxes.flatMap { it.faces }), walls, emptyList())
        val ask = ChamferAsk(stock, listOf(pick), emptySet(), Section.Flat(size), "bevel", fit)
        val sweep = ChamferCurveSweep(CarriedChamferContext(ask, pick, stock.facesOn(pick)))
        val before = curve.evaluations
        val wedge = assertNotNull(sweep.straightWedge { 0.0 })
        val calls = curve.evaluations - before
        val bevel = sqrt(2.0) * size
        val section = (bevel + 2 * size) * (bevel + size) / 2
        assertEquals(section * length, wedge.properties.volume, fit.linear)
        assertTrue(BodyCheck.findings(wedge).isEmpty())
        return calls
    }

    @Test
    fun theSameThreeRailsCostTheSameBesideUnrelatedBoxes() {
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }
}
