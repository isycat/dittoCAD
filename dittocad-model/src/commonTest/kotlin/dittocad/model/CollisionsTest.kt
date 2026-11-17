package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Collisions
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
