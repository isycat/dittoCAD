package dittocad.code.kotlin

import dittocad.code.ControlId
import dittocad.code.ParameterRole
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.ScriptHandle
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A script's x, y, z, width and height (regression case 88): declared as such (`xParam`), or named so (`val width by
 * param`) where no declaration claims the role; the evaluation says where each acts, for a drag handle.
 */
class ParameterRolesTest {
    private val scripts = KotlinScripts()

    private val source = """
        val x by param(10.mm)
        val left by xParam(30.mm)
        val width by param(40.mm)
        val size by heightParam(20.mm)
        volume("b", box(width, 10.mm, size).move(left, 0.mm, 0.mm))
    """.trimIndent()

    @Test
    fun aDeclarationGivesARoleAndANameDoesWhereNoneClaimsIt() {
        val parameters = accepted(scripts.run(source, emptyMap())).declarations.parameters
        assertEquals(
            listOf("x" to null, "left" to ParameterRole.X, "width" to ParameterRole.WIDTH, "size" to ParameterRole.HEIGHT),
            parameters.map { it.name to it.role },
            "x is left's, since left is declared the x",
        )
        val written = scripts.write(accepted(scripts.run(source, emptyMap())).declarations)
        assertEquals(
            listOf("val x by param(10.mm)", "val left by xParam(30.mm)", "val width by param(40.mm)", "val size by heightParam(20.mm)"),
            written.lines().take(4),
        )
        assertEquals(parameters.map { it.role }, accepted(scripts.run(written, emptyMap())).declarations.parameters.map { it.role })
    }

    @Test
    fun theEvaluationSaysWhereEachRoleActs() {
        val part = Part().adding("block", CodeFeature(source)).first
        val evaluation = Evaluator(scripts = scripts).evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        val handles = evaluation.scriptHandles.values.single().associateBy { it.parameter }
        // The block spans x 30 to 70, y 0 to 10, z 0 to 20.
        assertEquals(ScriptHandle("left", ParameterRole.X, ControlId("left"), Vec3(50.0, 5.0, 10.0), Vec3.X), handles["left"])
        assertEquals(ScriptHandle("width", ParameterRole.WIDTH, ControlId("width"), Vec3(70.0, 5.0, 10.0), Vec3.X), handles["width"])
        assertEquals(ScriptHandle("size", ParameterRole.HEIGHT, ControlId("size"), Vec3(50.0, 5.0, 20.0), Vec3.Z), handles["size"])
        assertEquals(setOf("left", "width", "size"), handles.keys)
    }
}
