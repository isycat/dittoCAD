package dittocad.ui

import androidx.compose.runtime.Composable
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.exchange.step.Colour
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.PartId

/**
 * One setting several things picked may share, read and written the same way for one or for many: which holders have
 * it, and how it is shown, its value where they all hold it and mixed where they differ, a change written to every one
 * of them through [SharedView.setAll]. A section of them is built for any selection of holders, never one by hand for each
 * kind of selection (docs/ux-standards.md, "Settings of several").
 */
private sealed interface Shared {
    fun holds(holder: Holder): Boolean

    /** The label of its value box, where it is typed into: the box Enter on what is picked gives the keys first. */
    val box: String? get() = null

    @Composable
    fun Show(shown: SharedView)
}

/** What a shared setting is shown for: the [session], its [holders], and how a value is set on all of them in one step. */
private class SharedView(val session: Session, val holders: List<Holder>) {
    fun setAll(written: (Document, Holder) -> Document) = session.changeDocument(holders.fold(session.document, written))
}

/** Whether the overlaps of each holder are ignored: a part's own, an assembly's for every part in it. */
private data object IgnoreShared : Shared {
    override fun holds(holder: Holder) = holder !is Holder.OfFeature

    private fun Session.read(holder: Holder) = when (holder) {
        is Holder.OfPart -> document.partsById[holder.id]?.ignoreOverlaps == true
        is Holder.OfAssembly -> document.assembliesById[holder.id]?.ignoreOverlaps == true
        is Holder.OfFeature -> false
    }

    private fun write(document: Document, holder: Holder, on: Boolean): Document = when (holder) {
        is Holder.OfFeature -> document
        is Holder.OfPart -> document.updatingPart(holder.id) { it.copy(ignoreOverlaps = on) }
        is Holder.OfAssembly -> document.copy(
            assemblies = document.assemblies.map {
                if (it.id ==
                    holder.id
                ) {
                    it.copy(ignoreOverlaps = on)
                } else {
                    it
                }
            },
        )
    }

    @Composable
    override fun Show(shown: SharedView) {
        val values = shown.holders.map { shown.session.read(it) }
        SwitchField(
            SKIP_OVERLAP_CHECK,
            values.all { it },
            { on -> shown.setAll { document, holder -> write(document, holder, on) } },
            tag = SKIP_OVERLAP_CHECK,
            mixed = values.distinct().size > 1,
        )
    }
}

/** The material of each part's volumes. */
private data object MaterialShared : Shared {
    override fun holds(holder: Holder) = holder is Holder.OfPart

    @Composable
    override fun Show(shown: SharedView) {
        val parts = shown.holders.filterIsInstance<Holder.OfPart>()
        val values = parts.map { shown.session.partMaterial(it.id) }.distinct()
        MaterialRow(
            MATERIAL,
            values.singleOrNull(),
            Material(Colour(MIXED_GREY, MIXED_GREY, MIXED_GREY)),
            if (values.size > 1) MIXED else Language.spoken.thePartsColours(),
            shown.session::beginGesture,
            shown.session::endGesture,
        ) { picked -> shown.setAll { document, holder -> shown.session.withPartMaterial(document, (holder as Holder.OfPart).id, picked) } }
    }
}

/** A parameter of one [name] each part has, of one dimension in all of them. */
private data class ParameterShared(val name: String) : Shared {
    override fun holds(holder: Holder) = holder is Holder.OfPart

    override val box: String get() = name

    @Composable
    override fun Show(shown: SharedView) {
        val parts = shown.holders.filterIsInstance<Holder.OfPart>().map { it.id }
        val values = parts.map { part -> shown.session.document.part(part).parameters.first { it.name == name }.expression }.distinct()
        val scope = shown.session.resultOf(parts.first()).evaluation.parameters.inScope
        NumberField(
            name,
            // Where they differ, the field is empty and says Mixed in it, as a switch of mixed states shows it.
            values.singleOrNull() ?: "",
            expressionCheck(scope, scope[name]?.dimension),
            { written -> shown.session.setParameterOnAll(shown.holders, name, written) },
            placeholder = MIXED.takeIf { values.size > 1 },
        )
    }
}

/** Sets parameter [name] of every part of [holders] to [written], in one step: "Set width on 4 parts". */
internal fun Session.setParameterOnAll(holders: List<Holder>, name: String, written: String) = changeDocument(
    holders.filterIsInstance<Holder.OfPart>().fold(document) { next, holder ->
        next.updatingPart(holder.id) { it.withParameter(name, written) }
    },
)

/**
 * A value of one [about] and [dimension] each feature picked is made with, as its own inspector shows it: an extrusion's
 * distance, a fillet's radius, a pattern's count.
 */
private data class ValueShared(val about: String, val dimension: Dimension) : Shared {
    override fun holds(holder: Holder) = holder is Holder.OfFeature

    override val box: String get() = about

