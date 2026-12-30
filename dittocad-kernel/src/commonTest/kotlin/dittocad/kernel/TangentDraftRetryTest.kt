package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.DRAFT_FILLET_FACE
import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.UNMET_CORNER
import dittocad.kernel.construct.canRefitDraft
import dittocad.kernel.construct.sayingFillets
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TangentDraftRetryTest {
    @Test
    fun aMissedCornerOnARoundAboutItsTangentRailCanBeRefitted() {
        val fit = Tolerance.DEFAULT
        val block = Solids.box(Vec3(6.0, 5.0, 4.0), "block").orThrow()
        val edge = block.edges.single { it.midpoint.x == 0.0 && it.midpoint.y == 0.0 }
        val rounded = Blends.fillet(block, listOf(edge), 0.2, "rim", fit).orThrow()
        val name = rounded.faces.single { it.surface is Cylinder }.name
        val missed = outcomeOf<Body> {
            sayingFillets<Body>(rounded, setOf(name), fit) {
                fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET_CORNER, faces = listOf(name))
            }
        }
        val refusal = assertIs<Outcome.Failed>(missed).failure
        assertEquals(DRAFT_FILLET_FACE, refusal.message)
        assertFalse(refusal.canRefitDraft(rounded, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), fit))
        assertFalse(refusal.canRefitDraft(rounded, Frame(Vec3.X, Vec3.Y, Vec3.Z), fit))
        val tangent = Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)
        checkLocal(rounded) { assertTrue(refusal.canRefitDraft(it, tangent, fit)) }
    }

    @Test
    fun aWallRefusalUsesLocalFitOnlyWhereTheDraftTurnsACurvedFace() {
        val post = Solids.cylinder(2.0, 4.0, "post").orThrow()
        val side = post.faces.single { it.surface is Cylinder }
        val tapered = Shells.draft(post, setOf(side.name), 0.05, Frame.WORLD).orThrow()
        fun refused(face: Face) = Failure(FailureKind.UNSUPPORTED_GEOMETRY, DraftShapes.AT_A_WALL, faces = listOf(face.name))
        val curved = refused(tapered.faces.single { it.surface is Cone })
        val flat = refused(tapered.faces.first { it.surface is Plane })
        checkLocal(tapered) {
            assertTrue(curved.canRefitDraft(it, Frame.WORLD, Tolerance.DEFAULT))
            assertFalse(flat.canRefitDraft(it, Frame.WORLD, Tolerance.DEFAULT))
            assertFalse(curved.copy(kind = FailureKind.INVALID_INPUT).canRefitDraft(it, Frame.WORLD, Tolerance.DEFAULT))
        }
    }

    private fun checkLocal(source: Body, check: (Body) -> Unit) {
        for (count in listOf(10, 1_000)) {
            val others = List(count) { i ->
                val far = Frame(Vec3(10.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", far).orThrow()
            }
            val faces = Counted(source.faces + others.flatMap { it.faces })
            val body = Body(faces)
            body.facesCalled(source.faces.first().name)
            val before = faces.reads
            check(body)
            assertEquals(before, faces.reads)
        }
    }

    private class Counted(private val faces: List<Face>) : AbstractList<Face>() {
        var reads = 0
            private set

        override val size get() = faces.size

        override fun get(index: Int): Face {
            reads++
            return faces[index]
        }
    }
}
