package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.CollisionAnswer
import dittocad.model.evaluation.Interference
import dittocad.model.evaluation.Joining
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Most a pair of parts whose boxes meet but whose meshes come nowhere near may allocate for each triangle of the two
 * meshes, once each is placed, as each pair a search asks looks first: about twice the 2 bytes measured on 2026-11-24.
 * Each point looked at along a triangle's edges was made as a vector, and each test of it inside the other mesh boxed
 * every coordinate of every triangle it passed: 3,354 bytes a triangle.
 */
private const val TRIANGLE_BYTES = 5L

/**
 * A collision search keeps an answer for as long as its two parts stand unchanged, and the RC buggy's grew the live heap
 * from 0.7 to 7.8 GB as it went: what it keeps holds nothing its searches found, and looking at a pair's meshes makes
 * next to no garbage.
 */
@Alone
class CollisionGarbageTest {
    // A block and a rod run half into it, standing where each was drawn, and a rod beside it, apart, whose box meets
    // the block's box only at a corner.
    private fun document(rodAt: Vec3): Document {
        val (two, rod) = Document().updatingPart(PartId("P1")) {
            it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        }.addingPart("Rod")
        val made = two.updatingPart(rod) { it.adding("rod", ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "10 mm")).first }
        return Joining.placing(made, mapOf(PartId("P1") to Transform.IDENTITY, rod to Transform.translation(rodAt)))
    }

    /**
     * A collision's overlap, and a thread engaged, are kept on surfaces and curves of their own: none of the parts' own,
     * which every search of the two parts searched and keeps what it found on, the same solid by its volume all the same.
     */
    @Test
    fun aCollisionKeepsNoSurfaceOrCurveItsSearchSearched() {
        val opened = Session(document(Vec3(5.0, 5.0, 0.0)), "collision kept")
        val search = Colliding.Search(opened.document, { opened.resultOf(it).evaluation }, assertNotNull(opened.placing), before = null)
        while (!search.done) search.step()
        val collision = search.found().collisions.single()
        val parts = opened.document.parts.flatMap { opened.resultOf(it.id).evaluation.bodies.values }
        val searched = parts.flatMap { body -> body.faces.map { it.surface } }.toSet()
        val traced = parts.flatMap { body -> body.edges.map { it.curve } }.toSet()
        collision.overlap.forEach { piece ->
            val surfaces = piece.faces.map { it.surface } + piece.edges.mapNotNull { it.curve as? IntersectionCurve }
                .flatMap { listOf(it.first, it.second) }
            assertTrue(surfaces.none { surface -> searched.any { it === surface } }, "the overlap is on no surface of the parts'")
            assertTrue(piece.edges.none { edge -> traced.any { it === edge.curve } }, "and on no curve of theirs")
        }
        assertEquals(collision.volume, collision.overlap.sumOf { MassProperties.of(it).volume }, collision.volume * 1e-12, "the same solid")
        val drawn = search.found().overlapOf(collision)
        assertTrue(drawn.map { it.body }.zip(collision.overlap).all { (shown, kept) -> shown === kept }, "drawn as kept")
        assertTrue(
            drawn.all { shown ->
                shown.mesh.faces.all { mesh -> shown.body.faces.any { it === mesh.face } }
            },
            "meshed on its own faces",
        )
    }

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    /** Looking whether the meshes of two parts apart come near, each placed once, makes next to no garbage. */
    @Test
    fun meshesApartAreToldApartWithNextToNoGarbage() {
        val opened = Session(document(Vec3(13.5, 13.5, 0.0)), "meshes apart")
        val bodies = opened.document.parts.associate { it.id to opened.resultOf(it.id).evaluation.bodies.values.toList() }
        val meshes = HashMap<Body, BodyMesh>()
        val meshOf = { _: PartId, body: Body -> meshes.getOrPut(body) { Tessellator(chordTolerance = 0.001).mesh(body).orThrow() } }
        val candidates = Interference.candidates(
            opened.document,
            bodies::getValue,
            assertNotNull(opened.placing).joined.placements,
            meshOf,
            meshTolerance = 0.001,
        )
        val pair = candidates.pairs.single()
        repeat(WARM) { assertEquals(CollisionAnswer.Compared(null), candidates.asked(pair)) }
        val triangles = meshes.values.sumOf { mesh -> mesh.faces.sumOf { it.triangles.size / 3 } }
        val before = allocated()
        repeat(ASKED) { candidates.asked(pair) }
        val each = (allocated() - before) / ASKED / triangles
        println("looking at two meshes apart allocates $each bytes a triangle, $triangles triangles")
        assertEquals(ASKED + WARM, candidates.apart, "told apart by their meshes each time, never intersected")
        assertTrue(each <= TRIANGLE_BYTES, "looking at two meshes apart allocates $each bytes a triangle, over $TRIANGLE_BYTES")
    }

    private companion object {
        const val WARM = 200
        const val ASKED = 50
    }
}
