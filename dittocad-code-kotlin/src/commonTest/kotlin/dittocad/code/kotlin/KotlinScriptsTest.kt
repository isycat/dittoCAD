package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionLimits
import dittocad.code.ControlId
import dittocad.code.ControlOrigin
import dittocad.code.ControlValue
import dittocad.code.Decimal
import dittocad.code.Expression
import dittocad.code.Profile
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import dittocad.numbers.floatingPointArtifacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Kotlin scripts read exactly as written, refused where they go wrong, with the place in the source. */
class KotlinScriptsTest {
    private val scripts = KotlinScripts()

    private fun spanned(source: String, diagnostic: dittocad.code.Diagnostic) = diagnostic.span.of(source)

    @Test
    fun literalsAreTheNumbersAsWrittenNotBinaryApproximations() {
        val source = "body(\"plate\", box(0.1.mm, 2.5.mm, 1.mm))"
        val script = accepted(scripts.run(source, emptyMap()))
        val box = script.declarations.bodies.single().solid as Solid.Extrusion
        val width = (box.profile as Profile.Rectangle).width as Expression.Literal
        assertEquals(Decimal.of("0.1"), width.number)
        assertEquals(Unit.MILLIMETRE, width.unit)
        assertEquals(listOf("0.1 mm", "2.5 mm", "1 mm"), script.controls.map { it.value.toString() })
        assertEquals(
            "body(\"plate\", box(0.3.mm, 2.5.mm, 1.mm))",
            accepted(scripts.withControl(source, script.controls.first().id, assertNotNull(ControlValue.parse("0.3 mm")))),
        )
    }

    @Test
    fun underscoresAndExponentsWriteTheirDecimalsExactly() {
        val source = "body(\"plate\", box(1_000.mm, 2.5e-1.mm, 1e3.mm))"
        val script = accepted(scripts.run(source, emptyMap()))
        val box = script.declarations.bodies.single().solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        assertEquals(Decimal.of("1000"), (profile.width as Expression.Literal).number)
        assertEquals(Decimal.of("2.5e-1"), (profile.height as Expression.Literal).number)
        assertEquals(listOf("1000 mm", "2.5e-1 mm", "1e3 mm"), script.controls.map { it.value.toString() })
        assertEquals(
            "body(\"plate\", box(1_000.mm, 0.3.mm, 1e3.mm))",
            accepted(scripts.withControl(source, script.controls[1].id, assertNotNull(ControlValue.parse("0.3 mm")))),
        )
    }

    @Test
    fun aControlTakesTheValueAsTypedWithItsUnitAndSign() {
        val source = "body(\"b\", box(20.mm, 20.mm, 20.mm).move(-5.mm, 0.mm, 0.mm))"
        val controls = accepted(scripts.run(source, emptyMap())).controls
        assertEquals("-5 mm", controls[3].value.toString())
        val inches = accepted(scripts.withControl(source, controls[0].id, assertNotNull(ControlValue.parse("1 in"))))
        assertEquals("body(\"b\", box(1.inch, 20.mm, 20.mm).move(-5.mm, 0.mm, 0.mm))", inches)
        val positive = accepted(scripts.withControl(source, controls[3].id, assertNotNull(ControlValue.parse("2 mm"))))
        assertEquals("body(\"b\", box(20.mm, 20.mm, 20.mm).move(2.mm, 0.mm, 0.mm))", positive)
        val refused = rejectedText(scripts.withControl(source, controls[0].id, assertNotNull(ControlValue.parse("3 deg"))))
        assertEquals("control 'b#0' holds a length, not an angle", refused)
    }

    @Test
    fun aNumberTheScriptComputedInBinaryCannotBecomeALength() {
        val source = "val k = 0.1 + 0.2\nbody(\"b\", box(k.mm, 1.mm, 1.mm))"
        val diagnostic = rejected(scripts.run(source, emptyMap()))
        assertTrue(diagnostic.message.startsWith("this number is binary floating point, computed by the script"), diagnostic.message)
        assertEquals(emptyList(), floatingPointArtifacts(diagnostic.message), "the message shows no binary artifact")
        assertTrue(spanned(source, diagnostic) in "k.mm", "at ${diagnostic.span}")
    }

