package dittocad.ui

import dittocad.model.document.Axis
import dittocad.model.document.DraftFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every origin a feature is placed by has the move handle (regression case 263): a draft's neutral plane, a pattern's
 * centre, a principal plane a mirror or a cut names; each moves only where moving it changes something, and a drag
 * writes the origin that places it.
 */
class OriginsEverywhereTest {
    private fun feature(definition: FeatureDefinition) = Feature(FeatureId("F9"), "it", definition)

    private fun axes(definition: FeatureDefinition) = originHandlesOf(feature(definition), emptyMap()).map { it.gizmoAxis }

    @Test
    fun eachOriginHasItsArrowsWhereMovingItChangesSomething() {
        val draft = DraftFeature(listOf(FaceReference("F1.side0")), plane = PlaneReference.Principal(SketchPlane.XZ))
        assertEquals(listOf(1), axes(draft), "a draft's neutral plane along its normal")
        val around = PatternFeature(FeatureId("F1"), Placement.Around(Axis.Z))
        assertEquals(listOf(0, 1), axes(around), "a pattern's centre square to its axis")
        val mirror = MirrorFeature(FeatureId("F1"), PlaneReference.Principal(SketchPlane.YZ))
        assertEquals(listOf(0), axes(mirror), "a mirror's plane along its normal")
        val along = PatternFeature(FeatureId("F1"), Placement.Along(Axis.X))
        assertEquals(emptyList(), axes(along), "a pattern along an axis has no centre")
    }

    @Test
    fun aDragWritesTheOriginThatPlacesIt() {
        val around = PatternFeature(FeatureId("F1"), Placement.Around(Axis.Z))
        val arrow = originHandlesOf(feature(around), emptyMap()).first { it.gizmoAxis == 0 }
        val moved = checkNotNull(arrow.drag(12.0)).fold(around as FeatureDefinition) { definition, change ->
            definition.withNumber(change.number, change.expression)
        }
        assertEquals(listOf("12 mm", "0 mm", "0 mm"), ((moved as PatternFeature).placement as Placement.Around).origin)
    }
}
