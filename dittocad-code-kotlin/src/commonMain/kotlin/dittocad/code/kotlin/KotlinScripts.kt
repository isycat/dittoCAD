package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Interpreter
import com.sunnychung.lib.multiplatform.kotlite.Parser
import com.sunnychung.lib.multiplatform.kotlite.SemanticAnalyzer
import com.sunnychung.lib.multiplatform.kotlite.error.EvaluateRuntimeException
import com.sunnychung.lib.multiplatform.kotlite.error.ExecutionLimitException
import com.sunnychung.lib.multiplatform.kotlite.error.OperatorMismatchException
import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.error.SemanticException
import com.sunnychung.lib.multiplatform.kotlite.error.TypeMismatchException
import com.sunnychung.lib.multiplatform.kotlite.lexer.Lexer
import com.sunnychung.lib.multiplatform.kotlite.model.ASTNode
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionEnvironment
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionLimits
import dittocad.code.Checked
import dittocad.code.CodeToken
import dittocad.code.Control
import dittocad.code.ControlId
import dittocad.code.ControlType
import dittocad.code.ControlValue
import dittocad.code.Declaration
import dittocad.code.Declarations
import dittocad.code.Diagnostic
import dittocad.code.FaceValue
import dittocad.code.Frontend
import dittocad.code.Script
import dittocad.code.Span
import dittocad.code.Suggestions
import dittocad.code.units.Quantity

/**
 * Kotlin scripts, run by kotl, the Kotlin interpreter, in the app itself on every platform. A script declares the
 * parameters and bodies it adds to the model through the modelling API (`param`, `body`, `box`, `20.mm`, ...), reads
 * the model's parameters by name, and reaches nothing else: no files, network, time or randomness. It stops after
 * [limits] steps or calls nested, so a runaway script reports where it was rather than hanging the app.
 *
 * A script is compiled once per shape a person writes: parsed and type-checked against kotl's library, whose
 * built-ins are analysed once per thread ([ScriptLibrary]), not once per document or front end; every compilation on a
 * thread runs on that thread's one interpreter, the library registered in it once. A script
 * runs on its compilation for as long as it is cached: when the model's parameters change, when the model is evaluated
 * again, and when only the numbers it writes change, as a control's edit changes them. The cache keeps the [CACHED]
 * shapes used last. It belongs to one thread at a time, as the evaluator's caches do.
 */
class KotlinScripts(private val limits: ExecutionLimits = DEFAULT_LIMITS) : Frontend {
    private val cache = LinkedHashMap<CompileKey, Compilation>()

    /** How many times a script has been compiled: once per shape and kinds of model parameter read, while cached. */
    var compilations: Int = 0
        private set

    /**
     * The library this front end's scripts are made from: its thread's, shared with every other front end there, or,
     * for limits other than [DEFAULT_LIMITS], its own.
     */
    private val own: ScriptLibrary? by lazy { if (limits === DEFAULT_LIMITS) null else ScriptLibrary(limits) }

    private fun library(): ScriptLibrary = own ?: ScriptLibrary.here()

    override fun run(source: String, parameters: Map<String, Quantity>, faces: Map<String, FaceValue>): Checked<Script> =
        when (val read = ScriptSource.read(source)) {
            is Checked.Rejected -> read
            is Checked.Accepted -> run(read.value, parameters, faces)
        }

    private fun run(source: ScriptSource, parameters: Map<String, Quantity>, faces: Map<String, FaceValue>): Checked<Script> {
        val model = parameters.filterKeys { it in source.identifiers }
            .mapNotNull { (name, value) -> ModelKind.of(value)?.let { name to it } }
            .toMap()
        val library = library()
        val cached = take(CompileKey(source.shape, shaped = true, model), library)
            ?: take(CompileKey(source.text, shaped = false, model), library)
            ?: compile(source, model, library).also { put(it.key(model), it) }
        return when (cached) {
            is Compilation.Failed -> cached.diagnostic
            is Compilation.Compiled -> run(cached, source, parameters, faces)
        }
    }

    /** The compilation kept under [key], made from [library]: one made on another thread's is never run on this one. */
    private fun take(key: CompileKey, library: ScriptLibrary): Compilation? =
        cache[key]?.takeIf { it !is Compilation.Compiled || it.library === library }?.also {
            cache.remove(key)
            cache[key] = it
        }

    private fun put(key: CompileKey, compilation: Compilation) {
        cache[key] = compilation
        if (cache.size > CACHED) cache.remove(cache.keys.first())
    }