    @Test
    fun typeErrorsSayWhereTheyAre() {
        val source = "body(\"b\", box(10.mm, 10.deg, 5.mm))"
        val diagnostic = rejected(scripts.run(source, emptyMap()))
        assertTrue("box" in diagnostic.message, diagnostic.message)
        assertTrue(diagnostic.span.start >= source.indexOf("box"), "at ${diagnostic.span}")
    }

    @Test
    fun aScriptReadsTheModelsParametersByName() {
        val source = "body(\"b\", box(w, w, w / 2))"
        val script = accepted(scripts.run(source, mapOf("w" to Quantity.length(10.0))))
        val box = script.declarations.bodies.single().solid as Solid.Extrusion
        assertEquals(Expression.Name("w"), (box.profile as Profile.Rectangle).width)
        assertEquals(setOf("body", "box", "w"), scripts.readNames(source))
    }

    @Test
    fun aRunawayLoopStopsAtTheStepLimitAndSaysWhere() {
        val source = "var i = 0\nwhile (true) { i++ }"
        val diagnostic = rejected(KotlinScripts(ExecutionLimits(steps = 10_000)).run(source, emptyMap()))
        assertEquals("the script ran for more than 10000 steps", diagnostic.message)
        assertTrue(diagnostic.span.start >= source.indexOf("while"), "at ${diagnostic.span}")
    }

    @Test
    fun endlessRecursionStopsAtTheCallDepthLimit() {
        val diagnostic = rejected(scripts.run("fun f(n: Int): Int = f(n + 1)\nval x = f(0)", emptyMap()))
        assertEquals("calls nest deeper than 100", diagnostic.message)
    }

    @Test
    fun scriptsReachOnlyTheModellingApi() {
        listOf("println(\"hello\")", "val f = java.io.File(\"x\")", "val t = kotlin.random.Random.nextInt()").forEach { source ->
            rejected(scripts.run(source, emptyMap()))
        }
    }

    @Test
    fun aParameterIsDeclaredByDelegationOrByItsNameWrittenOut() {
        val source = "val size by param(40.mm)\nbody(\"b\", box(size, size, size))"
        val delegated = accepted(scripts.run(source, emptyMap()))
        val named = accepted(scripts.run("val size = param(\"size\", 40.mm)\nbody(\"b\", box(size, size, size))", emptyMap()))
        assertEquals(named.declarations.bodies.map { it.solid }, delegated.declarations.bodies.map { it.solid })
        fun parameters(script: Script) = script.declarations.parameters.map { it.name to it.value }
        assertEquals(parameters(named), parameters(delegated))
        assertEquals(listOf("size"), delegated.controls.map { it.id.value }, "the literal is the parameter's control")
        assertEquals("val size by param(40.mm)", delegated.declarations.parameters.single().span.of(source))
        val turn = accepted(scripts.run("val turn by param(15.deg)\nbody(\"b\", box(1.mm, 1.mm, 1.mm).rotateZ(turn))", emptyMap()))
        assertEquals(Expression.Literal(Decimal.of(15), Unit.DEGREE, ControlId("turn")), turn.declarations.parameters.single().value)
        val shadowing = rejected(scripts.run("val w by param(5.mm)", mapOf("w" to Quantity.length(1.0))))
        assertEquals("'w' is already a model parameter", shadowing.message)
    }

    @Test
    fun aParameterAScriptDeclaresCannotShadowTheModels() {
        val source = "val w = param(\"w\", 5.mm)"
        assertEquals("'w' is already a model parameter", rejected(scripts.run(source, mapOf("w" to Quantity.length(1.0)))).message)
    }

