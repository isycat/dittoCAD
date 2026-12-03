package dittocad.model

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.FaceReference
import dittocad.model.evaluation.planeOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A block with a step cut down from its top, the step's floor moved up flush with the top: the two are one face again,
 * under one of their names. What stands on the other, as a sketch drawn on it, still finds its plane: the face it became
 * one with answers to its name.
 */
class MergedFacePlaneTest {
    private fun stepped(): Body = Booleans.subtract(
        Solids.box(Vec3(WIDE, LONG, TOP), "block").orThrow(),
        Solids.box(Vec3(WIDE, LONG + 2.0, 2.0), "step", Frame(Vec3(WIDE / 2, -1.0, TOP - STEP), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    @Test
    fun aSketchOnAFaceMadeOneWithAnotherFindsItsPlane() {
        val body = stepped()
        val up = { face: Face -> face.surface is Plane && face.normalAt(face.edges.first().midpoint).z > 1 - NEAR }
        val floor = body.faces.single { up(it) && it.bounds.center.z < TOP - NEAR }
        val top = body.faces.single { up(it) && it.bounds.center.z > TOP - NEAR }
        val flush = Shells.moveFace(body, floor.name, STEP).orThrow()
        assertEquals(6, flush.faces.size, "a plain block")
        listOf(floor, top).forEach { face ->
            val frame = assertNotNull(planeOf(FaceReference(face.name.value), listOf(flush)), "the plane of ${face.name.value}")
            assertTrue(abs(abs((frame.x cross frame.y).z) - 1) <= NEAR, "flat across the top")
            assertTrue(abs(frame.origin.z - TOP) <= NEAR, "at the top")
        }
    }

    private companion object {
        const val WIDE = 10.0
        const val LONG = 6.0
        const val TOP = 4.0
        const val STEP = 1.0
        const val NEAR = 1e-9
    }
}
