package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.lostSupport
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FilletWallTest {
    private fun disc(): Body {
        val blank = Solids.cylinder(3.5, 1.0, "blank").orThrow()
        return Blends.fillet(blank, blank.edges, 0.3, "rim").orThrow()
    }

    @Test
    fun draggingOneRimCannotEraseTheWallBetweenTheRims() {
        val body = disc()
        val rim = Rounds.of(body).first()
        val wall = body.faces.single { it.surface is Cylinder }
        val made = Shells.moveFace(body, rim.face, -0.1).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        val left = assertNotNull(made.faceNamed(wall.name))
        val expected = 1.0 - 0.3 - (0.3 + 0.1 / (sqrt(2.0) - 1.0))
        assertEquals(expected, left.bounds.size.z, Tolerance.DEFAULT.linear)
        val refused = assertIs<Outcome.Failed>(Shells.moveFace(body, rim.face, -0.5)).failure
        assertEquals(FailureKind.INVALID_RESULT, refused.kind)
        assertTrue(rim.face in refused.faces)
        assertTrue(wall.name in refused.faces)
    }

    @Test
    fun theTwoSupportsAreLookedUpIndependentlyOfDistantSolids() {
        val body = disc()
        val rim = Rounds.of(body).first()
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val combined = Body(body.faces + boxes)
            var checked = 0
            val failure = rim.lostSupport {
                checked++
                combined.faceCalled(it) != null || combined.faceNamed(it) != null
            }
            assertNull(failure)
            assertEquals(2, checked)
        }
    }
}
