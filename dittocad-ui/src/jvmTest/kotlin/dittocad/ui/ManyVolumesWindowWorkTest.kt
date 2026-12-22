package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import java.lang.management.ManagementFactory
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each step of a chamfer's drag on one volume of a part of many costs the window the same however many other volumes the
 * part has, in what the pointer looks things up in: the faces, edges and corners picked and the places sizes snap to are
 * those found before but for the volume the step changed: with the part opened, and looked at with the whole document.
 * Counted in the bodies looked up and the bytes the window's thread allocates for each step, never timed.
 */
@Alone
class ManyVolumesWindowWorkTest {
    /** One part of [count] blocks in rows of [ROW], each a volume of its own. */
    private fun documentOf(count: Int): Document = Document.of(
        (0 until count).fold(Part()) { part, i ->
            val at = listOf("${i % ROW * PITCH} mm", "${i / ROW * PITCH} mm", "0 mm")
            part.adding("block ${i + 1}", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = at)).first
        },
    ).let { document -> document.copy(places = listOf(PartPlace(document.parts.single().id, listOf(0.0, 0.0, 1.0)))) }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    /**
     * What each of [PHASES] of a step costs, in their order, among [volumes], the part [opened] or not: bytes a step.
     * Each step looks up the one body it drew anew.
     */
    private fun steps(volumes: Int, opened: Boolean): List<Long> {
        val document = documentOf(volumes)
        val engineRuns = Executors.newSingleThreadExecutor()
        val handed = LinkedBlockingQueue<() -> Unit>()
        val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        val session = Session(document, "blocks", null, engines)
        val settle = { while (session.evaluating || handed.isNotEmpty()) handed.take()() }
        settle()
        if (opened) session.view.enterPart(document.parts.single().id)
        settle()
        val shown = session.view.shown.bodies.first()
        session.view.select(FaceKey(shown.id, shown.body.faces.first()))
        val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
        settle()
        val costs = LongArray(PHASES.size)
        val pixel = Offset(WIDE / 2f, HIGH / 2f)
        val picks = session.view.picks
        val aim = { session.view.shown.let { Aim(it, picks.pickingOf(it), overhead, WIDE to HIGH, SNAP, picks.snapsOf(it)) } }
        val phases = listOf(
            settle,
            { picks.pickingOf(session.view.shown).faceAt(overhead.ray(WIDE / 2.0, HIGH / 2.0, WIDE, HIGH)) },
            { picks.pickablesOf(session.view.shown).pickAt(pixel, aim(), { true }, SNAP, SNAP) },
            { aim().let { it.snaps.placesNear(it, pixel, SNAP) to it.snaps.segmentsNear(it, pixel, SNAP) } },
        )
        var step = 0
        val edit = {
            val size = "%.2f mm".format(SMALLEST + STEP * (++step % SIZES))
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
            }
            phases.forEachIndexed { at, phase ->
                val before = allocated()
                phase()
                costs[at] += allocated() - before
            }
            if (step > WARM_UP) {
                assertEquals(1, picks.pickingOf(session.view.shown).bodiesPlaced, "bodies a step's picking placed among $volumes")
                assertEquals(1, picks.pickablesOf(session.view.shown).bodiesAsked, "bodies a step's pickables asked among $volumes")
            }
        }
        session.beginGesture()
        repeat(WARM_UP) { edit() }
        costs.fill(0)
        repeat(EDITS) { edit() }
        findsAsAnew(session, pixel)
        session.endGesture()
        engines.close()
        return costs.map { it / EDITS }
    }

    /** What the pointer finds at [pixel] by what was kept over the steps is what is found with nothing kept. */
    private fun findsAsAnew(session: Session, pixel: Offset) {
        val scene = session.view.shown
        val picks = session.view.picks
        val (picking, pickables, snaps) = Triple(picks.pickingOf(scene), picks.pickablesOf(scene), picks.snapsOf(scene))
        val aim = Aim(scene, picking, overhead, WIDE to HIGH, SNAP, snaps)
        val (pickingAnew, pickablesAnew, snapsAnew) = Triple(Picking(scene), Pickables(scene), SnapTrees(scene))
        val aimAnew = Aim(scene, pickingAnew, overhead, WIDE to HIGH, SNAP, snapsAnew)
        for (x in 0..WIDE step WIDE / LOOKS) {
            for (y in 0..HIGH step HIGH / LOOKS) {
                val at = pixel.copy(x.toFloat(), y.toFloat())
                val ray = overhead.ray(x.toDouble(), y.toDouble(), WIDE, HIGH)
                assertEquals(pickingAnew.faceAt(ray), picking.faceAt(ray), "the face at $at")
                assertEquals(
                    pickablesAnew.pickAt(at, aimAnew, { true }, SNAP, SNAP),
                    pickables.pickAt(at, aim, { true }, SNAP, SNAP),
                    "the pick at $at",
                )
                assertEquals(snapsAnew.placesNear(aimAnew, at, SNAP), snaps.placesNear(aim, at, SNAP), "the places near $at")
            }
        }
        assertEquals(pickablesAnew.edges.map { it.key }, pickables.edges.map { it.key }, "the edges, in order")
    }

    private fun costsOneVolumeAlone(opened: Boolean) {
        val few = steps(FEW, opened)
        val many = steps(MANY, opened)
        println(PHASES.indices.joinToString("; ") { "${PHASES[it]} ${few[it]} bytes a step among $FEW volumes, ${many[it]} among $MANY" })
        PHASES.indices.forEach { at ->
            val each = (many[at] - few[at]) / (MANY - FEW)
            assertTrue(each <= EACH_MOST, "each volume more costs a step's ${PHASES[at]} $each bytes, over $EACH_MOST")
        }
    }

    @Test
    fun aStepOfOneVolumesEditFindsThatVolumeAloneHoweverManyThePartHas() = costsOneVolumeAlone(opened = true)

    @Test
    fun aStepLookedAtWithTheWholeDocumentFindsThatVolumeAloneToo() = costsOneVolumeAlone(opened = false)

    private companion object {
        const val FEW = 20
        const val MANY = 400
        const val ROW = 25
        const val PITCH = 30
        const val WARM_UP = 20
        const val EDITS = 40
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val SIZES = 10
        val PHASES = listOf("result taken", "face", "edges and corners", "snaps")

        // The few bytes a volume a step may cost: far under one object each.
        const val EACH_MOST = 8

        // How many places across and down the image what is found is held against what is found anew.
        const val LOOKS = 20

        // Looked at from above, onto the edited volume: its rays pass the same volumes among few and many.
        val overhead = Camera(Vec3(0.0, 0.0, 5.0), 100.0, 0.0, 1.5)
        const val WIDE = 800
        const val HIGH = 600
        const val SNAP = 8f
    }
}
