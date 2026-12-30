package dittocad.model

import dittocad.exchange.step.ImportedSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.kernel.topology.transformed
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.evaluation.FileSolid
import dittocad.model.evaluation.HeldBlends
import dittocad.model.evaluation.blendsBetween
import dittocad.model.evaluation.blendsOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted work and parity checks for [blendsBetween] / `statedBlendsOf`: reading a file's blend between two faces
 * touches only their local neighbours, never scanning unrelated fillets of the solid.
 */
class StatedBlendsWorkTest {
    private val scope = "S1/"

    private fun box(x: Double, y: Double, z: Double, name: String): Body = Solids.box(Vec3(x, y, z), name, Frame.WORLD).orThrow()

    private fun filletedUnitBox(): Body {
        val b = box(6.0, 6.0, 6.0, "u")
        val top = b.faces.maxBy { it.bounds.center.z }
        return Blends.fillet(b, top.edges, 1.0, "uf").orThrow()
    }

    private fun renamedCopy(body: Body, shift: Vec3, prefix: String): List<Face> =
        body.transformed(Transform.translation(shift)).faces.map { face ->
            val name = FaceName("$prefix${face.name.value}")
            Face(face.surface, face.forward, face.loops, name, setOf(name))
        }

    private fun freshFaces(body: Body): List<Face> =
        body.faces.map { face -> Face(face.surface, face.forward, face.loops, face.name, face.origins) }

    private fun withUnrelatedFilletedBoxes(target: Body, template: Body, count: Int): Body {
        val extras = (1..count).flatMap { i -> renamedCopy(template, Vec3(30.0 + 10.0 * i, 0.0, 0.0), "u$i.") }
        return Body(freshFaces(target) + extras)
    }

    private fun scopedBody(body: Body): Body = Body(
        body.faces.map { face ->
            val name = FaceName(scope + face.name.value)
            Face(face.surface, face.forward, face.loops, name, setOf(name))
        },
    )

    @Test
    fun firstEditOnSharpEdgeDoesNotScanUnrelatedFillets() {
        val template = filletedUnitBox()
        val sharp = box(20.0, 20.0, 10.0, "target")
        val top = sharp.faces.maxBy { it.bounds.center.z }
        val side = sharp.faces.maxBy { it.bounds.center.x }
        val edge = EdgeReference(FaceReference(scope + side.name.value), FaceReference(scope + top.name.value))

        listOf(BlendShape.FILLET, BlendShape.CHAMFER).forEach { shape ->
            val counts = listOf(10, 1000).map { count ->
                val filed = withUnrelatedFilletedBoxes(sharp, template, count)
                val partBody = scopedBody(filed)
                val file = FileSolid(scope, ImportedSolid("solid", filed, emptyList()))
                val row = BlendFeature(listOf(edge), "2 mm", shape)
                val readings0 = RoundWork.readings
                val roundsIn0 = RoundWork.roundsIn
                val held = HeldBlends(row, Tolerance.DEFAULT) { listOf(file) }.of(partBody)
                assertTrue(held.isEmpty(), "sharp edge holds no blend")
                (RoundWork.readings - readings0) to (RoundWork.roundsIn - roundsIn0)
            }
            assertEquals(0L to 0L, counts.first(), "$shape on sharp edge scans no fillets")
            assertEquals(counts.first(), counts.last(), "$shape work stays zero among 10 and 1,000 unrelated filleted boxes")
        }
    }