    @Test
    fun controlsSayHowTheScriptOffersThem() {
        val source = """
            val size by param(40.mm)
            val gap = 2.mm
            var step = 5.mm
            val count = 3
            val offset = gap + 1.mm
            fun inner(): Length {
                val local = 7.mm
                return local
            }
            body("b", box(size, size, 10.mm).move(gap, 0.mm, 0.mm))
        """.trimIndent()
        val controls = accepted(scripts.run(source, emptyMap())).controls
        assertEquals(
            listOf("size" to ControlOrigin.PARAMETER, "gap" to ControlOrigin.VALUE, "count" to ControlOrigin.VALUE),
            controls.filter { it.origin != ControlOrigin.LITERAL }.map { it.id.value to it.origin },
            "a var, a literal in an expression or a function, and an argument are literals only",
        )
        assertEquals(9, controls.size, "every literal is still a control")
        val wider = accepted(scripts.withControl(source, ControlId("gap"), assertNotNull(ControlValue.parse("3 mm"))))
        assertTrue("val gap = 3.mm" in wider, wider)
    }

    @Test
    fun scriptsDestructureAndLoopConcisely() {
        val source = """
            val sizes = listOf(10.mm to 5.mm, 20.mm to 8.mm, 30.mm to 2.mm)
            for ((i, size) in sizes.withIndex()) {
                val (width, height) = size
                if (height < 3.mm) continue
                body("b${'$'}i", box(width, width, height).move((i * 40).mm, 0.mm, 0.mm))
            }
        """.trimIndent()
        val bodies = accepted(scripts.run(source, emptyMap())).declarations.bodies
        assertEquals(listOf("b0", "b1"), bodies.map { it.name })
        val second = (bodies[1].solid as Solid.Moved).solid as Solid.Extrusion
        assertEquals(Expression.Literal(Decimal.of(20), Unit.MILLIMETRE, ControlId("#2")), (second.profile as Profile.Rectangle).width)
    }

    @Test
    fun subtractTakesItsTargetThenAnyNumberOfTools() {
        val tools = "cylinder(2.mm, 30.mm).move(5.mm, 5.mm, -5.mm), cylinder(2.mm, 30.mm).move(15.mm, 15.mm, -5.mm)"
        val asFunction = accepted(scripts.run("body(\"b\", subtract(box(20.mm, 20.mm, 20.mm), $tools))", emptyMap()))
        val asMember = accepted(scripts.run("body(\"b\", box(20.mm, 20.mm, 20.mm).subtract($tools))", emptyMap()))
        val subtraction = asFunction.declarations.bodies.single().solid as Solid.Subtraction
        assertEquals(2, subtraction.tools.size)
        assertEquals(asMember.declarations.bodies.single().solid, subtraction)
        val written = scripts.write(asFunction.declarations)
        assertEquals(subtraction, accepted(scripts.run(written, emptyMap())).declarations.bodies.single().solid, written)
    }

    @Test
    fun scriptsWrittenFromStructuresReadBackToTheSameStructures() {
        val source = "val size by param(40.mm)\nbody(\"block\", box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm).rotateZ(-15.deg))\n"
        val declarations = accepted(scripts.run(source, emptyMap())).declarations
        assertEquals(source, scripts.write(declarations))
        val again = accepted(scripts.run(scripts.write(declarations), emptyMap())).declarations
        assertEquals(declarations.bodies.map { it.solid }, again.bodies.map { it.solid })
    }

    @Test
    fun controlsAreLabelledByTheDeclarationAndTheRoleTheirLiteralPlays() {
        val source = "val size by param(40.mm)\nbody(\"block\", box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n"
        val controls = accepted(scripts.run(source, emptyMap())).controls
        assertEquals(listOf("size", "block#0", "block#1", "block#2", "block#3"), controls.map { it.id.value })
        assertEquals(listOf("size", "block box.height", "block move.x", "block move.y", "block move.z"), controls.map { it.label })
        assertEquals(ControlId("size"), controls.first().id)
    }

    private fun rejectedText(checked: dittocad.code.Checked<String>) =
        (checked as dittocad.code.Checked.Rejected).diagnostics.single().message
}
