package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.KotliteInterpreter
import com.sunnychung.lib.multiplatform.kotlite.error.EvaluateRuntimeException
import com.sunnychung.lib.multiplatform.kotlite.error.ExecutionLimitException
import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.error.SemanticException
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionEnvironment
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionLimits
import com.sunnychung.lib.multiplatform.kotlite.model.SourcePosition
import com.sunnychung.lib.multiplatform.kotlite.stdlib.CollectionsLibModule
import com.sunnychung.lib.multiplatform.kotlite.stdlib.CoreLibModule
import com.sunnychung.lib.multiplatform.kotlite.stdlib.RangeLibModule
import dittocad.code.Checked
import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.Declarations
import dittocad.code.Diagnostic
import dittocad.code.Frontend
import dittocad.code.Script
import dittocad.code.Span
import dittocad.code.units.Quantity

/**
 * Kotlin scripts, run by kotl, the Kotlin interpreter, in the app itself on every platform. A script declares the
 * parameters and bodies it adds to the model through the modelling API (`param`, `body`, `box`, `20.mm`, ...), reads
 * the model's parameters by name, and reaches nothing else: no files, network, time or randomness. It stops after
 * [limits] steps or calls nested, so a runaway script reports where it was rather than hanging the app.
 */
class KotlinScripts(private val limits: ExecutionLimits = DEFAULT_LIMITS) : Frontend {
    override fun run(source: String, parameters: Map<String, Quantity>): Checked<Script> = when (val read = ScriptSource.read(source)) {
        is Checked.Rejected -> read
        is Checked.Accepted -> run(read.value, parameters)
    }

    private fun run(source: ScriptSource, parameters: Map<String, Quantity>): Checked<Script> {
        val run = ScriptRun(source, parameters)
        val environment = ExecutionEnvironment(limits = limits).apply {
            install(CoreLibModule())
            install(CollectionsLibModule())
            install(RangeLibModule())
            install(ModellingModule(run))
        }
        fun rejected(message: String, position: SourcePosition?) =
            Checked.Rejected(listOf(Diagnostic(message, source.spanAt(position?.index ?: 0))))
        return try {
            KotliteInterpreter(FILE_NAME, source.text, environment).eval()
            Checked.Accepted(run.result())
        } catch (failure: ParseException) {
            rejected(failure.message.orEmpty(), failure.position)
        } catch (failure: SemanticException) {
            rejected(failure.detail, failure.position)
        } catch (failure: ExecutionLimitException) {
            rejected(failure.message.orEmpty(), failure.position)
        } catch (failure: ScriptFailure) {
            rejected(failure.reason, failure.position)
        } catch (failure: EvaluateRuntimeException) {
            val (line, column) = STACK_POSITION.find(failure.stacktrace.firstOrNull().orEmpty())?.destructured?.let { (l, c) ->
                l.toInt() to
                    c.toInt()
            }
                ?: (1 to 1)
            Checked.Rejected(
                listOf(
                    Diagnostic(failure.error.message ?: "the script threw ${failure.error}", source.spanAt(source.indexOf(line, column))),
                ),
            )
        }
    }

    override fun readNames(source: String): Set<String> = ScriptSource.read(source).valueOrNull()?.identifiers.orEmpty()

    override fun withControl(source: String, id: ControlId, value: ControlValue): Checked<String> =
        when (val read = ScriptSource.read(source)) {
            is Checked.Rejected -> read
            is Checked.Accepted -> {
                val control = read.value.controls.firstOrNull { it.id == id }
                when {
                    control == null -> Checked.Rejected(listOf(Diagnostic("there is no control '$id'", Span(0, 0))))
                    value.dimension != control.value.dimension -> Checked.Rejected(
                        listOf(Diagnostic("control '$id' holds ${control.value.dimension}, not ${value.dimension}", control.span)),
                    )
                    else -> Checked.Accepted(source.substring(0, control.span.start) + kotlinOf(value) + source.substring(control.span.end))
                }
            }
        }

    override fun write(declarations: Declarations): String = kotlinOf(declarations)

    companion object {
        /** About a second of interpreting on the desktop, and calls nested no deeper than the interpreter's stack allows. */
        val DEFAULT_LIMITS = ExecutionLimits(steps = 2_000_000, callDepth = 100)

        /** A position at the end of a stack trace line: `name (script:3:14)`. */
        private val STACK_POSITION = Regex("""\($FILE_NAME:(\d+):(\d+)\)""")
    }
}
