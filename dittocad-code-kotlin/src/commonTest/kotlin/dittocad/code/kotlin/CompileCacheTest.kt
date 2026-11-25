package dittocad.code.kotlin

import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.Decimal
import dittocad.code.Expression
import dittocad.code.Profile
import dittocad.code.Solid
import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A script is compiled once per edit a person makes to its structure. Evaluating the model again, changing the
 * model's parameters, and editing the script's numbers through its controls run the compilation already made.
 */
class CompileCacheTest {
    private val scripts = KotlinScripts()

    /** Each result is what a front end that never saw the script before gives for the same text. */
    private fun runAsFresh(source: String, parameters: Map<String, Quantity> = emptyMap()) = scripts.run(source, parameters).also {
        assertEquals(KotlinScripts().run(source, parameters), it, "as a fresh compilation runs:\n$source")
    }

    @Test
    fun theModelsParametersChangingRunsTheCompiledScript() {
        val source = "val count = if (w > 15.mm) 3 else 1\nvar i = 0\nwhile (i < count) {\n    volume(\"b\$i\", box(w, w, w))\n    i++\n}"
        listOf(10.0, 20.0, 12.0, 40.0).forEach { width ->
            val bodies = accepted(runAsFresh(source, mapOf("w" to Quantity.length(width)))).declarations.bodies
            assertEquals(if (width > 15) 3 else 1, bodies.size, "with w = $width mm")
        }
        assertEquals(1, scripts.compilations)
        rejected(scripts.run(source, mapOf("w" to Quantity.of(10.0, Unit.DEGREE))))
        assertEquals(2, scripts.compilations, "an angle where a length was is checked again")
    }

    @Test
    fun aControlsEditRunsTheCompiledScriptWithTheNumberAsEdited() {
        val source = "val size by param(40.mm)\nvolume(\"block\", box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n"
        val controls = accepted(runAsFresh(source)).controls
        fun edit(text: String, id: String, value: String) =
            accepted(scripts.withControl(text, ControlId(id), assertNotNull(ControlValue.parse(value)))).also { runAsFresh(it) }
        val dragged = (95..125 step 3).fold(source) { text, millimetres -> edit(text, "size", "$millimetres mm") }
        assertEquals(1, scripts.compilations, "a control dragged through eleven values, to three digits")
        val edited = edit(edit(dragged, "block#1", "-3 mm"), "block#0", "1 in")
        assertEquals(
            "val size by param(125.mm)\nvolume(\"block\", box(size, size, 1.inch).move(-3.mm, 0.mm, 0.mm))\n",
            edited,
        )
        val script = accepted(scripts.run(edited, emptyMap()))
        assertEquals(Expression.Literal(Decimal.of(125), Unit.MILLIMETRE, ControlId("size")), script.declarations.parameters.single().value)
        val moved = script.declarations.bodies.single().solid as Solid.Moved
        assertEquals(Expression.Negation(Expression.Literal(Decimal.of(3), Unit.MILLIMETRE, ControlId("block#1"))), moved.offset.x)
        assertEquals(controls.map { it.label }, script.controls.map { it.label })
        assertEquals(3, scripts.compilations, "and once each for the minus sign the move gained and the height's new unit")
    }

    @Test
    fun diagnosticsAfterAnEditSayWhereTheEditedTextIsWrong() {
        val source = "val w by param(5.mm)\nval k = 0.1 + 0.2\nvolume(\"b\", box(k.mm, 1.mm, 1.mm))"
        rejected(runAsFresh(source))
        val edited = source.replace("5.mm", "12345.mm").replace("0.1 +", "0.125 +")
        val diagnostic = rejected(runAsFresh(edited))
        val call = edited.indexOf("k.mm")
        assertTrue(diagnostic.span.start >= call && diagnostic.span.end <= call + "k.mm".length, "at ${diagnostic.span}")
        assertEquals(1, scripts.compilations)
    }

    @Test
    fun aStructuralEditCompilesOnceAndUndoingItCompilesNothing() {
        val first = "volume(\"a\", box(10.mm, 10.mm, 10.mm))"
        val second = "$first\nvolume(\"b\", cylinder(5.mm, 10.mm))"
        listOf(first, second, second, first, second).forEach { runAsFresh(it) }
        assertEquals(2, scripts.compilations)
    }

