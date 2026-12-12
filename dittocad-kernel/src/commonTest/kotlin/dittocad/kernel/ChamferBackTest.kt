package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.sqrt
import kotlin.test.Test

/**
 * A chamfer chain along a block's bottom edge, its front wall running up into a round over the top: each stretch of it
 * pushed in and moved back again is the block it was. The wall left above the chamfer is narrower than the chamfer is
 * wide, but it runs on smoothly into the round, so the chamfer is read as one and moves as one.
 */
class ChamferBackTest {
    private fun chamfered(): Body {
        val block = box(LENGTH, WIDTH, HEIGHT)
        val corner = Blends.edgesBetween(block, FaceName("box.side0"), FaceName("box.side1"))
        val rounded = Blends.fillet(block, corner, CORNER, "round").orThrow()
        val top = Blends.edgesBetween(rounded, FaceName("box.top"), FaceName("box.side0"))
        val topped = Blends.fillet(rounded, top, TOP, "top", chain = true).orThrow()
        val bottom = Blends.edgesBetween(topped, FaceName("box.bottom"), FaceName("box.side0"))
        return Blends.chamfer(topped, bottom, CHAMFER, "cut", chain = true).orThrow()
    }

    @Test
    fun eachStretchPushedInAndMovedBackIsTheBlockItWas() {
        val body = chamfered()
        val volume = checkedProperties(body).volume
        listOf(PUSH, CHAMFER / sqrt(2.0), CHAMFER, FAR).forEach { distance ->
            body.faces.filter { it.name.value.startsWith("cut") }.forEach { stretch ->
                val pushed = Shells.moveFace(body, stretch.name, -distance).orThrow()
                val back = Shells.moveFace(pushed, stretch.name, distance).orThrow()
                assertNear(volume, checkedProperties(back).volume, volume * 1e-9, "${stretch.name.value} pushed in $distance and back:")
            }
        }
    }

    private companion object {
        const val LENGTH = 90.0
        const val WIDTH = 40.0
        const val HEIGHT = 10.0
        const val CORNER = 12.0
        const val TOP = 7.0
        const val CHAMFER = 1.0
        const val PUSH = 0.3
        const val FAR = 1.3
    }
}
