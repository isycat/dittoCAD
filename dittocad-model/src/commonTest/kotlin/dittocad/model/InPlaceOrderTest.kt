package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.levelFor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A blend, shell or draft picked on the model as it stands applies after the blends, shells and drafts already made
 * there (report 374), added as the app adds a feature,
 * by [Part.adding] with no priority, also where the rows had been dragged into an order before, which gives each its
 * place as its priority. Each order is told from the other by its volume: a 40 × 30 × 20 block, its walls 2 mm.
 */
class InPlaceOrderTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val bottomEdge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.bottom"))
    private val whole = listOf(BodyId("F1"))
    private val openShell = ShellFeature("2 mm", open = listOf(top))
    private val closedShell = ShellFeature("2 mm", bodies = whole)
    private val chamfer = BlendFeature(listOf(bottomEdge), "2 mm", BlendShape.CHAMFER)
    private val fillet = BlendFeature(listOf(bottomEdge), "3 mm")
    private val draft = DraftFeature((0..3).map { FaceReference("F1.side$it") }, "5 deg")

    private val walls = 40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 18.0

    /** The 2 mm chamfer's wedge along the 40 mm edge. */
    private val wedge = 40.0 * 2.0 * 2.0 / 2

    /** What a 2 mm chamfer made first takes off the hollow's 36 mm edge: its face moved in 2 mm cuts `2√2 − 2` off each wall. */
    private val hollowWedge = 36.0 * (2 * sqrt(2.0) - 2).let { it * it } / 2

    /** The block with [first] made on it, the rows then dragged into an order where [dragged], and [second] made after. */
    private fun made(first: FeatureDefinition, second: FeatureDefinition, dragged: Boolean): Part {
        val one = Part().adding("block", block).first.adding("first", first).first
        return (if (dragged) ranked(one) else one).adding("second", second).first
    }

    /** As a row dragged leaves a level: each row given the priority of its place in the list. */
    private fun ranked(part: Part) = part.copy(features = part.features.mapIndexed { index, feature -> feature.copy(priority = index) })

    /** The volume of [part]'s block, which evaluates without a problem into a sound body, its features applied in [order]. */
    private fun volume(part: Part, order: List<String> = listOf("F1", "F2", "F3")): Double {
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(order, evaluation.order.map { it.value })
        val body = evaluation.solids.getValue(BodyId("F1"))
        assertEquals(emptyList(), BodyCheck.findings(body))
        return MassProperties.of(body).volume
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * abs(expected), "$what: expected $expected, got $actual")

    /** What a fillet of [radius] takes off a square edge, for each millimetre along it. */
    private fun round(radius: Double) = radius * radius * (1 - PI / 4)

    @Test
    fun aChamferMadeAfterAShellCutsTheShelledBodyAndLeavesItsHollowAlone() {
        listOf(false, true).forEach { dragged ->
            assertNear(walls - wedge, volume(made(openShell, chamfer, dragged)), "chamfer after shell, rows dragged: $dragged")
        }
    }

    @Test
    fun aShellMadeAfterAChamferHollowsTheChamferedBlock() {
        listOf(false, true).forEach { dragged ->
            assertNear(walls - wedge + hollowWedge, volume(made(chamfer, openShell, dragged)), "shell after chamfer, dragged: $dragged")
        }
    }

    @Test
    fun aFilletAndAShellApplyInTheOrderTheyWereMade() {
        listOf(false, true).forEach { dragged ->
            assertNear(walls - 40.0 * round(3.0), volume(made(openShell, fillet, dragged)), "fillet after shell, rows dragged: $dragged")
            // Made first, the 3 mm fillet leaves the hollow's edge 1 mm of it.
            val hollowed = walls - 40.0 * round(3.0) + 36.0 * round(1.0)
            assertNear(hollowed, volume(made(fillet, openShell, dragged)), "shell after fillet, rows dragged: $dragged")
        }
    }

    /**
     * A draft tilts the four sides 5° about the bottom, so the block narrows upwards: each level a rectangle, the
     * volume by Simpson's rule, exact for a quadratic. Made after the shell it tilts the outside alone, the hollow
     * staying the box it was; made before it, the hollow's walls tilt too, 2 mm in from the tilted sides.
     */
    @Test
    fun aDraftAndAShellApplyInTheOrderTheyWereMade() {
        val t = tan(5 * PI / 180)
        val tilted = 2 * sqrt(1 + t * t)
        fun between(from: Double, to: Double, inset: Double): Double {
            val slice = { z: Double -> (40 - 2 * inset - 2 * z * t) * (30 - 2 * inset - 2 * z * t) }
            return (to - from) / 6 * (slice(from) + 4 * slice((from + to) / 2) + slice(to))
        }
        listOf(false, true).forEach { dragged ->
            val after = between(0.0, 20.0, 0.0) - 36.0 * 26.0 * 16.0
            assertNear(after, volume(made(closedShell, draft, dragged)), "draft after shell, rows dragged: $dragged")
            val before = between(0.0, 20.0, 0.0) - between(2.0, 18.0, tilted)
            assertNear(before, volume(made(draft, closedShell, dragged)), "shell after draft, rows dragged: $dragged")
        }
    }

    /**
     * Every edge of the volume chamfered 0.5 mm after it was hollowed closed all round: the hollow's edges are there
     * to chamfer, filled where the outside's are cut, 312 mm of them against 360 mm, the corners' shares cancelling.
     */
    @Test
    fun aWholeVolumeBlendedAfterItsShellBlendsTheHollowsEdgesToo() {
        val everyEdge = BlendFeature(emptyList(), "0.5 mm", BlendShape.CHAMFER, bodies = whole)
        val closed = 40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 16.0
        assertNear(closed - (360.0 - 312.0) * 0.125, volume(made(closedShell, everyEdge, dragged = false)), "every edge after the shell")
        volume(made(everyEdge, closedShell, dragged = false))
    }

    /** A shell of a shelled volume hollows its walls: 0.5 mm skins round what is left of 2 mm walls moved in 0.5 mm. */
    @Test
    fun aShellMadeAfterAShellHollowsItsWalls() {
        val skins = ShellFeature("0.5 mm", bodies = whole)
        val within = 39.0 * 29.0 * 1.0 + (39.0 * 29.0 - 37.0 * 27.0) * 18.0
        assertNear(walls - within, volume(made(openShell, skins, dragged = true)), "skins of the walls")
    }

    @Test
    fun theOrderHoldsThroughAChangedThicknessAndAFileWrittenAndReadBack() {
        val part = made(openShell, chamfer, dragged = true)
        val thicker = part.updating(FeatureId("F2")) { it.copy(definition = openShell.copy(thickness = "3 mm")) }
        assertNear(40.0 * 30.0 * 20.0 - 34.0 * 24.0 * 17.0 - wedge, volume(thicker), "walls of 3 mm, the chamfer still after")
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single()
        assertEquals(part.features, read.features)
        assertNear(walls - wedge, volume(read), "read back")
    }

    /** A lower priority, as dragging its row above the shell's gives it, is the user's say and still puts it first. */
    @Test
    fun aChamferGivenAPlaceBeforeTheShellAppliesBeforeIt() {
        val part = made(openShell, chamfer, dragged = true)
        val first = part.copy(features = part.features.map { it.copy(priority = listOf("F1", "F3", "F2").indexOf(it.id.value)) })
        assertNear(walls - wedge + hollowWedge, volume(first, listOf("F1", "F3", "F2")), "the chamfer's row above the shell's")
    }

    @Test
    fun whatIsMadeTakesTheLastPlaceAtItsLevel() {
        val (part, element) = ranked(Part().adding("block", block).first.adding("shell", openShell).first).addingElement("boss")
        assertEquals(1, part.elements.single().priority, "an element after the rows already there")
        val inside = part.adding("pin", block, element = element).first
        assertEquals(0, inside.features.last().priority, "the first in its element")
        assertEquals(1, inside.adding("chamfer", chamfer).first.features.last().priority, "a feature after the rows already there")
        assertEquals(5, inside.adding("chamfer", chamfer, priority = 5).first.features.last().priority, "a priority given is kept")
    }

    /**
     * An element is made on its own and then taken in, so a chamfer inside it applies before a shell outside it that
     * hollows its block, wherever each was made: the rows show it so, the chamfer's within the element's. It was a
     * problem, "depends on itself through shell": the chamfer held after the shell, the shell after the element.
     */
    @Test
    fun aChamferInsideAnElementAppliesBeforeAShellOutsideIt() {
        val (holding, element) = Part().addingElement("boss")
        val part = holding.adding("block", block, element = element).first
            .adding("shell", openShell).first
            .adding("chamfer", chamfer, element = element).first
        assertNear(walls - wedge + hollowWedge, volume(part, listOf("F1", "F3", "F2")), "the element first, then the shell")
    }

    /**
     * Where each kind is made, asked for inside the element that holds the block: at the part's level once a shell there
     * hollows the block, since from inside the element it could not follow the shell; inside the element while
     * everything acting on the block is inside it; and where it was asked for when that is the part's level.
     */
    @Test
    fun whatChangesABodyWhereItStandsIsMadeAtTheLevelWhereItFollowsWhatActsOnIt() {
        val (holding, element) = Part().addingElement("boss")
        val alone = holding.adding("block", block, element = element).first
        val shelledOutside = alone.adding("shell", openShell).first
        val shelledInside = alone.adding("shell", openShell, element = element).first
        val kinds = listOf(chamfer, fillet, draft, closedShell, FaceMoveFeature(FaceReference("F1.side0"), "5 mm"))
        kinds.forEach { definition ->
            val outside = Evaluator().evaluate(shelledOutside)
            assertEquals(null, shelledOutside.levelFor(definition, element, outside), "$definition: where the shell is")
            assertEquals(null, shelledOutside.levelFor(definition, null, outside), "$definition: asked for at the part's level")
            assertEquals(element, shelledInside.levelFor(definition, element, Evaluator().evaluate(shelledInside)), "$definition: inside")
            assertEquals(element, alone.levelFor(definition, element, Evaluator().evaluate(alone)), "$definition: the block alone")
        }
        // What makes a body of its own is made where it was asked for.
        assertEquals(element, shelledOutside.levelFor(block, element, Evaluator().evaluate(shelledOutside)))
    }
}
