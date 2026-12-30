package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftThrough
import dittocad.kernel.construct.DraftThroughWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.mergeAcrossChanged
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftThroughWorkTest {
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

    private fun pocketedBlock(): Pair<Body, Face> {
        val block = box(20.0, 20.0, 10.0)
        val pocket = Solids.extrude(
            Profile.rectangle(4.0, 4.0, Vec2(10.0, 8.0)),
            Frame(Vec3(0.0, 0.0, 9.0), Vec3.X, Vec3.Y),
            2.0,
            "pocket",
        ).orThrow()
        val stock = Booleans.subtract(block, pocket).orThrow()
        val top = stock.faces.single {
            it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 && it.edges.first().midpoint.z > 9.5
        }
        return stock to top
    }

    @Test
    fun leavesFloorDoesNotWalkUnrelatedVerticesAcrossScale() {
        val reads = listOf(10, 1000).map { count ->
            val (local, top) = pocketedBlock()
            val pocketFaces = local.faces.filter { it.name.value.startsWith("pocket") }
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + it * 2.0), "far$it").faces }
            val backing = Reads(local.faces + others)
            val body = Body(backing)
            // Warm carried indexes once before the edit, matching any indexed solid.
            top.edges.forEach(body::facesOn)
            body.faceTree
            val made = carriedBody(body, pocketFaces.associateWith { emptyList() }, emptyList())
            val normal = Vec3(sin(STEEP), 0.0, cos(STEEP))
            val tilted = Plane(Frame.fromZ(Vec3(0.0, 0.0, 10.0), normal))
            val before = backing.count
            DraftThrough(body, top, fit).instead(made, tilted, true)
            backing.count - before
        }
        assertEquals(listOf(0, 0), reads)
    }

    @Test
    fun mergeAcrossChangedReturnsSameBodyWithZeroUnrelatedReadsWhenNothingChanged() {
        val reads = listOf(10, 1000).map { count ->
            val stock = box(4.0, 4.0, 4.0)
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "far$it").faces }
            val backing = Reads(stock.faces + others)
            val body = Body(backing)
            val made = carriedBody(body, emptyMap(), emptyList())
            val before = backing.count
            assertSame(made, body.mergeAcrossChanged(made, fit))
            backing.count - before
        }
        assertEquals(listOf(0, 0), reads)
    }

    @Test
    fun draftThroughDeduplicatesCoplanarWallLimits() {
        val base = box(16.0, 20.0, 4.0, name = "base")
        val post1 = box(4.0, 6.0, 10.0, Vec3(16.0, 0.0, 0.0), "post1")
        val post2 = box(4.0, 6.0, 10.0, Vec3(16.0, 14.0, 0.0), "post2")
        val stock = Booleans.union(Booleans.union(base, post1).orThrow(), post2).orThrow()
        val floor = stock.faces.single {
            it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 && it.edges.first().midpoint.z < 5.0
        }
        val normal = Vec3(sin(ANGLE), 0.0, cos(ANGLE))
        val tilted = Plane(Frame.fromZ(Vec3(0.0, 0.0, 4.0), normal))
        val before = DraftThroughWork.deduplicatedLimits
        DraftThrough(stock, floor, fit).withoutWalls(tilted, true)
        assertTrue(DraftThroughWork.deduplicatedLimits - before > 0L)
    }

    private companion object {
        const val ANGLE = 5.0 * PI / 180.0
        const val STEEP = 15.0 * PI / 180.0
    }
}
