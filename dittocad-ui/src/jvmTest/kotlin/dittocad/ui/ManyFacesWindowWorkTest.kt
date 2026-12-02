package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.FeatureId
import dittocad.model.exchange.StepDocuments
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import java.lang.management.ManagementFactory
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each step of a chamfer's drag on a body of many faces names and bounds for the pointer only the edges and vertices
 * the step changed: the rest are named and bounded as they were. Counted in the bytes the window's thread allocates for
 * the step's edges and vertices found and the pointer over them, never timed.
 */
@Alone
class ManyFacesWindowWorkTest {
    /** An imported plate with [pockets] square pockets in its top, open in a session, a chamfer on its side's edges. */
    private class Plate(pockets: Int) {
        val engineRuns = Executors.newSingleThreadExecutor()
        val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        private val handed = ConcurrentLinkedQueue<() -> Unit>()
        val session: Session
        val chamfer: FeatureId

        init {
            var plate = Solids.box(Vec3(SIDE * PITCH, SIDE * PITCH, THICK), "plate", Frame.WORLD).orThrow()
            repeat(pockets) { i ->
                val at = Vec3(INSET + i % SIDE * PITCH, INSET + i / SIDE * PITCH, THICK - DEEP)
                plate =
                    Booleans.subtract(
                        plate,
                        Solids.box(Vec3(WIDE, WIDE, DEEP + 1), "p$i", Frame.WORLD.copy(origin = at)).orThrow(),
                    ).orThrow()
            }
            val file = StepExport.write("plate", listOf(StepSolid("plate", plate)), "2026-11-24T00:00:00")
            session =
                Session(
                    StepDocuments.read(file, "plate.step").document,
                    "plate",
                    null,
                    engines,
                )
            settle()
            session.view.enterPart(session.document.parts.first().id)
            settle()
            val shown = session.view.shown.bodies.first()
            // The side face at x = 0, whose edges the chamfer rounds off.
            val side = shown.body.faces.first { face ->
                (face.surface as? Plane)?.frame?.let { abs(it.origin.x) < EXACT && abs(it.z.x) > HALF } == true
            }
            session.view.select(FaceKey(shown.id, side))
            chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
            settle()
        }

        fun settle() {
            while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1)
        }

