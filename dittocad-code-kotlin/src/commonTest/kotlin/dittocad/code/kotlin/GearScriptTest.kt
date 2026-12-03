package dittocad.code.kotlin

import dittocad.code.Solid
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.GearForm
import dittocad.kernel.construct.GearTeeth
import dittocad.kernel.construct.Gears
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.model.document.CodeFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Gears written in a script: spur, helical, herringbone, internal and racks, sized by parameters, written back as made. */
class GearScriptTest {
    private val scripts = KotlinScripts()
    private val twenty = 20.0 * PI / 180

    private fun evaluate(source: String): Evaluation =
        Evaluator(scripts = scripts).evaluate(Part().adding("gear", CodeFeature(source)).first)

    private fun volumeOf(source: String): Double {
        val evaluation = evaluate(source)
        assertEquals(emptyList(), evaluation.problems, source)
        val body = evaluation.solids.values.single()
        assertEquals(emptyList(), BodyCheck.findings(body), source)
        return MassProperties.of(body).volume
    }

    /** The volume of [teeth] cut into [form], [width] deep: what any gear of them is, helical or not. */
    private fun expected(teeth: GearTeeth, form: GearForm, width: Double) =
        MassProperties.of(Solids.extrude(Gears.profile(teeth, form).orThrow(), Frame.WORLD, width, "flat").orThrow()).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= expected * 1e-7, "$what: $expected, not $actual")

    @Test
    fun aSpurGearIsItsModuleTeethAndWidth() {
        assertNear(
            expected(GearTeeth(2.0, 16, twenty), GearForm.External(), 10.0),
            volumeOf("val wheel by volume(gear(2.mm, 16, 10.mm))"),
            "spur",
        )
    }

    @Test
    fun aHelicalGearWithABoreAndAHerringboneGearKeepTheirSpurVolume() {
        val teeth = GearTeeth(1.5, 12, twenty, shift = 0.2)
        assertNear(
            expected(teeth, GearForm.External(bore = 3.0), 8.0),
            volumeOf("val wheel by volume(gear(1.5.mm, 12, 8.mm, helix = 15.deg, bore = 3.mm, shift = 0.2))"),
            "helical",
        )
        assertNear(
            expected(GearTeeth(1.5, 12, twenty), GearForm.External(), 8.0),
            volumeOf("val wheel by volume(herringboneGear(1.5.mm, 12, 8.mm, 25.deg))"),
            "herringbone",
        )
    }

    @Test
    fun anInternalGearAndARackAreTheirTeethInARingAndOnABack() {
        assertNear(
            expected(GearTeeth(1.0, 36, twenty), GearForm.Internal(rim = 23.0), 5.0),
            volumeOf("val ring by volume(internalGear(1.mm, 36, 5.mm, rim = 23.mm))"),
            "internal",
        )
        assertNear(
            expected(GearTeeth(2.0, 6, 25.0 * PI / 180), GearForm.Rack(back = 4.0), 6.0),
            volumeOf("val bar by volume(rack(2.mm, 6, 6.mm, back = 4.mm, pressureAngle = 25.deg))"),
            "rack",
        )
    }

    @Test
    fun aShiftedInternalGearAndHelicalAndHerringboneRacksKeepTheirStraightVolume() {
        assertNear(
            expected(GearTeeth(1.0, 36, twenty, shift = 0.3), GearForm.Internal(rim = 23.0), 5.0),
            volumeOf("val ring by volume(internalGear(1.mm, 36, 5.mm, rim = 23.mm, shift = 0.3))"),
            "shifted internal",
        )
        val rack = expected(GearTeeth(2.0, 4, twenty), GearForm.Rack(back = 3.0), 6.0)
        assertNear(rack, volumeOf("val bar by volume(rack(2.mm, 4, 6.mm, back = 3.mm, helix = 20.deg))"), "helical rack")
        assertNear(rack, volumeOf("val bar by volume(herringboneRack(2.mm, 4, 6.mm, 30.deg, back = 3.mm))"), "herringbone rack")
    }

    @Test
    fun aGearSizedByParametersFollowsThem() {
        val source = "val m by param(1.mm)\nval w by param(4.mm)\nval wheel by volume(gear(m, 14, w * 2))"
        assertNear(expected(GearTeeth(1.0, 14, twenty), GearForm.External(), 8.0), volumeOf(source), "from parameters")
    }

    @Test
    fun aGearThatCannotBeMadeSaysWhy() {
        val problems = evaluate("val wheel by volume(gear(1.mm, 20, 5.mm, bore = 12.mm))").problems
        assertTrue(problems.any { "bore" in it.toString() }, "$problems")
        val rack = evaluate("val bar by volume(rack(1.mm, 5, 5.mm, back = 2.mm))").problems
        assertEquals(emptyList(), rack)
    }

    @Test
    fun aGearIsWrittenBackAsItWasMade() {
        listOf(
            "gear(2.mm, 16, 10.mm)",
            "gear(1.5.mm, 12, 8.mm, bore = 3.mm, pressureAngle = 25.deg, helix = 15.deg, shift = 0.2, backlash = 0.05.mm)",
            "herringboneGear(1.5.mm, 12, 8.mm, 25.deg)",
            "internalGear(1.mm, 36, 5.mm, rim = 23.mm)",
            "rack(2.mm, 6, 6.mm, back = 4.mm)",
            "internalGear(1.mm, 36, 5.mm, rim = 23.mm, helix = 10.deg, shift = 0.3)",
            "herringboneInternalGear(1.mm, 36, 6.mm, 20.deg, rim = 23.mm)",
            "rack(2.mm, 6, 6.mm, back = 4.mm, helix = 20.deg)",
            "herringboneRack(2.mm, 6, 6.mm, 20.deg, back = 4.mm)",
        ).forEach { call ->
            val solid = accepted(scripts.run("val g by volume($call)", emptyMap())).declarations.bodies.single().solid
            assertTrue(solid is Solid.Gear, call)
            assertEquals(call, kotlinOf(solid))
        }
    }
}
