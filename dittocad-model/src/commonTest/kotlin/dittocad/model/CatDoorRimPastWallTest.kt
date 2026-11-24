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
 * The cat door handle's outer rim blended wider than its 2 mm wall (owner, report 638): the handle's top is turned 15°,
 * so where it meets the rounded corners the rim runs along ellipses, and a blend wider than the wall runs on past the
 * inner rim. Up to the wall the blend is swept; past it, cut away along the rim with its section carried along each
 * edge. The cut was refused for any edge whose section changes along it. Either side of the wall the two ways must
 * agree: the volume taken off grows as smoothly from 1.97 mm through 1.99 to 2.01 as it did below.
 */
class CatDoorRimPastWallTest {
    private val part = DocumentFormat.decode(CAT_DOOR_HANDLE).parts.single()

    /** The handle's volume with its outer rim blended [size] wide as [shape], checked whole and valid. */
    private fun rimmed(size: Double, shape: BlendShape): Double {
        val blend = part.feature(RIM).definition as BlendFeature
        val outer = blend.copy(chains = blend.chains.take(1), size = "$size mm", shape = shape)
        val features = part.features.map { if (it.id == RIM) it.copy(definition = outer) else it }
        val evaluation = Evaluator().evaluate(part.copy(features = features))
        val what = "the outer rim's ${shape.word} of $size mm"
        assertEquals(emptyList(), evaluation.problems.map { it.toString() }, "$what builds")
        val body = evaluation.bodies.values.single()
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

    private companion object {
        val RIM = FeatureId("F11")

        /** How nearly the volume taken off over two equal steps of size agrees, the blend's section growing smoothly. */
        const val SMOOTH = 0.05
    }
}