        fun sized(step: Int) {
            val size = "%.2f mm".format(SMALLEST + STEP * (step % SIZES))
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
            }
            settle()
        }
    }

    // The pickables of the scene shown, made from those before, and the pointer over the plate.
    private fun pointedAt(session: Session): Pickables {
        val scene = session.view.shown
        val aim = Aim(scene, session.view.picks.pickingOf(scene), looking, WIDTH to HEIGHT, SNAP)
        return session.view.picks.pickablesOf(scene).also { it.pickAt(Offset(WIDTH / 2f, HEIGHT / 2f), aim, { true }, SNAP, SNAP) }
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    /** A step's bytes: the face under the pointer found, then the edges and vertices found and the pointer over them. */
    private class Costs(val faced: Long, val pointed: Long, val faces: Int)

    private fun steps(pockets: Int): Costs {
        val plate = Plate(pockets)
        val session = plate.session
        var faced = 0L
        var pointed = 0L
        session.beginGesture()
        repeat(WARM_UP + EDITS) { step ->
            plate.sized(step)
            if (step == WARM_UP) {
                faced = 0
                pointed = 0
            }
            val scene = session.view.shown
            val before = allocated()
            session.view.picks.pickingOf(scene).faceAt(looking.ray(WIDTH / 2.0, HEIGHT / 2.0, WIDTH, HEIGHT))
            val between = allocated()
            pointedAt(session)
            faced += between - before
            pointed += allocated() - between
        }
        session.endGesture()
        plate.engines.close()
        return Costs(faced / EDITS, pointed / EDITS, session.view.shown.bodies.first().body.faces.size)
    }

    @Test
    fun aStepOfAChamfersDragBoundsAndNamesOnlyTheFacesEdgesAndVerticesItChanged() {
        val few = steps(FEW)
        val many = steps(MANY)
        val perFace = { cost: (Costs) -> Long -> (cost(many) - cost(few)) / (many.faces - few.faces) }
        println(
            "a step's face under the pointer: ${few.faced} bytes for ${few.faces} faces, ${many.faced} for ${many.faces}; " +
                "its edges and vertices and the pointer over them: ${few.pointed}, ${many.pointed}",
        )
        val faced = perFace { it.faced }
        val pointed = perFace { it.pointed }
        assertTrue(
            faced < FACED_PER_FACE,
            "each face more costs finding a step's face under the pointer $faced bytes, over $FACED_PER_FACE",
        )
        assertTrue(pointed < PER_FACE, "each face more costs a step's edges and vertices $pointed bytes, over $PER_FACE")
    }

    @Test
    fun theFacesEdgesAndVerticesFoundAgainAtEachStepAreThoseFoundAnew() {
        val plate = Plate(FEW)
        val session = plate.session
        session.beginGesture()
        repeat(SIZES + 2) { step ->
            plate.sized(step)
            val again = pointedAt(session)
            val anew = Pickables(session.view.shown)
            assertEquals(anew.edges.map { it.key to it.faces }, again.edges.map { it.key to it.faces }, "step $step's edges")
            assertEquals(anew.edges.map { it.points }, again.edges.map { it.points }, "step $step's edges' points")
            assertEquals(anew.vertices.toList(), again.vertices.toList(), "step $step's vertices")
            val scene = session.view.shown
            val aim = Aim(scene, session.view.picks.pickingOf(scene), looking, WIDTH to HEIGHT, SNAP)
            val faceAnew = Picking(scene)
            for (x in 0..WIDTH step WIDTH / LOOKS) {
                for (y in 0..HEIGHT step HEIGHT / LOOKS) {
                    val at = Offset(x.toFloat(), y.toFloat())
                    assertEquals(
                        anew.edgesNear(at, aim, { true }, REACH, true),
                        again.edgesNear(at, aim, { true }, REACH, true),
                        "edges at $at",
                    )
                    assertEquals(
                        anew.verticesNear(at, aim, { true }, REACH, true),
                        again.verticesNear(at, aim, { true }, REACH, true),
                        "vertices at $at",
                    )
                    val ray = looking.ray(x.toDouble(), y.toDouble(), WIDTH, HEIGHT)
                    assertEquals(faceAnew.hitAt(ray), aim.picking.hitAt(ray), "the face at $at")
                    assertEquals(faceAnew.hitsAlong(ray), aim.picking.hitsAlong(ray), "the faces through $at")
                }
            }
        }
        session.endGesture()
        plate.engines.close()
    }

    private companion object {
        const val FEW = 4
        const val MANY = 48
        const val SIDE = 8
        const val PITCH = 10.0
        const val INSET = 3.0
        const val WIDE = 4.0
        const val THICK = 10.0
        const val DEEP = 4.0
        const val EXACT = 1e-9
        const val HALF = 0.5
        const val WARM_UP = 15
        const val EDITS = 30
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val SIZES = 10

        // Only the chamfer's edges and vertices and those beside it named and bounded anew: each face more holds a few
        // edges and vertices more in the lists of them. Every edge and vertex was named again and every piece of every
        // edge bounded: 6 KB a face.
        const val PER_FACE = 1_000L

        // Only the faces the step changed bounded and treed anew, those kept in the trees made before: each face more
        // is a few bytes more in where the faces are. Every face was listed, and all of them treed again: 215 bytes a face.
        const val FACED_PER_FACE = 40L

        // Looked at from the side the chamfer is on, slanting down onto the plate.
        val looking = Camera(Vec3(0.0, 40.0, 5.0), 200.0, 3.3, 0.4)
        const val WIDTH = 800
        const val HEIGHT = 600
        const val SNAP = 8f
        const val REACH = 40f
        const val LOOKS = 8
    }
}
