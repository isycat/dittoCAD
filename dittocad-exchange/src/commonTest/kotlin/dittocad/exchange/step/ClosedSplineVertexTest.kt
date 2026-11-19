package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A closed edge's one vertex lies anywhere on its curve, not only where a closed B-spline's knots begin: Voron's MiniSB
 * cowling writes a hole's rim so, its vertex 2 mm round from the spline's join. The edge runs once round from the
 * vertex, and the solid reads as tight as it was written.
 */
class ClosedSplineVertexTest {
    private val cylinder = Solids.cylinder(10.0, 20.0, "cylinder", Frame.WORLD).orThrow()

    /** [text] with each full circle written as a cubic B-spline whose join lies [turn] radians round from its vertex. */
    private fun withSplineRims(text: String, turn: Double): String {
        val file = StepFile.parse(text)
        val position = { vertex: StepValue ->
            file[file[vertex].attributes("VERTEX_POINT")[1]].attributes("CARTESIAN_POINT")[1].items().map { it.number() }
                .let { Vec3(it[0], it[1], it[2]) }
        }
        var next = file.entities.keys.max() + 1
        val added = StringBuilder()
        var written = text
        for (curveEdge in file.ofType("EDGE_CURVE")) {
            val attributes = curveEdge.attributes("EDGE_CURVE")
            if (!file[attributes[3]].has("CIRCLE") || attributes[1] != attributes[2]) continue
            val at = position(attributes[1])
            val edge = cylinder.edges.single { it.curve is Circle && it.startVertex.position.distanceTo(at) < 1e-9 }
            val fit = cubicFit(edge.curve, edge.start + turn, edge.start + turn + 2 * PI, 1e-9)
            val points = fit.points.map { p ->
                next++.also {
                    added.appendLine("#$it=CARTESIAN_POINT('',(${StepWriter.real(p.x)},${StepWriter.real(p.y)},${StepWriter.real(p.z)}));")
                }
            }
            val spline = next++
            added.appendLine(
                "#$spline=B_SPLINE_CURVE_WITH_KNOTS('',3,(${points.joinToString(",") { "#$it" }}),.UNSPECIFIED.,.T.,.F.," +
                    "(${fit.multiplicities.joinToString(",")}),(${fit.knots.joinToString(",") { StepWriter.real(it) }}),.UNSPECIFIED.);",
            )
            val reference = (attributes[3] as StepValue.Reference).id
            written = written.replace(Regex("(#${curveEdge.id}=EDGE_CURVE\\('',#\\d+,#\\d+,)#$reference,")) {
                "${it.groupValues[1]}#$spline,"
            }
        }
        return written.replace("ENDSEC;\nEND-ISO", "${added}ENDSEC;\nEND-ISO")
    }

    @Test
    fun aClosedSplineEdgeRunsRoundFromItsVertexWhereverItsJoinIs() {
        val text = withSplineRims(StepExport.write("cylinder", listOf(StepSolid("cylinder", cylinder)), "2026-11-19T00:00:00"), 1.0)
        check(StepFile.parse(text).ofType("B_SPLINE_CURVE_WITH_KNOTS").size == 2)
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings.map { it.message })
        val rims = read.body.edges.filter { it.curve is BSplineCurve }
        assertEquals(2, rims.size)
        rims.forEach { rim ->
            assertTrue(rim.startVertex.position.distanceTo(rim.curve.point(rim.start)) < 1e-9, "the rim starts at its vertex")
            assertTrue(rim.endVertex.position.distanceTo(rim.curve.point(rim.end)) < 1e-9, "and ends there")
        }
        assertTrue(read.body.fit < 1e-6, "its edges lie ${read.body.fit} mm off")
        val (before, after) = MassProperties.of(cylinder).volume to MassProperties.of(read.body).volume
        assertTrue(abs(before - after) <= 1e-6 * before, "$before mm³ read back as $after mm³")
    }
}
