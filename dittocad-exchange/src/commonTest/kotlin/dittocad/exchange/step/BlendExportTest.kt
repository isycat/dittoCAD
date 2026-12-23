package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Blend faces, on surfaces STEP has no entity for, are written as B-splines. Read back from the file by the reader's own
 * evaluator, every point of each lies on the kernel's exact surface within the error the file states, and the B-spline reaches
 * every vertex of its face, so the face's edges lie on it.
 */
class BlendExportTest {
    private val tolerance = StepExport.APPROXIMATION

    /** A cylinder cut by a plane through its axis tilted 0.4 rad: its rim an ellipse. */
    private fun slanted(): Body = Booleans.subtract(
        Solids.cylinder(10.0, 20.0, "cylinder", Frame.WORLD).orThrow(),
        Solids.box(Vec3(40.0, 40.0, 20.0), "cut", Frame(Vec3(-20.0, -20.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
            .transformed(Transform.translation(Vec3(0.0, 0.0, 15.0)) after Transform.rotation(Vec3.X, 0.4)),
    ).orThrow()

    private fun rim(body: Body) = Blends.edgesBetween(body, FaceName("cylinder.side0"), FaceName("cut.bottom"))

    private fun at(spline: BSplineSurface, a: Double, b: Double): Vec3 {
        val (us, vs) = spline.spanU to spline.spanV
        return spline.point(Vec2(us.start + (us.endInclusive - us.start) * a, vs.start + (vs.endInclusive - vs.start) * b))
    }

    private fun assertWrittenOnTheirSurfaces(body: Body, expected: Int) {
        val text = StepExport.write("blended", listOf(StepSolid("blended", body)), "2026-11-10T00:00:00")
        val file = StepFile.parse(text)
        assertEquals(body.faces.size, file.ofType("ADVANCED_FACE").size)
        val written = file.ofType("ADVANCED_FACE").filter { file[it.attributes()[2]].has("B_SPLINE_SURFACE_WITH_KNOTS") }
        assertEquals(expected, written.size, "faces written as B-splines")
        assertTrue(expected > 0)
        for (entry in written) {
            val face = body.faces.single { it.name.value == entry.attributes()[0].text() }
            val spline = StepSplines.surface(file[entry.attributes()[2]], file, 1.0)
            val farthest = (0..GRID).maxOf { i ->
                (0..GRID).maxOf { j ->
                    val p = at(spline, i.toDouble() / GRID, j.toDouble() / GRID)
                    p.distanceTo(face.surface.point(face.surface.parameters(p)))
                }
            }
            assertTrue(farthest <= tolerance, "${face.name}'s B-spline strays $farthest mm from its surface")
            for (vertex in face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()) {
                val gap = nearest(spline, vertex.position)
                assertTrue(gap <= tolerance, "${face.name}'s B-spline misses its vertex ${vertex.position} by $gap mm")
            }
        }
        // Read back as the kernel's own B-splines, the faces close into the same solid.
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings.map { it.message })
        assertEquals(body.faces.size, read.body.faces.size)
        val (before, after) = MassProperties.of(body).volume to MassProperties.of(read.body).volume
        assertTrue(abs(before - after) <= VOLUME * before, "$before mm³ read back as $after mm³")
    }

    /** The distance from [p] to [spline]: the nearest point of a grid, then refined by halving steps about it. */
    private fun nearest(spline: BSplineSurface, p: Vec3): Double {
        val grid = (0..GRID).flatMap { i -> (0..GRID).map { j -> i.toDouble() / GRID to j.toDouble() / GRID } }
        var best = grid.minBy { (a, b) -> at(spline, a, b).distanceTo(p) }
        var step = 1.0 / GRID
        repeat(REFINE) {
            val around = listOf(-1, 0, 1).flatMap { da ->
                listOf(-1, 0, 1).map { db -> (best.first + da * step).coerceIn(0.0, 1.0) to (best.second + db * step).coerceIn(0.0, 1.0) }
            }
            best = around.minBy { (a, b) -> at(spline, a, b).distanceTo(p) }
            step /= 2
        }
        return at(spline, best.first, best.second).distanceTo(p)
    }

    @Test
    fun aFilletRoundAnEllipseIsWrittenAsABSplineOnItsPipe() {
        val filleted = slanted().let { Blends.fillet(it, rim(it), 1.0, "f") }.orThrow()
        assertWrittenOnTheirSurfaces(filleted, filleted.faces.count { it.surface is Pipe })
    }

    @Test
    fun aChamferRoundAnEllipseIsWrittenAsABSplineOnItsRuledSurface() {
        val chamfered = slanted().let { Blends.chamfer(it, rim(it), 1.0, "c") }.orThrow()
        assertWrittenOnTheirSurfaces(chamfered, chamfered.faces.count { it.surface is Ruled })
    }

    @Test
    fun aSetBackCornerIsWrittenAsABSplineOverItsThreeSidedPatch() {
        val body = Solids.box(Vec3(40.0, 30.0, 20.0), "box", Frame.WORLD).orThrow()
        val edge = { a: String, b: String -> Blends.edgesBetween(body, FaceName(a), FaceName(b)) }
        val three = edge("box.top", "box.side0") + edge("box.top", "box.side1") + edge("box.side0", "box.side1")
        val blended = Blends.filletVarying(body, three, 2.0, 4.0, "f").orThrow()
        assertWrittenOnTheirSurfaces(blended, blended.faces.count { it.surface is SetbackPatch })
    }

    /** A block whose top's rim runs line, arc, line: a blend on the arc alone runs out to nothing along the lines. */
    private val rounded: Body = Solids.box(Vec3(40.0, 30.0, 20.0), "box", Frame.WORLD).orThrow().let { box ->
        Blends.fillet(box, Blends.edgesBetween(box, FaceName("box.side0"), FaceName("box.side1")), 8.0, "u").orThrow()
    }

    private val arc = rounded.edges.filter { it.curve is Circle && it.midpoint.z > 10.0 }

    /** A face closing to a point is fitted from that point as from a side: it settles in few points, not in ever more round it. */
    private fun assertSettlesSoon(body: Body) {
        val before = SurfaceFitWork.points
        val faces = body.faces.count { it.surface is Pipe || it.surface is Ruled }
        assertWrittenOnTheirSurfaces(body, faces)
        val fitted = SurfaceFitWork.points - before
        assertTrue(fitted <= faces * SETTLED, "$fitted points worked out for $faces faces")
    }

    @Test
    fun aFilletRunningOutToAPointIsWrittenAsABSpline() = assertSettlesSoon(Blends.fillet(rounded, arc, 0.5, "f").orThrow())

    @Test
    fun aChamferRunningOutToAPointIsWrittenAsABSpline() = assertSettlesSoon(Blends.chamfer(rounded, arc, 0.5, "c").orThrow())

    /**
     * Where the surface closes to a point, that point does not say where across the surface an edge comes to it: each such
     * edge is written with its curve on the surface, on the edge all along, and the two part where the surface closes.
     */
    private fun assertItsEdgesAreWrittenOnTheSurface(body: Body) {
        val file = StepFile.parse(StepExport.write("blended", listOf(StepSolid("blended", body)), "2026-11-10T00:00:00"))
        val written = file.ofType("SURFACE_CURVE").flatMap { entry ->
            val inSpace = StepSplines.curve(file[entry.attributes()[1]], file, 1.0)
            entry.attributes()[2].items().map { file[it].attributes() }.map { (_, surface, on) ->
                val curve = StepSplines.curve(file[file[on].attributes()[1].items().single()], file, 1.0)
                val spline = StepSplines.surface(file[surface], file, 1.0)
                for (k in 0..GRID) {
                    val at = inSpace.from + (inSpace.to - inSpace.from) * k / GRID
                    val gap = curve.point(at).let { spline.point(Vec2(it.x, it.y)) }.distanceTo(inSpace.point(at))
                    assertTrue(gap <= tolerance, "a curve on its surface is $gap mm off its edge")
                }
                surface to listOf(curve.points.first(), curve.points.last())
            }
        }
        assertTrue(written.isNotEmpty())
        for ((surface, curves) in written.groupBy({ file[it.first].id }, { it.second })) {
            assertEquals(2, curves.size, "edges coming to the point of #$surface")
            assertEquals(emptySet(), curves[0].toSet() intersect curves[1].toSet(), "the ends of #$surface's edges on it")
        }
    }

    @Test
    fun aFilletRunningOutToAPointHasItsEdgesOnItsSurface() =
        assertItsEdgesAreWrittenOnTheSurface(Blends.fillet(rounded, arc, 0.5, "f").orThrow())

    @Test
    fun aFaceClosingToNoPointIsWrittenWithoutCurvesOnIt() {
        val filleted = slanted().let { Blends.fillet(it, rim(it), 1.0, "f") }.orThrow()
        assertTrue("PCURVE" !in StepExport.write("filleted", listOf(StepSolid("filleted", filleted)), "2026-11-10T00:00:00"))
    }

    private companion object {
        const val GRID = 20
        const val REFINE = 40

        /** The most points a small blend face's B-spline takes to settle. */
        const val SETTLED = 1000L

        /** The share of its volume a solid read back may differ by: the B-splines' fit is within [tolerance]. */
        const val VOLUME = 1e-4
    }
}
