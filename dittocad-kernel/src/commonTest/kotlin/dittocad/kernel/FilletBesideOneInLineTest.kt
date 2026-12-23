package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.removeAlone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two blocks one above the other, a groove round them between, shallower than a fillet of their upright edges is wide:
 * the edges lie on one line, on faces in line. A fillet of the upper one ends where its edge does. Its cut, run on down the
 * line for as long as the solid went on under it, came through the groove's core into the lower block, and a fillet of
 * the upper block resized took the lower one's with it.
 */
class FilletBesideOneInLineTest {
    private fun blocks(): Body {
        val box = { inset: Double, from: Double, to: Double, name: String ->
            val size = Vec3(WIDE - 2 * inset, WIDE - 2 * inset, to - from)
            Solids.box(size, name, Frame(Vec3(inset, inset, from), Vec3.X, Vec3.Y)).orThrow()
        }
        val lower = Booleans.union(box(0.0, 0.0, LOW, "lower"), box(DEEP, LOW, HIGH, "core")).orThrow()
        return Booleans.union(lower, box(0.0, HIGH, TOP, "upper")).orThrow()
    }

    /** The upright edge at the origin's corner between heights [from] and [to]. */
    private fun upright(body: Body, from: Double, to: Double): Edge =
        body.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, (from + to) / 2)) <= NEAR }

    private fun rounded(): Body {
        val body = blocks()
        val lower = Blends.filletMade(body, listOf(upright(body, 0.0, LOW)), SMALL, "low").orThrow()
        return Blends.filletMade(lower, listOf(upright(lower, HIGH, TOP)), SMALL, "high").orThrow()
    }

    /** What a fillet of [radius] takes off an upright edge [long]. */
    private fun taken(radius: Double, long: Double) = (1 - PI / 4) * radius * radius * long

    private fun rounds(body: Body): List<Face> = body.faces.filter { it.surface is Cylinder }.sortedBy { it.bounds.center.z }

    private fun assertLowerKept(made: Body, volume: Double) {
        assertEquals(volume, checkedProperties(made).volume, 1e-6)
        val lower = rounds(made).first()
        assertEquals(SMALL, (lower.surface as Cylinder).radius, NEAR)
        assertTrue(abs(lower.bounds.max.z - LOW) <= NEAR && abs(lower.bounds.min.z) <= NEAR, "the lower fillet is as long as it was")
    }

    @Test
    fun aFilletWiderThanAGrooveEndsAtIt() {
        val body = blocks()
        val lower = Blends.filletMade(body, listOf(upright(body, 0.0, LOW)), SMALL, "low").orThrow()
        val made = Blends.filletMade(lower, listOf(upright(lower, HIGH, TOP)), LARGE, "high").orThrow()
        assertLowerKept(made, body.properties.volume - taken(SMALL, LOW) - taken(LARGE, TOP - HIGH))
    }

    @Test
    fun aFilletResizedLeavesOneOnItsLineAsItIs() {
        val body = rounded()
        val upper = rounds(body).last().name
        val sharp = blocks().properties.volume - taken(SMALL, LOW)
        listOf(LARGE, LESS).forEach { radius ->
            assertLowerKept(Rounds.resize(body, setOf(upper), radius, alone = true).orThrow(), sharp - taken(radius, TOP - HIGH))
        }
        assertLowerKept(Rounds.removeAlone(body, setOf(upper)).orThrow(), sharp)
    }

    private companion object {
        const val WIDE = 20.0
        const val LOW = 6.0
        const val HIGH = 6.25
        const val TOP = 20.0
        const val DEEP = 0.25
        const val SMALL = 0.8
        const val LARGE = 1.3
        const val LESS = 0.5
        const val NEAR = 1e-6
    }
}
