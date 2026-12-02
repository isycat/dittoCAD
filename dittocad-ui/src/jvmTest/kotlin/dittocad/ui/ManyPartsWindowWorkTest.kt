package dittocad.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Each step of a chamfer's drag in one part of many costs the window about the same however many other parts stand
 * about it: the new result taken, the chamfer's faces lit, the elements panel's rows listed, what the assembly rows in view
 * show, what the pointer looks things up in made for the new scene and the pointer over it, and which volumes each
 * feature made. Counted in the bytes the window's thread allocates for each step, never timed.
 */
@Alone
class ManyPartsWindowWorkTest {
    /** Each phase's bytes a step, in the order [steps] counts them. */
    private class Costs(each: List<Long>) {
        val taken = each[0]
        val lit = each[1]
        val listed = each[2]
        val shown = each[3]
        val picked = each[4]
        val made = each[5]
        val marked = each[6]
        val sized = each[7]
    }

    /** [parts] blocks, [IN_ASSEMBLY] to an assembly, in rows of [ROW]. */
    private fun documentOf(parts: Int): Document {
        val blocks = (1..parts).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i", assembly = AssemblyId("A${(i - 1) / IN_ASSEMBLY + 1}"))
        }
        val assemblies = (1..(parts + IN_ASSEMBLY - 1) / IN_ASSEMBLY).map { Assembly(AssemblyId("A$it"), "Assembly $it", null, place = it) }
        val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i % ROW * 30.0, i / ROW * 30.0, 0.0)) }
        return Document(parts = blocks, nextPart = parts + 1, assemblies = assemblies, nextAssembly = assemblies.size + 1, places = places)
    }

    /**
     * What the pointer looks things up in, made for the scene shown, and the pointer over the model: looked at from above,
     * on the edited part, so its ray passes the same bodies among few parts and many.
     */
    private fun pointedAt(session: Session) {
        val scene = session.view.shown
        val picking = session.view.picks.pickingOf(scene)
        val aim = Aim(scene, picking, overhead, WIDE to HIGH, SNAP)
        session.view.picks.pickablesOf(scene).pickAt(Offset(WIDE / 2f, HIGH / 2f), aim, { true }, SNAP, SNAP)
    }

    /** The marks over each face of the scene painted, as the viewport makes them for each new result: the chamfer lit. */
    private fun markedNow(session: Session) {
        val picked = highlightedFaces(session, session.view.selection) + session.contextFaces()
        val highlights = Highlights(picked, emptyList(), session.failedFaces(), whole = false)
        marksOf(session.view.painted, highlights, session.view.reacher(), COLOURS, session.view.seesThrough(), session.view.marksKept)
    }

    /** The chamfer's sizes and handles, as the viewport works them out for each new result, looked at from above. */
    private fun sizedNow(session: Session) {
        val scene = session.view.shown
        val aim = Aim(scene, session.view.picks.pickingOf(scene), overhead, WIDE to HIGH, SNAP)
        val over = overOf(session, aim)
        handlesShown(session)
        val sized = session.sizesKept.found.at(SizeView(aim.camera, aim.size, aim::visible, over, LABEL_PIXELS))
        dragSize(session, sized.driven)
    }

    private fun steps(parts: Int): Costs {
        val document = documentOf(parts)
        val engineRuns = Executors.newSingleThreadExecutor()
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        val session = Session(document, "blocks", null, engines)
        val settle = { while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1) }
        settle()
        session.view.enterPart(document.parts.first().id)
        settle()
        val shown = session.view.shown.bodies.first { session.view.drawing.partOf(it.id) == document.parts.first().id }
        session.view.select(FaceKey(shown.id, shown.body.faces.first()))
        val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
        settle()
        val folds = TreeFolds()
        var step = 0
        // Each phase's bytes: the result taken, the chamfer lit, the rows listed, what the assembly rows show, the
        // picking made and the pointer over it, the bodies by maker.
        val costs = LongArray(PHASES)
        val edit = {
            step++
            val size = "%.2f mm".format(SMALLEST + STEP * (step % SIZES))
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
            }
            val phases = listOf(
                settle,
                { highlightedFaces(session, session.view.selection) },
                { session.listRows(folds.opened, folds.folded, folds.openedIn) },
                { document.assemblies.take(ROWS_IN_VIEW).forEach { session.view.shownBy(Selection.Assembly(it.id)) } },
                { pointedAt(session) },
                { session.view.bodiesByMaker },
                { markedNow(session) },
                { sizedNow(session) },
            )
            phases.forEachIndexed { at, phase ->
                val before = allocated()
                phase()
                costs[at] += allocated() - before
            }
        }
        session.beginGesture()
        repeat(WARM_UP) { edit() }
        costs.fill(0)
        repeat(EDITS) { edit() }
        session.endGesture()
        engines.close()
        return Costs(costs.map { it / EDITS })
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    @Test
    fun aStepOfOnePartsEditCostsTheWindowAboutTheSameAmongManyPartsAsAmongFew() {
        val few = steps(FEW)
        val many = steps(MANY)
        val perPart = { cost: (Costs) -> Long -> (cost(many) - cost(few)) / (MANY - FEW) }
        val (taken, lit, listed) = Triple(perPart { it.taken }, perPart { it.lit }, perPart { it.listed })
        val shown = perPart { it.shown }
        val (picked, made) = perPart { it.picked } to perPart { it.made }
        val marked = perPart { it.marked }
        val sized = perPart { it.sized }
        println(
            "a step's window work: result taken ${few.taken} bytes among $FEW parts, ${many.taken} among $MANY; " +
                "chamfer lit ${few.lit}, ${many.lit}; rows listed ${few.listed}, ${many.listed}; " +
                "what $ROWS_IN_VIEW assembly rows show ${few.shown}, ${many.shown}; " +
                "picking made and the pointer over it ${few.picked}, ${many.picked}; bodies by maker ${few.made}, ${many.made}; " +
                "marks ${few.marked}, ${many.marked}; sizes and handles ${few.sized}, ${many.sized}",
        )
        assertTrue(taken < TAKEN_PER_PART, "each part more costs taking a step's result $taken bytes, over $TAKEN_PER_PART")
        assertTrue(lit < LIT_PER_PART, "each part more costs lighting the chamfer $lit bytes, over $LIT_PER_PART")
        assertTrue(listed < LISTED_PER_PART, "each part more costs listing the rows $listed bytes, over $LISTED_PER_PART")
        assertTrue(shown < SHOWN_PER_PART, "each part more costs what the assembly rows show $shown bytes, over $SHOWN_PER_PART")
        assertTrue(picked < PICKED_PER_PART, "each part more costs the picking and a hover $picked bytes, over $PICKED_PER_PART")
        assertTrue(made < MADE_PER_PART, "each part more costs the bodies by maker $made bytes, over $MADE_PER_PART")
        assertTrue(sized < SIZED_PER_PART, "each part more costs the sizes and handles $sized bytes, over $SIZED_PER_PART")
        assertTrue(marked < MARKED_PER_PART, "each part more costs the marks over the faces $marked bytes, over $MARKED_PER_PART")
    }

    private companion object {
        const val FEW = 20
        const val MANY = 400
        const val IN_ASSEMBLY = 10
        const val ROW = 25
        const val WARM_UP = 20
        const val EDITS = 40
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val SIZES = 10

        // The other parts' volumes are drawn as found for the drawing before: none of them listed or looked up anew. Each
        // was listed in the drawing's lists and its scene's, and each part's result looked up: 67 bytes a part.
        const val TAKEN_PER_PART = 5L

        // Lighting the chamfer reads only its own part's faces; every face of the scene was listed anew: 131 bytes a part.
        const val LIT_PER_PART = 10L

        // The rows are those listed before, only the edited part's listed anew, in one list of a slot a row: 13 bytes a
        // part. Every part's and assembly's row was listed anew: 106 bytes a part.
        const val LISTED_PER_PART = 25L

        // The rows of the assemblies in view each ask what they show: the parts in each assembly found once for the
        // documents a drag makes, never again for each. Each row went through every assembly and every part: 400 bytes a
        // part; then the parts in each assembly were found again for each document: 25 bytes a part.
        const val SHOWN_PER_PART = 5L

        // As many rows in view among few parts as among many: every assembly's among few.
        const val ROWS_IN_VIEW = FEW / IN_ASSEMBLY

        // The picking keeps what it made of the other parts' volumes, drawn as they were, and walks the edited part's.
        // Every body was walked, its boxes and edges looked up and listed anew: 506 bytes a part.
        const val PICKED_PER_PART = 10L

        // Only the edited part's volumes are asked who made them; every part's were put in a map: 74 bytes a part.
        const val MADE_PER_PART = 5L
        const val PHASES = 8

        // The marks of the other parts' faces are those made before while they and what marks them are the same. Every
        // face of every part was marked anew, and each body asked whether it is seen through with its id boxed: 52 bytes
        // a part.
        const val MARKED_PER_PART = 5L
        val COLOURS = darkColorScheme()

        // The chamfer's sizes and handles ask only after the edited part's faces: no more among many parts than few.
        const val SIZED_PER_PART = 5L
        const val LABEL_PIXELS = 60f

        // Looked at from above, onto the edited part: its rays pass the same bodies among few parts and many.
        val overhead = Camera(Vec3(0.0, 0.0, 5.0), LOOKED_FROM, 0.0, FROM_ABOVE)
        const val LOOKED_FROM = 100.0
        const val FROM_ABOVE = 1.5
        const val WIDE = 800
        const val HIGH = 600
        const val SNAP = 8f
    }
}
