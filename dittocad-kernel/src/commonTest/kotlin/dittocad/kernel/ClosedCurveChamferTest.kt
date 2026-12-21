package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Carried chamfers along closed curved edges and blends past narrow triangular faces whose neighbours catch them.
 */
class ClosedCurveChamferTest {
    @Test
    fun aClosedSaddleEdgeChamferNearAnEndWallTrimsCleanlyWithoutCrossingLoops() {
        val block = box(20.0, 20.0, 20.0, Vec3.ZERO, "block")
        val mainBore = Solids.cylinder(4.0, 24.0, "main", Frame(Vec3(-2.0, 10.0, 10.0), Vec3.Y, Vec3.Z)).orThrow()
        val sideBore = Solids.cylinder(1.5, 14.0, "side", Frame(Vec3(18.05, -2.0, 10.0), Vec3.Z, Vec3.X)).orThrow()
        val bored = Booleans.subtract(Booleans.subtract(block, mainBore).orThrow(), sideBore).orThrow()
        val saddle = bored.edges.single { edge ->
            edge.isClosed && bored.facesOn(edge).all { it.surface is Cylinder }
        }
        val chamfered = Blends.chamfer(bored, listOf(saddle), 0.5, "c").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(chamfered), "closed saddle chamfer trimmed cleanly at end wall")
        assertTrue(checkedProperties(chamfered).volume < checkedProperties(bored).volume, "chamfer removes material")
    }

    @Test
    fun aFilletAndChamferPastAThinTriangularFaceStayByTheirNeighbours() {
        val block = box(10.0, 10.0, 10.0, Vec3.ZERO, "block")
        val origin = Vec3(10.0, 10.0, 10.0)
        val diag = Vec3(1.0, 1.0, 1.0).normalized()
        val cutFrame = Frame.fromZ(origin - diag * 0.1, diag)
        val cornerCut = Solids.box(Vec3(2.0, 2.0, 2.0), "clip", cutFrame.copy(origin = cutFrame.origin - cutFrame.x - cutFrame.y)).orThrow()
        val trimmed = Booleans.subtract(block, cornerCut).orThrow()
        val tri = trimmed.faces.single { it.surface is Plane && it.edges.size == 3 && it.bounds.size.length < 0.5 }
        val edge = tri.edges.first()
        val filleted = Blends.filletMade(trimmed, listOf(edge), 0.5, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "fillet past thin triangle is valid")
        assertTrue(checkedProperties(filleted).volume < checkedProperties(trimmed).volume, "fillet removes material")
        val chamfered = Blends.chamfer(trimmed, listOf(edge), 0.5, "c").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(chamfered), "chamfer past thin triangle is valid")
        assertTrue(checkedProperties(chamfered).volume < checkedProperties(trimmed).volume, "chamfer removes material")
    }
}
