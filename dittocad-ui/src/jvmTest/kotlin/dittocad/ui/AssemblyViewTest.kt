package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.exchange.assemblyOf
import dittocad.viewport.Camera
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A STEP assembly opens as a part for each product, each further use a linked instance of it, and is drawn whole at
 * once, each part's bodies as made: Wabeco, 29 products each used twice, made and meshed but was never drawn while every
 * redraw moved every other part's bodies.
 */
class AssemblyViewTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()

    /** A stand: a base, and a block used twice, the second turned a quarter about z and moved 50 along x. */
    private val text = StepExport.writeAssembly(
        "stand",
        listOf(
            StepPart("Base", listOf(StepSolid("base", base))),
            StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.Y, -Vec3.X))),
        ),
        "2026-11-16T00:00:00",
    )

    @Test
    fun anAssemblyIsDrawnWholeEachPartsBodiesAsMade() {
        val document = checkNotNull(assemblyOf(StepSplit.of(text, "stand"), "stand.step"))
        assertEquals(listOf("Base", "Block", "Block 2"), document.parts.map { it.name })
        val session = Session(document, "stand")
        assertTrue(!session.view.inPart, "an assembly opens looked at whole, every part's faces to pick")
        val (made, instances) = document.parts.partition { it.link == null }
        made.forEach { assertEquals(Transform.IDENTITY, session.seenFromActive(it.id), "${it.name} stands where it is made") }
        val drawn = session.view.drawing.scene.bodies.filterNot { colliding(it.id) }.map { it.body }
        assertEquals(3, drawn.size, "the base, the block and its instance")
        val bodies = made.flatMap { part -> session.resultOf(part.id).scene.bodies.map { it.body } }
        assertTrue(bodies.all { body -> drawn.any { it === body } }, "each part drawn as made, none moved")
        val instance = instances.single()
        assertTrue(
            session.resultOf(instance.id) === session.resultOf(checkNotNull(instance.link).source),
            "an instance is its source, made once",
        )
    }

    /** An assembly opens framed whole, every part as placed in it, not by the active part alone (Wabeco ran off the view). */
    @Test
    fun anAssemblyOpensFramedWhole() {
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "stand"), "stand.step")), "stand")
        val drawn = session.view.drawing.scene.bodies.filterNot { colliding(it.id) }.map { it.placed(it.body.bounds) }.reduce(Aabb::union)
        assertEquals(Camera.framing(drawn).target, session.view.camera.target, "framed about everything drawn")
        assertEquals(Camera.framing(drawn).distance, session.view.camera.distance, 1e-9)
    }

    /** The parts are placed once as the assembly opens, with its evaluation, however often it is drawn, and once an edit that moves one. */
    @Test
    fun theJointsAreSolvedOnceAChangeNotOnceADrawing() {
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "stand"), "stand.step")), "stand")
        assertEquals(1, session.placing?.solves, "once, as it opens")
        repeat(5) {
            session.view.drawing
            session.joined()
            session.document.parts.forEach { session.seenFromActive(it.id) }
        }
        assertEquals(1, session.placing?.solves, "drawing solves nothing again")
        session.change(session.part.copy(name = "Base plate"))
        assertEquals(1, session.placing?.solves, "a rename moves nothing")
        val places = session.document.places.map { it.copy(origin = listOf(60.0, 0.0, 0.0)) }
        session.changeDocument(session.document.copy(places = places))
        assertEquals(2, session.placing?.solves, "once for an edit that moves a part")
    }
}
