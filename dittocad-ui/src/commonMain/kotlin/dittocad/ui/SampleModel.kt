package dittocad.ui

import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition

/**
 * The model the app opens with: a plate drawn visually, a block written as code beside it, and one through hole that
 * cuts both because its volume overlaps both.
 */
object SampleModel {
    val TITLE: String get() = Language.spoken.sampleModel()

    const val BLOCK_SOURCE = "val size by param(40.mm)\nval block by volume(box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n"

    fun document(): Part = Part()
        .withParameter("thickness", "20 mm")
        .withParameter("hole", "8 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
        .adding("block", CodeFeature(BLOCK_SOURCE)).first
        .adding(
            Language.spoken.throughHole(),
            ExtrudeFeature(
                ProfileDefinition.Circle("hole"),
                "-40 mm",
                origin = listOf("70 mm", "20 mm", "30 mm"),
                operation = Operation.Cut(),
            ),
        ).first
}

/**
 * A bracket composed of elements: a plate, a boss element of a disc with a bore through it, and slots through the
 * plate. The bore runs on down through where the plate is, and leaves the plate whole: it is the boss's own.
 */
object BracketModel {
    const val TITLE = "bracket"

    fun document(): Part {
        val (withBoss, boss) = Part().withParameter("thickness", "8 mm").addingElement("boss")
        return withBoss
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "thickness")).first
            .adding(
                "disc",
                ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "20 mm", origin = listOf("30 mm", "20 mm", "thickness")),
                element = boss,
            ).first
            .adding(
                "bore",
                ExtrudeFeature(
                    ProfileDefinition.Circle("5 mm"),
                    "-30 mm",
                    origin = listOf("30 mm", "20 mm", Language.spoken.thickness20Mm()),
                    operation = Operation.Cut(),
                ),
                element = boss,
            ).first
            .adding(
                "slots",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("6 mm", "24 mm"),
                    "-thickness",
                    origin = listOf("6 mm", "8 mm", "thickness"),
                    operation = Operation.Cut(),
                ),
            ).first
    }
}

/** Selects the wall the through hole leaves in the plate, as a user clicking it would. */
fun selectHoleWall(session: Session) =
    session.view.select(session.scene.faces.first { it.body == "F1" && it.name.value.startsWith("F3.side0") })
