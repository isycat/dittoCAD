package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.splineNearestSought
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Other systems write an ellipse where a plane cuts a cylinder as a B-spline edge, which the reader keeps as the kernel's
 * own B-spline, run the way the edge's sense says: run the other way, and each half of the cylinder winds round the axis.
 */
class SplineEdgeTest {
    /**
     * Half a cylinder, cut by a plane tilted 0.4 rad: its slanted rim half an ellipse, an open arc, as CTC-04's are. Of the
     * ellipse's two arcs between the rim's ends, only one lies on the half that is left.
     */
    private val slanted = Booleans.subtract(
        Booleans.subtract(
            Solids.cylinder(10.0, 20.0, "cylinder", Frame.WORLD).orThrow(),
            Solids.box(Vec3(40.0, 40.0, 20.0), "cut", Frame(Vec3(-20.0, -20.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
                .transformed(Transform.translation(Vec3(0.0, 0.0, 15.0)) after Transform.rotation(Vec3.X, 0.4)),
        ).orThrow(),
        Solids.box(Vec3(20.0, 40.0, 60.0), "half", Frame(Vec3(-20.0, -20.0, -20.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    /**
     * [text] with each ELLIPSE an edge runs on written instead as the cubic B-spline of that edge's own arc, its inner
     * control points raised by [stray] mm: along the cylinder, off the slanted cut, as a writer's loose fit strays.
     */
    private fun withSplineEdges(text: String, stray: Double = 0.0): String {
        val file = StepFile.parse(text)
        val position = { vertex: StepValue ->
            file[file[vertex].attributes("VERTEX_POINT")[1]].attributes("CARTESIAN_POINT")[1].items().map { it.number() }
        }
        var next = file.entities.keys.max() + 1
        val added = StringBuilder()
        var written = text
        for (curveEdge in file.ofType("EDGE_CURVE")) {
            val attributes = curveEdge.attributes("EDGE_CURVE")
            if (!file[attributes[3]].has("ELLIPSE")) continue
            val (from, to) = position(attributes[1]) to position(attributes[2])
            val edge = slanted.edges.single { e ->
                e.curve is Ellipse &&
                    listOf(e.startVertex.position, e.endVertex.position) == listOf(from, to).map { Vec3(it[0], it[1], it[2]) }
            }
            // The arc's B-spline run backwards, from the edge's last vertex to its first, so the edge's sense is .F.
            val fit = cubicFit(edge.curve, edge.start, edge.end, 1e-8)
            val backwards =
                CubicFit(fit.points.reversed(), fit.knots.map { edge.start + edge.end - it }.reversed(), fit.multiplicities.reversed())
            val points = backwards.points.mapIndexed { index, at ->
                val p = if (index == 0 || index == backwards.points.lastIndex) at else at + Vec3(0.0, 0.0, stray)
                next++.also {
                    added.appendLine("#$it=CARTESIAN_POINT('',(${StepWriter.real(p.x)},${StepWriter.real(p.y)},${StepWriter.real(p.z)}));")
                }
            }
            val spline = next++
            added.appendLine(
                "#$spline=B_SPLINE_CURVE_WITH_KNOTS('',3,(${points.joinToString(",") { "#$it" }}),.UNSPECIFIED.,.F.,.F.," +
                    "(${backwards.multiplicities.joinToString(",")}),(${backwards.knots.joinToString(",") {
                        StepWriter.real(it)
                    }}),.UNSPECIFIED.);",
            )
            val reference = (attributes[3] as StepValue.Reference).id
            written = written.replace(Regex("#${curveEdge.id}=EDGE_CURVE\\('',(#\\d+),(#\\d+),#$reference,\\.T\\.\\)")) {
                "#${curveEdge.id}=EDGE_CURVE('',${it.groupValues[1]},${it.groupValues[2]},#$spline,.F.)"
            }
        }
        return written.replace("ENDSEC;\nEND-ISO", "${added}ENDSEC;\nEND-ISO")
    }

    @Test
    fun anEllipseWrittenAsBSplinesReadsBackAsTheSameSolid() {
        val text = withSplineEdges(StepExport.write("slanted", listOf(StepSolid("slanted", slanted)), "2026-11-10T00:00:00"))
        check("ELLIPSE" !in text.substringAfter("DATA;").lines().filter { "EDGE_CURVE" in it }.joinToString())
        assertTrue(
            StepFile.parse(text).ofType("B_SPLINE_CURVE_WITH_KNOTS").isNotEmpty(),
            "the rim is a B-spline: " + slanted.edges.map { "${it.curve::class.simpleName} closed=${it.isClosed}" },
        )
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings)
        val (before, after) = MassProperties.of(slanted).volume to MassProperties.of(read.body).volume
        assertTrue(abs(before - after) <= 1e-9 * before, "$before mm³ read back as $after mm³")
    }

    /**
     * A B-spline edge from one end of its curve to the other, as a file's almost all are, has its vertices' parameters
     * read off the curve's knots, not searched for: a search for the nearest point was a sixth of reading a file's faces.
     */
    @Test
    fun anEdgeFromEndToEndOfItsSplineSeeksNoNearestPoint() {
        val text = withSplineEdges(StepExport.write("slanted", listOf(StepSolid("slanted", slanted)), "2026-11-10T00:00:00"))
        val before = splineNearestSought
        StepImport.read(text).single()
        assertEquals(before, splineNearestSought, "nearest points sought on the rim's splines")
    }

    /** The solid with its rim written as B-splines [stray]ing off the cut. */
    private fun read(stray: Double): ImportedSolid = StepImport.read(
        withSplineEdges(StepExport.write("slanted", listOf(StepSolid("slanted", slanted)), "2026-11-10T00:00:00"), stray),
    ).single()

    /**
     * Writers fit an edge as a B-spline less closely than the accuracy they state, by up to a micron: such an
     * edge is read as lying on its faces, the solid checked to the fit (339); one further off, as NIST's CTC-01 writes
     * some, is laid on the curve where its faces meet (389).
     */
    @Test
    fun anEdgeFitWithinAMicronIsReadAsOnItsFaces() {
        val close = read(4e-4)
        assertEquals(emptyList(), close.findings.map { it.message })
        assertTrue(close.accuracy > 1e-6 && close.accuracy <= StepImport.EDGE_FIT, "checked to ${close.accuracy} mm")
        val loose = read(2e-2)
        assertEquals(emptyList(), loose.findings.map { it.message })
        assertTrue(loose.body.fit <= Tolerance.DEFAULT.linear, "the loose edge lies ${loose.body.fit} mm off its faces")
    }
}
