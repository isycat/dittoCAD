package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.transformed
import dittocad.model.evaluation.addingAssembly
import dittocad.model.exchange.assemblyOf
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Ray
import dittocad.viewport.SceneBody
import dittocad.viewport.pickExact
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Parts placed in an assembly, looked at whole, are drawn as their solid's one volume and mesh read through where they
 * are placed: no volume, face, edge or mesh is made for a place (AGENTS.md, no duplicated geometry). Counted, never
 * timed: a placed part whose volume or mesh is not its part's own is a copy, and there are none. What is picked, met,
 * snapped to and shown of a placed part stands where a copy moved there stood.
 */
class PlacedPartsNoCopiesTest {
    // One product placed several times, each turned and moved its own way, and another placed once, opened.
    private val text = StepExport.writeAssembly(
        "placed",
        listOf(
            StepPart(
                "Opened",
                listOf(StepSolid("opened", Solids.box(Vec3(5.0, 5.0, 5.0), "opened", Frame.WORLD).orThrow())),
                listOf(Frame(Vec3(-50.0, 0.0, 0.0), Vec3.X, Vec3.Y)),
            ),
            StepPart(
                "Placed",
                listOf(StepSolid("block", Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow())),
                (0 until PLACES).map { i ->
                    val along = Vec3(cos(TURN * (i + 1)), sin(TURN * (i + 1)), 0.0)
                    Frame(Vec3(30.0 * i, 7.0 * i + 1.0, 3.0 * i), along, Vec3.Z.cross(along).normalized())
                },
            ),
        ),
        "2026-12-01T00:00:00",
    )

    private val session = run {
        val (read, held) = checkNotNull(assemblyOf(StepSplit.of(text, "placed"), "placed.step")).addingAssembly("Placed")
        Session(read.copy(parts = read.parts.map { it.copy(assembly = held) }), "placed")
    }

    // Each part's bodies drawn among the others while the document is looked at whole, with the part's own made ones.
    private fun placed(): List<Pair<SceneBody, SceneBody>> {
        session.view.enterPart(null)
        val drawing = session.view.drawing
        return drawing.every.filter { drawing.ofAnother(it.id) }.map { drawn ->
            val made = session.resultOf(drawing.partOf(drawn.id)).scene.bodies.single()
            drawn to made
        }
    }

    @Test
    fun aPartPlacedSeveralTimesIsDrawnAsItsOneVolumeAndMeshNoneCopied() {
        val placed = placed()
        assertTrue(placed.size >= PLACES, "every place of the product is drawn among the others")
        // A copy is a drawn volume or mesh other than the one its part made.
        val copies = placed.count { (drawn, made) -> drawn.body !== made.body || drawn.mesh !== made.mesh }
        assertEquals(0, copies, "volumes and meshes copied for a place")
    }

    @Test
    fun whatIsPickedMetAndSnappedToOfAPlacedPartStandsWhereACopyMovedThereStood() {
        val placed = placed()
        val shown = session.view.shown
        val picking = Picking(shown)
        val drawing = session.view.drawing
        for ((drawn, made) in placed) {
            val placement = assertNotNull(session.joined().placements[drawing.partOf(drawn.id)])
            // The copy each place was drawn as before, made here only to say where things stand.
            val copy = made.body.transformed(placement)
            val top = copy.faces.maxBy { face -> face.edges.sumOf { it.midpoint.z } }
            val middle = top.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
                .let { points -> points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble() }
            val normal = top.normalAt(middle)
            val ray = Ray(middle + normal * ABOVE, -normal)
            val (key, distance) = assertNotNull(picking.hitAt(ray), "the ray onto ${drawn.id}'s top meets it")
            assertEquals(drawn.id, key.body)
            assertEquals(top.name, key.face.name)
            assertTrue(key.face in drawn.body.faces, "the face picked is the drawn volume's")
            assertEquals(ABOVE, distance, NEAR)
            assertEquals(key, pickExact(shown, ray), "the exact pick meets the same face")
            // A corner of the copy is where the snap at its pixel lands.
            val corner = copy.vertices.first().position
            val camera = Camera(corner, LOOK, 0.3, 0.4)
            val aim = Aim(shown, picking, camera, SIZE to SIZE, SNAP)
            val pixel = checkNotNull(camera.project(corner, SIZE, SIZE)).pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
            val spots = aim.snaps.placesNear(aim, pixel, SNAP).filter { it.first == drawn.id && it.third == Snapped.VERTEX }
            assertTrue(spots.any { it.second.distanceTo(corner) <= NEAR }, "a corner of ${drawn.id} is snapped to where it is drawn")
        }
    }

    private companion object {
        const val PLACES = 4
        const val TURN = PI / 5
        const val ABOVE = 50.0
        const val NEAR = 1e-6
        const val LOOK = 60.0
        const val SIZE = 400
        const val SNAP = 10f
    }
}
