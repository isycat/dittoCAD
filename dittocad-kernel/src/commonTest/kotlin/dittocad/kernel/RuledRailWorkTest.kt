package dittocad.kernel

import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.CurveContact
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer's face along a rim whose section changes along it, a slanted top meeting a round upright in an ellipse:
 * each point of its two cuts is a search, and a trace across the face asks
 * for its points, its bends and its parameters again and again. The searches counted for each ask stay within what
 * the ask needs, whatever the machine.
 */
class RuledRailWorkTest {
    private val slant = 15.0 * PI / 180.0
    private val top = Plane(Frame(Vec3.ZERO, Vec3(cos(slant), 0.0, sin(slant)), Vec3.Y))
    private val upright = Cylinder(Frame.WORLD, RADIUS)
    private val rim = Ellipse(Frame(Vec3.ZERO, Vec3(cos(slant), 0.0, sin(slant)), Vec3.Y), RADIUS / cos(slant), RADIUS)

    /** The cut on [surface] beside the rim, on the side toward [inside] from the rim's point at the start. */
    private fun cut(surface: dittocad.kernel.geometry.Surface, inside: Vec3) = listOf(1.0, -1.0)
        .map { NormalFoot(rim, surface, DISTANCE, it) }
        .first { ((it.point(0.0) - rim.point(0.0)) dot inside) > 0.0 }

    private val onTop = cut(top, -Vec3.X)
    private val onUpright = cut(upright, -Vec3.Z)
    private val face = Ruled(onTop, onUpright)

    /** Points a little off the face along a run across it, as a trace steps. */
    private val steps = (0 until STEPS).map { k ->
        val uv = Vec2(START + k * STEP, 0.3 + 0.4 * k / STEPS)
        face.point(uv) + face.normal(uv) * OFF
    }

    private fun feet(work: () -> Unit): Long = RuledWork.feet.let { before ->
        work()
        RuledWork.feet - before
    }

    /** Points about the face as a search's cells ask its bends about them, a grid across it and a little off it. */
    private val about = (0 until ABOUT_ALONG).flatMap { i ->
        (0..ABOUT_ACROSS).map { j ->
            val uv = Vec2(START + i * ABOUT_STEP, j.toDouble() / ABOUT_ACROSS)
            face.point(uv) + face.normal(uv) * OFF
        }
    }

    @Test
    fun bendsAskedAboutManyPointsSolveEachCutOnceForTheFace() {
        val searched = feet { about.forEach { face.parameters(it) } }
        val asked = feet { about.forEach { face.bendBound(it, REACH) } } - searched
        // Each ruling of the face's grid solved on both cuts at the parameter and a small step either side, once,
        // beyond the searches for the points themselves.
        assertTrue(asked <= TABLE_FEET, "${about.size} bend bounds solved the cuts $asked times")
    }

    /** A side of the cutter standing on the cut along the top, square to the chord between the two cuts. */
    private val side = ChordSide(onTop, onUpright, rim, false, LIFT, 0.0..2 * PI)

    @Test
    fun aPointsParameterOnACuttersSideSolvesTheCutsFewTimes() {
        val asked = (0 until STEPS).map { k ->
            val t = START + k * STEP * 20
            val tangent = side.derivative(t).normalized()
            val off = (tangent cross Vec3.Z).normalized() * DISTANCE + Vec3.Z * (DISTANCE * 0.5)
            val p = side.point(t) + off
            val found = feet { side.parameter(p) }
            val u = side.parameter(p)
            assertTrue(abs((p - side.point(u)) dot side.derivative(u).normalized()) <= 1e-9, "$p is found square to the side")
            found
        }
        assertTrue(asked.sum() <= SIDE_FEET * STEPS, "$STEPS points' parameters on the side solved the cuts ${asked.sum()} times")
    }

    @Test
    fun aPointAChamfersWidthOffTheFaceIsFoundInFewSteps() {
        val far = (0 until STEPS).map { k ->
            val uv = Vec2(START + k * STEP * 20, 0.5)
            face.point(uv) + face.normal(uv) * DISTANCE
        }
        val before = RuledWork.steps
        far.forEach { p ->
            val uv = face.parameters(p)
            assertTrue(abs(face.point(uv).distanceTo(p) - DISTANCE) <= 1e-9, "$p is found at its foot on the face")
        }
        val steps = RuledWork.steps - before
        assertTrue(steps <= FAR_STEPS * STEPS, "$STEPS points a chamfer's width off took $steps steps")
    }

