package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.addingAssembly
import dittocad.model.exchange.assemblyOf
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A STEP assembly opened looked at whole, then picked whole, as the action bar asks every action whether it acts on it:
 * counted, never timed. The part opened is drawn where it stands, its meshes moved there once from as made; the RC
 * buggy's, standing turned off the origin, was moved whole by the near nothing its place undone and done again comes
 * to, in the frame its result came in, the action bar's question the first to ask for the drawing (2026-11-19). A whole
 * assembly picked and the bar asked again moves nothing and makes no drawing anew.
 */
class WholeAssemblyPickCostTest {
    private val turned = PI / 7

    // Three products, each used twice, the first standing turned off the origin, as a large file's first part often does.
    private val text = StepExport.writeAssembly(
        "buggy",
        (0 until PRODUCTS).map { i ->
            val box = Solids.box(Vec3(10.0 + i, 4.0, 2.0), "box$i", Frame.WORLD).orThrow()
            val along = Vec3(cos(turned * (i + 1)), sin(turned * (i + 1)), TILT).normalized()
            StepPart(
                "Product $i",
                listOf(StepSolid("box$i", box)),
                listOf(
                    Frame(Vec3(3.3 + i, 20.7 * i + 1.1, 0.9), along, Vec3.Z.cross(along).normalized()),
                    Frame(Vec3(100.0, 20.0 * i, 0.0), Vec3.Y, -Vec3.X),
                ),
            )
        },
        "2026-11-19T00:00:00",
    )

    @Test
    fun theAssemblyPickedWholeMovesNoVolumeOfThePartOpenedAndTheBarMakesNothingAnew() {
        // Every part held by one assembly, as the buggy's are by its products.
        val (read, held) = checkNotNull(assemblyOf(StepSplit.of(text, "buggy"), "buggy.step")).addingAssembly("Buggy")
        val document = read.copy(parts = read.parts.map { it.copy(assembly = held) })
        val workspace = Workspace(Session(document, "buggy"))
        val session = checkNotNull(workspace.front)
        session.view.enterPart(null)
        val opened = session.view.drawing
        val own = opened.every.filter { !opened.ofAnother(it.id) }
        assertTrue(own.isNotEmpty(), "the part opened is drawn")
        // Looked at whole, the part opened stands where the assembly places it, in the world's frame, as every part does:
        // its meshes are its own made ones, moved there whole, never moved again by the near nothing its place undone and
        // done again comes to.
        val made = session.scene.bodies.associateBy { it.id }
        own.forEach { drawn ->
            val source = made.getValue(drawn.id).mesh
            // A mesh moved again is moved from the one it was moved from, so its chain is never longer than one move.
            val root = generateSequence(source) { it.motion?.source }.last()
            val chain = generateSequence(drawn.mesh) { it.motion?.source }.toList()
            assertTrue(chain.last() === root && chain.size <= 2, "${drawn.id} of the part opened moved once from as made")
        }
        val moved = session.view.meshesMoved
        session.view.select(Selection.Assembly(held))
        repeat(ASKS) { workspace.offers.now(workspace) }
        assertTrue(actionBarShows(workspace, session), "the assembly picked whole has actions")
        assertEquals(0, session.view.meshesMoved - moved, "meshes moved for the pick and the bar's asks")
        assertTrue(session.view.drawing === opened, "the drawing is the one the file opened with")
    }

    private companion object {
        const val PRODUCTS = 3
        const val ASKS = 3
        const val TILT = 0.37
    }
}
