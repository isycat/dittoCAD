package dittocad.exchange.step

import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SupportWallCheck {
    private fun Face.distanceFrom(point: Vec3): Double {
        val foot = surface.point(surface.parameters(point))
        val rim = edges.minOf { it.distanceTo(point) }
        return if (locate(foot, Tolerance.DEFAULT) == Containment.OUTSIDE) rim else minOf(rim, point.distanceTo(foot))
    }

    @Test
    fun theFourCornersOfTheSupportKeepTheirWallsAwayFromTheOpening() {
        val file = File(checkNotNull(System.getProperty("dittocad.support")))
        val part = StepImport.read(file.readText(Charsets.ISO_8859_1)).single()
        listOf(35, 161, 246).forEach { checkCorners(part.body, part.name, FaceName("${part.name}.face$it")) }
    }

    private fun checkCorners(stock: Body, name: String, pick: FaceName) {
        val thickness = 0.5
        val hollow = Shells.shell(stock, thickness, setOf(pick), "shell").orThrow()
        val walls = hollow.faces.filter { it.name.value.startsWith("shell.") }
        assertTrue(walls.isNotEmpty())
        val corners = listOf(41 to (-1 to -1), 111 to (-1 to 1), 108 to (1 to -1), 110 to (1 to 1))
        for ((number, signs) in corners) {
            val face = assertNotNull(stock.faceOfName(FaceName("$name.face$number")))
            val point = Vec3(22.3992794268, signs.first * 11.3261768113, signs.second * 7.4517455065)
            assertTrue(face.distanceFrom(point) <= Tolerance.DEFAULT.linear)
            val gap = walls.minOf { it.distanceFrom(point) }
            assertTrue(gap >= thickness - hollow.heldFit, "Wall at $point on $number is $gap mm after opening $pick")
        }
    }
}
