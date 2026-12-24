package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A narrow V groove down a block's front, the edges it leaves on the block's top filleted. The fillets meet past the
 * groove's bottom: where that is past the block's back, they cut the top in two. Pulling one of the groove's walls out
 * lifts its bottom, and the fillets then meet on the top, which is one face again.
 */
class FilledGrooveEndTest {
    /** The block, its groove's bottom short of its back, one wall of the groove pulled out by [pulled], and it filleted. */
    private fun block(pulled: Double): Body {
        val cut = sharp(pulled)
        val top = cut.edges.filter { edge ->
            edge.midpoint.z > TALL - 1e-6 && cut.facesOn(edge).any { it.name.value.startsWith("groove") }
        }
        assertEquals(2, top.size, "the groove's edges on the top")
        val rounded = Blends.fillet(cut, top, FILLET, "round").orThrow()
        return Booleans.subtract(rounded, back()).orThrow()
    }

    /** What lies behind the block's back, which the fillets are made on a deeper block for and then cut off with. */
    private fun back() = box(4 * LONG, BACK + 1.0, TALL + 2.0, Vec3(-2 * LONG, -BACK - 1.0, -1.0), "back")

    private fun sharp(pulled: Double): Body {
        val (slope, open) = tan(HALF) to WIDE + 1.0
        // The pulled wall's line, x = slope * (y - DEEP) - pulled / cos(HALF), meets the other, x = -slope * (y - DEEP).
        val shift = pulled / cos(HALF)
        val foot = DEEP + shift / (2 * slope)
        val outline = listOf(
            Vec2(-slope * (foot - DEEP), foot),
            Vec2(slope * (open - DEEP) - shift, open),
            Vec2(-slope * (open - DEEP), open),
        )
        val groove = Solids.extrude(Profile.polygon(outline), Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), TALL + 2.0, "groove").orThrow()
        val whole = box(2 * LONG, WIDE + BACK, TALL, Vec3(-LONG, -BACK, 0.0), "block")
        return Booleans.subtract(whole, groove).orThrow()
    }

    private fun Body.volume() = checkedProperties(this).volume

    private fun Body.tops(): Int = faces.count { it.bounds.minZ > TALL - 1e-6 }

    /** The groove's wall that faces along -x, the one [block] pulls. */
    private fun Body.wall(): FaceName =
        faces.single { it.name.value.startsWith("groove") && it.normalAtMiddleOf(it.edges.first()).x < 0.0 }.name

    @Test
    fun aGrooveWallPulledUntilItsFilletsMeetOnTheTopLeavesTheTopWhole() {
        val body = block(0.0)
        assertEquals(2, body.tops(), "the fillets cut the top in two")
        val moved = Shells.shiftFace(body, body.wall(), Vec3(-cos(HALF), sin(HALF), 0.0) * PULL).orThrow()
        val made = block(PULL)
        assertNear(made.volume(), moved.volume(), 1e-6, "the groove filled")
        assertEquals(1, moved.tops(), "the top whole again")
        assertEquals(made.faces.size, moved.faces.size)
        assertEquals(emptyList(), BodyCheck.findings(moved), "sound")
    }

    @Test
    fun filletsThatCutAFaceInTwoLeaveItWholeWhenTheyComeOff() {
        val body = block(0.0)
        val bare = Rounds.sharpAround(body, setOf(body.wall())).orThrow().body
        val made = Booleans.subtract(sharp(0.0), back()).orThrow()
        assertEquals(1, bare.tops(), "the top whole under them")
        assertEquals(made.faces.size, bare.faces.size)
        assertEquals(made.edges.size, bare.edges.size)
        assertNear(made.volume(), bare.volume(), 1e-9, "the block before its fillets")
        assertEquals(emptyList(), BodyCheck.findings(bare), "sound")
    }

    private companion object {
        const val HALF = 7.5 * PI / 180
        const val LONG = 10.0
        const val WIDE = 12.0
        const val TALL = 6.0
        const val BACK = 8.0
        const val DEEP = 1.0
        const val FILLET = 0.2
        const val PULL = 0.5
    }
}
