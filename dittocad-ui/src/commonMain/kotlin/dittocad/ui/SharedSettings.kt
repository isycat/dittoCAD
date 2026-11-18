package dittocad.ui

import androidx.compose.runtime.Composable
import dittocad.exchange.step.Colour
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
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

    @Composable
    fun Show(shown: SharedView)
}

/** What a shared setting is shown for: the [session], its [holders], and how a value is set on all of them in one step. */
private class SharedView(val session: Session, val holders: List<Holder>) {
    fun setAll(written: (Document, Holder) -> Document) = session.changeDocument(holders.fold(session.document, written))
}

/** Whether the overlaps of each holder are ignored: a part's own, an assembly's for every part in it. */
private data object IgnoreShared : Shared {
    override fun holds(holder: Holder) = true

    private fun Session.read(holder: Holder) = when (holder) {
        is Holder.OfPart -> document.parts.firstOrNull { it.id == holder.id }?.ignoreOverlaps == true
        is Holder.OfAssembly -> document.assemblies.firstOrNull { it.id == holder.id }?.ignoreOverlaps == true
    }

    private fun write(document: Document, holder: Holder, on: Boolean) = when (holder) {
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
            IGNORE_OVERLAPS,
            values.all { it },
            { on -> shown.setAll { document, holder -> write(document, holder, on) } },
            tag = IGNORE_OVERLAPS,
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
            if (values.size > 1) MIXED else "the parts' colours",
            shown.session::beginGesture,
            shown.session::endGesture,
        ) { picked -> shown.setAll { document, holder -> shown.session.withPartMaterial(document, (holder as Holder.OfPart).id, picked) } }
    }
}

/** A parameter of one [name] each part has, of one dimension in all of them. */
private data class ParameterShared(val name: String) : Shared {
    override fun holds(holder: Holder) = holder is Holder.OfPart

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

/** The settings every one of [holders] has: Ignore overlaps; for parts alone, their material and the parameters they share. */
private fun Session.sharedOf(holders: List<Holder>): List<Shared> {
    val parts = holders.filterIsInstance<Holder.OfPart>().map { it.id }.takeIf { it.size == holders.size }.orEmpty()
    val kinds = parts.map { part ->
        val values = resultOf(part).evaluation.parameters.inScope
        document.part(part).parameters.associate { it.name to values[it.name]?.dimension }
    }
    val names = kinds.firstOrNull()?.keys?.filter { name -> kinds.all { name in it && it[name] == kinds.first()[name] } }.orEmpty()
    return (listOf(IgnoreShared, MaterialShared) + names.map(::ParameterShared)).filter { shared -> holders.all(shared::holds) }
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
