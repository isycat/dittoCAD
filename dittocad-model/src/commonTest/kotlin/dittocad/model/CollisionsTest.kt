package dittocad.model

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Collider
import dittocad.model.evaluation.Collisions
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Parts run into each other found quickly enough to ask at every step of a motion. */
class CollisionsTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    /** Two 10 mm cubes, the second moved [by]. */
    private fun cubes(by: Vec3): Document = Document().updatingPart(p1) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }.addingPart("Other").let { (two, other) ->
        two.updatingPart(other) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
    }.let { Joining.placing(it, mapOf(p2 to Transform.translation(by))) }

    // Each body's mesh made once, as a view keeps the meshes it draws.
    private val made = HashMap<dittocad.kernel.topology.Body, dittocad.kernel.mesh.BodyMesh?>()
    private val meshes = Collisions.Meshes(CHORD) { _, body ->
        made.getOrPut(body) { (Tessellator(CHORD).mesh(body) as? Outcome.Done)?.value }
    }

    private fun bodiesOf(document: Document) = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }

    private fun first(document: Document) = Collisions.first(document, bodiesOf(document), setOf(p2), meshes)

    @Test
    fun cubesHalfIntoEachOtherCollide() {
        assertEquals(p2 to p1, first(cubes(Vec3(5.0, 3.0, 2.0))))
    }

    @Test
    fun cubesFaceToFaceOrApartDoNot() {
        assertNull(first(cubes(Vec3(10.0, 0.0, 0.0))), "touching is no collision")
        assertNull(first(cubes(Vec3(30.0, 0.0, 0.0))))
    }

    @Test
    fun aPairAlreadyCollidingIsLeftOut() {
        val document = cubes(Vec3(5.0, 3.0, 2.0))
        val bodies = bodiesOf(document)
        assertEquals(setOf(setOf(p1, p2)), Collisions.pairs(document, bodies, meshes))
        assertNull(Collisions.first(document, bodies, setOf(p2), meshes, Collisions.pairs(document, bodies, meshes)))
    }

    /** A 10 mm cube and a plate 100 mm square and 0.5 mm thick through it, no corner of either inside the other. */
    private fun plateThroughCube(): Document = Document().updatingPart(p1) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }.addingPart("Plate").let { (two, plate) ->
        two.updatingPart(plate) { it.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "100 mm"), "0.5 mm")).first }
    }.let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(-37.0, -37.0, 3.5)))) }

    @Test
    fun aThinPlateThroughACubeIsFoundByTheirMeshesCrossing() {
        assertEquals(p2 to p1, first(plateThroughCube()))
    }

    @Test
    fun aCubeWhollyInsideABlockCollides() {
        val document = Document().updatingPart(p1) {
            it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "40 mm")).first
        }.addingPart("Inner").let { (two, inner) ->
            two.updatingPart(inner) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
        }.let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(15.0, 15.0, 15.0)))) }
        assertEquals(p2 to p1, first(document))
    }

    @Test
    fun aPinInAHoleOfItsOwnSizeAndCubesFaceToFaceDoNotCollideByTheirMeshes() {
        val block = Document().updatingPart(p1) { part ->
            part.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first.adding(
                "hole",
                ExtrudeFeature(
                    ProfileDefinition.Circle("5 mm"),
                    "20 mm",
                    origin = listOf("10 mm", "10 mm", "-5 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        }.addingPart("Pin").let { (two, pin) ->
            two.updatingPart(pin) {
                it.adding(
                    "pin",
                    ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("10 mm", "10 mm", "-10 mm")),
                ).first
            }
        }
        assertNull(first(block), "the pin's mesh and the hole's differ within their tolerance")
        assertNull(first(cubes(Vec3(10.0, 0.0, 0.0))), "touching is no collision")
    }

    @Test
    fun partsWhoseBoxesDoNotMeetCompareNoTriangles() {
        val before = Collisions.trianglePairsAsked
        assertNull(first(cubes(Vec3(30.0, 0.0, 0.0))))
        assertTrue(Collisions.trianglePairsAsked == before)
    }

    /**
     * A step of a cube moved among [count] cubes standing apart in a row tests as many boxes, triangles and points
     * whether 10 or 1,000 others stand there: only what is near what moves is looked at.
     */
    private fun workOfAStepAmong(count: Int): List<Long> {
        val cube = { name: String ->
            { part: dittocad.model.document.Part ->
                part.adding(name, ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
            }
        }
        var document = Document().updatingPart(p1, cube("cube"))
        val parts = (1..count).map { at ->
            document.addingPart("Cube $at").let { (next, id) ->
                document = next.updatingPart(id, cube("cube"))
                id
            }
        }
        document =
            Joining.placing(
                document,
                parts.withIndex().associate { (at, id) ->
                    id to Transform.translation(Vec3(20.0 * (at + 1), 0.0, 0.0))
                },
            )
        val solid = Evaluator().evaluate(document.part(p1)).bodies.values
        val collider = Collider(document, { solid }, meshes)
        val before = listOf(Collisions.boxesTested, Collisions.trianglePairsAsked, Collisions.pointsAsked)
        // The first cube moved half into the second.
        assertEquals(
            p1 to parts[0],
            collider.first(Joining.placing(document, mapOf(p1 to Transform.translation(Vec3(15.0, 0.0, 0.0)))), setOf(p1)),
        )
        return listOf(Collisions.boxesTested, Collisions.trianglePairsAsked, Collisions.pointsAsked).zip(before) { now, was -> now - was }
    }

    @Test
    fun aStepAsksAsMuchAmongTenOrAThousandPartsBarTheirTreesDepth() {
        val (few, many) = workOfAStepAmong(TEN) to workOfAStepAmong(THOUSAND)
        assertEquals(few.drop(1), many.drop(1), "the same triangles and points asked")
        // Boxes: down a tree one level deeper for each doubling of the parts, never each part's.
        assertTrue(
            many[0] <= few[0] * ln(THOUSAND + 1.0) / ln(TEN + 1.0) * 2,
            "${many[0]} boxes tested among $THOUSAND, ${few[0]} among $TEN",
        )
    }

    private companion object {
        const val CHORD = 0.02
        const val TEN = 10
        const val THOUSAND = 1000
    }
}
