package dittocad.kernel

import dittocad.kernel.construct.BoreTeeth
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class BoreTeethTest {
    private fun blank(): Body {
        val pitch = 2 * PI / COUNT
        val half = 2 * asin(RADIUS / (2 * BORE))
        val axis = Vec2(0.0, 0.0)
        fun at(angle: Double) = Vec2(BORE * cos(angle), BORE * sin(angle))
        val first = at(-half)
        val pieces = (0 until COUNT).flatMap { i ->
            val end = if (i + 1 == COUNT) first else at((i + 1) * pitch - half)
            listOf(
                Segment.ArcTo(at(i * pitch + half), at(i * pitch), false),
                Segment.ArcTo(end, axis, true),
            )
        }
        val hole = ProfileLoop.Path(first, pieces).reversed()
        val profile = Profile(ProfileLoop.Round(axis, 5.0), listOf(hole))
        return Solids.extrude(profile, Frame.WORLD, HEIGHT, "hub").orThrow()
    }

    private fun tooth(body: Body) = body.faces.first { face ->
        val cylinder = face.surface as? Cylinder
        cylinder != null && face.forward && cylinder.radius < BORE
    }

    @Test
    fun bothNeighboursTrimAtTheNewCircleAndTheBoreContinuesAcrossALostTooth() {
        val original = blank()
        val selected = tooth(original)
        val before = checkedProperties(original).volume
        val widened = Shells.moveFace(original, selected.name, DISTANCE).orThrow()
        // The circular segments between the two new intersections and the three original teeth.
        assertNear(1.6224404666788983, checkedProperties(widened).volume - before)
        val side = assertNotNull(widened.faceCalled(selected.name))
        assertNear(RADIUS + DISTANCE, (side.surface as Cylinder).radius)
        val lost = Shells.moveFace(original, selected.name, -DISTANCE).orThrow()
        assertNear(-0.3753140766442882, checkedProperties(lost).volume - before)
        assertNull(lost.faceCalled(selected.name))
        assertEquals(original.faces.size - 2, widened.faces.size)
        assertEquals(original.faces.size - 2, lost.faces.size)
    }

    @Test
    fun onlyTheBoreAndTheTwoNextTeethAreAsked() {
        val original = blank()
        for (shift in listOf(DISTANCE, -DISTANCE)) {
            val small = visits(original, tooth(original), shift, 10)
            assertEquals(small, visits(original, tooth(original), shift, 1000))
        }
    }

    private fun visits(original: Body, seed: Face, shift: Double, count: Int): Int {
        val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
        val model = Body(original.faces + far)
        var seen = 0
        val change = BoreTeeth(model, Tolerance.DEFAULT) {
            seen++
            model.facesOn(it)
        }
        val made = assertNotNull(change.moved(seed.name, shift))
        assertSame(far.last(), made.faceCalled(far.last().name))
        return seen
    }

    private companion object {
        const val BORE = 3.0
        const val RADIUS = 0.35
        const val HEIGHT = 2.0
        const val DISTANCE = 0.5
        const val COUNT = 18
    }
}
