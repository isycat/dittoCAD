package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.LoftFeature
import dittocad.model.document.ShellFeature

/** The faces [definition] acts on by name: a blend's, every edge round each; a shell's openings; a draft's; those a loft runs through. */
internal fun facesOf(definition: FeatureDefinition): List<FaceReference>? = when (definition) {
    is BlendFeature -> definition.faces
    is ShellFeature -> definition.open
    is DraftFeature -> definition.faces
    is LoftFeature -> definition.faceLinksRead.map { FaceReference(it.made) }
    else -> null
}

/**
 * [definition], a shell or a draft, with [face] added, or taken away where [on]; a draft's last face stays, as a draft
 * of none tilts nothing, and so does a shell's where it hollows no volume closed all round. Null for any other feature.
 */
internal fun withFace(definition: FeatureDefinition, face: FaceReference, on: Boolean): FeatureDefinition? {
    fun toggled(faces: List<FaceReference>) = if (on) faces - face else (faces + face).distinct()
    return when (definition) {
        is ShellFeature -> definition.copy(open = toggled(definition.open))
            .takeIf { it.open.isNotEmpty() || it.bodies.isNotEmpty() } ?: definition
        is DraftFeature -> definition.copy(faces = toggled(definition.faces)).takeIf { it.faces.isNotEmpty() } ?: definition
        else -> null
    }
}

/** The face [pick] is on, as shell or draft [definition] names it where it acts on it already, else by its own name. */
internal fun faceInputAt(definition: FeatureDefinition, pick: Pick?): Input.Face? {
    if (definition !is ShellFeature && definition !is DraftFeature) return null
    val face = (pick as? Pick.OnFace)?.key?.takeIf { toolOf(pick.key.body) == null } ?: return null
    val named = facesOf(definition).orEmpty().firstOrNull { FaceName(it.value) in face.origins } ?: FaceReference(face.name.value)
    return Input.Face(named)
}
