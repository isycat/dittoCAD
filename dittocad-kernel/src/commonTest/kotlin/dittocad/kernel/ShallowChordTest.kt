package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShallowChordTest {
    private val radius = 4.0
    private val pin = cylinder(radius, 5.0, name = "bar")

    private fun plate(depth: Double): Body {
        val slab = box(10.0, 2.0, 4.0, Vec3(-5.0, radius - depth, 3.0), "side")
        val faces = slab.faces.map { face ->
            if (face.name.value != "side.top") return@map face
            val top = (face.surface as Plane).frame
            val lifted = Plane(Frame(top.origin + Vec3.Z * 0.0005, top.x, top.y))
            Face(lifted, face.forward, face.loops, face.name)
        }
        return Body(faces)
    }

    private fun overlap(body: Body, depth: Double): Long {
        val before = BooleanWork.edgePairs
        val made = Booleans.intersect(body, pin).orThrow()
        val pairs = BooleanWork.edgePairs - before
        val d = radius - depth
        val area = radius * radius * acos(d / radius) - d * sqrt(radius * radius - d * d)
        assertEquals(4, made.faces.size)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(2 * area, MassProperties.of(made).volume, 1e-12)
        return pairs
    }

    @Test
    fun twoCrossingsRemainDistinctWithinTheFitOfAnotherFace() {
        for (depth in listOf(0.0002, 0.0005, 0.0009, 0.0011)) overlap(plate(depth), depth)
        assertTrue(Booleans.intersect(plate(0.0), pin).orThrow().isEmpty)
    }

    @Test
    fun onlyEdgesAtThePinAreAskedForCrossings() {
        fun pairs(count: Int): Long {
            val far = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(plate(0.0005).faces + far.flatMap { it.faces })
            return overlap(stock, 0.0005)
        }
        val small = pairs(10)
        assertTrue(small > 0)
        assertEquals(small, pairs(1000))
    }
}
