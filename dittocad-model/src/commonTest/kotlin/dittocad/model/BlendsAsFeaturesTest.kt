package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.FrozenLoop
import dittocad.model.document.FrozenSegment
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.locatingFace
import dittocad.model.document.locationHolderOf
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.HeldBlends
import dittocad.model.evaluation.SizedRow
import dittocad.model.evaluation.SizedRows
import dittocad.model.evaluation.SizedRowsWork
import dittocad.model.evaluation.heldBlendsOf
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.withBlendsAsFeatures
import dittocad.model.evaluation.withHeldBlendsOff
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fillets and chamfers of a solid read from a file are Fillet and Chamfer rows as the file is read, as one made here
 * is: each chain of linked fillets a Fillet after the solid, rounding the edges it rounded, each chamfer a Chamfer. The
 * solid is stored as the file gives it and each row holds the blend the file has, so the part is the file's solid with
 * nothing made anew. Editing a row's size makes it anew at that size; deleting a row deletes the blend, the solid sharp.
 */
class BlendsAsFeaturesTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val sides = (0..3).map { FaceReference("F1.side$it") }
    private val topEdges = sides.map { EdgeReference(it, top) }
    private val upright = sides.indices.map { EdgeReference(sides[it], sides[(it + 1) % sides.size]) }
    private val sharpVolume = 40.0 * 30.0 * 20.0

    /**
     * [part] with a fillet of [size] of the edges round the top's loop on what [part] made: picked over its rounds,
     * edges of theirs among them, it is built on them and laid over them, one after the other.
     */
    private fun laidOver(part: Part, size: String): Part {
        val body = bodyOf(part)
        val names = { edge: Edge -> body.faces.filter { edge in it.edges }.map { it.name.value }.sorted() }
        val start = body.edges.first { names(it) == listOf("F1.side0", "F1.top") }
        val face = body.faces.first { FaceName("F1.top") in it.origins && start in it.edges }
        val chain = listOf(start) + (EdgeChains.chainOf(body.faces, start, face) - start)
        val edges = chain.map { edge -> names(edge).let { EdgeReference(FaceReference(it[0]), FaceReference(it[1])) } }
        return part.adding("round", BlendFeature(edges, size)).first
    }

    /** [part]'s one volume, as made. */
    private fun bodyOf(part: Part, evaluator: Evaluator = Evaluator()): Body {
        val evaluation = evaluator.evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return evaluation.solids.values.single()
    }

    /** The part a STEP file of [body] opens as, as a file from another system would: its blends rows as it is read. */
    private fun opened(body: Body): Part {
        val step = StepExport.write("block", listOf(StepSolid("block", body)), "")
        return StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
    }

    private fun readBack(made: Part): Part = opened(bodyOf(made))

    private fun Part.rows(): List<FeatureId> = features.filter { it.definition is BlendFeature }.map { it.id }

    private fun Part.sizes(): List<String> = rows().map { (feature(it).definition as BlendFeature).size }

    /** This part with [rows] deleted as the user deletes them: their blends off the file's solid, then the rows gone. */
    private fun Part.deleting(rows: Set<FeatureId>): Part {
        val (off, problem) = withHeldBlendsOff(rows)
        assertNull(problem, "${problem?.said}")
        return off.removing(rows)
    }

    private fun assertSameVolume(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) <= 1e-6 * expected, "volume $actual, not $expected")

    @Test
    fun aFileFilletIsAFilletRowAsTheFileIsRead() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val read = readBack(rounded)

        assertEquals(listOf("block", "Fillet"), read.features.map { it.name })
        val fillet = read.feature(read.rows().single()).definition as BlendFeature
        assertEquals("3 mm", fillet.size)
        assertEquals(4, fillet.edges.size)
        assertTrue(read.features.first().definition is ImportedFeature)
        assertSameVolume(bodyOf(rounded).properties.volume, bodyOf(read).properties.volume)
    }

    @Test
    fun aHeldRowMakesNothingNew() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val read = readBack(rounded)
        val solidAlone = bodyOf(read.removing(read.rows().toSet()))
        val made = bodyOf(read)
        // The solid is stored as the file gives it, its rounds on it, and the row holding them leaves every face as it was.
        assertEquals(solidAlone.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
        assertEquals(solidAlone.faces.size, made.faces.size)
        assertTrue(made.faces.any { it.surface is Cylinder })
    }

    @Test
    fun aFilletIsFoundWithoutIntegratingAVolume() {
        val read = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val body = bodyOf(read)
        val step = StepExport.write("block", listOf(StepSolid("block", body)), "")
        val plain = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
        val solid = plain.removing(plain.rows().toSet())
        val evaluator = Evaluator()
        bodyOf(solid, evaluator)
        val before = facesMeasured
        val found = solid.withBlendsAsFeatures(solid.features.single().id, evaluator)
        assertEquals(1, found?.rows?.size)
        assertEquals(before, facesMeasured, "no face's volume integral worked out")
    }

    @Test
    fun editingAHeldFilletsSizeMakesItAnew() {
        val start = Part().adding("block", block).first
        val read = readBack(start.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val row = read.rows().single()
        val edited = read.updating(row) { it.copy(definition = (it.definition as BlendFeature).copy(size = "2 mm")) }
        val expected = bodyOf(start.adding("round", BlendFeature(topEdges, "2 mm")).first).properties.volume
        assertSameVolume(expected, bodyOf(edited).properties.volume)
    }

    /** A fillet of radius 0 is none: the file's edges it held rounded are sharp, and nothing is a problem. */
    @Test
    fun aHeldBlendOfSize0LeavesItsEdgesSharp() {
        val start = Part().adding("block", block).first
        BlendShape.entries.forEach { shape ->
            val read = readBack(start.adding("round", BlendFeature(topEdges, "3 mm", shape)).first)
            val row = read.rows().single()
            val edited = read.updating(row) { it.copy(definition = (it.definition as BlendFeature).copy(size = "0 mm")) }
            assertSameVolume(bodyOf(start).properties.volume, bodyOf(edited).properties.volume)
        }
    }

    /** A 20 mm long rib [half] each side of x 0, standing 15 mm to where one full round of [half] spans its top. */
    private fun roundTopped(half: Double): Body {
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(-half, 0.0),
                listOf(
                    Segment.LineTo(Vec2(half, 0.0)),
                    Segment.LineTo(Vec2(half, 15.0)),
                    Segment.ArcTo(Vec2(-half, 15.0), Vec2(0.0, 15.0), true),
                    Segment.LineTo(Vec2(-half, 0.0)),
                ),
            ),
        )
        return Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 20.0, "rib").orThrow()
    }

    /** A file's full round given another radius moves the rib's walls with it: the rib is twice the radius thick. */
    @Test
    fun aHeldFullRoundsSizeSetsTheWallsThickness() {
        val read = opened(roundTopped(5.0))
        val row = read.rows().single()
        for (size in listOf(7.0, 3.0)) {
            val edited = read.updating(row) { it.copy(definition = (it.definition as BlendFeature).copy(size = "$size mm")) }
            assertSameVolume(roundTopped(size).properties.volume, bodyOf(edited).properties.volume)
        }
    }

    /**
     * A wall of a file's full round dragged lands exactly where it was dragged, both ways: the round follows the walls,
     * its radius half the rib's new thickness. Only a radius set in the row moves the walls.
     */
    @Test
    fun aWallOfAHeldFullRoundLandsWhereItWasDragged() {
        val read = opened(roundTopped(5.0))
        val evaluator = Evaluator()
        val base = evaluator.evaluate(read)
        val body = base.solids.values.single()
        val wall = body.faces.single { face ->
            face.surface is Plane && (face.normalAt(face.edges.first().midpoint) dot Vec3.X) > 1.0 - 1e-9
        }
        for (by in listOf(0.5, -0.5)) {
            val reference = FaceReference(wall.name.value)
            val location = FaceLocation(reference, listOf("$by mm", "0 mm", "0 mm"))
            val scope = read.locationHolderOf(reference)?.element ?: read.levelFor(FaceMoveFeature(reference, "0 mm"), null, base)
            val after = evaluator.evaluate(read.locatingFace(location, scope))
            assertTrue(after.problems.isEmpty(), "${after.problems}")
            val now = after.solids.values.single()
            val moved = now.faceNamed(wall.name)?.surface as Plane
            assertEquals(5.0 + by, moved.signedDistance(Vec3.ZERO).let(::abs), 1e-6, "the wall where it was dragged")
            assertSameVolume(roundTopped(5.0 + by / 2).properties.volume, now.properties.volume)
        }
    }

    @Test
    fun aHeldFilletSizedAgainAndAgainIsTakenOffOnce() {
        val read = readBack(Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val row = read.rows().single()
        val evaluator = Evaluator()
        bodyOf(read, evaluator)
        val before = RoundWork.removals
        // As a search for the size that fits tries one size after another, or a drag of the fillet's size goes on.
        for (size in listOf("2 mm", "2.5 mm", "1.5 mm")) {
            bodyOf(read.updating(row) { it.copy(definition = (it.definition as BlendFeature).copy(size = size)) }, evaluator)
        }
        assertEquals(1L, RoundWork.removals - before, "the file's fillet taken off once, for every size asked")
    }

    @Test
    fun deletingAHeldFilletLeavesTheSolidSharp() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val read = readBack(rounded)
        val deleted = read.deleting(read.rows().toSet())
        assertEquals(listOf("block"), deleted.features.map { it.name })
        // The file as stored is written again without the fillet: the solid itself is sharp.
        assertNotEquals(
            (read.features.single { it.definition is ImportedFeature }.definition as ImportedFeature).step,
            (deleted.features.single().definition as ImportedFeature).step,
        )
        val sharp = bodyOf(deleted)
        assertTrue(sharp.faces.none { it.surface is Cylinder })
        assertSameVolume(sharpVolume, sharp.properties.volume)
    }

    @Test
    fun deletingAHeldFilletsFaceFromTheSolidLeavesItSharp() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges.take(1), "3 mm")).first
        val read = readBack(rounded)
        val round = bodyOf(read).faces.single { it.surface is Cylinder }
        val solid = read.features.single { it.definition is ImportedFeature }
        // As Delete on the picked face takes it off the file's solid: the row that held it holds and makes nothing.
        val deleted = read.adding("deleted", FaceDeleteFeature(listOf(FaceReference(round.name.value))), element = solid.element).first
        val sharp = bodyOf(deleted)
        assertTrue(sharp.faces.none { it.surface is Cylinder })
        assertSameVolume(sharpVolume, sharp.properties.volume)
    }

    /** [cylinder] round the length of [face] as a file may write it: a rational B-spline, its seam away from the face. */
    private fun splineOf(cylinder: Cylinder, face: Face): BSplineSurface {
        val z = cylinder.frame.z
        val x = (cylinder.frame.origin - face.bounds.center).let { it - z * (it dot z) }.normalized()
        val y = z cross x
        val along = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map { (it - cylinder.frame.origin) dot z }
        val heights = listOf(along.min() - 1.0, along.max() + 1.0)
        val square =
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        return BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            square.map { (a, b) -> heights.map { h -> cylinder.frame.origin + z * h + (x * a + y * b) * cylinder.radius } },
            square.indices.map { i -> heights.map { if (i % 2 == 0) 1.0 else sqrt(0.5) } },
        )
    }

    @Test
    fun aFileFilletWrittenAsASplineIsAFilletRow() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges.take(1), "3 mm")).first
        val body = bodyOf(rounded)
        val round = body.faces.single { it.surface is Cylinder }
        val written = Body(
            body.faces.map {
                if (it ===
                    round
                ) {
                    Face(splineOf(round.surface as Cylinder, round), round.forward, round.loops, round.name)
                } else {
                    it
                }
            },
        )
        val read = opened(written)
        assertEquals(listOf("3 mm"), read.sizes())
        assertSameVolume(sharpVolume, bodyOf(read.deleting(read.rows().toSet())).properties.volume)
    }

    /**
     * [body] with its one round in two pieces along its length, as a file may write a round whose surface's seam runs
     * along it: each piece beside only one of the faces the round blends.
     */
    private fun splitLengthwise(body: Body): Body {
        val round = body.faces.single { it.surface is Cylinder }
        val ends = round.edges.filter { it.curve !is Line }
        val middles = ends.associateWith { (it.start + it.end) / 2 }
        val vertices = ends.associateWith { Vertex(it.curve.point(middles.getValue(it))) }
        val halves = ends.associateWith { edge ->
            val middle = middles.getValue(edge)
            val vertex = vertices.getValue(edge)
            Edge(edge.curve, edge.start, middle, edge.startVertex, vertex) to Edge(edge.curve, middle, edge.end, vertex, edge.endVertex)
        }
        val replaced = { loop: Loop ->
            Loop(
                loop.coedges.flatMap { use ->
                    halves[use.edge]?.let { (first, second) ->
                        if (use.forward) {
                            listOf(
                                Coedge(first, true),
                                Coedge(second, true),
                            )
                        } else {
                            listOf(Coedge(second, false), Coedge(first, false))
                        }
                    } ?: listOf(use)
                },
            )
        }
        val (from, to) = ends.map(vertices::getValue)
        val seam =
            Edge(Line(from.position, (to.position - from.position).normalized()), 0.0, from.position.distanceTo(to.position), from, to)
        val uses = replaced(round.loops.single()).coedges
        val start = uses.indexOfFirst { it.endVertex === from }
        val turned = uses.drop(start + 1) + uses.take(start + 1)
        val split = turned.indexOfFirst { it.endVertex === to }
        val pieces = listOf(
            Loop(turned.take(split + 1) + Coedge(seam, false)),
            Loop(turned.drop(split + 1) + Coedge(seam, true)),
        ).mapIndexed { index, loop -> Face(round.surface, round.forward, listOf(loop), FaceName("${round.name.value}.$index")) }
        return Body(
            body.faces.flatMap { face ->
                if (face === round) pieces else listOf(Face(face.surface, face.forward, face.loops.map(replaced), face.name, face.origins))
            },
        )
    }

    @Test
    fun aFileFilletInTwoPiecesAlongItsLengthIsHeldWhole() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges.take(1), "3 mm")).first
        val split = splitLengthwise(bodyOf(rounded))
        val pieces = split.faces.filter { it.surface is Cylinder }.mapTo(HashSet()) { it.name }
        assertEquals(2, pieces.size)
        // Each piece beside only one of the two faces the round blends, the wall and the top.
        val (wall, top) = listOf("F1.side0", "F1.top").map { name -> split.faces.single { it.name.value == name } }
        assertTrue(pieces.all { piece -> listOf(wall, top).count { side -> split.facesBeside(side).any { it.name == piece } } == 1 })
        val edge = EdgeReference(FaceReference(wall.name.value), FaceReference(top.name.value))
        val held = heldBlendsOf(BlendFeature(listOf(edge), "3 mm"), split, Tolerance.DEFAULT)
        assertEquals(listOf(pieces), held.map { it.faces })
    }

    @Test
    fun aFilletLaidOverAnotherIsARowAfterIt() {
        val corners = Part().adding("block", block).first.adding("corners", BlendFeature(upright, "5 mm")).first
        val rounded = laidOver(corners, "2 mm")
        val read = readBack(rounded)
        // Each upright round runs on into no other, so is a row of its own; the one laid over them all comes after.
        assertEquals(upright.map { "5 mm" } + "2 mm", read.sizes())
        assertSameVolume(bodyOf(rounded).properties.volume, bodyOf(read).properties.volume)
        // Deleting the one laid over leaves the corners as the file had them.
        val over = read.rows().last()
        assertSameVolume(bodyOf(corners).properties.volume, bodyOf(read.deleting(setOf(over))).properties.volume)
    }

    @Test
    fun aFilletUnderOneLaidOverItIsResizedUnderIt() {
        val start = Part().adding("block", block).first
        val read = readBack(laidOver(start.adding("corners", BlendFeature(upright, "5 mm")).first, "2 mm"))
        val resized = read.rows().dropLast(1).fold(read) { part, corner ->
            part.updating(corner) { it.copy(definition = (it.definition as BlendFeature).copy(size = "4 mm")) }
        }
        // The round laid over the corners comes off, they are made anew at 4 mm, and it goes back over the loop they leave.
        val expected = bodyOf(laidOver(start.adding("corners", BlendFeature(upright, "4 mm")).first, "2 mm")).properties.volume
        assertSameVolume(expected, bodyOf(resized).properties.volume)
    }

    /**
     * Only reading a foreign file makes its chains Fillets of their own. A saved document opens as it was saved: a Fillet
     * that holds several of a file's chains keeps them all, read from the document's own format or from a STEP file that
     * carries the document.
     */
    @Test
    fun aSavedDocumentKeepsAFilletThatHoldsSeveralChains() {
        val read = readBack(Part().adding("block", block).first.adding("corners", BlendFeature(upright, "5 mm")).first)
        val rows = read.rows()
        val edges = rows.flatMap { (read.feature(it).definition as BlendFeature).edges }
        val saved = read.removing(rows.drop(1).toSet())
            .updating(rows.first()) { it.copy(definition = (it.definition as BlendFeature).copy(edges = edges)) }
        assertEquals(1, saved.rows().size)
        val document = Document.of(saved)
        val text = DocumentFormat.encode(document)
        assertEquals(text, DocumentFormat.encode(DocumentFormat.decode(text)), "from the document's own format")
        val step = StepDocuments.write(document, "block", Evaluator(), "2026-12-23T00:00:00Z", embed = true)
        val opened = StepDocuments.read(step, "block.stepx")
        assertTrue(opened.embedded)
        assertEquals(text, DocumentFormat.encode(opened.document), "from a STEP file that carries the document")
    }

    /** A radius set in the row of one of a file's rounds changes that round, and none of the others the file made its size. */
    @Test
    fun aFilletThatRunsOnIntoNoOtherIsResizedAlone() {
        val start = Part().adding("block", block).first
        val read = readBack(start.adding("corners", BlendFeature(upright, "5 mm")).first)
        assertEquals(upright.map { "5 mm" }, read.sizes())
        val one = read.rows().first()
        val edge = (read.feature(one).definition as BlendFeature).edges.single()
        val sides = setOf(edge.first.value, edge.second.value).map { it.substringAfter('/') }.toSet()
        val own = upright.single { setOf(it.first.value, it.second.value) == sides }
        val resized = read.updating(one) { it.copy(definition = (it.definition as BlendFeature).copy(size = "4 mm")) }
        val expected = start.adding("one", BlendFeature(listOf(own), "4 mm")).first
            .adding("rest", BlendFeature(upright - own, "5 mm")).first
        assertSameVolume(bodyOf(expected).properties.volume, bodyOf(resized).properties.volume)
    }

    /**
     * A tooth gap, as a gear's: two walls, and between them the root, a narrow strip of a circle about the gear's axis,
     * rounded into each wall with rounds of [ROUNDING], tangent to it. As a file may write it, one wall stands a few
     * degrees ([KINK]) off its round, so that round is no fillet of its own.
     */
    private val toothGap: ExtrudeFeature = run {
        val centre = sqrt((ROOT + ROUNDING) * (ROOT + ROUNDING) - (GAP - ROUNDING) * (GAP - ROUNDING))
        val foot = { side: Double -> listOf(side * (GAP - ROUNDING) * ROOT / (ROOT + ROUNDING), centre * ROOT / (ROOT + ROUNDING)) }
        val kinked = listOf(GAP - ROUNDING + ROUNDING * cos(KINK), centre + ROUNDING * sin(KINK))
        val path = FrozenLoop.Path(
            listOf(-GAP, TOP),
            listOf(
                FrozenSegment.Line(listOf(-WIDE, TOP)),
                FrozenSegment.Line(listOf(-WIDE, BOTTOM)),
                FrozenSegment.Line(listOf(WIDE, BOTTOM)),
                FrozenSegment.Line(listOf(WIDE, TOP)),
                FrozenSegment.Line(listOf(kinked[0], TOP)),
                FrozenSegment.Line(kinked),
                FrozenSegment.Arc(foot(1.0), listOf(GAP - ROUNDING, centre), counterclockwise = false),
                FrozenSegment.Arc(foot(-1.0), listOf(0.0, 0.0), counterclockwise = true),
                FrozenSegment.Arc(listOf(-GAP, centre), listOf(ROUNDING - GAP, centre), counterclockwise = false),
                FrozenSegment.Line(listOf(-GAP, TOP)),
            ),
        )
        val plane = ProfileDefinition.Frozen(
            origin = listOf(0.0, 0.0, 0.0),
            x = listOf(1.0, 0.0, 0.0),
            normal = listOf(0.0, 0.0, 1.0),
            regions = listOf(listOf(path)),
        )
        ExtrudeFeature(plane, "10 mm")
    }

    @Test
    fun aRootBetweenTwoRoundsIsAFaceTheyRoundNotAFillet() {
        val gap = Part().adding("gap", toothGap).first
        val rounded = bodyOf(gap).faces.filter { it.surface is Cylinder }.map { (it.surface as Cylinder).radius }
        assertEquals(3, rounded.size, "two roundings and the root: $rounded")
        val read = opened(bodyOf(gap))
        assertEquals(listOf("0.625 mm"), read.sizes(), "the root is no fillet: ${read.sizes()}")
        // Deleting the round leaves its wall sharp into the root: what the round filled in is gone.
        val deleted = read.deleting(setOf(read.rows().first()))
        assertTrue(bodyOf(deleted).properties.volume < bodyOf(read).properties.volume, "the wall sharp into the root")
    }

    @Test
    fun aWideEvenChamferKeepsItsSweptCornersWhenResized() = editedRim(BlendShape.CHAMFER, BlendCorner.EVEN)

    @Test
    fun aWideToolChamferKeepsItsConeTipsWhenResized() = editedRim(BlendShape.CHAMFER, BlendCorner.TOOL_ACCURATE)

    @Test
    fun aWideEvenFilletKeepsItsSweptCornersWhenResized() = editedRim(BlendShape.FILLET, BlendCorner.EVEN)

    @Test
    fun aWideToolFilletKeepsItsRollingCornersWhenResized() = editedRim(BlendShape.FILLET, BlendCorner.TOOL_ACCURATE)

    private fun editedRim(shape: BlendShape, corner: BlendCorner) {
        val prism = Solids.box(Vec3(40.0, 30.0, 20.0), "box").orThrow()
        val tall = prism.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        val column = Blends.fillet(prism, tall, 2.0, "upright").orThrow()
        val rim = column.facesCalled(FaceName("box.top")).single().edges
        fun made(size: Double, mode: BlendCorner = corner) = when (shape) {
            BlendShape.CHAMFER -> Blends.chamfer(column, rim, size, "rim", corner = mode).orThrow()
            BlendShape.FILLET -> Blends.fillet(column, rim, size, "rim", corner = mode).orThrow()
        }
        val original = made(3.0)
        val read = opened(original)
        val row = read.rows().single { id ->
            val feature = read.feature(id).definition as BlendFeature
            feature.shape == shape && feature.size == "3 mm"
        }
        val blend = read.feature(row).definition as BlendFeature
        assertEquals(corner, blend.corner)
        val evaluator = Evaluator()
        assertSameVolume(original.properties.volume, bodyOf(read, evaluator).properties.volume)
        val other = BlendCorner.entries.single { it != corner }
        val switched = read.updating(row) { it.copy(definition = blend.copy(corner = other)) }
        assertSameVolume(made(3.0, other).properties.volume, bodyOf(switched, evaluator).properties.volume)
        assertSameVolume(original.properties.volume, bodyOf(read, evaluator).properties.volume)
        val edited = read.updating(row) { it.copy(definition = (it.definition as BlendFeature).copy(size = "4 mm")) }
        val resized = bodyOf(edited)
        val expected = made(4.0)
        assertSameVolume(expected.properties.volume, resized.properties.volume)
        if (shape == BlendShape.CHAMFER) {
            assertEquals(if (corner == BlendCorner.EVEN) 4 else 0, resized.faces.count { it.surface is BSplineSurface })
            assertEquals(if (corner == BlendCorner.TOOL_ACCURATE) 4 else 0, resized.faces.count { it.surface is Cone })
        }
        val restored = bodyOf(read.deleting(setOf(row)))
        assertSameVolume(column.properties.volume, restored.properties.volume)
        assertEquals(4, restored.faces.count { it.surface is Cylinder })
    }

    @Test
    fun aFileChamferIsAChamferRow() {
        val chamfered = Part().adding("block", block).first.adding("cut", BlendFeature(topEdges, "2 mm", BlendShape.CHAMFER)).first
        val read = readBack(chamfered)
        val row = read.feature(read.rows().single())
        val chamfer = row.definition as BlendFeature
        assertEquals("Chamfer", row.name)
        assertEquals(BlendShape.CHAMFER, chamfer.shape)
        assertEquals("2 mm", chamfer.size)
        assertEquals(4, chamfer.edges.size)
        assertSameVolume(bodyOf(chamfered).properties.volume, bodyOf(read).properties.volume)
        assertSameVolume(sharpVolume, bodyOf(read.deleting(read.rows().toSet())).properties.volume)
    }

    @Test
    fun aFileChamferKeepsBothDistancesRoundACorner() {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "b").orThrow()
        val corner = Blends.edgesBetween(box, FaceName("b.side0"), FaceName("b.side1"))
        val rounded = Blends.fillet(box, corner, 4.0, "round").orThrow()
        val cap = FaceName("b.top")
        val edges = Blends.edgesBetween(rounded, cap, FaceName("b.side0"))
        fun cut(back: Double, down: Double) =
            Blends.chamfer(rounded, edges, back, "cut", chain = true, second = down, along = setOf(cap)).orThrow()
        val source = cut(1.0, 2.0)
        val read = opened(source)
        val row = read.features.single { (it.definition as? BlendFeature)?.shape == BlendShape.CHAMFER }
        val chamfer = row.definition as BlendFeature
        assertEquals("1 mm", chamfer.size)
        assertEquals("2 mm", chamfer.second)
        assertEquals(3, chamfer.edges.size)
        assertTrue(chamfer.edges.all { it.first == chamfer.along })
        assertSameVolume(source.properties.volume, bodyOf(read).properties.volume)
        val edited = read.updating(row.id) { it.copy(definition = chamfer.copy(size = "2 mm", second = "1 mm")) }
        val turned = cut(2.0, 1.0).properties.volume
        assertTrue(abs(turned - source.properties.volume) > Tolerance.DEFAULT.linear * source.properties.area)
        assertSameVolume(turned, bodyOf(edited).properties.volume)
        assertSameVolume(rounded.properties.volume, bodyOf(read.deleting(setOf(row.id))).properties.volume)
    }

    @Test
    fun reversingBothSidesAndDistancesKeepsTheFileCut() {
        val edge = topEdges.first()
        val bevel = BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER, second = "1 mm", along = top)
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "F1").orThrow()
        val cap = FaceName(top.value)
        val edges = Blends.edgesBetween(box, FaceName(edge.first.value), cap)
        val solid = Blends.chamfer(box, edges, 2.0, "cut", second = 1.0, along = setOf(cap)).orThrow()
        val reversed = bevel.copy(
            edges = listOf(EdgeReference(edge.second, edge.first)),
            size = "1 mm",
            second = "2 mm",
            along = edge.first,
        )
        val found = listOf(10, 1000).map { count ->
            val others = (1..count).map { at ->
                val far = EdgeReference(FaceReference("wall$at"), FaceReference("floor$at"))
                SizedRow(reversed.copy(edges = listOf(far)), 1.0)
            }
            val rows = SizedRows(others + SizedRow(reversed, 1.0))
            val before = SizedRowsWork.found
            val held = HeldBlends(reversed, Tolerance.DEFAULT, rows)
            assertEquals(1, held.of(solid).size)
            assertTrue(held.offWhereResized(solid, 1.0, 2.0).orThrow() === solid)
            SizedRowsWork.found - before
        }
        assertTrue(found.first() > 0)
        assertEquals(found.first(), found.last())
    }

    /**
     * Rounds of the top's edges ending on chamfers of the upright ones: neither has a face of the other for a side, so
     * they are the same solid made in either order, and each row deletes its own.
     */
    @Test
    fun aFilletEndingOnAChamferAndTheChamferAreRowsOfTheirOwn() {
        val block = Part().adding("block", block).first
        val chamfers = BlendFeature(upright, "4 mm", BlendShape.CHAMFER)
        val rounds = BlendFeature(topEdges, "1 mm")
        val made = block.adding("corners", chamfers).first.adding("round", rounds).first
        val read = readBack(made)
        assertEquals("block", read.features.first().name)
        // Each round ends on a chamfer at both ends, so runs on into no other: four rows, and the chamfers one.
        val fillets = read.features.filter { (it.definition as? BlendFeature)?.shape == BlendShape.FILLET }.map { it.id }
        assertEquals(topEdges.size, fillets.size)
        assertEquals(listOf("Chamfer"), read.features.drop(1).map { it.name }.filter { it.startsWith("Chamfer") })
        assertSameVolume(bodyOf(made).properties.volume, bodyOf(read).properties.volume)
        val byName = { name: String -> read.features.single { it.name == name }.id }
        assertSameVolume(
            bodyOf(block.adding("corners", chamfers).first).properties.volume,
            bodyOf(read.deleting(fillets.toSet())).properties.volume,
        )
        assertSameVolume(
            bodyOf(block.adding("round", rounds).first).properties.volume,
            bodyOf(read.deleting(setOf(byName("Chamfer")))).properties.volume,
        )
    }

    private fun cornersOf(face: Face): List<Vec3> =
        face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it.position }

    /**
     * The ball corner [face] of [sphere] as a file may fit it: a rational B-spline over the face's own three arcs, its
     * middle [bulge] off the ball, its arcs on it.
     */
    private fun fittedOf(sphere: Sphere, face: Face, bulge: Double): BSplineSurface {
        val c = sphere.frame.origin
        val (a, b, pole) = cornersOf(face).map { (it - c).normalized() }
        val across = listOf(a, a + b, b)
        val up = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
        val net = across.map { h ->
            up.map { (out, rise) -> c + (h * out + pole * rise) * sphere.radius }
        }.mapIndexed { i, row -> row.mapIndexed { j, p -> if (i == 1 && j == 1) p + (p - c).normalized() * bulge else p } }
        val weights = listOf(1.0, sqrt(0.5), 1.0).let { w -> w.map { wi -> w.map { wj -> wi * wj } } }
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        return BSplineSurface(2, 2, knots, knots, net, weights)
    }

    /**
     * A file fits a patch to each ball where three fillets meet, off the ball inside its arcs by more than the file's
     * fit: the corners are the fillet's own, one Fillet holds them, and deleting it leaves the solid sharp.
     */
    @Test
    fun aFilesBallCornersFittedOffTheBallAreTheFilletsOwn() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges + upright, "3 mm")).first
        val body = bodyOf(rounded)
        assertEquals(4, body.faces.count { it.surface is Sphere }, "ball corners")
        val fitted = Body(
            body.faces.map { face ->
                val sphere = face.surface as? Sphere ?: return@map face
                val patch = fittedOf(sphere, face, FITTED_BULGE)
                val middle = cornersOf(face).reduce { p, q -> p + q } / 3.0
                val off = patch.signedDistance(sphere.frame.origin + (middle - sphere.frame.origin).normalized() * sphere.radius)
                assertTrue(abs(off) in 5e-5..0.005, "the patch's middle lies $off off the ball")
                val outward = patch.normal(patch.parameters(middle)) dot (middle - sphere.frame.origin)
                Face(patch, face.forward == (outward > 0.0), face.loops, face.name)
            },
        )
        val read = opened(fitted)
        assertEquals(listOf("3 mm"), read.sizes())
        assertSameVolume(sharpVolume, bodyOf(read.deleting(read.rows().toSet())).properties.volume)
    }

    /**
     * Opening a file reads its fillets at the resolution its solid is read at, which a file's looseness makes coarser
     * than the model's; making what was opened asks each row's fillets at that same resolution, so nothing read as the
     * file opened is read again. The RC buggy's rows read hundreds of faces again, a tenth of making it (2026-12-03).
     */
    @Test
    fun makingAnOpenedFileReadsNoFilletAgain() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        // Its rounds written a little wider than their edges lie, as a file from another system may write them.
        val fitted = Body(
            bodyOf(rounded).faces.map { face ->
                val cylinder = face.surface as? Cylinder ?: return@map face
                Face(cylinder.copy(radius = cylinder.radius + LOOSER), face.forward, face.loops, face.name)
            },
        )
        val step = StepExport.write("block", listOf(StepSolid("block", fitted)), "")
        val opened = StepDocuments.read(step, "block.step")
        val part = opened.document.parts.single()
        assertTrue(Tolerance.DEFAULT.over(fitted) != Tolerance.DEFAULT, "the file is looser than the model's resolution")
        val evaluator = Evaluator()
        opened.solids?.lendFiles(evaluator, opened.document)
        val before = RoundWork.roundsIn
        assertEquals(listOf("3 mm"), part.sizes())
        bodyOf(part, evaluator)
        assertEquals(0L, RoundWork.roundsIn - before, "faces read again as fillets")
    }

    @Test
    fun aSolidWithoutFilletsHasNoRows() {
        val read = readBack(Part().adding("block", block).first)
        assertEquals(listOf("block"), read.features.map { it.name })
    }

    private companion object {
        const val ROOT = 7.1875
        const val ROUNDING = 0.625
        const val GAP = 0.66
        const val WIDE = 4.0
        const val TOP = 12.0
        const val BOTTOM = -3.0
        const val KINK = 0.15

        // How much wider a file's rounds are written than their edges lie: looser than the model's resolution.
        const val LOOSER = 2e-6

        // How far the middle control point of a fitted ball corner is moved off the ball: its middle then lies about half a
        // micrometre off, past the file's own fit and within what files fit ball corners to.
        const val FITTED_BULGE = 0.002
    }
}
