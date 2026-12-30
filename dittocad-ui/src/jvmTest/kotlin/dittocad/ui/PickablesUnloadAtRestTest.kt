package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlinx.coroutines.runBlocking
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Idle [Pickables] details (edge lists, vertex maps and pick trees) unload at rest and on tab switch without touching
 * cached geometry, are collectible once unloaded, re-expand on demand with identical pick results, and scale with
 * loaded solids alone rather than document size (10 vs 1,000 parts). Counted, never timed.
 */
class PickablesUnloadAtRestTest {
    private fun boxBody(index: Int): SceneBody {
        val x = (index % ROW) * PITCH
        val y = (index / ROW) * PITCH
        val body = Solids.box(Vec3(SIZE, SIZE, HEIGHT_MM), "box$index", Frame(Vec3(x, y, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val mesh = Tessellator(CHORD).mesh(body).orThrow()
        return SceneBody("B$index", body, mesh, Rgb(200, 210, 230))
    }

    private fun multiPartDocument(count: Int): Document {
        val parts = (1..count).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("${SIZE.toInt() + i} mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = parts.mapIndexed { i, part -> PartPlace(part.id, listOf(i * PITCH * 2, 0.0, 0.0)) }
        return Document(parts = parts, nextPart = count + 1, places = places)
    }

    @Test
    fun unloadingDropsHeldPickDetailsAndReExpandingMatchesPickResultsExactly() {
        val scene = Scene((0 until GRID_BODIES).map(::boxBody))
        val picking = Picking(scene).also { it.warm { true } }
        val pickables = Pickables(scene)
        runBlocking { pickables.warm() }
        assertEquals(GRID_BODIES, pickables.loadedSolids, "every solid loaded after warming")

        val camera = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val aim = Aim(scene, picking, camera, WIDTH to HEIGHT, SNAP)
        val pixels = (0..WIDTH step WIDTH / LOOKS).flatMap { x ->
            (0..HEIGHT step HEIGHT / LOOKS).map { y -> Offset(x.toFloat(), y.toFloat()) }
        }
        val beforePicks = pixels.map { pickables.pickAt(it, aim, { true }, VERTEX, EDGE) }
        val beforeEdges = pixels.map { pickables.edgesNear(it, aim, { true }, EDGE) }
        val beforeVertices = pixels.map { pickables.verticesNear(it, aim, { true }, VERTEX) }
        val beforeBodyEdges = scene.bodies.map { body -> pickables.edgesOf(body.id).map { it.key } }

        // Keep weak references to each solid's edge list before unloading to verify GC collectibility.
        val refs = scene.bodies.map { body -> WeakReference(pickables.edgesOf(body.id)) }
        val unloaded = pickables.unloadIdle(false)
        assertEquals(GRID_BODIES, unloaded, "every solid unloaded")
        assertEquals(0, pickables.loadedSolids, "no solid remains loaded")

        repeat(COLLECTIONS) { ManagementFactory.getMemoryMXBean().gc() }
        val stillHeld = refs.count { it.get() != null }
        assertEquals(0, stillHeld, "$stillHeld unloaded edge lists still pinned after GC")

        // Re-expanding on demand yields identical pick results at every sampled pixel and body.
        assertEquals(beforePicks, pixels.map { pickables.pickAt(it, aim, { true }, VERTEX, EDGE) }, "pickAt identical after re-expansion")
        assertEquals(beforeEdges, pixels.map { pickables.edgesNear(it, aim, { true }, EDGE) }, "edgesNear identical after re-expansion")
        assertEquals(
            beforeVertices,
            pixels.map { pickables.verticesNear(it, aim, { true }, VERTEX) },
            "verticesNear identical after re-expansion",
        )
        assertEquals(
            beforeBodyEdges,
            scene.bodies.map { body -> pickables.edgesOf(body.id).map { it.key } },
            "edgesOf identical after re-expansion",
        )
    }

    @Test
    fun openingPickingAndUnloadingOnePartScalesIdenticallyForTenAndOneThousandParts() {
        fun measure(parts: Int): Pair<Int, Long> {
            val scene = Scene((0 until parts).map(::boxBody))
            val picking = Picking(scene)
            val pickables = Pickables(scene)
            runBlocking { pickables.warm(openOnly = true, inPart = false) }
            assertEquals(0, pickables.loadedSolids, "warmOpen in assembly view loads no solid details among $parts parts")

            // Look straight down onto box 0 and pick one of its top corners so its vertex tree is exercised too.
            val aim = Aim(scene, picking, overhead, WIDTH to HEIGHT, SNAP)
            val corner = checkNotNull(overhead.project(Vec3(0.0, 0.0, HEIGHT_MM), WIDTH, HEIGHT)).pixel
            val pixel = Offset(corner.x.toFloat(), corner.y.toFloat())
            val hit = pickables.pickAt(pixel, aim, { true }, VERTEX, EDGE)
            assertTrue(hit is Pick.OnVertex, "box 0 vertex picked among $parts parts: $hit")
            val loadedAfterPick = pickables.loadedSolids
            assertEquals(1, loadedAfterPick, "only the picked solid expanded among $parts parts")

            val visitedBefore = pickables.unloadVisited
            val unloaded = pickables.unloadIdle(false)
            val visited = pickables.unloadVisited - visitedBefore
            assertEquals(1, unloaded, "the one loaded solid unloaded among $parts parts")
            assertEquals(0, pickables.loadedSolids, "none left loaded among $parts parts")

            // A second unload with nothing loaded visits zero entries.
            val repeatVisited = pickables.unloadVisited
            assertEquals(0, pickables.unloadIdle(false))
            assertEquals(repeatVisited, pickables.unloadVisited, "idle unload visits nothing when already empty")

            // Re-picking box 0 yields the exact same pick.
            assertEquals(hit, pickables.pickAt(pixel, aim, { true }, VERTEX, EDGE), "re-pick matches among $parts parts")
            return loadedAfterPick to visited
        }

        val few = measure(FEW_PARTS)
        val many = measure(MANY_PARTS)
        assertEquals(few, many, "loaded solids and unload work must be identical for $FEW_PARTS and $MANY_PARTS parts")
    }

    @Test
    fun sessionAtRestAndTabSwitchUnloadIdlePickDetailsWhileKeepingWrapper() {
        val session = Session(multiPartDocument(SESSION_PARTS), "assembly")
        session.view.enterPart(session.document.parts.first().id)
        val inPartScene = session.view.shown
        val inPartPickables = session.view.picks.pickablesOf(inPartScene)
        runBlocking { inPartPickables.warm() }
        assertEquals(SESSION_PARTS, inPartPickables.loadedSolids, "all parts warmed")

        // Coming to rest while editing a part keeps the open part's solid and unloads the rest.
        session.comeToRest()
        assertEquals(1, inPartPickables.loadedSolids, "only the open part stays loaded at rest in part view")

        // Coming to rest in whole-assembly view unloads all idle solids.
        session.view.enterPart(null)
        val wholeScene = session.view.shown
        val wholePickables = session.view.picks.pickablesOf(wholeScene)
        runBlocking { wholePickables.warm() }
        assertTrue(wholePickables.loadedSolids > 1, "multiple solids warmed in assembly view")
        session.comeToRest()
        assertEquals(0, wholePickables.loadedSolids, "assembly view unloads all idle solids at rest")

        // Switching away to another tab unloads idle solids while keeping the LastPicks wrapper intact.
        val workspace = Workspace(session)
        val madeBefore = session.view.picks.made
        runBlocking { wholePickables.warm() }
        assertTrue(wholePickables.loadedSolids > 0, "solids reloaded before tab switch")
        workspace.show(Tab.Start)
        assertEquals(0, wholePickables.loadedSolids, "switching to Start tab unloads idle solids")
        assertEquals(madeBefore, session.view.picks.made, "LastPicks wrapper preserved across tab switch")
        val offAim = Aim(wholeScene, Picking(wholeScene), overhead, WIDTH to HEIGHT, SNAP)
        assertNull(
            wholePickables.pickAt(Offset(-100f, -100f), offAim, { true }, VERTEX, EDGE),
            "off-model pick stays null after unload",
        )
    }

    private companion object {
        const val ROW = 32
        const val PITCH = 30.0
        const val SIZE = 20.0
        const val HEIGHT_MM = 10.0
        const val CHORD = 0.5
        const val GRID_BODIES = 9
        const val FEW_PARTS = 10
        const val MANY_PARTS = 1_000
        const val SESSION_PARTS = 6
        const val WIDTH = 800
        const val HEIGHT = 600
        const val LOOKS = 8
        const val SNAP = 8f
        const val VERTEX = 8f
        const val EDGE = 5f
        const val COLLECTIONS = 3
        val overhead = Camera(Vec3(10.0, 10.0, 5.0), 80.0, 0.0, 1.5)
    }
}
