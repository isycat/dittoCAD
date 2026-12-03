package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.exchange.assemblyOf
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import dittocad.viewport.annotate
import dittocad.viewport.inPart
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What the pointer picks of a part placed in an assembly, and a pick found again after an edit, answers where the part
 * is drawn: the same block placed off the origin and turned gives the vertex, the edge and the face the block at its
 * own place gives, carried by its placement, and nothing of it is moved to give them.
 */
class PlacedPicksAnswerWhereDrawnTest {
    private val text = StepExport.writeAssembly(
        "placed",
        listOf(
            StepPart(
                "Opened",
                listOf(StepSolid("opened", Solids.box(Vec3(5.0, 5.0, 5.0), "opened", Frame.WORLD).orThrow())),
                listOf(Frame(Vec3(-50.0, 0.0, 0.0), Vec3.X, Vec3.Y)),
            ),
            StepPart(
                "Block",
                listOf(StepSolid("block", Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow())),
                listOf(leaning(Vec3(30.0, 17.0, 9.0))),
            ),
        ),
        "2026-12-02T00:00:00",
    )

    private val session = run {
        val (read, held) = checkNotNull(assemblyOf(StepSplit.of(text, "placed"), "placed.step")).addingAssembly("Placed")
        Session(read.copy(parts = read.parts.map { it.copy(assembly = held) }), "placed").also { it.view.enterPart(null) }
    }

    private val shown = session.view.shown
    private val block = session.view.drawing.every.single {
        session.view.drawing.ofAnother(it.id) && session.document.part(session.view.drawing.partOf(it.id)).name == "Block"
    }

    // Where the assembly places the block's part, the scene draws its solid.
    private val placement = Joining.placementOf(session.document, session.view.drawing.partOf(block.id))
    private val pickables = Pickables(shown)
    private val camera = session.view.camera
    private val aim = Aim(shown, Picking(shown), camera, WIDE to HIGH, SNAP)

    private fun at(point: Vec3) = assertNotNull(camera.project(point, WIDE, HIGH), "$point is in view").pixel
        .let { Offset(it.x.toFloat(), it.y.toFloat()) }

    @Test
    fun aVertexPickedOfAPlacedPartIsWhereItIsDrawnAndItsOwnPlaceExactly() {
        val vertex = block.body.vertices.first()
        // The solid stands where the file has it; its own motion carries it into its part.
        val own = block.own?.point(vertex.position) ?: vertex.position
        val drawn = placement.point(own)
        val moved = MovedCopies.moved
        val nets = MovedCopies.nets
        val key = pickables.verticesNear(at(drawn), aim, {
            true
        }, REACH, hidden = true).first { it.body == block.id && it.vertex == vertex }
        assertTrue(key.position.distanceTo(drawn) <= NEAR, "picked at ${key.position}, drawn at $drawn")
        assertEquals(own, key.inPart(), "its own place, exactly")
        assertEquals(moved to nets, MovedCopies.moved to MovedCopies.nets, "nothing moved to pick it")
    }

    @Test
    fun anEdgePickedOfAPlacedPartRunsWhereItIsDrawn() {
        val edge = block.body.edges.first()
        val middle = placement.point(edge.midpoint)
        val moved = MovedCopies.moved
        val nets = MovedCopies.nets
        val key = pickables.edgesNear(at(middle), aim, { true }, REACH, hidden = true).first { it.body == block.id && it.edge == edge }
        assertTrue(key.midpoint.distanceTo(middle) <= NEAR, "its middle at ${key.midpoint}, drawn at $middle")
        assertTrue(key.startPosition.distanceTo(placement.point(edge.startVertex.position)) <= NEAR)
        assertTrue(key.inPart(key.midpoint).distanceTo(edge.midpoint) <= NEAR, "back in its part, where the part has it")
        assertEquals(moved to nets, MovedCopies.moved to MovedCopies.nets, "nothing moved to pick it")
    }

    @Test
    fun picksFoundAgainAfterAnEditAnswerWhereTheyAreDrawn() {
        val face = block.body.faces.first { it.surface is Plane }
        val edge = pickables.edges.map { it.key }.first { it.body == block.id }
        val vertex = pickables.vertices.keys.first { it.body == block.id }
        val held = Selection.Mixed(listOf(shown.faces.first { it.body == block.id && it.face == face }), listOf(edge), listOf(vertex))
        val moved = MovedCopies.moved
        val nets = MovedCopies.nets
        val again = foundAgain(held, shown) { pickables }.picks
        assertEquals(moved to nets, MovedCopies.moved to MovedCopies.nets, "nothing moved to find them again")
        val plane = assertNotNull(again.faces.single().plane)
        val own = face.surface as Plane
        assertTrue(plane.frame.origin.distanceTo(placement.point(own.frame.origin)) <= NEAR, "the face's plane where it is drawn")
        assertTrue((plane.frame.z - placement.direction(own.frame.z)).length <= NEAR)
        assertTrue(again.edges.single().midpoint.distanceTo(placement.point(edge.edge.midpoint)) <= NEAR, "the edge where it is drawn")
        assertTrue(again.vertices.single().position.distanceTo(placement.point(vertex.vertex.position)) <= NEAR)
    }

