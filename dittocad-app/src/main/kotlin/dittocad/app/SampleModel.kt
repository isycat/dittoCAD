package dittocad.app

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition

/**
 * The model the app opens with: a plate drawn visually, a block written as code beside it, and one through hole that
 * cuts both because its volume overlaps both.
 */
object SampleModel {
    const val BLOCK_SOURCE = "param size = 40 mm\nbody block = move(box(size, size, 20 mm), 70 mm, 0 mm, 0 mm)\n"

    fun document(): Document {
        var document = Document()
            .withParameter("thickness", "20 mm")
            .withParameter("hole", "8 mm")
        document = document.adding(
            "plate",
            FeatureDefinition.Extrude(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness"),
        ).first
        document = document.adding("block", FeatureDefinition.Code(BLOCK_SOURCE)).first
        document = document.adding(
            "through hole",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("hole"),
                "-40 mm",
                origin = listOf("70 mm", "20 mm", "30 mm"),
                operation = ExtrudeOperation.Cut(),
            ),
        ).first
        return document
    }
}
