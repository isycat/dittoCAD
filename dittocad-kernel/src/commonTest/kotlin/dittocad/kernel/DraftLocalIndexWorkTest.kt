package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.CarriedRounds
import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.RoundReading
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.filletsAmong
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DraftLocalIndexWorkTest {
    private val fit = Tolerance.DEFAULT

    private class Reads(private val faces: List<Face>) : AbstractList<Face>() {
        var count = 0
            private set
        override val size: Int get() = faces.size

        override fun get(index: Int): Face {
            count++
            return faces[index]
        }
    }

    @Test
    fun filletsAmongAndDraftShapesSharpDoNotWalkUnrelatedFacesAcrossScale() {
        val reads = listOf(10, 1000).map { count ->
            val block = box(10.0, 10.0, 10.0)
            val edge = block.edges.first {
                it.startVertex.position.z > 9.0 && it.endVertex.position.z > 9.0 && it.midpoint.x > 9.0
            }
            val filleted = Blends.fillet(block, listOf(edge), 1.5, "fillet", fit).orThrow()
            val round = filleted.faces.single { it.surface is Cylinder }
            val flat = filleted.faces.first { it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 0.5 }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val backing = Reads(filleted.faces + others)
            val body = Body(backing)
            // Warm carried maps once before the draft queries.
            (round.edges + flat.edges).forEach(body::facesOn)
            body.faceCalled(round.name)
            body.faceCalled(flat.name)
            fit.over(body)
            val before = backing.count
            assertEquals(listOf(round.name), body.filletsAmong(setOf(round.name), fit))
            val sharpOnFlat = DraftShapes(body, setOf(flat.name), ANGLE, Frame.WORLD, fit).sharp
            assertFalse(sharpOnFlat)
            backing.count - before
        }
        assertEquals(listOf(0, 0), reads)
    }

    @Test
    fun carriedRoundsPastDoesNotWalkUnrelatedFacesAcrossScale() {
        val reads = listOf(10, 1000).map { count ->
            val block = box(10.0, 10.0, 10.0)
            val edge = block.edges.first {
                it.startVertex.position.z > 9.0 && it.endVertex.position.z > 9.0 && it.midpoint.x > 9.0
            }
            val filleted = Blends.fillet(block, listOf(edge), 1.5, "fillet", fit).orThrow()
            val roundFace = filleted.faces.single { it.surface is Cylinder }
            val round = RoundReading.roundOf(filleted, roundFace.name, fit)!!
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val backing = Reads(filleted.faces + others)
            val body = Body(backing)
            roundFace.edges.forEach(body::facesOn)
            val axis = (roundFace.surface as Cylinder).frame
            val before = backing.count
            val (low, high) = CarriedRounds(body, fit).past(round, roundFace, axis, 0.0..10.0)
            assertEquals(0.0, low)
            assertEquals(0.0, high)
            backing.count - before
        }
        assertEquals(listOf(0, 0), reads)
    }

    @Test
    fun draftShapesCheckedReadsZeroUnrelatedFacesOnCarriedResult() {
        val reads = listOf(10, 1000).map { count ->
            val block = box(10.0, 10.0, 10.0)
            val wall = block.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).x > 0.5 }
            val draftedLocal = Shells.draft(block, setOf(wall.name), ANGLE, Frame.WORLD, fit).orThrow()
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val backing = Reads(block.faces + others)
            val body = Body(backing)
            wall.edges.forEach(body::facesOn)
            body.faceCalled(wall.name)
            body.faceTree
            body.shelledHeld.value
            fit.over(body)
            val made = carriedBody(body, block.faces.associateWith { emptyList() }, draftedLocal.faces)
            val before = backing.count
            val shapes = DraftShapes(body, setOf(wall.name), ANGLE, Frame.WORLD, fit)
            assertTrue(shapes.sharp)
            shapes.checked(made)
            backing.count - before
        }
        assertEquals(listOf(0, 0), reads)
    }

    private companion object {
        const val ANGLE = 3.0 * PI / 180.0
    }
}
