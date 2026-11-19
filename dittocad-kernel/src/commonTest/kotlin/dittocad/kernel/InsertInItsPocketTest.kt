package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An insert in the pocket it was cut from, one of its walls written a little less than the tolerance off the pocket's,
 * as two parts made to fit and written each on its own are (the MiniSB cowling's logo in its pocket). That wall's ends
 * then stand further off the pocket's corners than the tolerance, along the walls they meet, the more so the sharper the
 * corner: taken as vertices of their own, each split the other's edge, and the faces' boundaries did not close. The
 * insert fills the pocket: nothing of it is in the pocketed block, and the two make the block whole again.
 */
class InsertInItsPocketTest {
    @Test
    fun anInsertWithAWallJustOffFillsItsPocket() {
        val block = box(20.0, 20.0, 10.0, Vec3.ZERO, "block")
        val wrong = ANGLES.flatMap { degrees ->
            val angle = degrees * kotlin.math.PI / 180
            val pocketed = Booleans.subtract(block, insert(corners(angle))).orThrow()
            val kept = volume(pocketed)
            OFFSETS.flatMap { off ->
                val insert = insert(corners(angle, off))
                listOf(
                    "intersection" to (Booleans.intersect(pocketed, insert) to 0.0),
                    "union" to (Booleans.union(pocketed, insert) to volume(block)),
                    "subtraction" to (Booleans.subtract(pocketed, insert) to kept),
                ).mapNotNull { (kind, made) ->
                    val (outcome, expected) = made
                    when (outcome) {
                        is Outcome.Failed -> "$degrees° $off $kind refused: ${outcome.failure.message}"
                        is Outcome.Done -> volume(outcome.value).takeIf { kotlin.math.abs(it - expected) > CLOSE }
                            ?.let { "$degrees° $off $kind has volume $it, not $expected" }
                    }
                }
            }
        }
        assertEquals(emptyList(), wrong)
    }

    private fun volume(body: Body) = if (body.isEmpty) 0.0 else checkedProperties(body).volume

    private fun insert(corners: List<Vec2>) =
        Solids.extrude(Profile.polygon(corners), Frame(Vec3(0.0, 0.0, 8.0), Vec3.X, Vec3.Y), 2.0, "insert").orThrow()

    /** A triangle with a corner of [angle], its wall closing that corner moved [off] outward, its ends slid along the other walls. */
    private fun corners(angle: Double, off: Double = 0.0): List<Vec2> {
        val sharp = Vec2(5.0, 5.0)
        val far = Vec2(12.0, 5.0)
        val apex = Vec2(5.0 + 7.0 * cos(angle), 5.0 + 7.0 * sin(angle))
        val outward = Vec2(-sin(angle), cos(angle))
        val along = (apex - far).let { it * (1.0 / it.length) }
        return listOf(sharp + Vec2(off / outward.x, 0.0), far, apex + along * (off / (outward.x * along.x + outward.y * along.y)))
    }

    private companion object {
        val ANGLES = listOf(20.0, 5.0)
        val OFFSETS = listOf(9e-8, -9e-8)
        const val CLOSE = 1e-6
    }
}
