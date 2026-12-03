package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.evaluation.addingAssembly
import dittocad.model.exchange.assemblyOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A solid placed several times, as the RC buggy's 644 placed parts draw 198 solids, has its edges and vertices found
 * once and shared by every body placing it: each body's are named its own as they are read, and none is moved or
 * copied to be found.
 */
class PlacedSolidPicksOnceTest {
    private val text = StepExport.writeAssembly(
        "placed",
        listOf(
            StepPart(
                "Pin",
                listOf(StepSolid("pin", Solids.box(Vec3(10.0, 4.0, 2.0), "pin", Frame.WORLD).orThrow())),
                listOf(Vec3(-40.0, 0.0, 0.0), Vec3(25.0, 12.0, 7.0), Vec3(5.0, -30.0, 18.0)).map { at ->
                    Frame(at, Vec3(0.6, 0.8, 0.0), Vec3(-0.8, 0.6, 0.0))
                },
            ),
            StepPart(
                "Base",
                listOf(StepSolid("base", Solids.box(Vec3(60.0, 40.0, 3.0), "base", Frame.WORLD).orThrow())),
                listOf(Frame.WORLD),
            ),
        ),
        "2026-12-03T00:00:00",
    )

    private val session = run {
        val (read, held) = checkNotNull(assemblyOf(StepSplit.of(text, "placed"), "placed.step")).addingAssembly("Placed")
        Session(read.copy(parts = read.parts.map { it.copy(assembly = held) }), "placed").also { it.view.enterPart(null) }
    }

    private fun copies() = Triple(MovedCopies.bodies, MovedCopies.moved, MovedCopies.nets)

    @Test
    fun aSolidPlacedThriceIsFoundOnce() {
        val scene = session.view.shown
        val pins = scene.bodies.groupBy { it.body }.values.single { it.size > 1 }
        assertEquals(3, pins.size, "the pin placed three times, as one solid")
        val before = copies()
        val pickables = Pickables(scene)
        runBlocking { pickables.warm() }
        assertEquals(2, pickables.solidsFound, "each solid's edges and vertices found once")
        assertEquals(before, copies(), "bodies laid out, surfaces and curves moved, nets copied")
        val first = pickables.edgesOf(pins.first().id)
        pins.forEach { pin ->
            val edges = pickables.edgesOf(pin.id)
            assertEquals(first.size, edges.size, "${pin.id}'s edges")
            edges.zip(first).forEach { (edge, shared) ->
                assertEquals(pin.id, edge.key.body, "an edge named its own body's")
                assertTrue(edge.faces.all { it.body == pin.id }, "its faces named its own body's")
                assertSame(shared.points, edge.points, "its points the solid's, shared")
                assertEquals(edge.key, pickables.drawn(edge.key)?.key, "found again by its key")
                assertEquals(edge.key, pickables.again(edge.key), "found again by the names of its faces")
            }
            assertTrue(pickables.vertices.keys.count { it.body == pin.id } == first.size * 2 / 3, "its vertices its own")
        }
    }
}