    private fun compile(source: ScriptSource, model: Map<String, ModelKind>, library: ScriptLibrary): Compilation {
        compilations++
        val environment = library.environment.forProgram(modelParameters(library.slot, model))
        return try {
            val parser = Parser(Lexer(FILE_NAME, source.text))
            val tree = parser.script()
            val analyzer = SemanticAnalyzer(tree, environment).apply { analyze() }
            // Reused for other numbers only where the source reads its numbers as the parser does, and the analysis
            // read none of their values.
            val shaped = analyzer.literalsRead.isEmpty() && parser.literalPositions == source.numbers.map { it.start }.toSet()
            Compilation.Compiled(source, tree, environment, shaped, library)
        } catch (failure: ParseException) {
            Compilation.Failed(source, rejected(source, failure.detail, failure.position?.index))
        } catch (failure: SemanticException) {
            Compilation.Failed(source, rejected(source, failure.detail + unitHint(source, failure), failure.position.index))
        }
    }

    private fun run(
        compiled: Compilation.Compiled,
        source: ScriptSource,
        parameters: Map<String, Quantity>,
        faces: Map<String, FaceValue>,
    ): Checked<Script> {
        val same = compiled.source.text == source.text
        val at: (Int) -> Int = { index -> if (same) index else compiled.source.offsetIn(source, index) }
        val run = ScriptRun(source, parameters, at, faces)
        val library = compiled.library
        val slot = library.slot
        check(slot.current == null) { "a script started while another was running: KotlinScripts runs one at a time" }
        slot.current = run
        fun rejected(message: String, index: Int?) = rejected(source, message, index?.let(at))
        return try {
            val runner = library.runner ?: Interpreter(compiled.tree, compiled.environment).also { library.runner = it }
            runner.reset(compiled.tree, compiled.environment, compiled.source.numbersIn(source))
            Checked.Accepted(run.result(runner.eval()))
        } catch (failure: ExecutionLimitException) {
            rejected(failure.message.orEmpty(), failure.position.index)
        } catch (failure: ScriptFailure) {
            rejected(failure.reason, failure.position.index)
        } catch (failure: EvaluateRuntimeException) {
            val (line, column) = STACK_POSITION.find(failure.stacktrace.firstOrNull().orEmpty())?.destructured
                ?.let { (l, c) -> l.toInt() to c.toInt() }
                ?: (1 to 1)
            rejected(failure.error.message ?: "the script threw ${failure.error}", compiled.source.indexOf(line, column))
        } finally {
            slot.current = null
        }
    }

    override fun readNames(source: String): Set<String> = ScriptSource.read(source).valueOrNull()?.identifiers.orEmpty()

    override fun inputNames(source: String): List<String> =
        ScriptSource.read(source).valueOrNull()?.declarations.orEmpty().filter { it.declarer == Declarer.FACE }.map { it.name }

    override fun sketchNames(source: String): List<String> =
        ScriptSource.read(source).valueOrNull()?.declarations.orEmpty().filter { it.declarer == Declarer.SKETCH }.map { it.name }

    override fun withControl(source: String, id: ControlId, value: ControlValue): Checked<String> {
        val read = when (val checked = ScriptSource.read(source)) {
            is Checked.Rejected -> return checked
            is Checked.Accepted -> checked.value
        }
        val control =
            read.controls.firstOrNull { it.id == id }
                ?: return Checked.Rejected(listOf(Diagnostic("there is no control '$id'", Span(0, 0))))
        return when (val written = written(control, value)) {
            is Checked.Accepted -> Checked.Accepted(
                source.substring(0, control.span.start) + written.value + source.substring(control.span.end),
            )
            is Checked.Rejected -> written
        }
    }

    /**
     * [value] as the script writes it for [control]: a measure's number in the control's dimension, a whole number with
     * no fraction, a decimal one with one (`3.0`), `true` or `false`, or a choice's entry with its enum, `Style.SQUARE`.
     */
    private fun written(control: Control, value: ControlValue): Checked<String> {
        val number = value as? ControlValue.Number
        val entry = (value as? ControlValue.Entry)?.name
        val text = when (val type = control.type) {
            is ControlType.Measure -> number?.takeIf { it.dimension == type.dimension }?.let(::kotlinOf)
            ControlType.Whole -> number?.takeIf { it.unit == null && ControlType.of(it) == ControlType.Whole }?.let(::kotlinOf)
            ControlType.DecimalNumber -> number?.takeIf { it.unit == null }?.let(::kotlinOf)
                ?.let { if (ControlType.of(number) == ControlType.Whole) "$it.0" else it }
            ControlType.Truth -> entry?.takeIf { it == "true" || it == "false" }
            is ControlType.Choice -> entry?.takeIf { it in type.entries }?.let { "${type.name}.$it" }
        }
        return text?.let { Checked.Accepted(it) } ?: Checked.Rejected(
            listOf(Diagnostic("control '${control.id}' holds ${described(control.type)}, not ${described(value)}", control.span)),
        )
    }

    /** What a control of [type] holds, for a message. */
    private fun described(type: ControlType): String = when (type) {
        is ControlType.Measure -> type.dimension.toString()
        ControlType.Whole -> "a whole number"
        ControlType.DecimalNumber -> "a decimal number"
        ControlType.Truth -> "true or false"
        is ControlType.Choice -> "one of ${type.name}'s entries, ${type.entries.joinToString(", ")}"
    }

