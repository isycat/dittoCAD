package dittocad.model

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.CollisionAnswer
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Interference
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.overlapThresholdOf
import dittocad.numbers.Order
import dittocad.numbers.Rational
import dittocad.numbers.Real
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Parts placed into each other's space are found to collide, by how much; parts only touching are not. */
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

    private fun collisions(by: Vec3) =
        Interference.of(document, { Evaluator().evaluate(document.part(it)).bodies.values }, mapOf(p2 to Transform.translation(by)))

    @Test
    fun aCubeMovedHalfIntoAnotherCollidesByWhatTheyShare() {
        val collision = collisions(Vec3(5.0, 0.0, 0.0)).single()
        assertEquals(p1 to p2, collision.a to collision.b)
        assertEquals(500.0, collision.volume, 1e-6)
    }

    @Test
    fun cubesFaceToFaceOrApartDoNotCollide() {
        assertEquals(emptyList(), collisions(Vec3(10.0, 0.0, 0.0)))
        assertEquals(emptyList(), collisions(Vec3(30.0, 0.0, 0.0)))
    }

    /**
     * Every overlap counts, however thin, where the document's overlap warning threshold is nothing, as it is until set
     * (owner, 2026-11-18): a cube a micron into another, a pin a few
     * microns larger than its bore. Set to a length, overlaps no thicker than it are not warned of, but counted.
     */
    @Test
    fun everyOverlapCountsHoweverThinUnlessTheThresholdIsAbove() {
        assertEquals(1, collisions(Vec3(9.999, 0.0, 0.0)).size, "a micron into it, at no threshold")
        assertEquals(50.0, collisions(Vec3(9.5, 0.0, 0.0)).single().volume, 1e-6)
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
        val answer = above.asked(above.pairs.single()) as CollisionAnswer.Compared
        assertEquals(null, answer.collision, "not warned of under a threshold of 0.01 mm")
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
                it.asked(it.pairs.single()) as CollisionAnswer.Compared
            }
        }
        assertEquals(2.5, asked("0 mm").collision?.thickness ?: 0.0, 1e-9)
        assertEquals(null, asked("2.5001 mm").collision)
        assertEquals(500.0, asked("2.5001 mm").thinner?.volume ?: 0.0, 1e-6)
        assertEquals(500.0, asked("2.4999 mm").collision?.volume ?: 0.0, 1e-6)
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
        meeting.collisionOf(meeting.pairs.single())
        assertEquals(2, meeting.bodiesPlaced)
    }

    /** A pair whose answer was wanted no more before it was had is said to be so: never taken for parts clear of each other. */
    @Test
    fun aPairDroppedOnTheWayIsNotSaidToBeClear() {
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        val meeting = Interference.candidates(document, bodies, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0))))
        assertEquals(CollisionAnswer.Dropped, meeting.asked(meeting.pairs.single()) { false })
        val compared = meeting.asked(meeting.pairs.single()) as CollisionAnswer.Compared
        assertEquals(500.0, compared.collision?.volume ?: 0.0, 1e-6)
    }

    /**
     * A housing 20 mm square and [deep] thick with a tapped hole [tapped] deep from its top, [hole] across (an M3
     * thread's minor diameter, 2.459 mm, as files model a tapped hole), and a screw [screw] across and [long] down
     * into it from the top: as the RC buggy's screws stand in their holes (regression case 572).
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

    private fun answer(document: Document): CollisionAnswer.Compared {
        val found = Interference.candidates(document, { Evaluator().evaluate(document.part(it)).bodies.values }, emptyMap())
        return found.asked(found.pairs.single()) as CollisionAnswer.Compared
    }

    @Test
    fun aScrewInItsTappedHoleIsItsThreadEngagedNotACollision() {
        val m3 = answer(screwed("1.5 mm"))
        assertEquals(null, m3.collision, "an M3 screw in a hole at its minor diameter")
        assertEquals(1, m3.threaded.size)
        // An M6 ball stud in its hole at 4.917 mm, the reference Lengőkar_gömb.
        assertEquals(null, answer(screwed("3 mm", hole = "2.4585 mm")).collision)
    }

    @Test
    fun aScrewPastItsHoleOrNotAThreadCollides() {
        // The hole 6 mm deep, the screw 9: it runs 3 mm through solid housing, as the RC buggy's M3x40 screws do through
        // Difi ház_1 between the two lengths of their holes.
        // Only the 3 mm past the hole is a collision: along the hole, the thread is engaged.
        val past = answer(screwed("1.5 mm", long = "9 mm"))
        assertEquals(kotlin.math.PI * 1.5 * 1.5 * 3.0, past.collision?.volume ?: 0.0, 1e-3)
        assertEquals(1, past.threaded.size)
        // A 3 mm pin in a 2 mm hole is no thread: no M3 thread is that deep.
        assertEquals(
            kotlin.math.PI * (1.5 * 1.5 - 1.0 * 1.0) * 6.0,
            answer(screwed("1.5 mm", hole = "1.0 mm")).collision?.volume ?: 0.0,
            1e-3,
        )
        // A 3.6 mm shank in an M3 thread's hole is no screw of that thread.
        assertEquals(true, answer(screwed("1.8 mm")).collision != null)
    }

    /**
     * Whatever the threshold, parts whose meshes touch are intersected exactly, so an overlap thinner than the threshold
     * is still found and counted, never passed over unsaid. Six cubes in a row, each face to face with the next, and a
     * seventh half into the first; a part whose box meets another's but whose mesh stays apart is never intersected.
     */
    @Test
    fun touchingPartsAreIntersectedExactlyAtAnyThreshold() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val row = (2..7).fold(Document().updatingPart(p1) { it.adding("cube", cube).first }) { built, _ ->
            built.addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        }
        val ids = row.parts.map { it.id }
        val placements = ids.drop(1).dropLast(1).mapIndexed { index, id -> id to Transform.translation(Vec3(10.0 * (index + 1), 0.0, 0.0)) }
            .toMap() + (ids.last() to Transform.translation(Vec3(0.0, 5.0, 0.0)))
        val made = ids.associateWith { Evaluator().evaluate(row.part(it)).bodies.values.toList() }
        val found = Interference.candidates(row, { made.getValue(it) }, placements, meshOf(), exactly("0.1 mm"), meshTolerance = 0.02)
        val collisions = found.pairs.mapNotNull { found.collisionOf(it) }
        assertEquals(listOf(ids.first() to ids.last()), collisions.map { it.a to it.b })
        assertEquals(500.0, collisions.single().volume, 1e-6)
        assertEquals(found.pairs.size, found.exact, "every pair whose meshes touch is intersected exactly")
        assertEquals(0, found.apart)
    }

    /**
     * A worker asking pair after pair holds the placed bodies of the pair it asks alone: held until no pair left was of
     * them, each worker came to hold a copy of most of an assembly, as many copies as workers (the RC buggy, 2026-11-26).
     */
    @Test
    fun aWorkerHoldsThePairItAsksAlone() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val row = (2..6).fold(Document().updatingPart(p1) { it.adding("cube", cube).first }) { built, _ ->
            built.addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        }
        val ids = row.parts.map { it.id }
        // Each cube a little into the next, every one in two pairs or more.
        val placements = ids.mapIndexed { index, id -> id to Transform.translation(Vec3(9.0 * index, 0.0, 0.0)) }.toMap()
        val made = ids.associateWith { Evaluator().evaluate(row.part(it)).bodies.values.toList() }
        val found = Interference.candidates(row, { made.getValue(it) }, placements)
        assertTrue(found.pairs.size >= ids.size - 1, "${found.pairs}")
        found.pairs.forEach { pair ->
            found.asked(pair)
            assertTrue(found.bodiesHeld <= 2, "${found.bodiesHeld} bodies held after $pair")
        }
    }

    /**
     * A placed body's box is worked out once for the search, however many pairs ask it and however many workers place
     * it: each worker places a part's bodies again for each pair it asks, each copy alike, and each copy's box worked out
     * anew, every edge's extremes, was a ninth of the RC buggy's collision search's garbage (2026-12-01).
     */
    @Test
    fun aPlacedBodysBoxIsWorkedOutOnce() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val row = (2..6).fold(Document().updatingPart(p1) { it.adding("cube", cube).first }) { built, _ ->
            built.addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        }
        val ids = row.parts.map { it.id }
        // Each cube a little into the next, every one moved and in two pairs or more.
        val placements = ids.mapIndexed { index, id -> id to Transform.translation(Vec3(9.0 * index + 1.0, 0.0, 0.0)) }.toMap()
        val made = ids.associateWith { Evaluator().evaluate(row.part(it)).bodies.values.toList() }
        val found = Interference.candidates(row, { made.getValue(it) }, placements)
        found.workers(2)
        found.pairs.forEachIndexed { index, pair -> found.asked(pair, worker = index % 2) }
        assertTrue(found.bodiesPlaced > ids.size, "${found.bodiesPlaced} bodies placed")
        assertEquals(ids.size, found.boxesWorkedOut, "boxes worked out")
    }

    /**
     * Parts placing the same mesh read its triangles as one, made once however many parts place it and however many
     * pairs ask, and let go once no pair left reads any of those parts; each pair answered as where every part has its
     * own copy. The RC buggy placed 198 solids 642 times, each placing holding the mesh's triangles over again.
     */
    @Test
    fun partsPlacingOneMeshReadItsTrianglesOnceAndLetThemGo() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val row = (2..6).fold(Document().updatingPart(p1) { it.adding("cube", cube).first }) { built, _ ->
            built.addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        }
        val ids = row.parts.map { it.id }
        // Each cube a little into the next, every one in two pairs or more.
        val placements = ids.mapIndexed { index, id -> id to Transform.translation(Vec3(9.0 * index, 0.0, 0.0)) }.toMap()
        val made = ids.associateWith { Evaluator().evaluate(row.part(it)).bodies.values.toList() }
        val one = (dittocad.kernel.mesh.Tessellator(0.02).mesh(made.getValue(p1).single().laidOut()) as Outcome.Done).value
        val shared = Interference.candidates(row, { made.getValue(it) }, placements, { _, _ -> one }, meshTolerance = 0.02)
        val apart = Interference.candidates(row, { made.getValue(it) }, placements, meshOf(), meshTolerance = 0.02)
        val left = shared.pairs.flatMap { it.toList() }.groupingBy { it }.eachCount().toMutableMap()
        shared.pairs.forEach { pair ->
            assertEquals(said(apart.asked(pair)), said(shared.asked(pair)), "$pair answered alike")
            pair.toList().forEach { part ->
                left[part] = left.getValue(part) - 1
                if (left.getValue(part) == 0) shared.letGo(part)
            }
        }
        assertEquals(1, shared.trianglesMade, "triangles made")
        assertEquals(0, shared.trianglesHeld, "triangles held once every part is let go")
    }

    // An answer as words: its kind, and a collision's parts and volume.
    private fun said(answer: CollisionAnswer): String =
        "${answer::class.simpleName} ${(answer as? CollisionAnswer.Compared)?.collision?.let { "${it.a} ${it.b} ${it.volume}" }}"

    /**
     * An overlap shallower than the threshold is no warning but is counted: a cube 0.1 mm into another, under a 1 mm
     * threshold, is found as an overlap no thicker than the threshold, though its meshes meet by less than it.
     */
    @Test
    fun anOverlapShallowerThanTheThresholdIsCounted() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val pair = Document().updatingPart(p1) { it.adding("cube", cube).first }
            .addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        val made = pair.parts.associate { it.id to Evaluator().evaluate(pair.part(it.id)).bodies.values.toList() }
        val found = Interference.candidates(
            pair,
            { made.getValue(it) },
            mapOf(p2 to Transform.translation(Vec3(9.9, 0.0, 0.0))),
            meshOf(),
            exactly("1 mm"),
            meshTolerance = 0.02,
        )
        val answer = found.asked(found.pairs.single()) as CollisionAnswer.Compared
        assertEquals(null, answer.collision, "no warning")
        assertEquals(10.0, assertNotNull(answer.thinner).volume, 1e-6)
    }

    /**
     * Two cubes whose boxes meet but whose meshes stay apart are never intersected exactly: the second turned 45° about
     * its upright axis and standing off the first's corner, about 1.4 mm clear of it.
     */
    @Test
    fun partsWhoseMeshesStayApartAreNeverIntersectedExactly() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val pair = Document().updatingPart(p1) { it.adding("cube", cube).first }
            .addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        val made = pair.parts.associate { it.id to Evaluator().evaluate(pair.part(it.id)).bodies.values.toList() }
        val centre = made.getValue(p2).single().bounds.let { (it.min + it.max) * 0.5 }
        val turned = Transform.translation(Vec3(11.0, 11.0, 0.0)) after Transform.rotation(Vec3.Z, kotlin.math.PI / 4, centre)
        val found = Interference.candidates(pair, { made.getValue(it) }, mapOf(p2 to turned), meshOf(), meshTolerance = 0.02)
        assertEquals(1, found.pairs.size, "their boxes meet")
        assertEquals(null, found.collisionOf(found.pairs.single()))
        assertEquals(0, found.exact)
        assertEquals(1, found.apart)
    }

    // Each body's mesh as the view draws it, within 0.02 mm.
    private fun meshOf(): (PartId, dittocad.kernel.topology.Body) -> dittocad.kernel.mesh.BodyMesh {
        val meshes = HashMap<dittocad.kernel.topology.Body, dittocad.kernel.mesh.BodyMesh>()
        return { _, body ->
            meshes.getOrPut(body) { (dittocad.kernel.mesh.Tessellator(0.02).mesh(body) as dittocad.kernel.diagnostics.Outcome.Done).value }
        }
    }

    /**
     * At no threshold, every overlap is wanted however thin, so parts whose meshes touch are intersected exactly: they
     * are none the less no collision, as touching is no overlap.
     */
    @Test
    fun atNoThresholdTouchingPartsAreIntersectedExactlyAndAreNoCollision() {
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
        assertEquals(null, touching.collisionOf(touching.pairs.single()))
        assertEquals(1, touching.exact, "asked exactly, at no threshold")
    }

    @Test
    fun aPinSeatedInItsBoreNeedsNeitherMeshNorBoolean() {
        val bore = ProfileLoop.Round(Vec2(4.0, 4.0), 2.0)
        val profile = Profile(Profile.rectangle(8.0, 8.0).outer, listOf(bore))
        val holder = Volume.of(Solids.extrude(profile, Frame.WORLD, 6.0, "holder").orThrow())
        val pin = Volume.of(Solids.cylinder(2.0, 4.0, "pin").orThrow())
        val parts = mapOf(p1 to listOf(holder), p2 to listOf(pin))
        fun at(x: Double) = Interference.candidates(
            document,
            { parts.getValue(it) },
            mapOf(p2 to Transform.translation(Vec3(x, 4.0, 1.0))),
        )
        val seated = at(4.0)
        assertEquals(CollisionAnswer.Compared(null), seated.asked(seated.pairs.single()))
        assertEquals(0, seated.exact)
        val shifted = at(4.5)
        assertNotNull(shifted.collisionOf(shifted.pairs.single()))
        assertEquals(1, shifted.exact)
    }
}