    @Composable
    override fun Show(shown: SharedView) {
        val session = shown.session
        val features = shown.holders.filterIsInstance<Holder.OfFeature>().map { it.id }
        val inputs = features.mapNotNull { session.typedValue(it, about, dimension) }
        val values = inputs.map(::writtenOf).distinct()
        val scope = session.evaluation.parameters.inScope
        NumberField(
            about,
            // Where they differ, the field is empty and says Mixed in it, as a parameter of several parts does.
            values.singleOrNull().orEmpty(),
            inputs.firstOrNull()?.let { checkOf(it, scope) } ?: expressionCheck(scope, dimension),
            { written -> session.setValueOnAll(features, about, dimension, written) },
            placeholder = MIXED.takeIf { values.size > 1 },
        )
    }
}

/** The value of [feature] named [about], of [dimension], typed into a box: a size or a number of what makes it. */
private fun Session.typedValue(feature: FeatureId, about: String, dimension: Dimension): ToolInput? =
    typedValues(feature).firstOrNull { it.about == about && dimensionOf(it) == dimension }

/** What [feature] is made with that is typed into a box, as its inspector shows it. */
private fun Session.typedValues(feature: FeatureId): List<ToolInput> =
    part.featureOrNull(feature)?.definition?.values(this, feature)?.filter { it is ToolInput.Size || it is ToolInput.Number }.orEmpty()

private fun dimensionOf(input: ToolInput): Dimension? = when (input) {
    is ToolInput.Size -> input.dimension
    is ToolInput.Number -> input.dimension
    else -> null
}

private fun writtenOf(input: ToolInput): String? = when (input) {
    is ToolInput.Size -> input.start
    is ToolInput.Number -> input.written
    else -> null
}

private fun checkOf(input: ToolInput, scope: Map<String, Quantity>): (String) -> FieldCheck = when (input) {
    is ToolInput.Number -> input.check(scope)
    else -> expressionCheck(scope, dimensionOf(input))
}

/** Sets the value named [about], of [dimension], of every one of [features] to [written], as its own field does, in one step. */
internal fun Session.setValueOnAll(features: List<FeatureId>, about: String, dimension: Dimension, written: String) = oneStep.of {
    features.forEach { feature ->
        when (val input = typedValue(feature, about, dimension)) {
            is ToolInput.Size -> setSize(feature, input, written)
            is ToolInput.Number -> setNumber(feature, input, written)
            else -> Unit
        }
    }
}

/**
 * The settings every one of [holders] has: Skip overlap check; for parts alone, their material and the parameters they
 * share; for features alone, the values typed into a box they are all made with.
 */
private fun Session.sharedOf(holders: List<Holder>): List<Shared> {
    val parts = holders.filterIsInstance<Holder.OfPart>().map { it.id }.takeIf { it.size == holders.size }.orEmpty()
    val kinds = parts.map { part ->
        val values = resultOf(part).evaluation.parameters.inScope
        document.part(part).parameters.associate { it.name to values[it.name]?.dimension }
    }
    val names = kinds.firstOrNull()?.keys?.filter { name -> kinds.all { name in it && it[name] == kinds.first()[name] } }.orEmpty()
    val features = holders.filterIsInstance<Holder.OfFeature>().map { it.id }.takeIf { it.size == holders.size }.orEmpty()
    val each = features.map { feature ->
        typedValues(feature).mapNotNull { input -> dimensionOf(input)?.let { input.about to it } }.toSet()
    }
    val values = each.firstOrNull()?.filter { value ->
        each.all { value in it }
    }.orEmpty().map { (about, dimension) -> ValueShared(about, dimension) }
    return (listOf(IgnoreShared, MaterialShared) + names.map(::ParameterShared) + values).filter { shared -> holders.all(shared::holds) }
}

/**
 * What Enter does with several rows picked (docs/decisions.md, 15): the first value box of what they share takes the
 * keys; where they share none, the inspector does. It never opens one of them alone.
 */
internal fun Session.focusShared(rows: List<Selection>) {
    val holders = holdersOf(rows)
    view.focusing = InspectorFocus(holders.takeIf { it.size > 1 }?.let(::sharedOf)?.firstNotNullOfOrNull { it.box })
}

/**
 * The settings several things picked share, each once: the value where they all hold it, mixed where they differ; a
 * change sets it on every one of them in one step, named for how many ("Ignore overlaps on 17 parts"). Parameters some
 * of them lack are left out, as a value set on all could not reach them (owner reports 623, 624).
 */
@Composable
internal fun SharedSettings(session: Session, rows: List<Selection>) {
    val holders = session.holdersOf(rows)
    if (holders.size < 2) return
    val shown = SharedView(session, holders)
    session.sharedOf(holders).forEach { it.Show(shown) }
}

// The grey a swatch shows where the materials of the parts picked differ.
private const val MIXED_GREY = 128