    @Test
    fun measuresBetweenPicksOfAPlacedPartAreItsOwnCarriedWhereItIsDrawn() {
        val keys = pickables.edges.map { it.key }.filter { it.body == block.id && it.edge.curve is Line }
        val (a, b) = keys[0] to keys[1]
        val own = assertNotNull(relationOf(a.edge, b.edge))
        val drawn = assertNotNull(relationOf(shown.asDrawn(a), shown.asDrawn(b)))
        assertEquals(own.angle ?: 0.0, drawn.angle ?: 0.0, NEAR)
        assertEquals(own.distance, drawn.distance, NEAR)
        assertTrue(drawn.from.distanceTo(placement.point(own.from)) <= NEAR, "measured from ${drawn.from}, drawn")
        // Keyed where the block's solid stands, then where the scene draws it.
        val face = FaceKey(block.id, block.body.faces.first { it.surface is Plane })
        val vertex = pickables.vertices.keys.filter { it.body == block.id }
            .maxBy { abs(face.face.surface.signedDistance(it.vertex.position)) }
        val ownSpan = assertIs<Annotation.Span>(between(Pick.OnFace(face), Pick.OnVertex(vertex), Units.shown).single())
        val drawnSpan =
            assertIs<Annotation.Span>(between(shown.asDrawn(Pick.OnFace(face)), shown.asDrawn(Pick.OnVertex(vertex)), Units.shown).single())
        assertTrue(drawnSpan.from.distanceTo(placement.point(ownSpan.from)) <= NEAR, "from the vertex where it is drawn")
        assertTrue(drawnSpan.to.distanceTo(placement.point(ownSpan.to)) <= NEAR, "to the face where it is drawn")
    }

    @Test
    fun sizesShownOfAPlacedPartAreItsOwnCarriedWhereItIsDrawn() {
        val edge = pickables.edges.map { it.key }.first { it.body == block.id && it.edge.curve is Line }
        val faces = { key: dittocad.viewport.EdgeKey -> shown.facesOf(key.body).filter { it.face.name in key.faces } }
        val facing = Vec3(0.3, -0.5, 0.8).normalized()
        val own = assertIs<Annotation.Span>(edgeSizes(listOf(edge), faces, placement.inverse().direction(facing), Units.shown).single())
        val drawn = assertIs<Annotation.Span>(edgeSizes(listOf(shown.asDrawn(edge)), faces, facing, Units.shown).single())
        assertTrue(drawn.from.distanceTo(placement.point(own.from)) <= NEAR && drawn.to.distanceTo(placement.point(own.to)) <= NEAR)
        // Two opposite faces of the block: the distance between their planes, where they are drawn.
        val flat = block.body.faces.filter { it.surface is Plane }
        val (a, b) = flat.first() to
            flat.first { other ->
                ((other.surface as Plane).frame.z cross (flat.first().surface as Plane).frame.z).length < NEAR &&
                    other != flat.first()
            }
        val apart = { relations: List<Relation> ->
            assertIs<Annotation.Span>(relations.single { it.kind == RelationKind.BETWEEN_PLANES }.drawn)
        }
        val ownRelations = relationsOf(FaceKey(block.id, a), FaceKey(block.id, b), null, Units.shown)
        val drawnRelations = relationsOf(shown, listOf(FaceKey(block.id, a), FaceKey(block.id, b)), Units.shown)
        val ownSpan = apart(ownRelations)
        val drawnSpan = apart(drawnRelations)
        assertTrue(drawnSpan.from.distanceTo(placement.point(ownSpan.from)) <= NEAR, "between the planes where they are drawn")
        assertTrue(drawnSpan.to.distanceTo(placement.point(ownSpan.to)) <= NEAR)
        // What typing the distance moves, and where, is the same face at the same place of its solid.
        val (ownMove, drawnMove) = listOf(ownRelations, drawnRelations).map { relations ->
            assertNotNull(relations.single { it.kind == RelationKind.BETWEEN_PLANES }.move)
        }
        assertEquals(ownMove.face, drawnMove.face)
        assertTrue(drawnMove.at.distanceTo(ownMove.at) <= NEAR, "moved at ${drawnMove.at} in its part, as at ${ownMove.at}")
        assertEquals(ownMove.rate, drawnMove.rate, NEAR)
    }

    @Test
    fun aPickedFaceOfAPlacedPartShowsItsOwnSizesWhereItIsDrawn() {
        val face = FaceKey(block.id, block.body.faces.first { it.surface is Plane })
        val drawn = shown.asDrawn(face)
        val up = Vec3(0.2, 0.3, 0.9).normalized()
        val own = assertNotNull(mainSizes(face, { Over.AIR }, placement.inverse().direction(up), Units.shown))
        val there = assertNotNull(mainSizes(drawn, { Over.AIR }, up, Units.shown))
        assertEquals(own.size, there.size)
        own.zip(there).forEach { (a, b) ->
            val (s, t) = assertIs<Annotation.Span>(a) to assertIs<Annotation.Span>(b)
            assertTrue(
                t.from.distanceTo(placement.point(s.from)) <= NEAR && t.to.distanceTo(placement.point(s.to)) <= NEAR,
                "${t.text} drawn",
            )
        }
        // Edge by edge, seen the same way, each size is the face's own carried where it is drawn.
        val facing = Vec3(0.3, -0.5, 0.8).normalized()
        val edges = annotate(drawn, facing).filterIsInstance<Annotation.Span>()
        val ownEdges = annotate(face, placement.inverse().direction(facing)).filterIsInstance<Annotation.Span>()
        assertEquals(ownEdges.size, edges.size)
        edges.forEach { span -> assertTrue(ownEdges.any { span.from.distanceTo(placement.point(it.from)) <= NEAR }, "${span.text} drawn") }
    }

    private companion object {
        const val NEAR = 1e-6
        const val WIDE = 1200
        const val HIGH = 800
        const val SNAP = 10f
        const val REACH = 12f

        /** A place at [at], turned about a leaning axis: no face, edge or axis of a part placed so keeps its own way. */
        fun leaning(at: Vec3): Frame {
            val x = Vec3(0.6, 0.48, 0.64).normalized()
            val y = Vec3(-0.8, 0.6, 0.0).let { (it - x * (it dot x)).normalized() }
            return Frame(at, x, y)
        }
    }
}
