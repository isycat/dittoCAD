package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LoftPipeExportTest {
    @Test
    fun aRoundThatMeetsItsNeighbourAndThenTheWall() = roundTrip(100.0, 60.0, 15.0)

    @Test
    fun aRoundThatMeetsItsNeighbourAllTheWayAcross() = roundTrip(40.0, 40.0, 8.0)

    private fun roundTrip(width: Double, depth: Double, radius: Double) {
        val foot = Profile.rectangle(width, depth, Vec2(-width / 2, -depth / 2))
        val top = Frame(Vec3.Z * 20.0, Vec3.X, Vec3.Y)
        val loft = Solids.loft(
            listOf(LoftSection.Planar(foot, Frame.WORLD), LoftSection.Planar(Profile.circle(radius), top)),
            "loft",
        ).orThrow()
        val rim = loft.facesCalled(FaceName("loft.end")).single().edges
        val body = Blends.fillet(loft, rim, 4.0, "round").orThrow()
        val rounds = body.faces.filter { it.surface is Pipe }
        assertEquals(4, rounds.size)
        val before = SurfaceFitWork.points
        val text = StepExport.write("loft", listOf(StepSolid("loft", body)), "2026-11-10T00:00:00")
        val points = SurfaceFitWork.points - before
        val file = StepFile.parse(text)
        val limit = rounds.sumOf { checkRound(file, it) }
        assertTrue(points in 1L..limit, "$points section ends worked out, expected at most $limit")
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings.map { it.message })
        assertEquals(body.faces.size, read.body.faces.size)
    }

    private fun checkRound(file: StepFile, face: Face): Long {
        val entry = file.ofType("ADVANCED_FACE").single { it.attributes()[0].text() == face.name.value }
        assertEquals(face.forward, entry.attributes()[3].flag())
        val spline = StepSplines.surface(file[entry.attributes()[2]], file, 1.0)
        assertEquals(2, spline.degreeV)
        assertTrue(assertNotNull(spline.weights).all { row -> row.all { it > 0.0 } })
        face.edges.forEach { edge ->
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).forEach { p ->
                val gap = p.distanceTo(spline.point(spline.parameters(p)))
                assertTrue(gap <= StepExport.APPROXIMATION, "${face.name} misses $p by $gap mm")
            }
        }
        val pipe = face.surface as Pipe
        checkSpans(pipe, spline)
        // Each end once per site, halfway to the next site and at each join in the path.
        return 2L * (spline.net.size * 2 - 1 + (pipe.spine as IntersectionCurve).knots.size)
    }

    private fun checkSpans(pipe: Pipe, spline: BSplineSurface) {
        spline.knotsU.distinct().zipWithNext().forEach { (a, b) ->
            listOf(0.0, 0.5, 1.0).forEach { v ->
                val uv = Vec2((a + b) / 2, v)
                val point = spline.point(uv)
                val original = pipe.parameters(point)
                val gap = point.distanceTo(pipe.point(original))
                assertTrue(gap <= StepExport.APPROXIMATION, "the round strays $gap mm at $uv")
                assertTrue((spline.normal(uv) dot pipe.normal(original)) > 0.0, "the round turns over at $uv")
            }
        }
    }
}
