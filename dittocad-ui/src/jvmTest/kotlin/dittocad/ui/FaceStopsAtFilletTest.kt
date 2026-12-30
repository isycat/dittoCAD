package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face dragged towards where a fillet after it no longer fits stops there, the fillet as it was made, and nothing is
 * added to go further: a rib's side pushed in stops where the rib is as wide as the fillets on its two top edges take,
 * and, the other way, a groove's wall pulled out stops where the groove's floor is as wide as the fillets on its two floor
 * edges. Both are worked out from the geometry, no fillet made to find them. A slot's wall pushed across it, with its
 * mouth filleted, stops where the fillet no longer holds, found by the drag as a step fails, making the fillet between. A distance typed past the stop is
 * refused and says the furthest the face moves.
 */
class FaceStopsAtFilletTest {
    private fun sessionOf(solid: Body) = Session(
        StepDocuments.read(StepExport.write("stops", listOf(StepSolid("stops", solid)), "2026-12-29T00:00:00"), "stops.step").document,
        "stops",
    )

    private fun Session.flat(normal: Vec3, at: (Vec3) -> Boolean): FaceKey = scene.faces.single { key ->
        val face = key.face
        val middle = face.edges.first().midpoint
        face.surface is Plane && (face.normalAt(middle) - normal).length < CLOSE && at(middle)
    }

    private fun Session.filleting(vararg edges: Pair<FaceKey, FaceKey>) = changeDocument(
        document.updatingPart(active) { part ->
            val rounded = edges.map { (a, b) -> EdgeReference(FaceReference(a.face.name.value), FaceReference(b.face.name.value)) }
            part.adding("Fillet", BlendFeature(rounded, "$RADIUS mm")).first
        },
    )

    private fun Session.handleOf(face: FaceKey): Handle {
        view.select(face)
        view.overHandle = assertNotNull(handlesShown(this)).second.single().name
        return assertNotNull(handlesShown(this)).second.single()
    }

    private fun Session.dragged(face: FaceKey, by: Double) {
        val handle = handleOf(face)
        beginGesture()
        dragTo(handlesShown(this)?.first, checkNotNull(handle.drag(handle.length + by)))
        endGesture()
    }

    @Test
    fun aRibsSidePushedInStopsWhereItsTwoFilletsMeet() {
        val session = sessionOf(Solids.box(Vec3(WIDE, LONG, HIGH), "rib", Frame.WORLD).orThrow())
        val top = session.flat(Vec3(0.0, 0.0, 1.0)) { true }
        val side = session.flat(Vec3(-1.0, 0.0, 0.0)) { true }
        val other = session.flat(Vec3(1.0, 0.0, 0.0)) { true }
        session.filleting(top to side, top to other)
        val handle = session.handleOf(session.flat(Vec3(-1.0, 0.0, 0.0)) { true })
        val reach = assertNotNull(handle.reach)
        assertEquals(handle.length - (WIDE - 2 * RADIUS), reach.start, STEP, "pushed in as far as the rib is as wide as both fillets")
        assertTrue(reach.endInclusive.isInfinite(), "pulled out without end: $reach")
        session.dragged(session.flat(Vec3(-1.0, 0.0, 0.0)) { true }, -WIDE)
        assertEquals(emptyList(), session.evaluation.problems, "stopped where the fillets still fit")
        assertEquals(2 * RADIUS, session.widthAcross(), STEP, "the rib as wide as its two fillets")
        assertEquals(2, session.part.features.size, "the solid and its Fillet: nothing added")
    }

