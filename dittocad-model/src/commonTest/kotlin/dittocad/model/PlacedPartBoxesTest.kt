package dittocad.model

import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.evaluation.Collider
import dittocad.model.evaluation.Collisions
import dittocad.model.evaluation.EditedMap
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.PlacedPartBoxes
import dittocad.model.evaluation.SnapScope
import dittocad.model.evaluation.Volume
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The parts' boxes a drag looks up, kept from one drag to the next: found again only for the parts placed otherwise or
 * made anew since, and in every way the boxes found from nothing, so what snapping and the collision lookups find near a
 * part is the same (scoping is performance only).
 */
class PlacedPartBoxesTest {
    private val cube: Body = (Solids.box(Vec3(10.0, 10.0, 10.0), "cube") as Outcome.Done).value
    private val bar: Body = (Solids.box(Vec3(30.0, 4.0, 4.0), "bar") as Outcome.Done).value

    // Each body's mesh made once, as a view keeps the meshes it draws.
    private val meshed = HashMap<Body, dittocad.kernel.mesh.BodyMesh?>()
    private val meshes = Collisions.Meshes(CHORD) { _, body ->
        meshed.getOrPut(body) { (Tessellator(CHORD).mesh(body) as? Outcome.Done)?.value }
    }

    private fun at(random: Random): Transform = Transform.rotation(Vec3.Z, random.nextDouble(0.0, TURN), Vec3(0.0, 0.0, 0.0))
        .let { Transform.translation(Vec3(random.nextDouble(0.0, SPREAD), random.nextDouble(0.0, SPREAD), 0.0)) after it }

    /** What the parts were made as: an object for each part, a part made anew a new one, and its volumes. */
    private class Made(val token: Any, val bodies: List<Volume>)

    @Test
    fun boxesKeptFromDragToDragAreTheBoxesFoundFromNothingAndFindTheSameNearParts() {
        val random = Random(SEED)
        val parts = (1..PARTS).map { Part(PartId("P$it"), "Part $it") }
        val start = Joining.placing(Document(parts = parts, nextPart = PARTS + 1), parts.associate { it.id to at(random) })
        var made: EditedMap<PartId, Made> = EditedMap.of(parts.associate { it.id to Made(Any(), listOf(Volume.of(cube))) })
        var document = start
        var kept = PlacedPartBoxes.of(document, { made.getValue(it).bodies }, { made.getValue(it).token }, made)
        assertEquals(PARTS, kept.partsLookedAt, "every part looked at the first time")
        // Where the places were made whole again since ([EditedMap]), what changed is not known: every part is looked at,
        // once for as many places changed as an eighth of the parts.
        var whole = 0
        repeat(DRAGS) { drag ->
            // A drag's steps place a few parts, each step from the last; an edit between drags makes one part anew.
            val moved = parts.shuffled(random).take(1 + drag % 3).map { it.id }
            repeat(STEPS) { document = Joining.placing(document, moved.associateWith { at(random) }) }
            val remade = parts[random.nextInt(PARTS)].id
            made = made.edited(mapOf(remade to Made(Any(), listOf(Volume.of(if (drag % 2 == 0) bar else cube)))))
            val bodiesOf = { id: PartId -> made.getValue(id).bodies }
            val tokenOf = { id: PartId -> made.getValue(id).token }
            kept = PlacedPartBoxes.of(document, bodiesOf, tokenOf, made, kept)
            val fresh = PlacedPartBoxes.of(document, bodiesOf, tokenOf, made)
            val changed = (moved + remade).toSet().size
            if (kept.partsLookedAt ==
                PARTS
            ) {
                whole++
            } else {
                assertEquals(changed, kept.partsLookedAt, "only the parts changed looked at, drag $drag")
            }
            parts.forEach { part ->
                assertEquals(fresh[part.id]?.box, kept[part.id]?.box, "${part.id}'s box after drag $drag")
                val box = assertNotNull(fresh[part.id]).box
                assertEquals(near(fresh, box), near(kept, box), "the parts near ${part.id} after drag $drag")
            }
            val dragged = moved.first()
            val (scopeKept, scopeFresh) = listOf(kept, fresh).map { SnapScope(document, bodiesOf, dragged, it) }
            val reach = assertNotNull(fresh[dragged]).box
            assertEquals(
                scopeFresh.bodiesNear(document, reach, REACH, moved).map { it.part to it.bodyIndex },
                scopeKept.bodiesNear(document, reach, REACH, moved).map { it.part to it.bodyIndex },
                "what the part dragged may snap to after drag $drag",
            )
            val everyPart = parts.mapTo(HashSet()) { it.id }
            val (collisionKept, collisionFresh) = listOf(kept, fresh).map {
                Collider(document, bodiesOf, meshes, it).pairs(document, everyPart)
            }
            assertEquals(collisionFresh, collisionKept, "the parts in each other's space after drag $drag")
            assertEquals(collisionFresh, Collider(document, bodiesOf, meshes).pairs(document, everyPart), "as a collider found them alone")
        }
        assertTrue(whole <= DRAGS / 3, "every part looked at in $whole of $DRAGS drags")
    }

    private fun near(boxes: PlacedPartBoxes, box: Aabb): Set<PartId> = HashSet<PartId>().also { found ->
        boxes.overlapping(box, REACH) { part, _ -> found += part }
    }

    private companion object {
        const val SEED = 26
        const val PARTS = 60
        const val DRAGS = 12
        const val STEPS = 4
        const val SPREAD = 120.0
        const val TURN = 6.283185307179586
        const val REACH = 2.0
        const val CHORD = 0.05
    }
}