    @Test
    fun heldBlendReadingDoesNotGrowWithUnrelatedFillets() {
        val template = filletedUnitBox()
        val base = box(20.0, 20.0, 10.0, "target")
        val top = base.faces.maxBy { it.bounds.center.z }
        val side = base.faces.maxBy { it.bounds.center.x }
        val sharedEdge = top.edges.single { it in side.edges }
        val filleted = Blends.fillet(base, listOf(sharedEdge), 2.0, "tf").orThrow()
        val edge = EdgeReference(FaceReference(scope + side.name.value), FaceReference(scope + top.name.value))
        val row = BlendFeature(listOf(edge), "2 mm", BlendShape.FILLET)

        val counts = listOf(10, 1000).map { count ->
            val filed = withUnrelatedFilletedBoxes(filleted, template, count)
            val partBody = scopedBody(filed)
            val file = FileSolid(scope, ImportedSolid("solid", filed, emptyList()))
            val readings0 = RoundWork.readings
            val roundsIn0 = RoundWork.roundsIn
            val held = HeldBlends(row, Tolerance.DEFAULT) { listOf(file) }.of(partBody)
            assertEquals(1, held.size, "holds the target fillet")
            assertEquals(2.0, held.single().size, 1e-9)
            (RoundWork.readings - readings0) to (RoundWork.roundsIn - roundsIn0)
        }
        assertEquals(0L, counts.first().first, "no whole-body fillet reading")
        assertEquals(counts.first(), counts.last(), "roundsIn stays identical among 10 and 1,000 unrelated filleted boxes")
    }

    @Test
    fun blendsBetweenMatchesBlendsOfAcrossFilletsAndChamfers() {
        val base = box(20.0, 16.0, 12.0, "b")
        val top = base.faces.maxBy { it.bounds.center.z }
        val side = base.faces.maxBy { it.bounds.center.x }
        val notched = run {
            val block = box(40.0, 30.0, 20.0, "nb")
            val notch = Solids.box(Vec3(10.0, 5.0, 5.0), "nn", Frame(Vec3(15.0, 0.0, 15.0), Vec3.X, Vec3.Y)).orThrow()
            val cut = Booleans.subtract(block, notch).orThrow()
            val ends = listOf(0.0, 40.0)
            val rounded = cut.edges.filter { edge ->
                val at = edge.midpoint
                val upright = ends.any { at.distanceTo(Vec3(it, 0.0, 10.0)) < 1e-9 }
                upright || (abs(at.y) < 1e-9 && abs(at.z - 20.0) < 1e-9) || ends.any { at.distanceTo(Vec3(it, 15.0, 20.0)) < 1e-9 }
            }
            Blends.fillet(cut, rounded, 2.0, "nr").orThrow()
        }
        val solids = listOf(
            Blends.fillet(base, top.edges, 2.0, "f").orThrow(),
            Blends.chamfer(base, top.edges, 2.0, "c").orThrow(),
            Blends.chamfer(base, listOf(top.edges.single { it in side.edges }), 2.0, "u", second = 3.5, along = setOf(top.name)).orThrow(),
            notched,
        )
        solids.forEach { body ->
            val fine = Tolerance.DEFAULT.over(body)
            val whole = blendsOf(body, fine).first
            assertTrue(whole.isNotEmpty())
            val fresh = Body(body.faces.map { Face(it.surface, it.forward, it.loops, it.name, it.origins) })
            whole.forEach { blend ->
                blend.sides.forEach { (first, second) ->
                    val a = first.first()
                    val b = second.first()
                    val expected = whole.filter { candidate ->
                        candidate.shape == blend.shape && candidate.sides.any { (s1, s2) ->
                            matchesPair(s1, s2, a, b) || matchesPair(s2, s1, a, b)
                        }
                    }
                    val local = blendsBetween(fresh, blend.shape, a, b, fine).first
                    assertEquals(expected.map { it.faces }, local.map { it.faces })
                    assertEquals(expected.map { it.size }, local.map { it.size })
                    assertEquals(expected.map { it.second }, local.map { it.second })
                    assertEquals(expected.map { it.corner }, local.map { it.corner })
                    assertEquals(
                        expected.map { it.pieces.associate { p -> p.face to p.sides } },
                        local.map { it.pieces.associate { p -> p.face to p.sides } },
                    )
                }
            }
        }
    }

    private fun matchesPair(first: Set<FaceName>, second: Set<FaceName>, a: FaceName, b: FaceName): Boolean = a in first && b in second
}
