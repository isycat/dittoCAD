package dittocad.model

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.PreviewBodies
import dittocad.model.evaluation.Seen
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.Watched
import dittocad.model.evaluation.blendRows
import dittocad.model.evaluation.blendedEdges
import dittocad.model.evaluation.meetingGroups
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class PreviewBodiesTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("12 mm", "10 mm"), "6 mm")

    private fun round(id: FeatureId, radius: Int) = BlendFeature(
        listOf(EdgeReference(FaceReference("${id.value}.top"), FaceReference("${id.value}.side0"))),
        "$radius mm",
    )

    private class Counted(private val rows: List<Feature>) : AbstractList<Feature>() {
        var reads = 0
            private set

        override val size: Int get() = rows.size

        override fun get(index: Int) = rows[index].also { reads++ }
    }

    @Test
    fun onlyBlendRowsAreReadForSizesAndMeetingGroups() {
        listOf(10, 1_000).forEach { count ->
            val start = (1..count).fold(Part()) { part, index -> part.adding("plate $index", plate).first }
            val (one, a) = start.adding("first", round(FeatureId("F1"), 1))
            val (two, b) = one.adding("second", round(FeatureId("F1"), 2))
            val rows = Counted(two.features)
            val part = two.copy(features = rows)
            assertEquals(listOf(count, count + 1), part.blendPlaces)
            val before = rows.reads
            assertEquals(listOf(1.0, 2.0), part.blendRows { it.substringBefore(' ').toDouble() }.map { it.size })
            assertEquals(listOf(a, b), meetingGroups(part).single().map { it.id })
            assertEquals(2 * part.blendPlaces.size, rows.reads - before)
        }
    }

    @Test
    fun replacingInsertingAndReorderingRowsKeepsTheBlendsInPartOrder() {
        val (base, stock) = Part().adding("plate", plate)
        val (first, row) = base.adding("round", round(stock, 1))
        val moved = first.updating(row) { it.copy(definition = round(stock, 2)) }
        assertSame(first.blendPlaces, moved.blendPlaces)
        assertEquals(listOf(1), moved.blendPlaces)
        val changed = moved.updating(row) { it.copy(definition = plate) }
        assertEquals(emptyList(), changed.blendPlaces)
        val (withRound, last) = changed.adding("round", round(row, 2))
        val inserted = withRound.updating(stock) { it.copy(definition = round(row, 1)) }
        assertEquals(listOf(0, 2), inserted.blendPlaces)
        val order = listOf(row, last, stock)
        val reordered = inserted.copy(features = order.map(inserted::feature))
        assertEquals(listOf(last, stock), reordered.blendPlaces.map { reordered.features[it].id })
    }

    @Test
    fun anotherVolumeAnsweringToTheSameEdgeCannotBeLeftOut() {
        val block = FeatureId("F1")
        val own = BodyId.of(block)
        val other = BodyId("F2")
        val solid = Volume.of(Solids.box(Vec3(6.0, 5.0, 4.0), block.value).orThrow())
        val bodies = linkedMapOf(own to solid, other to solid)
        val names = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        val source = PreviewBodies.Source(Any(), 1)
        val scope = PreviewBodies()
        fun picked(on: List<BodyId>): List<BodyId> {
            val selection = round(block, 1).copy(on = on)
            val watched = Watched(bodies, bodies.keys.associateWith { it.value }, Tolerance.DEFAULT.linear, input = source)
            return watched.havingVolumes("round", scope, names) { id, volume ->
                blendedEdges(selection, id, volume.solid).isNotEmpty()
            }.keys.toList()
        }
        assertEquals(listOf(own), picked(listOf(own)))
        assertEquals(listOf(own, other), picked(emptyList()))
    }

    @Test
    fun aLocalReadStillWatchesForNewMatchesOnOtherVolumes() {
        val feature = FeatureId("F1")
        val own = BodyId.of(feature)
        val other = BodyId("F2")
        fun box(name: String) = Volume.of(Solids.box(Vec3(6.0, 5.0, 4.0), name).orThrow())
        val bodies = linkedMapOf(own to box(feature.value), other to box(other.value))
        val names = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        val source = PreviewBodies.Source(Any(), 1)
        val scope = PreviewBodies()
        val fit = Tolerance.DEFAULT.linear
        val ids = bodies.keys.associateWith { it.value }
        fun read(input: PreviewBodies.Source, volumes: Map<BodyId, Volume>, expected: List<BodyId>): Seen.Only {
            val watched = Watched(volumes, ids, fit, input = input)
            val found = watched.havingVolumes("round", scope, names) { id, volume ->
                blendedEdges(round(feature, 1), id, volume.solid).isNotEmpty()
            }
            assertEquals(expected, found.keys.toList())
            return watched.seen.filterIsInstance<Seen.Only>().single()
        }
        read(source, bodies, listOf(own))
        val start = scope.examined
        val watch = read(source, bodies, listOf(own))
        assertEquals(1, scope.examined - start)
        val changed = bodies + (other to box(feature.value))
        assertFalse(watch.holdsBeside(changed, ids + (other to "changed"), fit, setOf(other)))
        read(source.copy(state = 2), changed, listOf(own, other))
        read(source, bodies, listOf(own))
        read(source.copy(evaluator = Any()), changed, listOf(own, other))
    }

    @Test
    fun changingAnEarlierBodyOrTheSelectionAgreesWithAFreshEvaluation() {
        val (base, a) = Part().adding("one", plate)
        val (both, b) = base.adding("two", plate.copy(origin = listOf("20 mm", "0 mm", "0 mm")))
        val (first, row) = both.adding("round", round(a, 1))
        val previews = DragRefits()
        val evaluator = Evaluator(previews = previews)
        fun same(part: Part) {
            val made = assertNotNull(evaluator.evaluate(part, passing = true) { false })
            val full = Evaluator().evaluate(part)
            assertEquals(emptyList(), made.problems)
            assertEquals(full.outcomes, made.outcomes)
            assertEquals(full.solids.mapValues { it.value.properties.volume }, made.solids.mapValues { it.value.properties.volume })
        }
        same(first)
        assertEquals(0, previews.volumesExamined)
        val second = first.updating(row) { it.copy(definition = round(a, 2)) }
        same(second)
        assertEquals(both.features.size, previews.volumesExamined)
        val taller = second.updating(a) { it.copy(definition = plate.copy(distance = "8 mm")) }
        same(taller)
        val changed = taller.updating(row) { it.copy(definition = round(b, 3)) }
        same(changed)
        val (three, c) = changed.adding("three", plate.copy(origin = listOf("40 mm", "0 mm", "0 mm")))
        val reordered = three.copy(features = listOf(c, b, a, row).map(three::feature))
        same(reordered.updating(row) { it.copy(definition = round(c, 1)) })
        evaluator.endPreview()
        assertEquals(0, previews.volumesExamined)
    }
}
