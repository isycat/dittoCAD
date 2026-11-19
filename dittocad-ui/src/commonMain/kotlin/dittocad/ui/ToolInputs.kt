package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.model.document.FeatureDefinition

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

    /** A size of what it makes, its [number], starting at [start] as the tool makes it, set as its inspector field sets it. */
    data class Size(val number: SizeField, val start: String) : ToolInput {
        override val name: String get() = number.name.lowercase()
        override val about: String get() = number.label
        val dimension: Dimension get() = number.dimension
    }

    /**
     * One of [options], the words a person reads for them, [chosen] now; choosing one makes the definition [choose]
     * gives for it.
     */
    data class Choice(
        override val name: String,
        override val about: String,
        val options: List<String>,
        val chosen: String,
        val choose: (String) -> FeatureDefinition,
    ) : ToolInput

    /** A point, its three coordinates [coordinates] as lengths written; setting them makes the definition [place] gives. */
    data class Point(
        override val name: String,
        override val about: String,
        val coordinates: List<String>,
        val place: (List<String>) -> FeatureDefinition,
    ) : ToolInput

    /** Text a tool reads whole, named [name]: a document as read_document gives it. */
    data class Text(override val name: String, override val about: String) : ToolInput

    companion object {
        const val PICKS = "picks"
    }
}

/** The picks [this] tool declares it waits for, where it declares them. */
val Command.picks: ToolInput.Picks? get() = inputs.filterIsInstance<ToolInput.Picks>().firstOrNull()

/** The values of what [this] tool makes: those of what it starts as, where it says, else the sizes it declares. */
val Command.values: List<ToolInput> get() = makes?.values() ?: inputs.filterIsInstance<ToolInput.Size>()

/**
 * Every input of [this] command as a client calls it: what it declares, and for one offered beside the selection that
 * declares no picks, picks of any kind, what it acts on.
 */
val Command.allInputs: List<ToolInput> get() = (inputs + makes?.values().orEmpty()).let { declared ->
    if (picks == null &&
        forSelection
    ) {
        listOf(ToolInput.Picks(PickKind.entries.toSet(), needs ?: ACTS_ON_PICKS, waits = false)) + declared
    } else {
        declared
    }
}

private const val ACTS_ON_PICKS = "What it acts on"
