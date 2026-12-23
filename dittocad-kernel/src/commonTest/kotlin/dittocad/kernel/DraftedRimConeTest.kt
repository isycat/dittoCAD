package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test

/**
 * A block with one upright edge rounded and its top rim chamfered: the chamfer is a cone round the corner, running
 * smoothly into the flat chamfers either side of it. That cone drafted steep about the block's top.
 */
class DraftedRimConeTest {
    private val body = run {
        val block = box(SIZE, SIZE, HEIGHT)
        val upright = block.edges.single { it.curve is Line && it.midpoint.distanceTo(Vec3(SIZE, SIZE, HEIGHT / 2)) < 1e-9 }
        val rounded = Blends.fillet(block, listOf(upright), ROUND, "round").orThrow()
        val rim = rounded.edges.filter { abs(it.midpoint.z - HEIGHT) < 1e-9 && it.midpoint.x + it.midpoint.y > SIZE }
        Blends.chamfer(rounded, rim, CHAMFER, "chamfer").orThrow()
    }

    /**
     * The steep cone runs on down the round until it comes out of it, and stops either side at a wall square to it:
     * the flat chamfers stay as they were. What it takes is what lay between it and the round, less the chamfer.
     */
    @Test
    fun theConeRunsOnDownTheRoundBetweenWallsSquareToItAtEachSide() {
        val cone = body.faces.single { it.surface is Cone }
        val neutral = Frame(Vec3(0.0, 0.0, HEIGHT), Vec3.X, Vec3.Y)
        val drafted = Shells.draft(body, setOf(cone.name), ANGLE, neutral).orThrow()
        // A quarter turn of the ring between the round and the cone: the integral of ROUND^2 - u^2 from the rim's radius to ROUND.
        val rimRadius = ROUND - CHAMFER
        val ring = ROUND * ROUND * CHAMFER - (ROUND * ROUND * ROUND - rimRadius * rimRadius * rimRadius) / 3
        val taken = PI / 4 * ring * (1 / tan(ANGLE) - 1)
        assertNear(checkedProperties(body).volume - taken, checkedProperties(drafted).volume, 1e-9, "the ring down the round cut away:")
    }

    private companion object {
        const val SIZE = 20.0
        const val HEIGHT = 10.0
        const val ROUND = 2.0
        const val CHAMFER = 0.2
        const val ANGLE = PI / 60
    }
}
