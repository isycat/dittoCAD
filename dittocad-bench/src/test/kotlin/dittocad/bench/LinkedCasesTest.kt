package dittocad.bench

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.knotsKeptLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.instancingPart
import kotlin.math.PI
import kotlin.math.ulp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LinkedCasesTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "8 mm"), "4 mm")
    private val source = Part(name = "Plate").adding("plate", plate).first
    private val document = Document.of(source).instancingPart(source.id, "Copy", Transform.translation(Vec3.X * 30.0)).first
    private val runner = Running(document, Evaluator(), HUNG_LEAST_MS)
    private val drag = FaceMoveCorpus.Case(0, "Copy", "F1.top", "Plane", 1.0, null, 0, true, emptyMap())

    private fun volumes(case: FaceMoveCorpus.Case): Pair<Double, Double> {
        val line = runner.line(case)
        assertEquals("OK", line[1], line.toString())
        return line[4] as Double to line[5] as Double
    }

    private fun checkBoth(case: FaceMoveCorpus.Case, expected: Double) {
        val copy = volumes(case)
        assertEquals(volumes(case.copy(part = source.name)), copy)
        assertEquals(320.0, copy.first, copy.first.ulp)
        assertEquals(expected, copy.second, expected.ulp)
    }

    private fun twoSources(): Running {
        val (both, other) = document.addingPart("Thin")
        val thin = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "8 mm"), "2 mm")
        return Running(both.updatingPart(other) { it.adding("plate", thin).first }, Evaluator(), HUNG_LEAST_MS)
    }

    @Test
    fun theNameIndexIsReusedUntilTheSourceChanges() {
        val run = twoSources()
        val body = run.evaluator.evaluate(run.document, source.id).bodies.values.single().laidOut()
        val top = FaceName(drag.face)
        val original = drag.copy(part = source.name)
        for (count in listOf(10, 1_000)) {
            val same = List(count) { if (it % 2 == 0) drag else original }
            var previous = emptyList<Face>()
            var indexes = 0
            run.sequentially(same + drag.copy(part = "Thin") + drag) {
                val found = body.facesAnswering(top)
                assertEquals(1, found.size)
                if (found !== previous) indexes++
                previous = found
            }
            assertEquals(3, indexes, "one index per source run")
        }
    }

    @Test
    fun sequentialCasesKeepTheirResultsAcrossPartChanges() {
        val run = twoSources()
        val original = drag.copy(part = source.name)
        val cases = listOf(drag, original, drag.copy(part = "missing"), drag.copy(part = "Thin"), drag)
        val expected = twoSources()
        val results = ArrayList<List<Any>>()
        run.sequentially(cases) { results += run.line(it) }
        assertEquals(cases.map { expected.line(it).withoutTime() }, results.map { it.withoutTime() })
        assertEquals(listOf("OK", "OK", MISSING, "OK", "OK"), results.map { it[1] })
        val volumes = results.mapNotNull { it[5] as? Double }
        val wanted = listOf(400.0, 400.0, 240.0, 400.0)
        assertEquals(wanted.size, volumes.size)
        wanted.zip(volumes).forEach { (volume, actual) -> assertEquals(volume, actual, volume.ulp) }
    }

    private fun List<Any>.withoutTime() = take(2) + drop(3)

    @Test
    fun independentCasesReleaseTracedCurvesOnTheWorker() {
        val upright = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Z), 5.0)
        val across = Cylinder(Frame.fromZ(Vec3.Y, Vec3.X), 3.0)
        for (case in listOf(drag, drag.copy(part = "missing"), drag)) {
            assertIs<SurfaceIntersection.Curves>(intersect(upright, across, Tolerance.DEFAULT))
            assertTrue(knotsKeptLately() > 0L)
            val actual = runner.line(case)
            assertEquals(if (case == drag) "OK" else MISSING, actual[1])
            assertEquals(0L, knotsKeptLately())
        }
    }

    @Test
    fun aDragOfTheCopyIncreasesTheThickness() = checkBoth(drag, 400.0)

    @Test
    fun aFilletOnTheCopyRemovesMaterial() {
        val round = drag.copy(op = FaceMoveCorpus.CREATE, other = "F1.side0")
        checkBoth(round, 320.0 - 10.0 * (1.0 - PI / 4))
    }
}
