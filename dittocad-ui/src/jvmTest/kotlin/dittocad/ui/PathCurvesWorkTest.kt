package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The curve under the pointer while a field waits for curves is found from the curves whose boxes project near it
 * ([PathCurves]), never by projecting every curve of every sketch: the same pointer among 4 sketches and among 200
 * projects as many curves, counted, and finds what projecting every curve finds, at every place asked.
 */
class PathCurvesWorkTest {
    private val camera = Camera(Vec3(0.0, 15.0, 0.0), 120.0, -PI / 2, PI / 3)
    private val size = 800 to 600

    /** [count] sketches side by side, each an upright line and a circle beside it. */
    private fun session(count: Int): Session {
        val part = (0 until count).fold(Part()) { part, i ->
            val x = i * APART
            val sketch = SketchDefinition(
                points = listOf(
                    SketchPoint(SketchPointId("P1"), x, 0.0),
                    SketchPoint(SketchPointId("P2"), x, 30.0),
                    SketchPoint(SketchPointId("P3"), x + 10, 10.0),
                ),
                curves = listOf(
                    SketchCurve.Line(SketchCurveId("C4"), SketchPointId("P1"), SketchPointId("P2")),
                    SketchCurve.Circle(SketchCurveId("C5"), SketchPointId("P3"), 3.0),
                ),
                nextId = 6,
            )
            part.adding("sketch $i", SketchFeature(sketch)).first
        }
        return Session(part, "paths")
    }

    private fun pixelOf(point: Vec3): Offset =
        assertNotNull(camera.project(point, size.first, size.second)).pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    @Test
    fun regionPickingChecksOnlyTheSketchUnderThePointer() {
        val at = pixelOf(Vec3(10.0, 10.0, 0.0))
        listOf(10, 1_000).forEach { count ->
            val session = session(count)
            var checked = 0
            val candidates = session.pathCurves().sketchesAt(camera, size, at) {
                checked++
                session.sketchShown(it)
            }
            val first = session.part.features.first().id
            assertEquals(listOf(first), candidates)
            assertEquals(first, regionsUnder(session, camera, size, at).single().sketch)
            assertEquals(1, checked, "sketches checked among $count")
        }
    }

    @Test
    fun aHoldOnlyProjectsCurvesAndChecksRegionsNearThePointer() {
        val at = pixelOf(Vec3(0.0, 15.0, 0.0))
        fun work(count: Int): Pair<Long, Int> {
            val session = session(count)
            val aim = Aim(session.scene, Picking(session.scene), camera, size, REACH)
            val paths = session.pathCurves()
            val before = PathCurves.projected
            val curves = paths.under(aim, at, REACH, session::sketchShown)
            assertEquals("C4", curves.single().curve.value)
            val candidates = paths.sketchesAt(camera, size, at, session::sketchShown)
            assertEquals(curves.single().sketch, candidates.single())
            return PathCurves.projected - before to candidates.size
        }
        assertEquals(work(10), work(1_000))
    }

    @Test
    fun theCurveUnderThePointerProjectsAsManyCurvesAmongFewSketchesAsAmongMany() {
        val at = pixelOf(Vec3(0.0, 15.0, 0.0))
        fun projected(count: Int): Long {
            val session = session(count)
            session.pathCurves()
            val before = PathCurves.projected
            val found = curveAt(session, camera, size, at, REACH)
            assertEquals("C4", found?.curve?.value, "the line under the pointer among $count sketches")
            return PathCurves.projected - before
        }
        val few = projected(4)
        val many = projected(200)
        assertEquals(few, many, "curves projected among 4 sketches and among 200")
        assertTrue(few <= 2, "only the curves near the pointer are projected: $few")
    }

    @Test
    fun theCurveFoundIsTheOneProjectingEveryCurveFinds() {
        val session = session(12)
        val curves = session.pathCurves().all
        var found = 0
        for (x in -40..600 step 9) {
            for (y in 0..40 step 3) {
                val at = pixelOf(Vec3(x.toDouble(), y.toDouble(), 0.0))
                val everyCurve = curves.mapNotNull { (key, points) ->
                    points.mapNotNull { point -> camera.project(point, size.first, size.second)?.pixel }
                        .map { Offset(it.x.toFloat(), it.y.toFloat()) }
                        .zipWithNext().minOfOrNull { (a, b) -> distance(at, a, b) }?.takeIf { it <= REACH }?.let { key to it }
                }.minByOrNull { it.second }?.first
                assertEquals(everyCurve, curveAt(session, camera, size, at, REACH), "at ($x, $y)")
                if (everyCurve != null) found++
            }
        }
        assertTrue(found > 0, "some places asked lie on a curve")
    }

    private fun distance(point: Offset, a: Offset, b: Offset): Float {
        val along = b - a
        val length = along.getDistanceSquared()
        if (length == 0f) return (point - a).getDistance()
        val t = (((point - a).x * along.x + (point - a).y * along.y) / length).coerceIn(0f, 1f)
        return (point - (a + along * t)).getDistance()
    }

    private companion object {
        const val APART = 50.0
        const val REACH = 8f
    }
}
