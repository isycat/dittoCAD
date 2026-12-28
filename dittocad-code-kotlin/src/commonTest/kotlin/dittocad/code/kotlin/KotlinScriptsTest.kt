package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionLimits
import dittocad.code.Axis
import dittocad.code.ControlId
import dittocad.code.ControlOrigin
import dittocad.code.ControlValue
import dittocad.code.Decimal
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.Plane
import dittocad.code.Profile
import dittocad.code.Script
import dittocad.code.Solid
import dittocad.code.evaluate
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import dittocad.numbers.floatingPointArtifacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Kotlin scripts read exactly as written, refused where they go wrong, with the place in the source. */
class KotlinScriptsTest {
    private val scripts = KotlinScripts()

    private fun spanned(source: String, diagnostic: dittocad.code.Diagnostic) = diagnostic.span.of(source)

    @Test
    fun literalsAreTheNumbersAsWrittenNotBinaryApproximations() {
        val source = "volume(\"plate\", box(0.1.mm, 2.5.mm, 1.mm))"
        val script = accepted(scripts.run(source, emptyMap()))
        val box = script.declarations.bodies.single().solid as Solid.Extrusion
        val width = (box.profile as Profile.Rectangle).width as Expression.Literal
        assertEquals(Decimal.of("0.1"), width.number)
        assertEquals(Unit.MILLIMETRE, width.unit)
        assertEquals(listOf("0.1 mm", "2.5 mm", "1 mm"), script.controls.map { it.value.toString() })
        assertEquals(
            "volume(\"plate\", box(0.3.mm, 2.5.mm, 1.mm))",
            accepted(scripts.withControl(source, script.controls.first().id, assertNotNull(ControlValue.parse("0.3 mm")))),
        )
    }

    @Test
    fun underscoresAndExponentsWriteTheirDecimalsExactly() {
        val source = "volume(\"plate\", box(1_000.mm, 2.5e-1.mm, 1e3.mm))"
        val script = accepted(scripts.run(source, emptyMap()))
        val box = script.declarations.bodies.single().solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        assertEquals(Decimal.of("1000"), (profile.width as Expression.Literal).number)
        assertEquals(Decimal.of("2.5e-1"), (profile.height as Expression.Literal).number)
        assertEquals(listOf("1000 mm", "2.5e-1 mm", "1e3 mm"), script.controls.map { it.value.toString() })
        assertEquals(
            "volume(\"plate\", box(1_000.mm, 0.3.mm, 1e3.mm))",
            accepted(scripts.withControl(source, script.controls[1].id, assertNotNull(ControlValue.parse("0.3 mm")))),
        )
    }

    @Test
    fun aControlTakesTheValueAsTypedWithItsUnitAndSign() {
        val source = "volume(\"b\", box(20.mm, 20.mm, 20.mm).move(-5.mm, 0.mm, 0.mm))"
        val controls = accepted(scripts.run(source, emptyMap())).controls
        assertEquals("-5 mm", controls[3].value.toString())
        val inches = accepted(scripts.withControl(source, controls[0].id, assertNotNull(ControlValue.parse("1 in"))))
        assertEquals("volume(\"b\", box(1.inch, 20.mm, 20.mm).move(-5.mm, 0.mm, 0.mm))", inches)
        val positive = accepted(scripts.withControl(source, controls[3].id, assertNotNull(ControlValue.parse("2 mm"))))
        assertEquals("volume(\"b\", box(20.mm, 20.mm, 20.mm).move(2.mm, 0.mm, 0.mm))", positive)
        val refused = rejectedText(scripts.withControl(source, controls[0].id, assertNotNull(ControlValue.parse("3 deg"))))
        assertEquals("control 'b#0' holds a length, not an angle", refused)
    }

    @Test
    fun aNumberTheScriptComputedInBinaryCannotBecomeALength() {
        val source = "val k = 0.1 + 0.2\nvolume(\"b\", box(k.mm, 1.mm, 1.mm))"
        val diagnostic = rejected(scripts.run(source, emptyMap()))
        assertTrue(diagnostic.message.startsWith("this number is binary floating point, computed by the script"), diagnostic.message)
        assertEquals(emptyList(), floatingPointArtifacts(diagnostic.message), "the message shows no binary artifact")
        assertTrue(spanned(source, diagnostic) in "k.mm", "at ${diagnostic.span}")
    }

