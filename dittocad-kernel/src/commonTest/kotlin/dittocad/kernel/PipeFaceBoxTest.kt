package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A pipe's face is boxed no larger than it is: a fillet's face round a slanted rim spans a quarter of its ball, and its
 * box holds it and reaches no further, so a face beside it that only touches it is not searched for where their
 * surfaces meet.
 */
class PipeFaceBoxTest {
    @Test
    fun aFilletRoundASlantedRimIsBoxedNoLargerThanItsFace() {
        val post = cylinder(RADIUS, HEIGHT)
        val slant = Frame(Vec3(-2 * RADIUS, -2 * RADIUS, TOP), Vec3.X, Vec3(0.0, cos(LEAN), sin(LEAN)))
        val slab = Solids.box(Vec3(4 * RADIUS, 6 * RADIUS, HEIGHT), "slab", slant).orThrow()
        val slanted = Booleans.subtract(post, slab).orThrow()
        val rounded = Blends.fillet(slanted, slanted.edges.filter { it.curve is Ellipse }, BALL, "f").orThrow()
        val face = rounded.faces.single { it.surface is Pipe }
        val pipe = face.surface as Pipe
        val onFace = (0..SAMPLES).flatMap { i ->
            (0..SAMPLES).map { j -> pipe.point(Vec2(pipe.spine.period!! * i / SAMPLES, TWO_PI * j / SAMPLES)) }
        }.filter { face.locate(it, Tolerance.DEFAULT) == Containment.INSIDE } + face.edges.map { it.midpoint }
        val box = face.extent
        listOf(Vec3.X, Vec3.Y, Vec3.Z).forEach { axis ->
            val (low, high) = onFace.minOf { it dot axis } to onFace.maxOf { it dot axis }
            val (from, to) = (box.min dot axis) to (box.max dot axis)
            assertTrue(from <= low + SLACK && to >= high - SLACK, "the box along $axis, $from to $to, holds the face's $low to $high")
            val said = "the box along $axis, $from to $to, reaches no further than the face's $low to $high"
            assertTrue(low - from <= GRID && to - high <= GRID, said)
        }
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 20.0
        const val TOP = 15.0
        const val LEAN = PI / 12
        const val BALL = 1.0
        const val SAMPLES = 400

        /** How far apart neighbouring sampled points of the face lie at most, which a sampled extreme may fall short by. */
        const val GRID = 0.2
        const val SLACK = 1e-7
    }
}
