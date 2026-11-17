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
import dittocad.model.evaluation.Collisions
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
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

    private fun first(document: Document) = Collisions.first(document, { Evaluator().evaluate(document.part(it)).bodies.values }, setOf(p2))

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
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        assertEquals(setOf(setOf(p1, p2)), Collisions.pairs(document, bodies))
        assertNull(Collisions.first(document, bodies, setOf(p2), Collisions.pairs(document, bodies)))
    }

    /** [first] of [document] with the parts' meshes asked too, made within [CHORD] millimetres. */
    private fun firstMeshed(document: Document): Pair<PartId, PartId>? {
        val bodies = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }
        val meshes = Collisions.Meshes(CHORD) { _, body -> (Tessellator(CHORD).mesh(body) as? Outcome.Done)?.value }
        return Collisions.first(document, bodies, setOf(p2), meshes = meshes)
    }

    /** A 10 mm cube and a plate 100 mm square and 0.5 mm thick through it, between every point [Collisions] asks of either. */
    private fun plateThroughCube(): Document = Document().updatingPart(p1) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }.addingPart("Plate").let { (two, plate) ->
        two.updatingPart(plate) { it.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "100 mm"), "0.5 mm")).first }
    }.let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(-37.0, -37.0, 3.5)))) }

    @Test
    fun aThinPlateThroughACubeBetweenThePointsAskedIsFoundByTheirMeshesCrossing() {
        val document = plateThroughCube()
        assertNull(first(document), "no point asked of either lies inside the other")
        assertEquals(p2 to p1, firstMeshed(document))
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
        assertNull(firstMeshed(block), "the pin's mesh and the hole's differ within their tolerance")
        assertNull(firstMeshed(cubes(Vec3(10.0, 0.0, 0.0))), "touching is no collision")
    }

    @Test
    fun partsWhoseBoxesDoNotMeetCompareNoTriangles() {
        val before = Collisions.trianglePairsAsked
        assertNull(firstMeshed(cubes(Vec3(30.0, 0.0, 0.0))))
        assertTrue(Collisions.trianglePairsAsked == before)
    }

    private companion object {
        const val CHORD = 0.02
    }
}
