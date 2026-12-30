package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.EdgeFlips
import dittocad.kernel.construct.EdgeMerges
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EdgeMergesWorkTest {
    private fun notchedCylinder(): Body {
        val cyl = Solids.cylinder(CYL_RADIUS, CYL_HEIGHT, "cyl").orThrow()
        val notch = Solids.box(
            Vec3(NOTCH_X, NOTCH_Y, NOTCH_Z),
            "notch",
            Frame(Vec3(NOTCH_OX, -NOTCH_Y / 2.0, NOTCH_OZ), Vec3.X, Vec3.Y),
        ).orThrow()
        return Booleans.subtract(cyl, notch, Tolerance.DEFAULT).orThrow()
    }

    private fun withUnrelatedBoxes(base: Body, count: Int): Body {
        val boxes = (0 until count).flatMap { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", Frame(Vec3(OFFSET_X + i * SPACING, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow().faces
        }
        val raw = Body(base.faces + boxes)
        return carriedBody(raw, emptyMap(), emptyList())
    }

    @Test
    fun edgeMergesKeepsUnchangedFacesAndScalesLocally() {
        fun measured(unrelated: Int): Pair<Long, Int> {
            val stock = withUnrelatedBoxes(notchedCylinder(), unrelated)
            val mergeable = stock.edges.first { edge ->
                stock.facesOn(edge).none { it.surface is Cylinder } &&
                    EdgeMerges.mergeable(edge, stock.facesOf, stock.facesAt)
            }
            val readsBefore = FaceReads.faces
            val merged = EdgeMerges(stock, listOf(mergeable), Tolerance.DEFAULT).result()
            val reads = FaceReads.faces - readsBefore
            assertIs<RunFaces>(merged.faces)
            val changed = merged.facesSince(stock)
            assertEquals(CHANGED_MERGE_FACES, changed.size)
            val unrelatedFace = stock.faces.last()
            assertSame(unrelatedFace, merged.faces.last())
            return reads to changed.size
        }
        val small = measured(SMALL_DOC)
        assertEquals(small, measured(LARGE_DOC))
    }

    @Test
    fun edgeFlipsKeepsUnchangedFacesAndScalesLocally() {
        fun measured(unrelated: Int): Pair<Long, Int> {
            val base = Solids.box(Vec3(BOX_SIZE, BOX_SIZE, BOX_SIZE), "base").orThrow()
            val stock = withUnrelatedBoxes(base, unrelated)
            val edge = stock.edges.first { e ->
                stock.facesOn(e).all { it.name.value.startsWith("base.") } &&
                    EdgeFlips.flippable(e, stock.facesOf, stock.facesAt)
            }
            val mid = edge.midpoint
            val readsBefore = FaceReads.faces
            val flipped = EdgeFlips(stock, listOf(edge), { _, _ -> mid to mid }, Tolerance.DEFAULT).result()
            val reads = FaceReads.faces - readsBefore
            assertIs<RunFaces>(flipped.faces)
            val changed = flipped.facesSince(stock)
            assertEquals(CHANGED_FLIP_FACES, changed.size)
            assertSame(stock.faces.last(), flipped.faces.last())
            return reads to changed.size
        }
        val small = measured(SMALL_DOC)
        assertEquals(small, measured(LARGE_DOC))
    }

    @Test
    fun bodyCheckWholeSinceMeasuresOnlyChangedFacesAfterEdgeMerge() {
        fun measured(unrelated: Int): Long {
            val stock = withUnrelatedBoxes(notchedCylinder(), unrelated)
            val mergeable = stock.edges.first { edge ->
                stock.facesOn(edge).none { it.surface is Cylinder } &&
                    EdgeMerges.mergeable(edge, stock.facesOf, stock.facesAt)
            }
            val merged = EdgeMerges(stock, listOf(mergeable), Tolerance.DEFAULT).result()
            val before = facesMeasured
            BodyCheck.wholeSince(merged, listOf(stock), Tolerance.DEFAULT)
            return facesMeasured - before
        }
        val small = measured(SMALL_DOC)
        assertTrue(small <= MAX_MEASURED_FACES, "expected only changed faces measured, got $small")
        assertEquals(small, measured(LARGE_DOC))
    }

    private companion object {
        const val CYL_RADIUS = 5.0
        const val CYL_HEIGHT = 10.0
        const val NOTCH_X = 6.0
        const val NOTCH_Y = 20.0
        const val NOTCH_Z = 8.0
        const val NOTCH_OX = 2.0
        const val NOTCH_OZ = 5.0
        const val BOX_SIZE = 10.0
        const val OFFSET_X = 50.0
        const val SPACING = 3.0
        const val CHANGED_MERGE_FACES = 3
        const val CHANGED_FLIP_FACES = 4
        const val MAX_MEASURED_FACES = 12L
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
