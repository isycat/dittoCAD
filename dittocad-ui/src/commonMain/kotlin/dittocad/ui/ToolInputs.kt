package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.JoinInner
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.evaluateExpression

/** The kinds of thing a tool acts on, each named as a selection group keeps its picks ([dittocad.model.document.SavedPick]). */
enum class PickKind(val word: String) {
    FACE("face"),
    EDGE("edge"),
    VERTEX("vertex"),
    FEATURE("feature"),
    ELEMENT("element"),
    VOLUME("volume"),
    PART("part"),
    ASSEMBLY("assembly"),
}

/**
 * What a tool takes, declared once on its [Command]: the window opens the tool with these, and an MCP client is shown
 * them as the tool's input and calls it with them, so every tool defined is a tool a client can call, with nothing
 * written for it apart.
 */
sealed interface ToolInput {
    /** What a client names it by. */
    val name: String

    /** What it is, in a line. */
    val about: String

    /**
     * What it acts on: picks of [kinds]. One that [waits], chosen with none of them picked, opens and waits for them,
     * saying [about]; one that does not acts on what is picked, whatever it is.
     */
    data class Picks(val kinds: Set<PickKind>, override val about: String, val waits: Boolean = true) : ToolInput {
        override val name: String get() = PICKS
    }

    /**
     * A size of what it makes, its [number], starting at [start] as the tool makes it, set as its inspector field sets it.
     * One [shared] is a size the pieces of what it makes can share by a parameter, as a blend divided in two does: a
     * number typed where it reads a parameter sets the parameter, so each piece changes alike.
     */
    data class Size(val number: SizeField, val start: String, val shared: Boolean = false) : ToolInput {
        override val name: String get() = number.name.lowercase()
        override val about: String get() = number.label
        val dimension: Dimension get() = number.dimension
    }

    /**
     * One of [options], the words a person reads for them, [chosen] now; choosing one makes the definition [choose]
     * gives for it. An option it gives none for is one that waits for [picks], a pick on the model, which makes it.
     */
    data class Choice(
        override val name: String,
        override val about: String,
        val options: List<String>,
        val chosen: String,
        val picks: OnModel? = null,
        val choose: (String) -> FeatureDefinition?,
    ) : ToolInput

    /**
     * On or off, [on] now, [tip] saying what on does; turning it makes the definition [set] gives. One that is a
     * [constraint] the element holds is listed as one, removed rather than switched off.
     */
    data class OnOff(
        override val name: String,
        override val about: String,
        val on: Boolean,
        val tip: String,
        val constraint: Boolean = false,
        val set: (Boolean) -> FeatureDefinition,
    ) : ToolInput

    /**
     * What its volume does, [operation]: a new volume, or added to, cut from or intersected with the volumes it acts on;
     * choosing another makes the definition [choose] gives for it, the volumes it acts on kept.
     */
    data class Operation(
        val operation: dittocad.model.document.Operation,
        val choose: (dittocad.model.document.Operation) -> FeatureDefinition,
    ) : ToolInput {
        override val name: String get() = OPERATION
        override val about: String get() = Language.spoken.type()
        val chosen: Makes get() = Makes.of(operation)
    }

    /**
     * The volumes it acts on, [scope]: those its tool volume meets, with the ones let in or kept out by hand, each set
     * as its switch sets it.
     */
    data class Targets(val scope: TargetScope) : ToolInput {
        override val name: String get() = ACTS_ON_VOLUMES
        override val about: String get() = Language.spoken.volumes()
    }

    /**
     * One of the part's things it reads, by id: [options] those there are now, each named by [named], [chosen] now, and
     * choosing one makes the definition [choose] gives. Where it takes [picks], a thing picked on the model, that is
     * offered too, and [chosen] is [ON_MODEL] while it reads one; a [chosen] that is no option is one it keeps where it
     * lay.
     */
    data class Reference(
        override val name: String,
        override val about: String,
        val options: List<String>,
        val chosen: String,
        val named: (String) -> String,
        val picks: OnModel? = null,
        val choose: (String) -> FeatureDefinition,
    ) : ToolInput

    /**
     * A number of what it makes with no size of its own to set it by, written [written], of [dimension], never below
     * nothing where [positive]; [set] makes it.
     */
    data class Number(
        override val name: String,
        override val about: String,
        val dimension: Dimension,
        val written: String,
        val positive: Boolean = false,
        val set: (String) -> FeatureDefinition,
    ) : ToolInput {
        /** What a field of it takes, with [parameters] in scope. */
        fun check(parameters: Map<String, Quantity>): (String) -> FieldCheck =
            expressionCheck(parameters, dimension).let { if (positive) neverNegative(it, parameters) else it }
    }

    /**
     * What it reads and is not set here, said as [text] beside its values: a heading where [heading]; where it [opens] a
     * sketch, a row named [text] whose link opens it. Nothing a client gives.
     */
    data class Reading(val text: String, val heading: Boolean = false, val opens: dittocad.model.document.FeatureId? = null) : ToolInput {
        override val name: String get() = READING
        override val about: String get() = text
    }

    /** A point, its three coordinates [coordinates] as lengths written; setting them makes the definition [place] gives. */
    data class Point(
        override val name: String,
        override val about: String,
        val coordinates: List<String>,
        val place: (List<String>) -> FeatureDefinition,
    ) : ToolInput

    /** A script, [source] now; running another makes the definition [set] gives. */
    data class Code(val source: String, val set: (String) -> FeatureDefinition) : ToolInput {
        override val name: String get() = "source"
        override val about: String get() = Language.spoken.code()
    }