    @Test
    fun aBrokenScriptIsNotCheckedAgainForEachRun() {
        val source = "volume(\"b\", box(w, 10.deg, 5.mm))"
        listOf(1.0, 2.0, 3.0).forEach { rejected(runAsFresh(source, mapOf("w" to Quantity.length(it)))) }
        assertEquals(1, scripts.compilations)
    }

    @Test
    fun aNumberWhoseValueTheTypeCheckReadIsCheckedAgainWhenItChanges() {
        accepted(runAsFresh("val b: Byte = 12\nvolume(\"b\", box(1.mm, 1.mm, 1.mm))"))
        rejected(runAsFresh("val b: Byte = 300\nvolume(\"b\", box(1.mm, 1.mm, 1.mm))"))
        assertEquals(2, scripts.compilations)
    }

    @Test
    fun everyCompilationSharesOneLibrary() {
        val setUp = librariesAfterOne()
        listOf(
            "volume(\"a\", box(1.mm, 1.mm, 1.mm))",
            "volume(\"b\", cylinder(1.mm, 1.mm))",
            "val s by param(2.mm)\nvolume(\"c\", box(s, s, s))",
        )
            .forEach { accepted(runAsFresh(it)) }
        assertEquals(3, scripts.compilations)
        assertEquals(setUp, ScriptLibrary.setUp, "kotl's library is set up once, not for each compilation")
    }

    @Test
    fun eachScriptSeesItsOwnDeclarationsAndTheModelsParameters() {
        val setUp = librariesAfterOne()
        fun script(order: String) = "class V(val n: Int) : Comparable<V> { override fun compareTo(other: V): Int = $order }\n" +
            "val w = if (V(1) < V(2)) 10.mm else 1.mm\nvolume(\"b\", box(w, depth, depth))"
        val ascending = script("n - other.n")
        val descending = script("other.n - n")
        val model = mapOf("depth" to Quantity.length(5.0))
        fun width(source: String): Decimal {
            val box = accepted(runAsFresh(source, model)).declarations.bodies.single().solid as Solid.Extrusion
            return ((box.profile as Profile.Rectangle).width as Expression.Literal).number
        }
        repeat(2) {
            assertEquals(Decimal.of(10), width(ascending), "this script's V orders ascending")
            assertEquals(Decimal.of(1), width(descending), "this one's descending, though both name the class V")
        }
        rejected(runAsFresh(ascending, emptyMap()))
        rejected(runAsFresh("volume(\"b\", box(V(1).n.mm, 1.mm, 1.mm))", model))
        assertEquals(setUp, ScriptLibrary.setUp)
    }

    /**
     * Each document has front ends of its own (the window's, the engine's, conversions'), and opening one set kotl's
     * library up again: most of opening the sample model. Front ends on one thread share one library, set up once.
     */
    @Test
    fun anotherFrontEndOnTheThreadSetsUpNoLibrary() {
        val setUp = librariesAfterOne()
        repeat(3) { accepted(KotlinScripts().run("val s by param(2.mm)\nvolume(\"c\", box(s, s, s))", emptyMap())) }
        assertEquals(setUp, ScriptLibrary.setUp, "front ends made for new documents set kotl's library up again")
    }

    /** How many libraries are set up once this thread's is: what no later compilation on it may change. */
    private fun librariesAfterOne(): Int {
        accepted(scripts.run("volume(\"a\", box(1.mm, 1.mm, 1.mm))", emptyMap()))
        return ScriptLibrary.setUp
    }

    @Test
    fun theCacheKeepsTheShapesUsedLast() {
        val shapes = (0..KotlinScripts.CACHED).map { "volume(\"b$it\", box(1.mm, 1.mm, 1.mm))" }
        shapes.forEach { accepted(scripts.run(it, emptyMap())) }
        accepted(scripts.run(shapes.last(), emptyMap()))
        assertEquals(KotlinScripts.CACHED + 1, scripts.compilations)
        accepted(scripts.run(shapes.first(), emptyMap()))
        assertEquals(KotlinScripts.CACHED + 2, scripts.compilations, "the shape used longest ago made way")
    }
}
