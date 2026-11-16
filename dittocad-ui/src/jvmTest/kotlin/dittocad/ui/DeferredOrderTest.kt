package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A row dragged sets the order of what the user moved and nothing else: the rows never dragged keep sharing a priority,
 * so dependencies and effects still decide between them and between them and what is made later, instead of the order
 * they happened to stand in being locked in. A boss made after a drag elsewhere is still cut by the hole it crosses.
 */
class DeferredOrderTest {
    private fun session(): Session {
        val part = Part()
            .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("post", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm", origin = listOf("80 mm", "0 mm", "0 mm"))).first
            .adding(
                "hole",
                ExtrudeFeature(
                    ProfileDefinition.Circle("4 mm"),
                    "40 mm",
                    origin = listOf("20 mm", "15 mm", "-5 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
            .adding("chamfer", BlendFeature(emptyList(), "1 mm", BlendShape.CHAMFER, bodies = listOf(BodyId("F2")))).first
        return Session(part, "deferred")
    }

    private fun Session.row(name: String) = Selection.Feature(part.features.single { it.name == name }.id)

    private fun Session.names() = listed(null).map { item -> part.features.single { it.id == (item as Selection.Feature).id }.name }

    private fun Session.priorities() = part.features.associate { it.name to it.priority }

    @Test
    fun aDraggedRowTakesAPriorityOfItsOwnAndEveryOtherRowKeepsItsOwn() {
        val session = session()
        assertEquals(listOf("block", "post", "hole", "chamfer"), session.names())
        val placed = assertIs<RowPlace.To>(session.place(session.row("post"), Drop.Beside(session.row("block"), after = false)))
        session.change(placed.part)
        assertEquals(listOf("post", "block", "hole", "chamfer"), session.names(), "it stands where it was let go")
        assertEquals(mapOf("block" to 0, "post" to -1, "hole" to 0, "chamfer" to 0), session.priorities())
    }

    @Test
    fun aBossMadeAfterADragElsewhereIsStillCutByTheHoleItCrosses() {
        val session = session()
        session.change(assertIs<RowPlace.To>(session.place(session.row("post"), Drop.Beside(session.row("block"), after = false))).part)
        val boss =
            ExtrudeFeature(
                ProfileDefinition.Circle("8 mm"),
                "10 mm",
                origin = listOf("20 mm", "15 mm", "20 mm"),
                operation = Operation.Add(),
            )
        val (withBoss, bossId) = session.part.adding("boss", boss)
        session.change(withBoss)
        val order = session.evaluation.order
        assertTrue(order.indexOf(bossId) < order.indexOf(FeatureId("F3")), "the boss is added before the hole cuts: $order")
        assertEquals(emptyList<Any>(), session.evaluation.problems)
    }

    @Test
    fun aHoleDraggedAboveTheBossItCrossesStandsThereWithNothingSaid() {
        val session = session()
        val boss =
            ExtrudeFeature(
                ProfileDefinition.Circle("8 mm"),
                "10 mm",
                origin = listOf("20 mm", "15 mm", "20 mm"),
                operation = Operation.Add(),
            )
        session.change(session.part.adding("boss", boss).first)
        session.change(assertIs<RowPlace.To>(session.place(session.row("hole"), Drop.Beside(session.row("boss"), after = false))).part)
        assertEquals(listOf("block", "post", "hole", "boss", "chamfer"), session.names())
    }

    @Test
    fun aRowHeldOverOnePlaceAfterAnotherWorksOutAgainOnlyWhatThatPlaceAsksAnew() {
        val session = session()
        val worked = { drop: Drop.Beside ->
            val before = session.placings.worked
            session.place(session.row("chamfer"), drop)
            session.placings.worked - before
        }
        val first = worked(Drop.Beside(session.row("hole"), after = false))
        val next = worked(Drop.Beside(session.row("post"), after = false))
        assertTrue(next < first, "the row alone at a priority tried before is not worked out again: $first then $next")
    }

    @Test
    fun whereOneRowsPriorityCannotPlaceItTheRowsAfterItMoveUpTogetherInTheirOrder() {
        val session = session()
        // The hole above the post: both creations go before any cut, so the post and what follows move up as one.
        val placed = assertIs<RowPlace.To>(session.place(session.row("hole"), Drop.Beside(session.row("post"), after = false)))
        session.change(placed.part)
        assertEquals(listOf("block", "hole", "post", "chamfer"), session.names())
        assertEquals(mapOf("block" to 0, "post" to 2, "hole" to 1, "chamfer" to 2), session.priorities())
    }
}
