package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.runtime.Composable
import dittocad.exchange.step.Colour
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.PartId
import dittocad.model.exchange.fileMaterial

/**
 * A part's material (report 574): the material of every volume it makes, set
 * on the features that make them, so a volume set apart afterwards keeps its own. No new kind of thing: a part's material
 * is its volumes'. An instance's is its source's, which it is made as.
 */
internal fun Session.materialOwner(part: PartId): PartId = document.partsById[part]?.link?.source ?: part

/** The features of [part] that make its volumes. */
private fun Session.volumeMakers(part: PartId): Set<FeatureId> = resultOf(part).evaluation.bodies.keys.mapTo(LinkedHashSet()) { it.creator }

/** The material every volume of [part] has, where they all have the one; null where none is set or they differ. */
internal fun Session.partMaterial(part: PartId): Material? {
    val owner = materialOwner(part)
    val makers = volumeMakers(owner)
    val of = document.partsById[owner] ?: return null
    return makers.map { of.featureOrNull(it)?.material }.distinct().singleOrNull()
}

/** Whether [part]'s volumes are set apart in more than one material. */
internal fun Session.partMaterialsMixed(part: PartId): Boolean {
    val owner = materialOwner(part)
    val of = document.partsById[owner] ?: return false
    return volumeMakers(owner).map { of.featureOrNull(it)?.material }.distinct().size > 1
}

/** Sets [material] on every volume of [part], or takes theirs away where it is null, as one step: "Set material of Wheel". */
internal fun Session.setPartMaterial(part: PartId, material: Material?) = changeDocument(withPartMaterial(document, part, material))

/** [document] with [material] on every volume of [part], its source's where it is an instance. */
internal fun Session.withPartMaterial(document: Document, part: PartId, material: Material?): Document {
    val owner = materialOwner(part)
    val makers = volumeMakers(owner)
    return document.updatingPart(owner) { of ->
        of.copy(
            features = of.features.map {
                if (it.id in
                    makers
                ) {
                    it.copy(material = material)
                } else {
                    it
                }
            },
        )
    }
}

/** The part inspector's material row: the material its volumes share, or the part's own colour, and where it comes from. */
@Composable
internal fun PartMaterialRow(session: Session, part: PartId) {
    val owner = session.materialOwner(part)
    val colour = session.resultOf(owner).painting.partColour
    val chosen = session.partMaterial(part)
    val mixed = session.partMaterialsMixed(part)
    MaterialRow(
        MATERIAL,
        chosen,
        inheritedMaterial(colour),
        if (mixed) Language.spoken.itsVolumesOwn() else Language.spoken.thePartSColour(),
        session::beginGesture,
        session::endGesture,
        opening = session.view.materialAsked,
        opened = { session.view.materialAsked = false },
    ) { picked -> session.setPartMaterial(part, picked) }
    if (chosen == null && !mixed) {
        session.document.partsById[owner]?.fileMaterial?.let { material ->
            val density = material.densityKgPerM3?.let { " · ${Units.shown.number(it)} kg/m³" }
            Caption(material.name + density.orEmpty())
        }
    }
}

/**
 * The command that opens the material of the part picked whole, in the inspector (regression case 574), listed under
 * [category]: in the selection's actions and the palette.
 */
internal fun partMaterialCommand(category: String) = Command(
    PART_MATERIAL,
    MATERIAL,
    category,
    Icons.Outlined.Palette,
    forSelection = true,
    // The inspector holds it, so the bar does not (owner, 2026-11-18).
    inBar = false,
    available = { workspace ->
        workspace.front?.let { session ->
            val picked = session.view.selection as? Selection.Part
            picked != null && session.view.sketch.feature == null && session.document.partsById[picked.id]?.let { it.from == null } == true
        } == true
    },
) { workspace ->
    workspace.panels.unfold(Panel.INSPECTOR)
    workspace.front?.view?.materialAsked = true
}

/** The id of the command that opens a part's material. */
const val PART_MATERIAL = "part.material"