    @Test
    fun aRulingsRatesSolveEachCutsTangentOnce() {
        val before = RuledWork.rates
        (0 until STEPS).forEach { k ->
            val u = START + k * STEP
            face.derivatives(Vec2(u, 0.5))
            side.derivative(u)
        }
        val rates = RuledWork.rates - before
        // One for each cut at each ruling; five before, the side asking its contact twice and either cut again.
        assertTrue(rates <= 2L * STEPS, "$STEPS rulings and the side over them solved the cuts' tangents $rates times")
    }

    @Test
    fun aPointsParametersSolveEachCutFewTimes() {
        face.parameters(steps.first())
        val asked = feet { steps.drop(1).forEach { face.parameters(it) } }
        assertTrue(asked <= PARAMETER_FEET * (STEPS - 1), "${STEPS - 1} points' parameters solved the cuts $asked times")
        steps.forEach { p ->
            val uv = face.parameters(p)
            assertTrue(face.point(uv).distanceTo(p) <= OFF * (1 + 1e-6), "$p is found at its foot on the face")
        }
    }

    private fun steps(work: () -> Unit): Long = RuledWork.steps.let { before ->
        work()
        RuledWork.steps - before
    }

    /** The face made for a quarter of the rim, searched no further than a quarter of that past either end. */
    private val quarter = Ruled(onTop, onUpright, 0.0..PI / 2)

    @Test
    fun aPointPastWhereTheFaceRunsIsFoundOnItsLastRulingInFewSteps() {
        val end = PI / 2 * (1.0 + 0.25)
        val past = (0 until STEPS).map { k -> face.point(Vec2(end + 0.1 + k * STEP * 5, 0.5)) + Vec3.Z * OFF }
        val taken = steps {
            past.forEach { p ->
                val uv = quarter.parameters(p)
                assertTrue(abs(uv.x - end) <= 1e-12, "$p is held at the end of the stretch searched, not at ${uv.x}")
                val ruling = quarter.derivatives(uv).second
                assertTrue(abs((p - quarter.point(uv)) dot ruling.normalized()) <= 1e-9, "$p is found at its nearest along that ruling")
            }
        }
        assertTrue(taken <= PAST_STEPS * STEPS, "$STEPS points past the face took $taken steps")
    }

    @Test
    fun aLineFarFromTheFaceIsNotSearchedForAlongItsLength() {
        val far = Line(Vec3(0.0, 0.0, FAR), Vec3.X)
        var met: CurveContact? = null
        val taken = steps { met = curveSurfaceContact(far, -FAR, FAR, quarter, Tolerance.DEFAULT) }
        assertEquals(CurveContact.NONE, met)
        assertTrue(taken <= FAR_LINE_STEPS, "a line ${FAR.toInt()} mm off the face took $taken steps")
    }

    /** The cutter's side between its far curve and the cut along the top, the far curve first, as a cutter makes it. */
    private val sideFace = Ruled(side, onTop, 0.0..PI / 2)

    @Test
    fun aPointsParametersOnACuttersSideFaceSolveTheCutsFewTimes() {
        val off = (0 until STEPS).map { k ->
            val uv = Vec2(START + k * STEP * 20, 0.5)
            sideFace.point(uv) + sideFace.normal(uv) * OFF
        }
        val asked = feet {
            off.forEach { p ->
                val uv = sideFace.parameters(p)
                assertTrue(abs(sideFace.point(uv).distanceTo(p) - OFF) <= 1e-9, "$p is found at its foot on the face")
            }
        }
        assertTrue(asked <= SIDE_FACE_FEET * STEPS, "$STEPS points' parameters on the side's face solved the cuts $asked times")
    }

    private companion object {
        const val RADIUS = 6.0
        const val DISTANCE = 1.5
        const val STEPS = 40
        const val START = 0.3
        const val STEP = 0.002
        const val OFF = 0.05
        const val REACH = 0.2
        const val LIFT = 2.0
        const val ABOUT_ALONG = 40
        const val ABOUT_ACROSS = 10
        const val ABOUT_STEP = 0.01

        /** 257 rulings, each solved on both cuts at it and a small step either side: 1,542; 13,200 before, 30 for each point. */
        const val TABLE_FEET = 1_600L

        /** 340 measured for 40 points; 1,384 before, by steps along the tangent alone. */
        const val SIDE_FEET = 12L

        /** 172 measured for 40 points; 320 before, each stopped unsettled at eight. */
        const val FAR_STEPS = 6L
        const val PARAMETER_FEET = 14L
        const val FAR = 40.0

        /** 4 measured; 2,185 before, the line asked at 1,528 places along it, each a search of up to eight steps. */
        const val FAR_LINE_STEPS = 20L

        /** 80 measured for 40 points; before, each ran eight steps unsettled and was searched again from its cold start. */
        const val PAST_STEPS = 3L

        /** 320 measured for 40 points; 626 before, each start found the far curve's nearest by its own search. */
        const val SIDE_FACE_FEET = 10L
    }
}