    @Test
    fun typeErrorsSayWhereTheyAre() {
        val source = "volume(\"b\", box(10.mm, 10.deg, 5.mm))"
        val diagnostic = rejected(scripts.run(source, emptyMap()))
        assertTrue("box" in diagnostic.message, diagnostic.message)
        assertTrue(diagnostic.span.start >= source.indexOf("box"), "at ${diagnostic.span}")
    }

    @Test
    fun aScriptReadsTheModelsParametersByName() {
        val source = "volume(\"b\", box(w, w, w / 2))"
        val script = accepted(scripts.run(source, mapOf("w" to Quantity.length(10.0))))
        val box = script.declarations.bodies.single().solid as Solid.Extrusion
        assertEquals(Expression.Name("w"), (box.profile as Profile.Rectangle).width)
        assertEquals(setOf("volume", "box", "w"), scripts.readNames(source))
    }

    @Test
    fun aScriptReadsTheModelsPlainNumbersAsWholeOrDecimal() {
        val source = "for (i in 0 until count) volume(\"b\$i\", box(10.mm * ratio, 10.mm, 10.mm).move((i * 20).mm, 0.mm, 0.mm))"
        val scripts = KotlinScripts()
        fun run(count: Double, ratio: Double) =
            accepted(scripts.run(source, mapOf("count" to Quantity.number(count), "ratio" to Quantity.number(ratio)))).declarations.bodies
        val volumes = run(3.0, 0.25)
        assertEquals(listOf("b0", "b1", "b2"), volumes.map { it.name }, "a whole number counts, as an Int")
        val width = ((volumes.first().solid as Solid.Moved).solid as Solid.Extrusion).profile as Profile.Rectangle
        assertEquals(
            Expression.Binary(
                dittocad.code.Operator.TIMES,
                Expression.Literal(Decimal.of(10), Unit.MILLIMETRE, ControlId("b\$i#0")),
                Expression.Name("ratio"),
            ),
            width.width,
            "a decimal is the parameter itself, read exactly by the model",
        )
        assertEquals(4, run(4.0, 0.5).size)
        assertEquals(1, scripts.compilations, "other values of the same kinds run on one compilation")
        run(4.0, 2.0)
        assertEquals(2, scripts.compilations, "a decimal turning whole is another kind: compiled again")
    }

    @Test
    fun aRunawayLoopStopsAtTheStepLimitAndSaysWhere() {
        val source = "var i = 0\nwhile (true) { i++ }"
        val diagnostic = rejected(KotlinScripts(ExecutionLimits(steps = 10_000)).run(source, emptyMap()))
        assertEquals("the script ran for more than 10000 steps", diagnostic.message)
        assertTrue(diagnostic.span.start >= source.indexOf("while"), "at ${diagnostic.span}")
    }

    @Test
    fun aRefusalPointsAtTheMistakeAndSaysWhatToWriteInstead() {
        fun told(source: String) = rejected(scripts.run(source, emptyMap())).let { it.message to it.span.of(source) }
        assertEquals(
            "`box` takes `Length` as `width`, not `Int`: write `12.mm`" to "12",
            told("volume(\"b\", box(12, 1.mm, 1.mm))"),
        )
        assertEquals(
            "`Int` and `Length` cannot be combined with `+`: give the number its unit, as `1.mm`" to "+",
            told("volume(\"b\", box(1 + 1.mm, 1.mm, 1.mm))"),
        )
        assertEquals(
            "`widht` is not declared; did you mean `width`?" to "widht",
            told("val width = 4.mm\nvolume(\"b\", box(widht, 1.mm, 1.mm))"),
        )
        assertEquals(
            "`box` takes (width: Length, depth: Length, height: Length), not (Length, Length)" to "box",
            told("volume(\"b\", box(1.mm, 1.mm))"),
        )
        assertEquals("Expected `,` or `)`" to ")", told("volume(\"b\", box(1.mm, 1.mm, 1.mm)"), "the end, where `)` is missing")
        assertEquals("Expected `,` or `)`" to "2", told("volume(\"b\", box(1.mm 2.mm, 1.mm))"))
        assertEquals("This string is not closed: end it with `\"`" to "\"", told("volume(\"b, box(1.mm, 1.mm, 1.mm))"))
        assertEquals(
            "An `if` that gives a value needs an `else` branch" to "if",
            told("val h = if (true) 1.mm\nvolume(\"b\", box(h, h, h))"),
        )
    }

