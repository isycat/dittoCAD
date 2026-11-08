package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition

/**
 * The model the app opens with: a plate drawn visually, a block written as code beside it, and one through hole that
 * cuts both because its volume overlaps both.
 */
object SampleModel {
    const val TITLE = "sample model"

    const val BLOCK_SOURCE = "val size = param(\"size\", 40.mm)\nbody(\"block\", box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n"

    fun document(): Document = Document()
        .withParameter("thickness", "20 mm")
        .withParameter("hole", "8 mm")
        .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
        .adding("block", FeatureDefinition.Code(BLOCK_SOURCE)).first
        .adding(
            "through hole",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("hole"),
                "-40 mm",
                origin = listOf("70 mm", "20 mm", "30 mm"),
                operation = ExtrudeOperation.Cut(),
            ),
        ).first
}

/**
 * A bracket composed of elements: a plate, a boss element of a disc with a bore through it, and slots through the
 * plate. The bore runs on down through where the plate is, and leaves the plate whole: it is the boss's own.
 */
object BracketModel {
    const val TITLE = "bracket"

    fun document(): Document {
        val (withBoss, boss) = Document().withParameter("thickness", "8 mm").addingElement("boss")
        return withBoss
            .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("60 mm", "40 mm"), "thickness")).first
            .adding(
                "disc",
                FeatureDefinition.Extrude(ProfileDefinition.Circle("10 mm"), "20 mm", origin = listOf("30 mm", "20 mm", "thickness")),
                element = boss,
            ).first
            .adding(
                "bore",
                FeatureDefinition.Extrude(
                    ProfileDefinition.Circle("5 mm"),
                    "-30 mm",
                    origin = listOf("30 mm", "20 mm", "thickness + 20 mm"),
                    operation = ExtrudeOperation.Cut(),
                ),
                element = boss,
            ).first
            .adding(
                "slots",
                FeatureDefinition.Extrude(
                    ProfileDefinition.Rectangle("6 mm", "24 mm"),
                    "-thickness",
                    origin = listOf("6 mm", "8 mm", "thickness"),
                    operation = ExtrudeOperation.Cut(),
                ),
            ).first
    }
}

/** Selects the wall the through hole leaves in the plate, as a user clicking it would. */
fun selectHoleWall(session: Session) =
    session.view.select(session.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F3.side0") })
