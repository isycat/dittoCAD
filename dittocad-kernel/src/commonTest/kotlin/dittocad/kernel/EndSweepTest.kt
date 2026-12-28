package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class EndSweepTest {
    private val top = FaceName("box.top")
    private val fit = Tolerance.DEFAULT

    private fun chamfered(): Body {
        val box = box(40.0, 30.0, 20.0)
        val uprights = box.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        val rounded = Blends.fillet(box, uprights, 1.0, "upright").orThrow()
        val front = assertNotNull(rounded.faceNamed(top)).edges.filter { it.midpoint.y < 1.0 }
        return Blends.chamfer(rounded, front, 3.0, "rim", corner = BlendCorner.EVEN).orThrow()
    }

    @Test
    fun aShellKeepsItsWallAtTheCornerBeforeAndAfterTheOffsetFoldsAgainstTheSide() {
        val outside = chamfered()
        listOf(0.25, 0.5, 0.75).forEach { t -> checkWall(outside, t, emptySet()) }
    }

    @Test
    fun anOpenShellKeepsItsWallWhereTheOffsetFirstFoldsAgainstTheSide() {
        val outside = chamfered()
        checkWall(outside, 0.5, setOf(top))
        checkWall(outside, 0.5, setOf(FaceName("box.side0")))
        checkWall(outside, 0.5, setOf(FaceName("box.side1")))
        checkWall(outside, 0.5, setOf(FaceName("box.bottom")))
    }

    private fun checkWall(outside: Body, thickness: Double, open: Set<FaceName>) {
        val shell = Shells.shell(outside, thickness, open, "shell").orThrow()
        checkedProperties(shell)
        val point = Vec3(1.0 - 1 / sqrt(5.0), 2.5 - 2 / sqrt(5.0), 18.5)
        val step = Vec3(1.0, 2.0, -2.0) * (thickness / 3)
        assertEquals(Containment.BOUNDARY, shell.locate(point, fit))
        assertEquals(Containment.INSIDE, shell.locate(point + step / 2.0, fit))
        assertEquals(Containment.BOUNDARY, shell.locate(point + step, fit))
        assertEquals(Containment.OUTSIDE, shell.locate(point + step * 1.5, fit))
        assertEquals(if (open.isEmpty()) 2 else 1, shell.shells.size)
    }
}