    /** Text a tool reads whole, named [name]: a document as read_document gives it. */
    data class Text(override val name: String, override val about: String) : ToolInput

    /** What a field of it shows, its actions left out: two alike show the same, so one is not composed again for the other. */
    val shown: Any
        get() = when (this) {
            is Choice -> listOf(name, about, options, chosen, picks)
            is OnOff -> listOf(name, about, on, tip, constraint)
            is Operation -> operation
            is Reference -> listOf(name, about, options, chosen, options.map(named), picks)
            is Number -> listOf(name, about, dimension, written, positive)
            is Point -> listOf(name, about, coordinates)
            is Code -> source
            is Picks, is Size, is Targets, is Reading, is Text -> this
        }

    companion object {
        const val PICKS = "picks"
        const val OPERATION = "operation"
        const val ACTS_ON_VOLUMES = "acts_on"
        const val READING = "reading"

        /** What a [Reference] reading a thing picked on the model has chosen. */
        const val ON_MODEL = "on_model"
    }
}

/**
 * What a value waits for picked on the model: a flat face, a round face's axis, or a sketch's curves as a path; its
 * [word] names one picked, [pick] the row of its field that waits for one, and [waiting] what the field says meanwhile.
 */
enum class OnModel(private val wordSaid: () -> String, private val pickSaid: () -> String, private val waitingSaid: () -> String) {
    FACE({ Language.spoken.face() }, { Language.spoken.pickAFlatFaceOnThe() }, { Language.spoken.clickAFlatFace() }),
    ROUND_FACE({ Language.spoken.roundFaceSAxis() }, { Language.spoken.pickARoundFaceOnThe() }, { Language.spoken.clickARoundFace() }),
    PATH({ Language.spoken.path() }, { Language.spoken.pickThePathOnTheModel() }, { Language.spoken.clickThePathSCurves() }),
    ;

    /** The words, in the language spoken now. */
    val word: String get() = wordSaid()

    /** The words, in the language spoken now. */
    val pick: String get() = pickSaid()

    /** The words, in the language spoken now. */
    val waiting: String get() = waitingSaid()
}

/** A pick on the model a [ListChoice] also takes: what its row says, whether it waits for one now, and what starts or stops it. */
class PickOnModel(val title: String, val waiting: String, val picking: Boolean, val toggle: () -> Unit)

/** What a feature's volume does, as its Type offers it. */
enum class Makes(private val labelSaid: () -> String, val icon: ImageVector) {
    NEW_BODY({ Language.spoken.newVolume() }, Icons.Outlined.ViewInAr),
    ADD({ Language.spoken.add() }, Icons.Outlined.AddCircleOutline),
    CUT({ Language.spoken.cut() }, Icons.Outlined.RemoveCircleOutline),
    INTERSECT({ Language.spoken.intersect() }, Icons.Outlined.JoinInner),
    ;

    /** The words, in the language spoken now. */
    val label: String get() = labelSaid()

    /** The colour its icon is drawn in: green adds, red takes away. */
    val colour: Color get() = if (this == NEW_BODY || this == ADD) Included else CutRed

    /** The operation it is, acting on [scope]. */
    fun operation(scope: TargetScope): dittocad.model.document.Operation = when (this) {
        NEW_BODY -> dittocad.model.document.Operation.NewBody
        ADD -> dittocad.model.document.Operation.Add(scope)
        CUT -> dittocad.model.document.Operation.Cut(scope)
        INTERSECT -> dittocad.model.document.Operation.Intersect(scope)
    }

    companion object {
        fun of(operation: dittocad.model.document.Operation): Makes = when (operation) {
            dittocad.model.document.Operation.NewBody -> NEW_BODY
            is dittocad.model.document.Operation.Add -> ADD
            is dittocad.model.document.Operation.Cut -> CUT
            is dittocad.model.document.Operation.Intersect -> INTERSECT
        }
    }
}

/** The picks [this] tool declares it waits for, where it declares them. */
val Command.picks: ToolInput.Picks? get() = inputs.filterIsInstance<ToolInput.Picks>().firstOrNull()

/**
 * The values of what [this] tool makes, read in [session]: every value of what it starts as, each with when it applies
 * ([allValues]), else the sizes it declares.
 */
fun Command.values(session: Session?): List<Declared> =
    inputs.filterIsInstance<ToolInput.Size>().map { Declared(it, null) } + makes?.allValues(session).orEmpty()

/**
 * Every input of [this] command as a client calls it, read in [session]: what it declares, then the values of what it
 * makes, or the sizes it declares; for one offered beside the selection that declares no picks, first picks of any kind, what it acts on.
 */
fun Command.allInputs(session: Session?): List<Declared> {
    val anyPicks = ToolInput.Picks(PickKind.entries.toSet(), needs ?: ACTS_ON_PICKS, waits = false).takeIf { picks == null && forSelection }
    return (listOfNotNull(anyPicks) + inputs.filterNot { it is ToolInput.Size }).map { Declared(it, null) } + values(session)
}

private val ACTS_ON_PICKS: String get() = Language.spoken.whatItActsOn()

/** [check], and where what it takes comes to less than nothing, refused: a length or count that is never negative. */
fun neverNegative(check: (String) -> FieldCheck, parameters: Map<String, Quantity>): (String) -> FieldCheck = { text ->
    val checked = check(text)
    val value = (checked as? FieldCheck.Valid)?.let { evaluateExpression(it.definition, parameters).valueOrNull()?.value }
    if (value != null && value < 0.0) FieldCheck.Invalid(NEGATIVE) else checked
}

/** What a field that is never negative says of a negative value. */
val NEGATIVE: String get() = Language.spoken.thisIsNeverNegative()
