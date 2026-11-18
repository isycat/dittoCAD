package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.ClashAnswer
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Interference
import dittocad.model.evaluation.overlapThresholdOf
import dittocad.numbers.Order
import dittocad.numbers.Rational
import dittocad.numbers.Real
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Parts placed into each other's space are found to clash, by how much; parts only touching are not. */
class InterferenceTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    // Two 10 mm cubes, each from its own origin.
    private val document = Document().updatingPart(p1) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }
        .addingPart("Other").let { (two, other) ->
            two.updatingPart(other) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
        }

    private fun clashes(by: Vec3) =
        Interference.of(document, { Evaluator().evaluate(document.part(it)).bodies.values }, mapOf(p2 to Transform.translation(by)))

    @Test
    fun aCubeMovedHalfIntoAnotherClashesByWhatTheyShare() {
        val clash = clashes(Vec3(5.0, 0.0, 0.0)).single()
        assertEquals(p1 to p2, clash.a to clash.b)
        assertEquals(500.0, clash.volume, 1e-6)
    }

    @Test
    fun cubesFaceToFaceOrApartDoNotClash() {
        assertEquals(emptyList(), clashes(Vec3(10.0, 0.0, 0.0)))
        assertEquals(emptyList(), clashes(Vec3(30.0, 0.0, 0.0)))
    }

    /**
     * Every overlap counts, however thin, where the document's overlap warning threshold is nothing, as it is until set
     * (owner, 2026-11-18): a cube a micron into another, a pin a few
     * microns larger than its bore. Set to a length, overlaps no thicker than it are not warned of, but counted.
     */
    @Test
    fun everyOverlapCountsHoweverThinUnlessTheThresholdIsAbove() {
        assertEquals(1, clashes(Vec3(9.999, 0.0, 0.0)).size, "a micron into it, at no threshold")
        assertEquals(50.0, clashes(Vec3(9.5, 0.0, 0.0)).single().volume, 1e-6)
        val seated = Document().updatingPart(p1) { part ->
            part.adding("housing", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first.adding(
                "bore",
                ExtrudeFeature(
                    ProfileDefinition.Circle("5 mm"),
                    "20 mm",
                    origin = listOf("10 mm", "10 mm", "-5 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        }.addingPart("Bearing").let { (two, bearing) ->
            two.updatingPart(bearing) {
                it.adding(
                    "ring",
                    ExtrudeFeature(ProfileDefinition.Circle("5.002 mm"), "8 mm", origin = listOf("10 mm", "10 mm", "1 mm")),
                ).first
            }
        }
        val bodies = { part: PartId -> Evaluator().evaluate(seated.part(part)).bodies.values }
        assertEquals(1, Interference.of(seated, bodies, emptyMap()).size, "a pin a few microns into its bore, at no threshold")
        val above = Interference.candidates(seated, bodies, emptyMap(), threshold = exactly("0.01 mm"))
        val answer = above.asked(above.pairs.single()) as ClashAnswer.Compared
        assertEquals(null, answer.clash, "not warned of under a threshold of 0.01 mm")
        assertTrue((answer.thinner?.thickness ?: 0.0) in 0.0..0.01, "but counted as thinner: ${answer.thinner?.thickness}")
    }

    /**
     * The threshold is compared exactly: the half-cube overlap is a slab 5 mm thick, 2.5 mm thick on average (its volume
     * over half its area, as the kernel measures it, to a double's precision); a threshold of 2.5001 mm leaves it out,
     * one of 2.4999 mm warns of it.
     */
    @Test
    fun aThresholdJustAboveAnOverlapsThicknessDropsExactlyThatOne() {
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        val at = mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0)))
        val asked = { threshold: String ->
            Interference.candidates(document, bodies, at, threshold = exactly(threshold)).let {
                it.asked(it.pairs.single()) as ClashAnswer.Compared
            }
        }
        assertEquals(2.5, asked("0 mm").clash?.thickness ?: 0.0, 1e-9)
        assertEquals(null, asked("2.5001 mm").clash)
        assertEquals(500.0, asked("2.5001 mm").thinner?.volume ?: 0.0, 1e-6)
        assertEquals(500.0, asked("2.4999 mm").clash?.volume ?: 0.0, 1e-6)
    }

    /** The threshold is kept as typed, and read back exactly, through a file. */
    @Test
    fun theThresholdIsKeptExactlyThroughAFile() {
        val set = document.copy(overlapThreshold = "0.05 mm")
        val read = DocumentFormat.decode(DocumentFormat.encode(set))
        assertEquals("0.05 mm", read.overlapThreshold)
        assertEquals(Order.Equal, overlapThresholdOf(read).compare(Real.of(Rational.of(5, 100))))
        assertEquals("0 mm", Document().overlapThreshold, "every overlap counts until it is set")
    }

    private fun exactly(threshold: String) = overlapThresholdOf(document.copy(overlapThreshold = threshold))

    @Test
    fun partsApartAreFoundByTheirBoxesAloneNoBodyMoved() {
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        val apart = Interference.candidates(document, bodies, mapOf(p2 to Transform.translation(Vec3(30.0, 0.0, 0.0))))
        assertEquals(emptyList(), apart.pairs)
        assertEquals(0, apart.bodiesPlaced, "a part moved costs no body moved where no pair of it is asked")
        val meeting = Interference.candidates(document, bodies, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0))))
        assertEquals(listOf(p1 to p2), meeting.pairs)
        assertEquals(0, meeting.bodiesPlaced, "nor until the pair is asked")
        meeting.clashOf(meeting.pairs.single())
        assertEquals(2, meeting.bodiesPlaced)
    }

    /** A pair whose answer was wanted no more before it was had is said to be so: never taken for parts clear of each other. */
    @Test
    fun aPairDroppedOnTheWayIsNotSaidToBeClear() {
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        val meeting = Interference.candidates(document, bodies, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0))))
        assertEquals(ClashAnswer.Dropped, meeting.asked(meeting.pairs.single()) { false })
        val compared = meeting.asked(meeting.pairs.single()) as ClashAnswer.Compared
        assertEquals(500.0, compared.clash?.volume ?: 0.0, 1e-6)
    }

    /**
     * A housing 20 mm square and [deep] thick with a tapped hole [tapped] deep from its top, [hole] across (an M3
     * thread's minor diameter, 2.459 mm, as files model a tapped hole), and a screw [screw] across and [long] down
     * into it from the top: as the RC buggy's screws stand in their holes (owner report 572).
     */
    private fun screwed(
        screw: String,
        hole: String = "1.2295 mm",
        tapped: String = "6 mm",
        long: String = "6 mm",
        deep: String = "10 mm",
    ): Document = Document().updatingPart(p1) { part ->
        part.adding("housing", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), deep)).first.adding(
            "tapped hole",
            ExtrudeFeature(
                ProfileDefinition.Circle(hole),
                "-$tapped",
                origin = listOf("10 mm", "10 mm", deep),
                operation = Operation.Cut(),
            ),
        ).first
    }.addingPart("Screw").let { (two, screwPart) ->
        two.updatingPart(screwPart) {
            it.adding("shank", ExtrudeFeature(ProfileDefinition.Circle(screw), "-$long", origin = listOf("10 mm", "10 mm", deep))).first
        }
    }

    private fun answer(document: Document): ClashAnswer.Compared {
        val found = Interference.candidates(document, { Evaluator().evaluate(document.part(it)).bodies.values }, emptyMap())
        return found.asked(found.pairs.single()) as ClashAnswer.Compared
    }

    @Test
    fun aScrewInItsTappedHoleIsItsThreadEngagedNotAClash() {
        val m3 = answer(screwed("1.5 mm"))
        assertEquals(null, m3.clash, "an M3 screw in a hole at its minor diameter")
        assertEquals(1, m3.threaded.size)
        // An M6 ball stud in its hole at 4.917 mm, the owner's Lengőkar_gömb.
        assertEquals(null, answer(screwed("3 mm", hole = "2.4585 mm")).clash)
    }

    @Test
    fun aScrewPastItsHoleOrNotAThreadClashes() {
        // The hole 6 mm deep, the screw 9: it runs 3 mm through solid housing, as the RC buggy's M3x40 screws do through
        // Difi ház_1 between the two lengths of their holes.
        // Only the 3 mm past the hole is a clash: along the hole, the thread is engaged.
        val past = answer(screwed("1.5 mm", long = "9 mm"))
        assertEquals(kotlin.math.PI * 1.5 * 1.5 * 3.0, past.clash?.volume ?: 0.0, 1e-3)
        assertEquals(1, past.threaded.size)
        // A 3 mm pin in a 2 mm hole is no thread: no M3 thread is that deep.
        assertEquals(kotlin.math.PI * (1.5 * 1.5 - 1.0 * 1.0) * 6.0, answer(screwed("1.5 mm", hole = "1.0 mm")).clash?.volume ?: 0.0, 1e-3)
        // A 3.6 mm shank in an M3 thread's hole is no screw of that thread.
        assertEquals(true, answer(screwed("1.8 mm")).clash != null)
    }

    /**
     * Parts that only touch never reach the kernel's exact intersection: their meshes, as the view draws them, hold no
     * point of either inside the other deeper than twice the meshes' chord tolerance. Six cubes in a row, each face to
     * face with the next, and a seventh half into the first: of the six pairs whose boxes meet, one is intersected
     * exactly (Support Wabeco: touching parts' exact B-spline intersections held a core 26 s, owner report 572).
     */
    @Test
    fun partsThatOnlyTouchAreNeverIntersectedExactly() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val row = (2..7).fold(Document().updatingPart(p1) { it.adding("cube", cube).first }) { built, _ ->
            built.addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        }
        val ids = row.parts.map { it.id }
        val placements = ids.drop(1).dropLast(1).mapIndexed { index, id -> id to Transform.translation(Vec3(10.0 * (index + 1), 0.0, 0.0)) }
            .toMap() + (ids.last() to Transform.translation(Vec3(0.0, 5.0, 0.0)))
        val made = ids.associateWith { Evaluator().evaluate(row.part(it)).bodies.values.toList() }
        val meshes = HashMap<dittocad.kernel.topology.Body, dittocad.kernel.mesh.BodyMesh>()
        val meshOf = { _: PartId, body: dittocad.kernel.topology.Body ->
            meshes.getOrPut(body) { (dittocad.kernel.mesh.Tessellator(0.02).mesh(body) as dittocad.kernel.diagnostics.Outcome.Done).value }
        }
        // A threshold of 0.1 mm, less twice the meshes' chord tolerance: what touches is not intersected exactly.
        val found = Interference.candidates(row, { made.getValue(it) }, placements, meshOf, exactly("0.1 mm"), meshTolerance = 0.02)
        val clashes = found.pairs.mapNotNull { found.clashOf(it) }
        assertEquals(listOf(ids.first() to ids.last()), clashes.map { it.a to it.b })
        assertEquals(500.0, clashes.single().volume, 1e-6)
        assertEquals(1, found.exact, "only the pair that overlaps is intersected exactly")
        assertEquals(found.pairs.size - 1, found.touching)
    }

    /**
     * At no threshold, every overlap is wanted however thin, so parts whose meshes touch are intersected exactly: they
     * are none the less no clash, as touching is no overlap.
     */
    @Test
    fun atNoThresholdTouchingPartsAreIntersectedExactlyAndAreNoClash() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val pair = Document().updatingPart(p1) { it.adding("cube", cube).first }
            .addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        val made = pair.parts.associate { it.id to Evaluator().evaluate(pair.part(it.id)).bodies.values.toList() }
        val meshOf = { _: PartId, body: dittocad.kernel.topology.Body ->
            (dittocad.kernel.mesh.Tessellator(0.02).mesh(body) as dittocad.kernel.diagnostics.Outcome.Done).value
        }
        val touching = Interference.candidates(pair, {
            made.getValue(it)
        }, mapOf(p2 to Transform.translation(Vec3(10.0, 0.0, 0.0))), meshOf, meshTolerance = 0.02)
        assertEquals(null, touching.clashOf(touching.pairs.single()))
        assertEquals(1, touching.exact, "asked exactly, at no threshold")
    }
}
