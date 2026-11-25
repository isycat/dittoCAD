package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.FaceSide
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.touchingOnlyAt
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A fillet's ball rolling past a round it only grazes, as the cat door handle's inner rim fillet passes the cavity's
 * bottom round: the two tubes touch from outside at one point and part as slowly as the square of the way from it.
 * Their faces share that point alone, shown from their spines' distance in a few hundred boxes of the spines'
 * parameters, where a search of the faces' patches finds nothing to rule out loops about the touch.
 */
class TubesTouchingTest {
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
    private val round = Pipe(Circle(frame, ROUND_SPINE), ROUND, Plane(frame), 0.0)
    private val touch = Vec3(ROUND_SPINE + ROUND, 0.0, 0.0)

    private fun ball(gap: Double): Pipe {
        val path = Circle(Frame(Vec3(-OFF_CENTRE, 0.0, 0.0), Vec3.X, Vec3.Y), ROUND_SPINE + ROUND + BALL + OFF_CENTRE + gap)
        return Pipe(path, BALL, Plane(frame), 0.0)
    }

    private val box = Aabb(Vec3(-SIZE, -SIZE, -SIZE), Vec3(SIZE, SIZE, SIZE))

    private fun side(pipe: Pipe) = FaceSide(pipe, Vec2(-STRETCH, 0.0), Vec2(STRETCH, 2 * PI), box, emptyList()) { true }

    @Test
    fun tubesTouchingFromOutsideShareTheTouchAlone() {
        val before = TracingWork.touchBoxes
        assertTrue(touchingOnlyAt(side(round), side(ball(0.0)), listOf(touch), FINE), "the tubes share only $touch")
        val boxes = TracingWork.touchBoxes - before
        assertTrue(boxes <= MOST_BOXES, "$boxes boxes of the spines' parameters were bounded")
    }

    @Test
    fun tubesCrossingBesideWhereTheyWouldTouchAreNotTakenToTouch() {
        assertFalse(touchingOnlyAt(side(round), side(ball(-CROSSING)), listOf(touch), FINE), "the tubes cross")
    }

    @Test
    fun tubesApartShareNothing() {
        assertTrue(touchingOnlyAt(side(round), side(ball(CROSSING)), emptyList(), FINE), "the tubes stay apart")
    }

    private companion object {
        const val ROUND_SPINE = 6.0
        const val ROUND = 4.0
        const val BALL = 1.6
        const val OFF_CENTRE = 0.01
        const val STRETCH = 0.5
        const val SIZE = 20.0
        const val FINE = 1e-5

        /** How far inside touching the crossing ball's spine runs, and outside it the parted one's: a thousandth of a millimetre. */
        const val CROSSING = 1e-3

        /** The most boxes for the touching tubes: 799 measured. */
        const val MOST_BOXES = 1_000L
    }
}
