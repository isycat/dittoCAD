package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluator
import dittocad.model.files.CAT_DOOR_HANDLE
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The cat door handle's rims blended wider than its 2 mm wall (owner, report 638): the handle's top is turned 15°,
 * so where it meets the rounded corners the rim runs along ellipses, and a blend wider than the wall runs on past the
 * other rim. Up to the wall the blend is swept; past it, cut away along the rim with its section carried along each
 * edge. The cut was refused for any edge whose section changes along it, and on the inner rim, over the cavity's
 * rounded corners, past 1.5 mm. Either side of the wall the two ways must agree: the volume taken off grows as smoothly
 * through the wall as it did below, and a blend exactly as wide as the wall lies between.
 */
class CatDoorRimPastWallTest {
    private val part = DocumentFormat.decode(CAT_DOOR_HANDLE).parts.single()

    /** The handle's volume with the [rims] blended [size] wide as [shape], checked whole and valid. */
    private fun rimmed(size: Double, shape: BlendShape, rims: Rims = Rims.OUTER): Double {
        val blend = part.feature(RIM).definition as BlendFeature
        val chosen = blend.copy(chains = rims.chains.map { blend.chains[it] }, size = "$size mm", shape = shape)
        val features = part.features.map { if (it.id == RIM) it.copy(definition = chosen) else it }
        val evaluation = Evaluator().evaluate(part.copy(features = features))
        val what = "the ${rims.word}'s ${shape.word} of $size mm"
        assertEquals(emptyList(), evaluation.problems.map { it.toString() }, "$what builds")
        val body = evaluation.solids.values.single()
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.toString() }, "$what is a valid solid")
        return MassProperties.of(body).volume
    }

    /** The blend of [shape] past the wall takes off what the swept one below it leads to, and more the wider it is. */
    private fun runsOnPastTheWall(shape: BlendShape) {
        val (below, under, past, wide) = listOf(1.97, 1.99, 2.01, 2.5).map { rimmed(it, shape) }
        val (before, after) = below - under to under - past
        val said = "a ${shape.word} takes off $before from 1.97 to 1.99 mm and $after from 1.99 to 2.01"
        assertTrue(abs(after - before) <= SMOOTH * before, said)
        assertTrue(wide < past, "a ${shape.word} of 2.5 mm takes off more than one of 2.01")
    }

    @Test
    fun aFilletWiderThanTheWallRunsOnPastIt() = runsOnPastTheWall(BlendShape.FILLET)

    @Test
    fun aChamferWiderThanTheWallRunsOnPastIt() = runsOnPastTheWall(BlendShape.CHAMFER)

    /**
     * The [rims]' blend of [shape] through the wall's width, steps of equal size taking off alike either side of it:
     * exactly as wide as the wall, its contact on the top lies along the other rim.
     */
    private fun runsOnThroughTheWall(shape: BlendShape, rims: Rims) {
        val (under, at, past) = listOf(1.99, 2.0, 2.01).map { rimmed(it, shape, rims) }
        val (before, after) = under - at to at - past
        val said = "the ${rims.word}'s ${shape.word} takes off $before from 1.99 to 2 mm and $after from 2 to 2.01"
        assertTrue(before > 0.0 && abs(after - before) <= SMOOTH * before, said)
    }

    @Test
    fun anOuterFilletRunsOnThroughTheWall() = runsOnThroughTheWall(BlendShape.FILLET, Rims.OUTER)

    @Test
    fun anInnerFilletRunsOnThroughTheWall() = runsOnThroughTheWall(BlendShape.FILLET, Rims.INNER)

    @Test
    fun anInnerChamferRunsOnThroughTheWall() = runsOnThroughTheWall(BlendShape.CHAMFER, Rims.INNER)

    /** Both rims blended past the wall's width, their blends meeting across the top, take off more than at less. */
    private fun bothRunOnPastTheWall(shape: BlendShape) {
        val (narrow, at, wide) = listOf(1.5, 2.0, 2.5).map { rimmed(it, shape, Rims.BOTH) }
        assertTrue(at < narrow && wide < at, "both rims' ${shape.word} takes off more at 2 mm than at 1.5, and more at 2.5")
    }

    @Test
    fun bothRimsFilletPastTheWall() = bothRunOnPastTheWall(BlendShape.FILLET)

    @Test
    fun bothRimsChamferPastTheWall() = bothRunOnPastTheWall(BlendShape.CHAMFER)

    /**
     * Both rims blended half the wall's width each: their blends meet along the middle of the top, where the wall is
     * as thick as it is upright and leave a strip of it where the floor's rounds thicken it, and a step to that size
     * takes off what the step before it did.
     */
    private fun bothMeetAlongTheTop(shape: BlendShape) {
        val (below, under, half) = listOf(0.98, 0.99, 1.0).map { rimmed(it, shape, Rims.BOTH) }
        val (before, after) = below - under to under - half
        val said = "both rims' ${shape.word} takes off $before from 0.98 to 0.99 mm and $after from 0.99 to 1 mm"
        assertTrue(before > 0.0 && abs(after - before) <= SMOOTH * before, said)
    }

    @Test
    fun bothRimsFilletsMeetAlongTheTop() = bothMeetAlongTheTop(BlendShape.FILLET)

    @Test
    fun bothRimsChamfersMeetAlongTheTop() = bothMeetAlongTheTop(BlendShape.CHAMFER)

    /**
     * Both rims filleted a little over half the wall's width: the two fillets' tubes lie side by side along the top, as
     * far apart as twice the radius exceeds the wall, and cross there at about as small an angle. Just past half the
     * wall the inner fillet's spine, curving with the inner wall, crosses the outer's straight one, and the tubes touch
     * there. Steps of equal size take off alike from just past half the wall.
     */
    @Test
    fun bothRimsFilletsRunOnPastHalfTheWall() {
        val (touching, beside, further) = listOf(1.001, 1.01, 1.019).map { rimmed(it, BlendShape.FILLET, Rims.BOTH) }
        val (before, after) = touching - beside to beside - further
        val said = "both rims' fillet takes off $before from 1.001 to 1.01 mm and $after from 1.01 to 1.019 mm"
        assertTrue(before > 0.0 && abs(after - before) <= SMOOTH * before, said)
    }

    /** Which of the blend's chains are blended: the outer rim is the first, the inner the second. */
    private enum class Rims(val word: String, val chains: List<Int>) {
        OUTER("outer rim", listOf(0)),
        INNER("inner rim", listOf(1)),
        BOTH("two rims", listOf(0, 1)),
    }

    private companion object {
        val RIM = FeatureId("F11")

        /** How nearly the volume taken off over two equal steps of size agrees, the blend's section growing smoothly. */
        const val SMOOTH = 0.05
    }
}