    /** What [value] is, for a message. */
    private fun described(value: ControlValue): String = when (value) {
        is ControlValue.Number -> if (value.unit != null) value.dimension.toString() else described(ControlType.of(value))
        is ControlValue.Entry -> "'${value.name}'"
    }

    override fun write(declarations: Declarations): String = kotlinOf(declarations)

    // What the library gives every script, listed once for suggestions, from the modelling API's own definitions.
    private val catalogue by lazy { ModellingModule(RunSlot()).let { Catalogue(it.functions, it.globalProperties) } }

    override fun tokens(source: String, parameters: Set<String>): List<CodeToken> = kotlinTokens(source, parameters)

    override fun suggestions(source: String, caret: Int, parameters: Map<String, Quantity>): Suggestions =
        KotlinSuggestions(catalogue).at(source, caret, parameters)

    override fun declarationAt(source: String, caret: Int, parameters: Set<String>): Declaration? =
        KotlinNavigation.declarationAt(source, caret, parameters)

    override fun renamed(source: String, caret: Int, name: String): String? = KotlinNavigation.renamed(source, caret, name)

    override fun withModelNameRenamed(source: String, from: String, to: String): String? =
        KotlinNavigation.withModelNameRenamed(source, from, to)

    /**
     * What a compilation is reused for: every text of a [shaped] text's shape, or only the exact [text], with the
     * kinds of the model parameters it reads, which the type-check depends on. Their values it does not.
     */
    private data class CompileKey(val text: String, val shaped: Boolean, val model: Map<String, ModelKind>)

    /** A script parsed and type-checked from [source], or the diagnostic that stopped it. */
    private sealed interface Compilation {
        val source: ScriptSource

        /** The key this compilation is cached under. */
        fun key(model: Map<String, ModelKind>): CompileKey

        class Compiled(
            override val source: ScriptSource,
            val tree: ASTNode,
            /** The script's own environment, made from the library, holding the model's parameters it reads. */
            val environment: ExecutionEnvironment,
            private val shaped: Boolean,
            /** The library it was made from, whose interpreter and run slot it runs with. */
            val library: ScriptLibrary,
        ) : Compilation {
            override fun key(model: Map<String, ModelKind>) =
                if (shaped) CompileKey(source.shape, shaped = true, model) else CompileKey(source.text, shaped = false, model)
        }

        /** A diagnostic of a parse or type-check, only ever for the exact text it was found in. */
        class Failed(override val source: ScriptSource, val diagnostic: Checked.Rejected) : Compilation {
            override fun key(model: Map<String, ModelKind>) = CompileKey(source.text, shaped = false, model)
        }
    }

    companion object {
        /**
         * How many times kotl's library has been set up in this process: once for each thread that ran scripts, never
         * for each document or front end. Work, counted.
         */
        val librariesSetUp: Int get() = ScriptLibrary.setUp

        /** Sets this thread's library up now, where it is not yet: before the first script run on it needs it. */
        fun prepareHere() {
            ScriptLibrary.here()
        }

        /** About a second of interpreting on the desktop, and calls nested no deeper than the interpreter's stack allows. */
        val DEFAULT_LIMITS = ExecutionLimits(steps = 2_000_000, callDepth = 100)

        /** How many compiled shapes are kept: enough for every script of a part, and for undoing between versions. */
        const val CACHED = 32

        /** Where a stack trace's line says a failure happened: `script:3:9`, or `f (script:3:9)` for a call's. */
        private val STACK_POSITION = Regex("""$FILE_NAME:(\d+):(\d+)""")

        /**
         * ": write `3.mm`", where a plain number stands where a length or an angle is needed: the number with its unit,
         * or, where the number is computed, how a number gets one.
         */
        private fun unitHint(source: ScriptSource, failure: SemanticException): String {
            val (measure, number) = when (failure) {
                is TypeMismatchException -> failure.expected to failure.actual
                is OperatorMismatchException -> listOf(failure.left, failure.right).let { sides ->
                    (sides.firstOrNull { it in UNIT_OF_MEASURE } ?: return "") to (sides.firstOrNull { it in PLAIN_NUMBERS } ?: return "")
                }
                else -> return ""
            }
            val unit = UNIT_OF_MEASURE[measure] ?: return ""
            if (number !in PLAIN_NUMBERS) return ""
            val written = source.spanAt(failure.position.index).of(source.text)
            return if (failure is TypeMismatchException && written.firstOrNull()?.isDigit() == true) {
                ": write `$written.$unit`"
            } else {
                ": give the number its unit, as `1.$unit`"
            }
        }

        private val UNIT_OF_MEASURE = mapOf(ScriptType.LENGTH.written to "mm", ScriptType.ANGLE.written to "deg")
        private val PLAIN_NUMBERS = setOf("Int", "Long", "Double")

        private fun rejected(source: ScriptSource, message: String, index: Int?) =
            Checked.Rejected(listOf(Diagnostic(message, source.spanAt(index ?: 0))))
    }
}