    @Test
    fun aGroovesWallPulledOutStopsWhereItsTwoFloorFilletsMeet() {
        val block = Solids.box(Vec3(BLOCK, LONG, HIGH), "block", Frame.WORLD).orThrow()
        val groove = Solids.box(Vec3(WIDE, LONG + 2 * HIGH, HIGH), "groove", Frame(Vec3(EDGE, -HIGH, HIGH / 2), Vec3.X, Vec3.Y)).orThrow()
        val session = sessionOf(Booleans.subtract(block, groove).orThrow())
        val floor = session.flat(Vec3(0.0, 0.0, 1.0)) { it.z < HIGH - CLOSE }
        val near = session.flat(Vec3(1.0, 0.0, 0.0)) { it.x < BLOCK / 2 }
        val far = session.flat(Vec3(-1.0, 0.0, 0.0)) { it.x > BLOCK / 2 && it.x < BLOCK - CLOSE }
        session.filleting(floor to near, floor to far)
        val wall = { session.flat(Vec3(1.0, 0.0, 0.0)) { it.x < BLOCK / 2 } }
        val handle = session.handleOf(wall())
        val reach = assertNotNull(handle.reach)
        assertEquals(
            handle.length + (WIDE - 2 * RADIUS),
            reach.endInclusive,
            STEP,
            "pulled out as far as the floor is as wide as both fillets",
        )
        assertEquals(
            Language.spoken.moveItAtMost(startingSize(WIDE - 2 * RADIUS)),
            reachableFrom(handle, handle.length + WIDE),
            "typed past the stop, it says the furthest the face moves",
        )
        session.dragged(wall(), WIDE)
        assertEquals(emptyList(), session.evaluation.problems, "stopped where the fillets still fit")
        assertEquals(2, session.part.features.size, "the solid and its Fillet: nothing added")
    }

    @Test
    fun aSlotsWallPushedAcrossStopsWhereTheFilletOnItsMouthNoLongerHolds() {
        val block = Solids.box(Vec3(BLOCK, LONG, HIGH), "block", Frame.WORLD).orThrow()
        val slot = Solids.box(Vec3(RADIUS * 2, LONG + 2 * HIGH, HIGH), "slot", Frame(Vec3(EDGE, -HIGH, HIGH / 2), Vec3.X, Vec3.Y)).orThrow()
        val session = sessionOf(Booleans.subtract(block, slot).orThrow())
        val wall = { session.flat(Vec3(-1.0, 0.0, 0.0)) { it.x > EDGE && it.x < BLOCK / 2 + RADIUS } }
        val alone = session.handleOf(wall()).reach
        val top = session.flat(Vec3(0.0, 0.0, 1.0)) { it.z > HIGH - CLOSE && it.x > EDGE }
        session.filleting(wall() to top)
        val handle = session.handleOf(wall())
        val far = assertNotNull(alone).endInclusive
        assertEquals(alone, handle.reach, "nothing worked out as the pointer comes onto the handle")
        session.beginGesture()
        val stop = assertNotNull(session.dragStopOf(handle))
        val feature = handlesShown(session)?.first
        val step = { by: Double ->
            val length = stop.kept(session, handle.length + by)
            session.dragTo(feature, checkNotNull(handle.drag(length)))
            length
        }
        listOf(RADIUS / 2, RADIUS, 3 * RADIUS / 2).forEach { step(it) }
        assertEquals(0, stop.searches, "nothing sought while every step holds")
        step(4 * RADIUS)
        val stopped = step(4 * RADIUS)
        assertEquals(1, stop.searches, "sought once, between the last step that held and the one that failed")
        assertTrue(
            stopped < far && stopped >= far - 2 * LENGTH_STEP,
            "stopped the micrometre short of where the slot closes: $stopped of $far",
        )
        assertEquals(handle.length + RADIUS, step(RADIUS), STEP, "taken back, it goes where it is taken")
        step(4 * RADIUS)
        assertEquals(stopped, step(4 * RADIUS), STEP, "and stops again where it stopped")
        session.endGesture()
        assertEquals(emptyList(), session.evaluation.problems, "stopped where the fillet still holds")
        assertEquals(2, session.part.features.size, "the solid and its Fillet: nothing added")
    }

    /** How wide the volume is along X, where it stands. */
    private fun Session.widthAcross() = scene.bodies.single().body.vertices.map { it.position.x }.let { it.max() - it.min() }

    private companion object {
        const val RADIUS = 0.5
        const val WIDE = 2.0
        const val LONG = 10.0
        const val HIGH = 4.0
        const val BLOCK = 8.0
        const val EDGE = 3.0
        const val STEP = 1e-6
        const val CLOSE = 1e-9
    }
}
