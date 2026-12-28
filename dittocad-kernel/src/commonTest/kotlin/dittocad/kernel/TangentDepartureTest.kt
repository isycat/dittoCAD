package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class TangentDepartureTest {
    @Test
    fun parallelEdgesWithinFileToleranceCloseBothRegions() {
        val gap = 1.2e-5
        val fit = Tolerance(linear = 2e-3)
        val plane = Plane(Frame.WORLD)
        val v0 = Vertex(Vec3(0.0, 0.0, 0.0))
        val v1 = Vertex(Vec3(10.0, 0.0, 0.0))
        val v1b = Vertex(Vec3(10.0, gap, 0.0))
        val v2 = Vertex(Vec3(10.0, 10.0, 0.0))
        val v3 = Vertex(Vec3(0.0, 10.0, 0.0))
        val outer = listOf(
            Coedge(Edge(Line(Vec3(0.0, 0.0, 0.0), Vec3.X), 0.0, 10.0, v0, v1), true),
            Coedge(Edge(Line(Vec3(10.0, 0.0, 0.0), Vec3.Y), 0.0, gap, v1, v1b), true),
            Coedge(Edge(Line(Vec3(10.0, 0.0, 0.0), Vec3.Y), gap, 10.0, v1b, v2), true),
            Coedge(Edge(Line(Vec3(10.0, 10.0, 0.0), -Vec3.X), 0.0, 10.0, v2, v3), true),
            Coedge(Edge(Line(Vec3(0.0, 10.0, 0.0), -Vec3.Y), 0.0, 10.0, v3, v0), true),
        )
        // A cut shifted parallel to the bottom edge by less than file tolerance leaves a thin strip and the main face.
        val cut = Edge(Line(Vec3(0.0, gap, 0.0), Vec3.X), 0.0, 10.0, v0, v1b)
        val regions = RegionTracer(plane, true, fit).trace(outer, listOf(cut))
        assertEquals(2, regions.size, "both the thin strip and the main face must close")
        assertTrue(regions.all { it.size == 1 && it.single().coedges.size >= 3 })
    }

    @Test
    fun subtractingParallelShiftedBlockScalesLocally() {
        val fit = Tolerance(linear = 2e-3)
        val gap = 1.2e-5
        val base = Solids.box(Vec3(10.0, 10.0, 10.0), "base").orNull()!!
        val cutter = Solids.box(Vec3(10.0, 5.0, 10.0), "cut").orNull()!!
            .transformed(Transform.translation(Vec3(0.0, gap, 0.0)))

        fun pairs(remoteCount: Int): Long {
            val remote = List(remoteCount) { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "r$i").orNull()!!
                    .transformed(Transform.translation(Vec3(50.0 + 3.0 * i, 0.0, 0.0)))
            }
            val stock = Body(base.faces + remote.flatMap { it.faces })
            val before = BooleanWork.pairs
            val result = when (val out = Booleans.subtract(stock, cutter, fit)) {
                is Outcome.Done -> out.value
                is Outcome.Failed -> fail("shifted subtraction failed: ${out.failure}")
            }
            val findings = BodyCheck.findingsSince(result, listOf(stock, cutter), fit)
            assertTrue(findings.isEmpty(), "no findings: $findings")
            val expected = 500.0 + remoteCount.toDouble()
            assertTrue(abs(MassProperties.of(result).volume - expected) <= 1e-2)
            return BooleanWork.pairs - before
        }

        val small = pairs(10)
        assertTrue(small > 0 && small == pairs(1000))
    }
}
