package dittocad.ui

import androidx.compose.material3.darkColorScheme
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import dittocad.viewport.Mark
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.lang.management.ManagementFactory
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each step of a chamfer's drag on one volume among many costs the window the same however many the others are, in
 * drawing the step and in lighting what is picked and what the open context acts on: with the part opened, with an
 * element of the one volume edited in place among the others, with one that holds them all, with a cut's tool volume
 * drawn, and with a volume hidden. Counted, never timed: taking a step's result in the results taken and the bodies
 * drawn anew (its bytes fall as the JVM compiles what takes it, at a step that differs from run to run), drawing and
 * lighting in the bytes the window's thread allocates and the bodies marked.
 */
@Alone
class ManyVolumesLitWorkTest {
    /** What is open while the chamfer is dragged. */
    private enum class Open { CONTEXT, PART, ELEMENT_OF_ONE, ELEMENT_OF_ALL, CUT, HIDDEN }

    /** One part of [count] blocks, each a volume of its own: in an element of the part's the first, or all, as [open] says. */
    private fun documentOf(count: Int, open: Open): Document {
        val (part, element) = Part().addingElement("held", joined = false)
        return Document.of(
            (0 until count).fold(part) { made, i ->
                val at = listOf("${i % ROW * PITCH} mm", "${i / ROW * PITCH} mm", "0 mm")
                val within = element.takeIf { open == Open.ELEMENT_OF_ALL || (open == Open.ELEMENT_OF_ONE && i == 0) }
                val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = at)
                made.adding("block ${i + 1}", block, element = within).first
            },
        ).let { document ->
            val hole = ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "5 mm", operation = Operation.Cut())
            if (open == Open.CUT) document.updatingPart(document.parts.single().id) { it.adding("hole", hole).first } else document
        }
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    private fun lit(session: Session) = highlightedFaces(session, session.view.selection) + session.contextFaces()

    private fun marks(session: Session, scene: Scene, lit: List<FaceKey>, kept: MarksKept?): List<Mark?> = marksOf(
        scene,
        Highlights(lit, emptyList(), session.failedFaces(), whole = false),
        session.view.reacher(),
        colors,
        session.view.seesThrough(),
        kept,
    )

    /** The feature whose size is dragged: the cut, else a chamfer made on the first block. */
    private fun editedIn(session: Session, volumes: Int, open: Open): FeatureId {
        if (open == Open.CUT) return FeatureId("F${volumes + 1}")
        val block = session.view.shown.bodies.first { it.id == "F1" }
        session.view.select(FaceKey(block.id, block.body.faces.first()))
        return checkNotNull(session.chamferPickedEdge("0.5 mm"))
    }

    /** Looks at [session] with [open] open, [edited] picked or its context open. */
    private fun look(session: Session, open: Open, edited: FeatureId) {
        val view = session.view
        val element = ElementId("E1").takeIf { open == Open.ELEMENT_OF_ONE || open == Open.ELEMENT_OF_ALL }
        view.enter(element, edited.takeIf { open == Open.CONTEXT || open == Open.CUT })
        if (view.operation == null) view.select(Selection.Feature(edited))
        if (open == Open.HIDDEN) view.hiding = Hiding(bodies = setOf(BodyId("F2")))
    }

    /** What the steps cost: each of [PHASES] in [bytes] a step, and all of them in results [taken] and bodies drawn [anew]. */
    private class Cost(val bytes: List<Long>, val taken: Int, val anew: Int)

    /** How many of [now] are none of [before]: the bodies a step drew anew. */
    private fun anew(before: List<SceneBody>, now: List<SceneBody>): Int {
        val were = Collections.newSetFromMap(IdentityHashMap<SceneBody, Boolean>()).apply { addAll(before) }
        return now.count { it !in were }
    }

    /** The feature to drag in [session], its part entered and [open] open, each change settled by [settle]. */
    private fun opened(session: Session, volumes: Int, open: Open, settle: () -> Unit): FeatureId {
        settle()
        session.view.enterPart(session.document.parts.single().id)
        if (open == Open.ELEMENT_OF_ONE || open == Open.ELEMENT_OF_ALL) session.view.enter(ElementId("E1"))
        settle()
        val edited = editedIn(session, volumes, open)
        settle()
        look(session, open, edited)
        settle()
        return edited
    }

    /** What the steps cost among [volumes] with [open] open. */
    private fun steps(volumes: Int, open: Open): Cost {
        val engineRuns = Executors.newSingleThreadExecutor()
        val handed = LinkedBlockingQueue<() -> Unit>()
        val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        val session = Session(documentOf(volumes, open), "blocks", null, engines)
        var taken = 0
        val settle = {
            while (session.evaluating || handed.isNotEmpty()) {
                handed.take()()
                taken++
            }
        }
        val edited = opened(session, volumes, open, settle)
        val kept = MarksKept()
        val costs = LongArray(PHASES.size)
        var faces = emptyList<FaceKey>()
        val phases = listOf(
            settle,
            { session.view.shown },
            { faces = lit(session) },
            { marks(session, session.view.shown, faces, kept) },
        )
        var step = 0
        var drawn = session.view.shown.bodies
        var anew = 0
        val edit = {
            val size = "%.2f mm".format(SMALLEST + STEP * (++step % SIZES))
            session.update(edited) { feature ->
                when (val made = feature.definition) {
                    is BlendFeature -> feature.copy(definition = made.copy(size = size))
                    is ExtrudeFeature -> feature.copy(definition = made.copy(distance = size))
                    else -> feature
                }
            }
            val marked = kept.ownMarked
            phases.forEachIndexed { at, phase ->
                val before = allocated()
                phase()
                costs[at] += allocated() - before
            }
            val bodies = session.view.shown.bodies
            anew += anew(drawn, bodies)
            drawn = bodies
            if (step > WARM_UP) assertTrue(kept.ownMarked - marked <= MARKED_MOST, "${kept.ownMarked - marked} bodies marked at a step")
        }
        session.beginGesture()
        repeat(WARM_UP) { edit() }
        costs.fill(0)
        taken = 0
        anew = 0
        repeat(EDITS) { edit() }
        val cost = Cost(costs.map { it / EDITS }, taken, anew)
        litAsAnew(session, faces, kept)
        session.endGesture()
        settle()
        drawnAsAnew(session, open, edited)
        engines.close()
        return cost
    }

    /** What is drawn and lit of [session] is what is of its document opened anew and looked at alike. */
    private fun drawnAsAnew(session: Session, open: Open, edited: FeatureId) {
        val anew = Session(session.document, "blocks")
        anew.view.enterPart(anew.document.parts.single().id)
        look(anew, open, edited)
        assertEquals(anew.view.shown.bodies.map { it.id }.sorted(), session.view.shown.bodies.map { it.id }.sorted(), "the bodies drawn")
        assertEquals(anew.view.shown.faceCount, session.view.shown.faceCount, "their faces")
        assertEquals(lit(anew).map { "$it" }, lit(session).map { "$it" }, "the faces lit, in order")
    }

    /** What is lit and marked by what was kept over the steps is what is with nothing kept. */
    private fun litAsAnew(session: Session, faces: List<FaceKey>, kept: MarksKept) {
        val scene = session.view.shown
        assertTrue(faces.isNotEmpty(), "the faces edited lit")
        assertEquals(marks(session, scene, faces, null).toList(), marks(session, scene, faces, kept).toList(), "each face's mark")
    }

    private fun costsOneVolumeAlone(open: Open) {
        val few = steps(FEW, open)
        val many = steps(MANY, open)
        println(
            "$open: ${few.taken} results taken and ${few.anew} bodies drawn anew in $EDITS steps among $FEW volumes, " +
                "${many.taken} and ${many.anew} among $MANY; " +
                PHASES.indices.joinToString("; ") {
                    "${PHASES[it]} ${few.bytes[it]} bytes a step among $FEW volumes, ${many.bytes[it]} among $MANY"
                },
        )
        assertEquals(EDITS, many.taken, "one result taken a step")
        assertEquals(few.taken, many.taken, "as many results taken among many volumes as among few")
        assertTrue(many.anew <= ANEW_MOST * EDITS, "${many.anew} bodies drawn anew in $EDITS steps")
        assertEquals(few.anew, many.anew, "as many bodies drawn anew among many volumes as among few")
        PHASES.indices.filter { it != TAKEN }.forEach { at ->
            val each = (many.bytes[at] - few.bytes[at]) / (MANY - FEW)
            assertTrue(each <= EACH_MOST, "each volume more costs a step's ${PHASES[at]} $each bytes, over $EACH_MOST")
        }
    }

    @Test
    fun aStepInItsContextLightsItsOwnVolumeAlone() = costsOneVolumeAlone(Open.CONTEXT)

    @Test
    fun aStepOfAFeaturePickedLightsItsOwnVolumeAlone() = costsOneVolumeAlone(Open.PART)

    @Test
    fun aStepInAnElementEditedInPlaceDrawsAndLightsItsOwnVolumeAlone() = costsOneVolumeAlone(Open.ELEMENT_OF_ONE)

    @Test
    fun aStepInAnElementOfManyVolumesDrawsAndLightsItsOwnVolumeAlone() = costsOneVolumeAlone(Open.ELEMENT_OF_ALL)

    @Test
    fun aStepOfACutDrawsAndLightsItsToolAndItsVolumeAlone() = costsOneVolumeAlone(Open.CUT)

    @Test
    fun aStepWithAVolumeHiddenDrawsAndLightsItsOwnVolumeAlone() = costsOneVolumeAlone(Open.HIDDEN)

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
        val PHASES = listOf("result taken", "drawing", "faces lit", "marks")

        // The phase counted in results and bodies, never in bytes.
        const val TAKEN = 0

        // The bodies a step may draw anew: the one edited and a tool's.
        const val ANEW_MOST = 2

        // The few bytes a volume a step may cost: far under one object each.
        const val EACH_MOST = 8

        // The body edited, laid anew and lit, and a tool's.
        const val MARKED_MOST = 4L
        val colors = darkColorScheme()
    }
}
