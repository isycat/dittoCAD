package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A solid cut across where it is narrower than twice the tolerance and wider than once. The cut's two ends on a face
 * are two vertices, and its middle is as near to the edge either side as the tolerance: it was taken for a piece of
 * the face's boundary, the face was not cut, and nothing came back. And the strip the cut leaves on the cutting face
 * has no point further than the tolerance from the solid's sides to say where it lies.
 */
class NarrowCutBooleanTest {
    /** A wedge along x with its point at the origin, [SLOPE] wide to each unit of its length. */
    private fun wedge() = Solids.extrude(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(LENGTH, -LENGTH * SLOPE / 2), Vec2(LENGTH, LENGTH * SLOPE / 2))),
        Frame.WORLD,
        HEIGHT,
        "wedge",
    ).orThrow()

    @Test
    fun aWedgeIsCutWhereItIsNarrowerThanTwiceTheTolerance() {
        val wedge = wedge()
        listOf(BARELY_APART, NEARLY_TWICE).forEach { tolerances ->
            val wide = Tolerance.DEFAULT.linear * tolerances
            val tool = box(2 * LENGTH, 2.0, HEIGHT + 2.0, Vec3(wide / SLOPE - 2 * LENGTH, -1.0, -1.0), "half")
            val (point, rest) = Booleans.intersect(wedge, tool).orThrow() to Booleans.subtract(wedge, tool).orThrow()
            listOf(point, rest).forEach {
                assertEquals(emptyList(), BodyCheck.findings(it), "the check of a part cut where $tolerances tolerances wide")
            }
            assertEquals(
                5 to 6,
                point.faces.size to rest.faces.size,
                "the faces of the point and of the rest, cut where $tolerances tolerances wide",
            )
            assertNear(
                wide * wide / SLOPE / 2 * HEIGHT,
                point.properties.volume,
                1e-6,
                "the point cut off where $tolerances tolerances wide",
            )
            assertNear(wedge.properties.volume, point.properties.volume + rest.properties.volume, 1e-12, "the two parts")
        }
    }

    private companion object {
        const val LENGTH = 10.0
        const val HEIGHT = 3.0
        const val SLOPE = 0.01
        const val BARELY_APART = 1.5
        const val NEARLY_TWICE = 1.9
    }
}
