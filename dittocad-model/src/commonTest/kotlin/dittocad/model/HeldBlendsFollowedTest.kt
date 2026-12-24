package dittocad.model

import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.interiorPoints
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.FixedPlane
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FileSolid
import dittocad.model.evaluation.HeldBlends
import dittocad.model.evaluation.SizedRow
import dittocad.model.evaluation.SizedRows
import dittocad.model.evaluation.SizedRowsWork
import dittocad.model.evaluation.heldBlendsOf
import dittocad.model.evaluation.pressingOrPulling
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet or chamfer a file states stays its row's after an edit beside it. The blends of a file's solid are read once,
 * as the file is opened; a row finds its own among them and follows them onto the edited volume by the names its faces
 * answer to. Nothing is measured again, so a hole cut into a face beside a blend, which gives that face a new name, does
 * not lose the blend.
 */
class HeldBlendsFollowedTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val sides = (0..3).map { FaceReference("F1.side$it") }
    private val topEdges = sides.map { EdgeReference(it, top) }

    private fun evaluated(part: Part, evaluator: Evaluator = Evaluator()): Evaluation =
        evaluator.evaluate(part).also { assertTrue(it.problems.isEmpty(), "${it.problems.map { problem -> problem.said }}") }

    /** The part a STEP file of [blended]'s volume opens as, its blends rows. */
    private fun opened(blended: Part): Part {
        val body = evaluated(blended).solids.values.single()
        val step = StepExport.write("block", listOf(StepSolid("block", body)), "")
        return StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
    }

    /** [part] with a round hole of [depth] cut into the face of [body] called [into], at a point inside it, along its inward normal. */
    private fun holed(part: Part, body: Body, into: FaceName, depth: Double): Part {
        val face = body.faces.single { it.name == into }
        val at = face.interiorPoints().first()
        return holedAt(part, at, face.normalAt(at) * -1.0, HOLE_RADIUS, depth)
    }

    /** [part] with a round hole of [radius] and [depth] cut from [at] along [inward]. */
    private fun holedAt(part: Part, at: Vec3, inward: Vec3, radius: Double, depth: Double): Part {
        val across = (if (abs(inward.x) < ACROSS) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)).let { it - inward * it.dot(inward) }
        val x = across * (1.0 / across.length)
        val plane = FixedPlane(listOf(at.x, at.y, at.z), listOf(x.x, x.y, x.z), listOf(inward.x, inward.y, inward.z))
        val (withCentre, centre) = SketchDefinition(fixed = plane).addingPoint(0.0, 0.0)
        val sketch = withCentre.addingCurve { SketchCurve.Circle(it, centre, radius) }.first
        val (sketched, id) = part.adding("hole sketch", SketchFeature(sketch))
        return sketched.adding("hole", ExtrudeFeature(ProfileDefinition.Sketched(id), "$depth mm", operation = Operation.Cut())).first
    }

    /** A can with the rim of its top blended by [shape], as a STEP file of it opens: the blend a row. */
    private fun canOpened(shape: BlendShape): Part {
        val can = Part().adding("can", ExtrudeFeature(ProfileDefinition.Circle("15 mm"), "20 mm")).first
        val body = evaluated(can).solids.values.single()
        val wall = body.faces.single { it.surface is Cylinder }.name
        val rim = EdgeReference(FaceReference(wall.value), FaceReference(topOf(body).value))
        return opened(can.adding("blend", BlendFeature(listOf(rim), "3 mm", shape)).first)
    }

    /** The faces [part]'s one blend row holds, and the volume, with a hole cut into each face beside the blend in turn. */
    private fun assertHeldBesideHoles(part: Part) {
        val before = evaluated(part)
        val body = before.solids.values.single()
        val row = part.features.single { it.definition is BlendFeature }.id
        val held = before.heldBlends.filterValues { it == row }.keys
        assertTrue(held.isNotEmpty(), "the row holds the file's blend")
        val beside = held.flatMap { name -> body.facesBeside(body.faces.single { it.name == name }) }.map { it.name }.toSet() - held
        assertEquals(2, beside.size)
        beside.forEach { into ->
            val after = evaluated(holed(part, body, into, HOLE_DEPTH))
            val made = after.solids.values.single()
            assertTrue(made.properties.volume < body.properties.volume, "the hole is cut into $into")
            val still = after.heldBlends.filterValues { it == row }.keys.flatMap { name -> made.faces.single { it.name == name }.origins }
            assertTrue(held.all { it in still }, "the row holds the file's blend still with a hole in $into")
        }
    }

    /** The flat face of [body] that lies highest: the block's top as the file names it. */
    private fun topOf(body: Body): FaceName = body.faces.filter { it.surface !is Cylinder }.maxBy { it.bounds.center.z }.name

    private fun assertHoleAlone(before: Body, after: Body, depth: Double) {
        val hole = PI * HOLE_RADIUS * HOLE_RADIUS * depth
        val taken = before.properties.volume - after.properties.volume
        assertTrue(abs(taken - hole) <= 1e-6 * hole, "the hole alone is taken, $hole: $taken")
    }

    @Test
    fun aHoleCutIntoAFaceBesideAHeldFilletLeavesItHeld() {
        val read = opened(Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val before = evaluated(read)
        val body = before.solids.values.single()
        val row = read.features.single { it.definition is BlendFeature }.id
        val rounds = before.heldBlends.filterValues { it == row }.keys
        assertEquals(4, rounds.size)

        val after = evaluated(holed(read, body, topOf(body), HOLE_DEPTH))

        assertHoleAlone(body, after.solids.values.single(), HOLE_DEPTH)
        assertEquals(rounds, after.heldBlends.filterValues { it == row }.keys, "the row holds the file's rounds still")
    }

    @Test
    fun twoHeldFilletsResizedUntilTheFaceBetweenThemIsUsedUpMeetEachOther() {
        val narrow = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "7 mm"), "20 mm")).first
        val ends = listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[1], sides[2]))
        val rounded = narrow.adding("ends", BlendFeature(ends, "3 mm")).first
        val each = opened(rounded.adding("rim", BlendFeature(emptyList(), "1 mm", faces = listOf(top))).first)
        // The file's two rounds run on into no other, so each is read as a row of its own; here one row holds both, as
        // a person's Fillet on both edges does.
        val (first, second) = each.features.filter { (it.definition as? BlendFeature)?.size == "3 mm" }
        val both = (first.definition as BlendFeature).edges + (second.definition as BlendFeature).edges
        val read = each.copy(
            features = each.features.filter { it.id != second.id }.map {
                if (it.id == first.id) it.copy(definition = (it.definition as BlendFeature).copy(edges = both)) else it
            },
        )
        val row = read.features.single { (it.definition as? BlendFeature)?.size == "3 mm" }
        val before = evaluated(read).solids.values.single()

        val resized = row.copy(definition = (row.definition as BlendFeature).copy(size = "4 mm"))
        val after = evaluated(read.copy(features = read.features.map { if (it.id == row.id) resized else it }))

        val body = after.solids.values.single()
        val held = after.heldBlends.filterValues { it == row.id }.keys
        assertEquals(2, held.size, "the row holds both its fillets still")
        held.forEach { name -> assertEquals(4.0, (body.faces.single { it.name == name }.surface as Cylinder).radius, 1e-9) }
        assertTrue(body.properties.volume < before.properties.volume, "larger fillets take more off the block")
    }

    /** The same two rounds, each an element of its own, both made larger: each is held by its own, at the size it asks. */
    @Test
    fun twoElementsResizedUntilTheirFilletsMeetEachHoldTheirOwn() {
        val narrow = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "7 mm"), "20 mm")).first
        val ends = listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[1], sides[2]))
        val rounded = narrow.adding("ends", BlendFeature(ends, "3 mm")).first
        val read = opened(rounded.adding("rim", BlendFeature(emptyList(), "1 mm", faces = listOf(top))).first)
        val rows = read.features.filter { (it.definition as? BlendFeature)?.size == "3 mm" }.map { it.id }
        assertEquals(2, rows.size)
        val sizedTo = { size: String, which: List<FeatureId> ->
            read.copy(
                features = read.features.map { row ->
                    if (row.id in which) row.copy(definition = (row.definition as BlendFeature).copy(size = size)) else row
                },
            )
        }
        listOf("3.4 mm" to 3.4, "4 mm" to 4.0, "4.5 mm" to 4.5).forEach { (size, radius) ->
            val after = evaluated(sizedTo(size, rows))
            val body = after.solids.values.single()
            rows.forEach { row ->
                val held = after.heldBlends.filterValues { it == row }.keys.single()
                assertEquals(radius, (body.faces.single { it.name == held }.surface as Cylinder).radius, 1e-9, "$row at $size")
            }
        }
        // One made larger alone leaves the other as the file has it, held still.
        val alone = evaluated(sizedTo("4 mm", rows.take(1)))
        val kept = alone.heldBlends.filterValues { it == rows.last() }.keys.single()
        assertEquals(3.0, (alone.solids.values.single().faces.single { it.name == kept }.surface as Cylinder).radius, 1e-9)
        val unapplied = sizedTo("4 mm", rows).let { part ->
            part.copy(features = part.features.map { if (it.id == rows.last()) it.copy(suppressed = true) else it })
        }
        val radii = evaluated(unapplied).solids.values.single().faces.mapNotNull { (it.surface as? Cylinder)?.radius }
        assertTrue(radii.any { abs(it - 3.0) <= 1e-9 }, "a fillet not applied stays as the file has it: $radii")
    }

    /** A pocket through a fillet leaves two between the same two faces: each is an element of its own, and one resized is that one. */
    @Test
    fun ofTwoFilletsBetweenTheSameFacesEachIsResizedAlone() {
        val whole = Part().adding("block", block).first.adding("round", BlendFeature(topEdges.take(1), "3 mm")).first
        val solid = evaluated(whole).solids.values.single()
        val round = solid.faces.single { it.surface is Cylinder }.bounds.center
        val at = Vec3(round.x, round.y, solid.bounds.max.z)
        val read = opened(holedAt(whole, at, Vec3(0.0, 0.0, -1.0), 5.0, 8.0))
        val rows = read.features.filter { it.definition is BlendFeature }
        assertEquals(2, rows.size, "${rows.map { it.definition }}")
        val before = evaluated(read)
        val places = rows.associate { row -> row.id to placeOf(before, row.id) }

        rows.forEach { row ->
            val sized = row.copy(definition = (row.definition as BlendFeature).copy(size = "2 mm"))
            val after = evaluated(read.copy(features = read.features.map { if (it.id == row.id) sized else it }))
            rows.forEach { other ->
                val radius = if (other.id == row.id) 2.0 else 3.0
                val (face, place) = heldIn(after, other.id) to placeOf(after, other.id)
                assertEquals(radius, (face.surface as Cylinder).radius, 1e-9)
                assertTrue(place.distanceTo(places.getValue(other.id)) < 3.0, "each stays where it was")
            }
        }
    }

    private fun heldIn(evaluation: Evaluation, row: FeatureId): Face {
        val name = evaluation.heldBlends.filterValues { it == row }.keys.single()
        return evaluation.solids.values.single().faces.single { it.name == name }
    }

    private fun placeOf(evaluation: Evaluation, row: FeatureId): Vec3 = heldIn(evaluation, row).bounds.center

    @Test
    fun aHoleCutIntoAFaceBesideAHeldChamferLeavesItHeld() {
        val read = opened(Part().adding("block", block).first.adding("cut", BlendFeature(topEdges, "2 mm", BlendShape.CHAMFER)).first)
        val before = evaluated(read)
        val body = before.solids.values.single()
        val row = read.features.single { it.definition is BlendFeature }.id
        val cuts = before.heldBlends.filterValues { it == row }.keys
        assertEquals(4, cuts.size)

        val after = evaluated(holed(read, body, topOf(body), HOLE_DEPTH))

        assertHoleAlone(body, after.solids.values.single(), HOLE_DEPTH)
        assertEquals(cuts, after.heldBlends.filterValues { it == row }.keys, "the row holds the file's chamfers still")
    }

    /**
     * A cut gives the face it cuts into a new name, which answers to the old one. Measured again on such a volume, by the
     * names its sides are called, the row's fillets are not found; followed from what the file states, they are the
     * row's still, between the face as it is now called and the top.
     */
    @Test
    fun aHeldFilletIsFollowedWhereAFaceBesideItHasANewName() {
        val read = opened(Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val body = evaluated(read).solids.values.single()
        val solid = read.features.single { it.definition is ImportedFeature }
        val row = read.features.single { it.definition is BlendFeature }.definition as BlendFeature
        val file = Evaluator().files.of(read, (solid.definition as ImportedFeature).step).single()
        val was = FaceName(row.edges.first().first.value)
        val now = FaceName("${was.value}~cut")
        val renamed = Body(body.faces.map { if (it.name == was) Face(it.surface, it.forward, it.loops, now, setOf(was)) else it })
        val edge = row.copy(edges = row.edges.take(1))

        assertTrue(heldBlendsOf(edge, renamed, Tolerance.DEFAULT).isEmpty(), "measured again by name, the fillet is lost")
        val followed = HeldBlends(edge, Tolerance.DEFAULT) { listOf(FileSolid("${solid.id.value}/", file)) }.of(renamed)

        assertEquals(1, followed.size)
        val round = followed.single()
        assertTrue(round.faces.all { name -> renamed.faces.single { it.name == name }.surface is Cylinder })
        assertEquals(3.0, round.size, 1e-9)
        assertTrue(now in round.sides.first + round.sides.second, "it lies beside the face as it is now called")
    }

    /** [body] with one straight edge of its bottom written as a chord that strays [LOOSE] mm from its faces, as a loose file has it. */
    private fun loosened(body: Body): Body {
        val floor = body.faces.minBy { it.bounds.center.z }
        val edge = floor.edges.first()
        val points = listOf(edge.startVertex.position, edge.midpoint - floor.normalAt(edge.midpoint) * LOOSE, edge.endVertex.position)
        val chord = Edge(BSplineCurve(1, listOf(0.0, 0.0, 0.5, 1.0, 1.0), points), 0.0, 1.0, edge.startVertex, edge.endVertex)
        return Body(
            body.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === edge) Coedge(chord, it.forward) else it }) }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    /** A row's size is read from a loose file to that file's own fit, also once an edit has taken its loosest edge away. */
    @Test
    fun aChamferOfALooseFileIsNotCutAnewOnceTheLooseEdgeIsGone() {
        val read = opened(Part().adding("block", block).first.adding("cut", BlendFeature(topEdges, "2 mm", BlendShape.CHAMFER)).first)
        val edited = evaluated(read).solids.values.single()
        val solid = read.features.single { it.definition is ImportedFeature }
        val row = read.features.single { it.definition is BlendFeature }.definition as BlendFeature
        val filed = Evaluator().files.of(read, (solid.definition as ImportedFeature).step).single()
        val loose = ImportedSolid(filed.name, loosened(filed.body), emptyList())
        assertTrue(loose.body.fit > LOOSE / 2, "the file's edge strays ${loose.body.fit} mm from its faces")
        assertTrue(edited.fit < ROUNDING, "the edited solid's edges lie on theirs, ${edited.fit} mm off")
        val held = HeldBlends(row, Tolerance.DEFAULT) { listOf(FileSolid("${solid.id.value}/", loose)) }

        val rounded = held.offWhereResized(edited, 2.0 + ROUNDING, 2.0 + ROUNDING).orThrow()
        assertTrue(rounded === edited, "a size within the file's fit is the file's")
        val resized = held.offWhereResized(edited, 2.0 + 2 * LOOSE, 2.0 + 2 * LOOSE).orThrow()
        assertTrue(resized !== edited, "a size beyond it is another")
    }

    /** A row finds those it may share a file's blend with by the two faces its edges name, however many others its part has. */
    @Test
    fun aHeldFilletIsReadThroughNoOtherRow() {
        val read = opened(Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val body = evaluated(read).solids.values.single()
        val solid = read.features.single { it.definition is ImportedFeature }
        val row = read.features.single { it.definition is BlendFeature }.definition as BlendFeature
        val scope = "${solid.id.value}/"
        val file = FileSolid(scope, Evaluator().files.of(read, (solid.definition as ImportedFeature).step).single())
        val found = listOf(3, 300).map { others ->
            val elsewhere = (1..others).map { at ->
                val edge = EdgeReference(FaceReference("${scope}wall$at"), FaceReference("${scope}floor$at"))
                SizedRow(BlendFeature(listOf(edge), "3 mm"), 3.0)
            }
            val before = SizedRowsWork.found
            val held = HeldBlends(row, Tolerance.DEFAULT, SizedRows(elsewhere + SizedRow(row, 3.0))) { listOf(file) }.of(body)
            assertEquals(HeldBlends(row, Tolerance.DEFAULT) { listOf(file) }.of(body).map { it.faces }, held.map { it.faces })
            SizedRowsWork.found - before
        }
        assertTrue(found.first() > 0)
        assertEquals(found.first(), found.last(), "rows gone through among few and among many")
    }

    /**
     * A notch cut across a held fillet leaves it in two pieces, each answering to the file's face. The row holds both, and
     * holds both still after a second edit made beside them.
     */
    @Test
    fun aHeldFilletCutInTwoIsHeldInBothPiecesThroughAnEditAfter() {
        val read = opened(Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val before = evaluated(read)
        val body = before.solids.values.single()
        val row = read.features.single { it.definition is BlendFeature }.id
        val rounds = before.heldBlends.filterValues { it == row }.keys
        val round = body.faces.single { it.name == rounds.first() }
        val wall = body.facesBeside(round).single { it.surface is Plane && it.name != topOf(body) }
        val on = wall.interiorPoints().first()
        val out = wall.normalAt(on)
        val middle = round.bounds.center.let { it - out * (it - on).dot(out) }
        val notched = holedAt(read, middle, out * -1.0, NOTCH_RADIUS, NOTCH_DEPTH)

        val split = evaluated(notched)
        val cut = split.solids.values.single()
        val pieces = piecesOf(round.name, split, row)
        assertEquals(2, pieces.size, "the fillet lies in two pieces, both the row's")
        assertEquals(rounds.size + 1, split.heldBlends.filterValues { it == row }.size, "the other fillets are the row's still")
        pieces.forEach { piece ->
            val beside = cut.facesBeside(piece).flatMap { it.origins + it.name }
            assertTrue(wall.name in beside && topOf(body) in beside, "each piece lies between the wall and the top")
        }

        val again = evaluated(holed(notched, cut, topOf(cut), HOLE_DEPTH))

        assertHoleAlone(cut, again.solids.values.single(), HOLE_DEPTH)
        assertEquals(2, piecesOf(round.name, again, row).size, "both pieces are the row's after the second edit")
        assertEquals(rounds.size + 1, again.heldBlends.filterValues { it == row }.size)
    }

    /** The faces [row] holds in [evaluation] that answer to the file's face [name]. */
    private fun piecesOf(name: FaceName, evaluation: Evaluation, row: FeatureId): List<Face> {
        val made = evaluation.solids.values.single()
        return evaluation.heldBlends.filterValues { it == row }.keys
            .map { held -> made.faces.single { it.name == held } }
            .filter { it.name == name || name in it.origins }
    }

    /**
     * Two pockets of one size in one face, the rim of each rounded alike: two fillets of the same shape, both beside the
     * top. A blend is followed by the faces it descends from, not by its shape, so after an edit, with the top under a
     * new name, the edge of one pocket holds that pocket's fillet alone.
     */
    @Test
    fun aHeldFilletIsNotFollowedOntoALikeFilletOfThePocketBesideIt() {
        val plain = evaluated(Part().adding("block", block).first).solids.values.single()
        val centre = plain.faces.single { it.name == topOf(plain) }.bounds.center
        val down = Vec3(0.0, 0.0, -1.0)
        val apart = Vec3(POCKETS_APART / 2, 0.0, 0.0)
        val pocketed = listOf(centre - apart, centre + apart)
            .fold(Part().adding("block", block).first) { part, at -> holedAt(part, at, down, POCKET_RADIUS, NOTCH_DEPTH) }
        val authored = evaluated(pocketed).solids.values.single()
        val rims = authored.faces.filter { it.surface is Cylinder }
            .map { EdgeReference(FaceReference(it.name.value), FaceReference(topOf(authored).value)) }
        assertEquals(2, rims.size)
        val read = opened(pocketed.adding("round", BlendFeature(rims, "1 mm")).first)
        val solid = read.features.single { it.definition is ImportedFeature }
        val file = Evaluator().files.of(read, (solid.definition as ImportedFeature).step).single()
        val rows = read.features.mapNotNull { it.definition as? BlendFeature }
        val edges = rows.flatMap { row -> row.edges.map { row.copy(edges = listOf(it)) } }
        assertEquals(2, edges.size, "the file's two rim fillets are rows' edges")
        val between = centre + Vec3(0.0, POCKETS_APART / 2, 0.0)
        val holed = evaluated(holedAt(read, between, down, HOLE_RADIUS, HOLE_DEPTH)).solids.values.single()
        val was = topOf(holed)
        val now = FaceName("${was.value}~cut")
        val edited = Body(holed.faces.map { if (it.name == was) Face(it.surface, it.forward, it.loops, now, it.origins + was) else it })

        val held = edges.map { edge ->
            HeldBlends(edge, Tolerance.DEFAULT) { listOf(FileSolid("${solid.id.value}/", file)) }.of(edited).single()
        }

        assertTrue(held[0].faces.intersect(held[1].faces).isEmpty(), "each edge holds its own pocket's fillet")
        held.forEachIndexed { index, round ->
            val named = edges[index].edges.single().let { setOf(FaceName(it.first.value), FaceName(it.second.value)) }
            val other = edges[1 - index].edges.single().let { setOf(FaceName(it.first.value), FaceName(it.second.value)) } - named
            val beside = round.faces.flatMap { name -> edited.facesBeside(edited.faces.single { it.name == name }) }
                .flatMap { it.origins + it.name }.toSet()
            assertTrue(named.all { it in beside }, "the fillet lies between the faces its edge names")
            assertTrue(other.none { it in beside }, "and not beside the other pocket's wall")
        }
    }

    @Test
    fun aHoleBesideAHeldFilletRoundARimLeavesItHeld() = assertHeldBesideHoles(canOpened(BlendShape.FILLET))

    @Test
    fun aHoleBesideAHeldChamferRoundARimLeavesItHeld() = assertHeldBesideHoles(canOpened(BlendShape.CHAMFER))

    @Test
    fun aHoleMadeDeeperReadsNoFilletAgain() {
        val read = opened(Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val evaluator = Evaluator()
        val body = evaluated(read, evaluator).solids.values.single()
        val into = topOf(body)
        evaluated(holed(read, body, into, HOLE_DEPTH), evaluator)
        val read0 = RoundWork.roundsIn

        val deeper = evaluated(holed(read, body, into, 2 * HOLE_DEPTH), evaluator)

        assertHoleAlone(body, deeper.solids.values.single(), 2 * HOLE_DEPTH)
        assertEquals(0L, RoundWork.roundsIn - read0, "faces read again as fillets")
    }

    /** A conical chamfer stated by a multi-solid STEP file stays closed after a move takes it off, never recut by its row. */
    @Test
    fun aConicalChamferClosedByAMoveOnASecondFileSolidIsNotRecut() {
        val plain = evaluated(Part().adding("block", block).first).solids.values.single()
        val can = Part().adding("can", ExtrudeFeature(ProfileDefinition.Circle("15 mm"), "20 mm")).first
        val canBody = evaluated(can).solids.values.single()
        val wall = canBody.faces.single { it.surface is Cylinder }.name
        val rim = EdgeReference(FaceReference(wall.value), FaceReference(topOf(canBody).value))
        val chamfered = evaluated(can.adding("chamfer", BlendFeature(listOf(rim), "3 mm", BlendShape.CHAMFER)).first).solids.values.single()
        val step = StepExport.write("two", listOf(StepSolid("Solid1", plain), StepSolid("Solid2", chamfered)), "")
        val read = StepDocuments.read(step, "two.step", asDocument = false).document.parts.single()
        val before = evaluated(read)
        val (secondId, second, chamferFace) = before.solids.entries.firstNotNullOf { (id, solid) ->
            solid.faces.firstOrNull { it.surface is Cone }?.let { Triple(id, solid, it) }
        }
        val moved = read.pressingOrPulling(chamferFace.name, "5 mm").first
        val after = evaluated(moved)
        val closed = after.solids.getValue(secondId)
        assertTrue(closed.properties.volume > second.properties.volume, "closing the chamfer adds back its cut volume")
        assertTrue(closed.faces.none { it.surface is Cone }, "the closed chamfer is not recut by its held blend row")
    }

    private companion object {
        const val HOLE_RADIUS = 1.0
        const val HOLE_DEPTH = 1.0

        // A notch wider and deeper than the 3 mm fillet it is cut across.
        const val NOTCH_RADIUS = 4.0
        const val NOTCH_DEPTH = 5.0

        // Two pockets side by side in the block's top, clear of each other and of its fillets.
        const val POCKET_RADIUS = 3.0
        const val POCKETS_APART = 16.0

        // Past this much of a direction along X, the hole's sketch is laid across Y instead.
        const val ACROSS = 0.9

        // How far a loose file's edge strays from its faces, and how far a size it was read at is rounded.
        const val LOOSE = 0.003
        const val ROUNDING = 0.0002
    }
}
