package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.transformed
import dittocad.model.document.PartId
import dittocad.model.document.PatternWay
import dittocad.model.evaluation.addingAssembly
import dittocad.model.exchange.assemblyOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.SceneBody
import dittocad.viewport.VertexKey
import dittocad.viewport.placementOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A part placed in an assembly is drawn as its solid's own volume read through its placement: what a pick of it gives,
 * the way along an edge, a face's plane, a point, a box, a centroid, a round's centre and rim, is where it is drawn, as a
 * copy moved there gave it, never where the solid stands in its own part. Each part here is placed off the origin and
 * turned about a leaning axis, so a reader that skips the placement answers wrong.
 */
class PlacedPicksReadThroughTest {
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
            StepPart(
                "Round",
                listOf(StepSolid("round", Solids.cylinder(3.0, 6.0, "round", Frame.WORLD).orThrow())),
                listOf(leaning(Vec3(-20.0, 40.0, -12.0))),
            ),
        ),
        "2026-12-01T00:00:00",
    )

    private val session = run {
        val (read, held) = checkNotNull(assemblyOf(StepSplit.of(text, "placed"), "placed.step")).addingAssembly("Placed")
        Session(read.copy(parts = read.parts.map { it.copy(assembly = held) }), "placed").also { it.view.enterPart(null) }
    }

    /** The drawn body of the part named [name], its placement, and the copy of its volume moved there, as drawn before. */
    private fun drawn(name: String): Triple<SceneBody, Transform, Body> {
        val drawing = session.view.drawing
        val body = drawing.every.single { drawing.ofAnother(it.id) && session.document.part(drawing.partOf(it.id)).name == name }
        val placement = assertNotNull(session.view.shown.placementOf(body.id), "$name is drawn placed")
        return Triple(body, placement, body.body.transformed(placement))
    }

    private fun partNamed(name: String): PartId = session.document.parts.single { it.name == name }.id

    // The copy's face or edge standing where [placement] carries the volume's own.
    private fun Body.faceAt(own: Face): Face = faces.single { it.name == own.name }

    private fun Body.edgeAt(own: Edge, placement: Transform): Edge = edges.minBy { it.midpoint.distanceTo(placement.point(own.midpoint)) }

    private fun Body.namesBeside(edge: Edge) = faces.filter { edge in it.edges }.map { it.name }.toSet()

    private fun parallel(a: Vec3, b: Vec3) = abs(abs(a.normalized() dot b.normalized()) - 1.0) <= NEAR

    private fun opened(): FaceKey {
        val body = session.view.drawing.every.single { session.document.part(session.view.drawing.partOf(it.id)).name == "Opened" }
        return FaceKey(body.id, body.body.faces.first())
    }

    @Test
    fun aPatternAlongAnEdgeOfAPlacedPartRunsAlongTheEdgeWhereItIsDrawn() {
        val (block, placement, copy) = drawn("Block")
        // An edge whose own way and drawn way differ: read without the placement, the row runs the wrong way.
        val edge = block.body.edges.first { edge ->
            (edge.curve as? Line)?.let { !parallel(it.direction, placement.direction(it.direction)) } == true
        }
        session.view.select(Selection.Mixed(listOf(opened()), listOf(EdgeKey(block.id, edge, block.body.namesBeside(edge))), emptyList()))
        session.patternParts()
        val row = assertNotNull(session.document.patterns.single().way as? PatternWay.Row)
        val along = Vec3(row.direction[0], row.direction[1], row.direction[2])
        assertTrue(parallel(along, (copy.edgeAt(edge, placement).curve as Line).direction), "the row runs $along, along the edge as drawn")
    }

    @Test
    fun aMirrorInAFaceOfAPlacedPartReflectsInTheFaceWhereItIsDrawn() {
        val (block, placement, copy) = drawn("Block")
        val face = block.body.faces.first { it.surface is Plane }
        session.view.select(Selection.Faces(listOf(opened(), FaceKey(block.id, face))))
        session.mirrorParts()
        val mirror = assertNotNull(session.document.patterns.single().way as? PatternWay.Mirror)
        val normal = Vec3(mirror.normal[0], mirror.normal[1], mirror.normal[2])
        val plane = copy.faceAt(face).surface as Plane
        assertTrue(parallel(normal, plane.frame.z), "the mirror's normal $normal is the face's as drawn")
        assertEquals(startingSize(normal dot plane.frame.origin), mirror.at, "the mirror stands where the face is drawn")
    }

    @Test
    fun theBoxOfWhatIsPickedOfAPlacedPartIsWhereItIsDrawn() {
        val (block, placement, copy) = drawn("Block")
        val face = block.body.faces.first()
        val edge = block.body.edges.first()
        val vertex = block.body.vertices.first()
        val expected = listOf(
            copy.faceAt(face).edges.map { it.bounds }.reduce { a, b -> a.union(b) },
            copy.edgeAt(edge, placement).bounds,
        ).reduce { a, b -> a.union(b) }.let { box -> placement.point(vertex.position).let { box.including(it) } }
        val picked = Selection.Mixed(
            listOf(FaceKey(block.id, face)),
            listOf(EdgeKey(block.id, edge, emptySet())),
            listOf(VertexKey(block.id, vertex, emptySet())),
        )
        val box = assertNotNull(pickedBounds(session, picked))
        assertTrue(box.min.distanceTo(expected.min) <= NEAR && box.max.distanceTo(expected.max) <= NEAR, "picked box $box, drawn $expected")
    }

    @Test
    fun constructionFromPicksOfAPlacedPartReadsThemWhereTheyAreDrawn() {
        val (block, placement, copy) = drawn("Block")
        val vertex = block.body.vertices.first()
        val edge = block.body.edges.first { it.curve is Line }
        val face = block.body.faces.first { it.surface is Plane }
        session.view.select(
            Selection.Mixed(
                listOf(FaceKey(block.id, face)),
                listOf(EdgeKey(block.id, edge, emptySet())),
                listOf(VertexKey(block.id, vertex, emptySet())),
            ),
        )
        val inputs = session.constructionInputs()
        assertTrue(inputs.points.single().distanceTo(placement.point(vertex.position)) <= NEAR, "the point where it is drawn")
        val drawnEdge = copy.edgeAt(edge, placement)
        assertTrue(inputs.lines.single().origin.distanceTo(drawnEdge.startVertex.position) <= NEAR, "the line from the edge as drawn")
        assertTrue(parallel(inputs.lines.single().direction, (drawnEdge.curve as Line).direction))
        val plane = copy.faceAt(face).surface as Plane
        assertTrue(
            inputs.planes.single().origin.distanceTo(plane.frame.origin) <= NEAR && parallel(inputs.planes.single().z, plane.frame.z),
        )
        // A face's centroid by area, where the face is drawn.
        val centroid = assertNotNull(centroidOf(listOf(FaceKey(block.id, face)), session.view.shown::placementOf))
        val expected = assertNotNull(centroidOf(listOf(FaceKey("copy", copy.faceAt(face)))))
        assertTrue(centroid.distanceTo(expected) <= NEAR, "centroid $centroid, drawn $expected")
    }

    @Test
    fun aRoundOfAPlacedPartOffersItsCentreAndRimWhereTheyAreDrawn() {
        val (round, placement, copy) = drawn("Round")
        val wall = round.body.faces.single { it.surface is Cylinder }
        val rims = round.body.edges.filter { it.curve is Circle }.map { EdgeKey(round.id, it, round.body.namesBeside(it)) }
        val copyWall = copy.faceAt(wall)
        val pressed = copyWall.edges.first { it.curve is Circle }.midpoint
        val places = session.roundPlaces(FaceKey(round.id, wall), pressed, rims)
        val centres = copy.edges.mapNotNull { (it.curve as? Circle)?.frame?.origin }
        val offered = places.filter { it.on == Snapped.CENTRE }.map { it.point }
        assertEquals(2, offered.size)
        assertTrue(offered.all { at -> centres.any { it.distanceTo(at) <= NEAR } }, "centres $offered, drawn $centres")
        val onRim = places.first { it.on == Snapped.EDGE }.point
        assertTrue(onRim.distanceTo(pressed) <= NEAR, "the rim's point nearest the press, $onRim, is where it is pressed, $pressed")
        assertTrue(partNamed("Round") == session.view.drawing.partOf(round.id))
    }

    private companion object {
        const val NEAR = 1e-6

        /** A place at [at], turned about a leaning axis: no face, edge or axis of a part placed so keeps its own way. */
        fun leaning(at: Vec3): Frame {
            val x = Vec3(0.6, 0.48, 0.64).normalized()
            val y = Vec3(-0.8, 0.6, 0.0).let { (it - x * (it dot x)).normalized() }
            return Frame(at, x, y)
        }
    }
}
