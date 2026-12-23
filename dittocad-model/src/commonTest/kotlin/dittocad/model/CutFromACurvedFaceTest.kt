package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.Body
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FixedPlane
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A round cut drawn on the plane tangent to a bore opens into the bore: the bore's wall rises on both sides of the line
 * the plane touches, and what stood over the cut's start left a cavity closed off, with nothing said.
 */
class CutFromACurvedFaceTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private val bored = cut(
        block,
        FixedPlane(listOf(20.0, 15.0, 0.0), listOf(1.0, 0.0, 0.0), listOf(0.0, 0.0, 1.0)),
        BORE,
        "20 mm",
    )

    /** The plane square to x at [x], halfway up the bore, facing into the wall or, [inward], back to the bore's axis. */
    private fun across(x: Double, inward: Boolean = false) =
        FixedPlane(listOf(x, 15.0, 10.0), listOf(0.0, 0.0, 1.0), listOf(if (inward) -1.0 else 1.0, 0.0, 0.0))

    private fun cut(part: Part, on: FixedPlane, radius: Double, distance: String): Part {
        val (drawn, centre) = SketchDefinition(fixed = on).addingPoint(0.0, 0.0)
        val (sketched, id) = part.adding("circle", SketchFeature(drawn.addingCurve { SketchCurve.Circle(it, centre, radius) }.first))
        return sketched.adding("cut", ExtrudeFeature(ProfileDefinition.Sketched(id), distance, operation = Operation.Cut())).first
    }

    private fun made(part: Part): Body {
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        return evaluation.solids.values.single().also { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun took(part: Part): Double = MassProperties.of(made(bored)).volume - MassProperties.of(made(part)).volume

    /** What stands between the plane tangent to the bore and its wall, over a circle of [radius] on that plane. */
    private fun overStart(radius: Double): Double {
        val step = 2 * radius / STEPS
        return (0 until STEPS).sumOf { i ->
            val y = -radius + (i + 0.5) * step
            (BORE - sqrt(BORE * BORE - y * y)) * 2 * sqrt(radius * radius - y * y) * step
        }
    }

    @Test
    fun aCutDrawnOnThePlaneTangentToABoreOpensIntoIt() {
        val holed = cut(bored, across(TANGENT), 2.0, "3 mm")
        assertEquals(PI * 4 * 3 + overStart(2.0), took(holed), 1e-3, "the cut, and what stood over its start")
        assertEquals(1, made(holed).shells.size, "no cavity is closed off")
        assertEquals(bored.features.size + 2, holed.features.size, "a sketch and a cut, nothing more")
    }

    @Test
    fun oneRunTheOtherWayOpensAlike() {
        val holed = cut(bored, across(TANGENT, inward = true), 2.0, "-3 mm")
        assertEquals(PI * 4 * 3 + overStart(2.0), took(holed), 1e-3)
        assertEquals(1, made(holed).shells.size)
    }

    @Test
    fun aCircleWithNoSketchOpensAlike() {
        val circle = ExtrudeFeature(
            ProfileDefinition.Circle("2 mm"),
            "3 mm",
            SketchPlane.YZ,
            listOf("26 mm", "15 mm", "10 mm"),
            Operation.Cut(),
        )
        val holed = bored.adding("cut", circle).first
        assertEquals(PI * 4 * 3 + overStart(2.0), took(holed), 1e-3)
        assertEquals(1, made(holed).shells.size)
    }

    @Test
    fun oneDrawnInsideTheMaterialStaysWhereItIsDrawn() {
        assertEquals(PI * 4 * 3, took(cut(bored, across(TANGENT + 2.0), 2.0, "3 mm")), 1e-6)
    }

    @Test
    fun oneDrawnJustPastTheWallTouchesNothingAndStaysWhereItIsDrawn() {
        val pocketed = cut(bored, across(TANGENT + JUST_PAST), 2.0, "3 mm")
        assertEquals(PI * 4 * 3, took(pocketed), 1e-6)
        assertEquals(2, made(pocketed).shells.size, "the pocket stays closed, as drawn")
    }

    @Test
    fun aPocketInTheMiddleOfSolidMaterialStaysExactlyAsDrawn() {
        val pocketed = made(cut(block, across(20.0), 2.0, "3 mm"))
        assertEquals(PI * 4 * 3, MassProperties.of(made(block)).volume - MassProperties.of(pocketed).volume, 1e-6)
        assertEquals(2, pocketed.shells.size, "the pocket stays closed, as drawn")
    }

    @Test
    fun oneWiderThanTheBoreTakesNoMoreThanItsDistance() {
        assertTrue(took(cut(bored, across(TANGENT), 7.0, "3 mm")) <= PI * 49 * 3 + 1e-6)
    }

    @Test
    fun oneFromAPlaneOutInTheBoreIsTheCutItWas() {
        assertEquals(PI * 4 * 3 + overStart(2.0), took(cut(bored, across(TANGENT - 1.0), 2.0, "4 mm")), 1e-3)
    }

    private companion object {
        const val BORE = 6.0
        const val TANGENT = 26.0
        const val JUST_PAST = 0.01
        const val STEPS = 20_000
    }
}