    @Test
    fun aFailureAsTheScriptRunsIsRefusedWhereItHappens() {
        fun told(source: String) = rejected(scripts.run(source, emptyMap())).let { it.message to it.span.of(source) }
        assertEquals("Division by zero" to "/", told("fun teeth(n: Int) = 12 / n\nval t = teeth(0)\nvolume(\"b\", box(1.mm, 1.mm, 1.mm))"))
        assertEquals(
            "w is too small" to "require",
            told("val w = 3\nrequire(w > 5) { \"w is too small\" }\nvolume(\"b\", box(1.mm, 1.mm, 1.mm))"),
        )
        assertEquals("too wide" to "error", told("error(\"too wide\")\nvolume(\"b\", box(1.mm, 1.mm, 1.mm))"))
        assertEquals("[", told("val x = listOf(1)[3]\nvolume(\"b\", box(x.mm, 1.mm, 1.mm))").second)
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
        val source = "val size by param(40.mm)\nvolume(\"b\", box(size, size, size))"
        val delegated = accepted(scripts.run(source, emptyMap()))
        val named = accepted(scripts.run("val size = param(\"size\", 40.mm)\nvolume(\"b\", box(size, size, size))", emptyMap()))
        assertEquals(named.declarations.bodies.map { it.solid }, delegated.declarations.bodies.map { it.solid })
        fun parameters(script: Script) = script.declarations.parameters.map { it.name to it.value }
        assertEquals(parameters(named), parameters(delegated))
        assertEquals(listOf("size"), delegated.controls.map { it.id.value }, "the literal is the parameter's control")
        assertEquals("val size by param(40.mm)", delegated.declarations.parameters.single().span.of(source))
        val turn = accepted(scripts.run("val turn by param(15.deg)\nvolume(\"b\", box(1.mm, 1.mm, 1.mm).rotateZ(turn))", emptyMap()))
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
            volume("b", box(size, size, 10.mm).move(gap, 0.mm, 0.mm))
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
                volume("b${'$'}i", box(width, width, height).move((i * 40).mm, 0.mm, 0.mm))
            }
        """.trimIndent()
        val bodies = accepted(scripts.run(source, emptyMap())).declarations.bodies
        assertEquals(listOf("b0", "b1"), bodies.map { it.name })
        val second = (bodies[1].solid as Solid.Moved).solid as Solid.Extrusion
        assertEquals(Expression.Literal(Decimal.of(20), Unit.MILLIMETRE, ControlId("#2")), (second.profile as Profile.Rectangle).width)
    }

    @Test
    fun scriptsSumReduceAndSortConcisely() {
        val source = """
            val counts = listOf(3, 1, 2)
            val widest = counts.sortedWith(compareByDescending { it }).first()
            val steps = counts.runningFold(0) { acc, n -> acc + n }
            val gaps = steps.zipWithNext { a, b -> b - a }
            volume("b", box(counts.sum().mm, widest.mm, (steps.last() + gaps.sumOf { it * 2 }).mm))
        """.trimIndent()
        val box = accepted(scripts.run(source, emptyMap())).declarations.bodies.single().solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        assertEquals(listOf(Decimal.of(6), Decimal.of(3)), listOf(profile.width, profile.height).map { (it as Expression.Literal).number })
        assertEquals(Decimal.of(18), (box.distance as Expression.Literal).number)
    }

    @Test
    fun aBuilderInfersWhatItHolds() {
        val source = """
            val sizes = buildList { for (i in 1..3) add((i * 10).mm) }
            volume("b", box(sizes.first(), sizes.last(), 1.mm))
        """.trimIndent()
        val box = accepted(scripts.run(source, emptyMap())).declarations.bodies.single().solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        val sides = listOf(profile.width, profile.height).map { (it as Expression.Literal).number }
        assertEquals(listOf(Decimal.of(10), Decimal.of(30)), sides)
    }

    @Test
    fun scriptsDeclareAsKotlinDoes() {
        val source = """
            data class Hole(val x: Int, val depth: Int)
            sealed class Part
            class Peg(val height: Int) : Part()
            object Plate {
                val thickness = 4
            }
            val Int.doubled: Int get() = this * 2
            fun heightOf(p: Part?): Int {
                if (p == null) return 0
                return if (p is Peg) p.height else 1
            }
            val floor = Plate.thickness
            val (x, depth) = Hole(3, 10).copy(depth = 12)
            volume("b", box((x + depth).mm, heightOf(Peg(7)).doubled.mm, floor.mm))
        """.trimIndent()
        val box = accepted(scripts.run(source, emptyMap())).declarations.bodies.single().solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        val sides = listOf(profile.width, profile.height, box.distance).map { (it as Expression.Literal).number }
        assertEquals(listOf(Decimal.of(15), Decimal.of(14), Decimal.of(4)), sides)
    }

    @Test
    fun aScriptsClassComputesLazily() {
        val source = """
            class Plate(val w: Int, val h: Int) {
                val area by lazy { w * h }
            }
            val plate = Plate(3, 4)
            volume("b", box(plate.area.mm, 1.mm, 1.mm))
        """.trimIndent()
        val box = accepted(scripts.run(source, emptyMap())).declarations.bodies.single().solid as Solid.Extrusion
        assertEquals(Decimal.of(12), ((box.profile as Profile.Rectangle).width as Expression.Literal).number)
    }

    @Test
    fun aScriptReadsASequenceAsFarAsItNeeds() {
        val source = """
            val steps = generateSequence(10) { it * 2 }.takeWhile { it < 100 }.toList()
            volume("b", box(steps.first().mm, steps.last().mm, steps.asSequence().sum().mm))
        """.trimIndent()
        val box = accepted(scripts.run(source, emptyMap())).declarations.bodies.single().solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        val sides = listOf(profile.width, profile.height, box.distance).map { (it as Expression.Literal).number }
        assertEquals(listOf(Decimal.of(10), Decimal.of(80), Decimal.of(150)), sides)
    }

    @Test
    fun aScriptsClassKeepsALambda() {
        val source = """
            class Spacing<T>(val gap: (T) -> Int)
            val spacing = Spacing<Int> { it * 10 }
            volume("b", box(spacing.gap(2).mm, 1.mm, 1.mm))
        """.trimIndent()
        val box = accepted(scripts.run(source, emptyMap())).declarations.bodies.single().solid as Solid.Extrusion
        assertEquals(Expression.Literal(Decimal.of(20), Unit.MILLIMETRE), (box.profile as Profile.Rectangle).width)
    }

    @Test
    fun mathsIsKotlinsByNameAndExactOverLengthsAndAngles() {
        val source = """
            val diagonal = hypot(3.mm, 4.mm)
            val ratio = diagonal / 5.mm
            val side by param(10.mm * sin(30.deg))
            volume("b", box(side, diagonal * ratio, sqrt(2.0).mm + 2.0.pow(3).mm).rotateZ(atan2(3.mm, 4.mm) + PI.rad))
        """.trimIndent()
        val script = accepted(scripts.run(source, emptyMap()))
        val rotated = script.declarations.bodies.single().solid as Solid.Rotated
        val box = rotated.solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        assertEquals("10.mm * sin(30.deg)", kotlinOf(script.declarations.parameters.single().value))
        assertEquals("hypot(3.mm, 4.mm) * (hypot(3.mm, 4.mm) / 5.mm)", kotlinOf(profile.height))
        assertEquals("sqrt(2.0) * 1.mm + 2.0.pow(3) * 1.mm", kotlinOf(box.distance))
        assertEquals("atan2(3.mm, 4.mm) + PI * 1.rad", kotlinOf(rotated.angle))
        fun value(expression: Expression) =
            (expression.evaluate { name -> Quantity.length(5.0).takeIf { name == "side" } } as Evaluated.Value).quantity
        assertTrue(Quantity.length(5.0).isCloseTo(value(script.declarations.parameters.single().value)))
        assertTrue(Quantity.length(5.0).isCloseTo(value(profile.height)))
        assertTrue(Quantity.length(kotlin.math.sqrt(2.0) + 8).isCloseTo(value(box.distance)))
        assertTrue(Quantity(kotlin.math.atan2(3.0, 4.0) + kotlin.math.PI, Dimension.ANGLE).isCloseTo(value(rotated.angle)))
        val written = scripts.write(script.declarations)
        assertEquals(written, scripts.write(accepted(scripts.run(written, emptyMap())).declarations), "the maths reads back as written")
    }

    @Test
    fun areasAndVolumesAreMeasuresAndTheModelsAreRead() {
        val source = """
            val side = sqrt(floor)
            val base: Area = side * 10.mm
            val ratio = floor / base
            volume("b", box(side, base / side * ratio, tank / base).move(cbrt(tank), 0.mm, 0.mm))
        """.trimIndent()
        val model = mapOf("floor" to Quantity(400.0, Dimension.AREA), "tank" to Quantity(8000.0, Dimension.VOLUME))
        val moved = accepted(scripts.run(source, model)).declarations.bodies.single().solid as Solid.Moved
        val box = moved.solid as Solid.Extrusion
        val profile = box.profile as Profile.Rectangle
        assertEquals("sqrt(floor)", kotlinOf(profile.width), "the side of an area is a length")
        assertEquals("sqrt(floor) * 10.mm / sqrt(floor) * (floor / (sqrt(floor) * 10.mm))", kotlinOf(profile.height))
        assertEquals("tank / (sqrt(floor) * 10.mm)", kotlinOf(box.distance), "a volume over an area is a length")
        assertEquals("cbrt(tank)", kotlinOf(moved.offset.x), "the side of a volume is a length")
        fun value(expression: Expression) = (expression.evaluate { model[it] } as Evaluated.Value).quantity
        val sizes = listOf(profile.width, profile.height, box.distance, moved.offset.x)
        assertEquals(listOf(20.0, 20.0, 40.0, 20.0), sizes.map { value(it).value })
        val mixed = rejected(scripts.run("val wrong = floor + 1.mm", model))
        assertTrue("Area" in mixed.message && "Length" in mixed.message, mixed.message)
    }

    @Test
    fun theCubicMeasureIsAVolumeMeasureAndVolumeGivesAVolume() {
        val source = """
            val tank: VolumeMeasure = 2.mm * 3.mm * 4.mm
            val made: Volume = volume(box(cbrt(tank), 1.mm, 1.mm))
            val plate by made
        """.trimIndent()
        assertEquals(listOf("plate"), accepted(scripts.run(source, emptyMap())).declarations.bodies.map { it.name })
        val wrong = rejected(scripts.run("val v: Volume = 2.mm * 3.mm * 4.mm", emptyMap()))
        assertTrue("VolumeMeasure" in wrong.message, wrong.message)
    }

    @Test
    fun everyVolumeAScriptHoldsIsAVolume() {
        // What box(...) gives, what a cut gives, and a volume declared by delegation are all one type (report 277).
        val source = """
            fun peg(r: Length): Volume = cylinder(r, 2.mm)
            val block by volume(box(4.mm, 4.mm, 4.mm))
            val again: Volume = block
            val holed: Volume = again - peg(1.mm)
            val part by holed
        """.trimIndent()
        assertEquals(listOf("block", "part"), accepted(scripts.run(source, emptyMap())).declarations.bodies.map { it.name })
        val wrong = rejected(scripts.run("val v: Volume = 2.mm", emptyMap()))
        assertTrue("Volume" in wrong.message && "Solid" !in wrong.message, wrong.message)
    }

    @Test
    fun mathsComputesFreelyButOnlyExactNumbersReachTheModel() {
        val computed = rejected(scripts.run("val k = sqrt(2.0) * 2.0\nvolume(\"b\", box(k.mm, 1.mm, 1.mm))", emptyMap()))
        assertTrue(computed.message.startsWith("this number is binary floating point"), computed.message)
        val count = accepted(scripts.run("val n = floor(7.5 / 2.0).toInt()\nvolume(\"b\", box(n.mm, 1.mm, 1.mm))", emptyMap()))
        val width = ((count.declarations.bodies.single().solid as Solid.Extrusion).profile as Profile.Rectangle).width
        assertEquals(Expression.Literal(Decimal.of(3), Unit.MILLIMETRE), width, "a whole number is exact however it was computed")
        accepted(scripts.run("val r = sqrt(-1.0)", emptyMap())) // NaN, as Kotlin's: a size it reaches is a problem of what reads it
    }

    @Test
    fun aVolumeIsDeclaredByDelegationAndItsSolidReadsOn() {
        val source = """
            val plate by volume(box(40.mm, 20.mm, 5.mm))
            val holed by volume(plate.cut(cylinder(3.mm, 10.mm).move(10.mm, 10.mm, -1.mm)))
            for (i in 0 until 2) volume("peg${'$'}i", cylinder(2.mm, 8.mm).move((i * 10).mm, 30.mm, 0.mm))
        """.trimIndent()
        val script = accepted(scripts.run(source, emptyMap()))
        val bodies = script.declarations.bodies
        assertEquals(listOf("plate", "holed", "peg0", "peg1"), bodies.map { it.name })
        assertEquals(source.lines()[0], source.substring(bodies[0].span.start, bodies[0].span.end), "the declaration is its place")
        val holed = bodies[1].solid as Solid.Subtraction
        assertEquals((bodies[0].solid as Solid.Extrusion).copy(name = ""), (holed.target as Solid.Extrusion).copy(name = ""))
        assertEquals(listOf("plate#0", "plate#1", "plate#2"), script.controls.take(3).map { it.id.value })
        val written = scripts.write(script.declarations)
        assertTrue(written.lines().take(2).all { it.startsWith("val ") && " by volume(" in it }, written)
        assertEquals(written, scripts.write(accepted(scripts.run(written, emptyMap())).declarations), "it reads back as written")
        val taken = scripts.write(accepted(scripts.run("volume(\"box\", box(1.mm, 1.mm, 1.mm))", emptyMap())).declarations)
        assertEquals("volume(\"box\", box(1.mm, 1.mm, 1.mm))\n", taken, "a name the API has taken is written out")
    }

    @Test
    fun aSolidIsBlendedShelledAndDraftedAndReadsBackAsWritten() {
        val source = "val cup by volume(cylinder(10.mm, 20.mm).chamfer(1.mm, \"top\").shell(2.mm, \"top\"))\n" +
            "val boss by volume(box(10.mm, 10.mm, 8.mm).draft(3.deg, \"side0\", \"side2\").fillet(2.mm))\n"
        val script = accepted(scripts.run(source, emptyMap()))
        val (cup, boss) = script.declarations.bodies.map { it.solid }
        val shelled = assertIs<Solid.Shelled>(cup)
        assertEquals(listOf("top"), shelled.open)
        assertEquals("cup.shell2", shelled.name)
        val chamfered = assertIs<Solid.Blended>(shelled.solid)
        assertEquals(Solid.Blended.Rounding.CHAMFER, chamfered.rounding)
        val filleted = assertIs<Solid.Blended>(boss)
        assertEquals(emptyList(), filleted.faces, "a fillet with no pick rounds every edge")
        assertEquals("boss.fillet2", filleted.name)
        val drafted = assertIs<Solid.Drafted>(filleted.solid)
        assertEquals(listOf("side0", "side2"), drafted.faces)
        assertEquals(source, scripts.write(script.declarations), "it reads back as written")
    }

    @Test
    fun aProfileIsRevolvedAboutTheYAxisAndReadsBackAsWritten() {
        val source = "val ring by volume(revolve(rectangle(10.mm, 30.mm).at(10.mm, 0.mm), 270.deg))\n"
        val script = accepted(scripts.run(source, emptyMap()))
        val revolution = script.declarations.bodies.single().solid as Solid.Revolution
        assertEquals("ring.revolve0", revolution.name)
        assertEquals(
            listOf("10.mm", "30.mm"),
            (revolution.profile as Profile.Rectangle).let {
                listOf(kotlinOf(it.width), kotlinOf(it.height))
            },
        )
        assertEquals(listOf("10.mm", "0.mm", "270.deg"), listOf(revolution.x, revolution.y, revolution.angle).map(::kotlinOf))
        assertEquals(source, scripts.write(script.declarations), "it reads back as written")
        assertTrue(script.controls.any { it.label.endsWith("revolve.angle") }, script.controls.map { it.label }.toString())
        val torus = accepted(scripts.run("volume(\"t\", revolve(circle(5.mm).at(15.mm, 10.mm), 360.deg))", emptyMap()))
        assertIs<Profile.Circle>((torus.declarations.bodies.single().solid as Solid.Revolution).profile)
    }

    @Test
    fun aPatternKeepsThePickedCurvesInOrderWhenWrittenBack() {
        val source = "val guide by sketch()\nval row by volume(box(2.mm, 2.mm, 2.mm).pattern(3, path(guide, \"C5\", \"C4\")))\n"
        val script = accepted(scripts.run(source, emptyMap()))
        val pattern = assertIs<Solid.Pattern>(script.declarations.bodies.single().solid)
        assertEquals(Solid.Pattern.Step.Path("guide", listOf("C5", "C4")), pattern.step)
        assertEquals(source, kotlinOf(script.declarations))
    }

    @Test
    fun aSolidIsPatternedAlongOrRoundAnAxisAndMirroredInAPlaneAndReadsBackAsWritten() {
        val source = "val row by volume(box(10.mm, 10.mm, 10.mm).pattern(4, along(X, 15.mm)))\n" +
            "val ring by volume(cylinder(2.mm, 5.mm).move(20.mm, 0.mm, 0.mm).pattern(6, around(Z, 90.deg).at(1.mm, 2.mm, 0.mm)))\n" +
            "val image by volume(box(10.mm, 10.mm, 10.mm).mirror(YZ, 20.mm))\n" +
            "val twin by volume(cylinder(2.mm, 5.mm).mirror(XY))\n"
        val script = accepted(scripts.run(source, emptyMap()))
        val (row, ring, image, twin) = script.declarations.bodies.map { it.solid }
        val pattern = assertIs<Solid.Pattern>(row)
        assertEquals("row.pattern1", pattern.name, "named after the primitive it repeats")
        val along = assertIs<Solid.Pattern.Step.Along>(pattern.step)
        assertEquals(Axis.X to "15.mm", along.axis to kotlinOf(along.spacing))
        assertEquals("4", kotlinOf(pattern.count))
        val around = assertIs<Solid.Pattern.Step.Around>(assertIs<Solid.Pattern>(ring).step)
        assertEquals(listOf("90.deg", "1.mm", "2.mm", "0.mm"), (listOf(around.angle) + around.origin.coordinates).map(::kotlinOf))
        assertEquals(Plane.YZ, assertIs<Solid.Mirrored>(image).plane)
        assertEquals("image.mirror1", image.name)
        val mirrored = assertIs<Solid.Mirrored>(twin)
        assertEquals(Plane.XY, mirrored.plane)
        assertEquals(Expression.ZERO_LENGTH, mirrored.offset, "in the plane itself")
        assertEquals(source, scripts.write(script.declarations), "it reads back as written")
        val labels = script.controls.map { it.label }
        val roles = listOf("pattern.count", "along.spacing", "around.angle", "mirror.offset")
        assertTrue(roles.all { role -> labels.any { it.endsWith(role) } }, "$labels")
    }

    @Test
    fun aSolidIsCutByAPlaneEitherWayAndReadsBackAsWritten() {
        val source = "val low by volume(box(10.mm, 10.mm, 10.mm).cut(XY, 4.mm))\n" +
            "val high by volume(cylinder(2.mm, 5.mm).cut(-YZ))\n"
        val script = accepted(scripts.run(source, emptyMap()))
        val (low, high) = script.declarations.bodies.map { assertIs<Solid.CutByPlane>(it.solid) }
        assertEquals(listOf(Plane.XY, false, "4.mm"), listOf(low.plane, low.flipped, kotlinOf(low.offset)))
        assertEquals("low.cut1", low.name)
        assertEquals(listOf(Plane.YZ, true), listOf(high.plane, high.flipped))
        assertEquals(source, scripts.write(script.declarations), "it reads back as written")
        assertTrue(script.controls.any { it.label.endsWith("cut.offset") }, script.controls.map { it.label }.toString())
        val called = accepted(scripts.run("volume(\"low\", cut(box(10.mm, 10.mm, 10.mm), XY, 4.mm))", emptyMap()))
        assertEquals(kotlinOf(low), kotlinOf(called.declarations.bodies.single().solid), "cut(target, plane) is target.cut(plane)")
    }

    @Test
    fun aPatternHoldsTwoToAThousandAndOnlyOneRoundAnAxisHasACentre() {
        val few = rejected(scripts.run("volume(\"b\", box(1.mm, 1.mm, 1.mm).pattern(1, along(X, 2.mm)))", emptyMap()))
        assertEquals("a pattern holds 2 to 1000 with its source, not 1", few.message)
        val centred = "volume(\"b\", box(1.mm, 1.mm, 1.mm).pattern(2, along(X, 2.mm).at(1.mm, 0.mm, 0.mm)))"
        val along = rejected(scripts.run(centred, emptyMap()))
        assertTrue("along an axis has no centre" in along.message, along.message)
    }

    @Test
    fun cutTakesItsTargetThenAnyNumberOfTools() {
        val tools = "cylinder(2.mm, 30.mm).move(5.mm, 5.mm, -5.mm), cylinder(2.mm, 30.mm).move(15.mm, 15.mm, -5.mm)"
        val asFunction = accepted(scripts.run("volume(\"b\", cut(box(20.mm, 20.mm, 20.mm), $tools))", emptyMap()))
        val asMember = accepted(scripts.run("volume(\"b\", box(20.mm, 20.mm, 20.mm).cut($tools))", emptyMap()))
        val cut = asFunction.declarations.bodies.single().solid as Solid.Subtraction
        assertEquals(2, cut.tools.size)
        assertEquals(asMember.declarations.bodies.single().solid, cut)
        val written = scripts.write(asFunction.declarations)
        assertEquals(cut, accepted(scripts.run(written, emptyMap())).declarations.bodies.single().solid, written)
    }

    @Test
    fun scriptsWrittenFromStructuresReadBackToTheSameStructures() {
        val source = "val size by param(40.mm)\nval block by volume(box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm).rotateZ(-15.deg))\n"
        val declarations = accepted(scripts.run(source, emptyMap())).declarations
        assertEquals(source, scripts.write(declarations))
        val again = accepted(scripts.run(scripts.write(declarations), emptyMap())).declarations
        assertEquals(declarations.bodies.map { it.solid }, again.bodies.map { it.solid })
    }

    @Test
    fun controlsAreLabelledByTheDeclarationAndTheRoleTheirLiteralPlays() {
        val source = "val size by param(40.mm)\nvolume(\"block\", box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n"
        val controls = accepted(scripts.run(source, emptyMap())).controls
        assertEquals(listOf("size", "block#0", "block#1", "block#2", "block#3"), controls.map { it.id.value })
        assertEquals(listOf("size", "block box.height", "block move.x", "block move.y", "block move.z"), controls.map { it.label })
        assertEquals(ControlId("size"), controls.first().id)
    }

    private fun rejectedText(checked: dittocad.code.Checked<String>) =
        (checked as dittocad.code.Checked.Rejected).diagnostics.single().message
}
