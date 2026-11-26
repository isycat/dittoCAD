package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test

/**
 * A cube with every edge rounded 1 mm shelled 2 mm thick: each fillet's offset inward vanishes, the flat walls' offsets
 * meeting anew in the sharp edges and corners of the cube 2 mm in. The rounded cube is the cube 1 mm in grown by a ball of
 * 1 mm (Steiner: `a³ + 6r a² + 3πr² a + 4/3 πr³` for side a), and the hollow, closed or open at its top, a sharp box.
 */
class MergedShellWallsTest {
    private val side = 20.0
    private val rounded = box(side, side, side).let { Blends.fillet(it, it.edges, 1.0, "f").orThrow() }

    private val outside = (side - 2).let { a -> a * a * a + 6 * a * a + 3 * PI * a + 4.0 / 3 * PI }

    @Test
    fun aRoundedCubeShelledThickerThanItsFilletsIsHollowedByASharpBox() {
        val closed = Shells.shell(rounded, 2.0, emptySet(), "s").orThrow()
        assertNear(outside - (side - 4) * (side - 4) * (side - 4), checkedProperties(closed).volume, 1e-12)
    }

    @Test
    fun openAtItsTopTheHollowRunsUpThroughIt() {
        val open = Shells.shell(rounded, 2.0, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(outside - (side - 4) * (side - 4) * (side - 2), checkedProperties(open).volume, 1e-12)
    }
}
