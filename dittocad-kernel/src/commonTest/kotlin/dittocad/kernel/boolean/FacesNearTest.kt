package dittocad.kernel.boolean

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** An intersection told which faces may come near meets no others, and finds what it finds meeting every face whose box meets. */
class FacesNearTest {
    private val cube = Vec3(10.0, 10.0, 10.0)
    private val one = Solids.box(cube, "one").orThrow()

    // The faces of each whose boxes come within [reach] of [contact], where the two touch: all the faces that come near.
    private fun nearAt(contact: Aabb, target: Body, tool: Body, reach: Double): FacesNear {
        val reaching = { face: Face -> face.bounds.overlaps(contact, reach) }
        val pairs = target.faces.filter(reaching).flatMap { face -> tool.faces.filter(reaching).map { face.name to it.name } }.toSet()
        return FacesNear(reach, pairs, names(target), names(tool))
    }

    // The intersection of [one] and [other], how much it holds, and how many pairs of faces it met.
    private fun met(other: Body, near: FacesNear?): Pair<Double, Long> {
        val before = BooleanWork.pairs
        val made = assertIs<Outcome.Done<Body>>(Booleans.intersect(one, other, near = near) { true })
        return (if (made.value.isEmpty) 0.0 else MassProperties.of(made.value).volume) to BooleanWork.pairs - before
    }

    /**
     * A block turned an eighth of a turn, standing on its upright edge against the cube's side: four of its faces meet
     * the cube's faces' boxes, but only the faces at that edge come near the cube, and only its side.
     */
    @Test
    fun aBlockOnItsEdgeAgainstACubeMeetsOnlyTheFacesAtThatEdgeAndSharesNothing() {
        val half = sqrt(0.5)
        val turned = Frame(Vec3(10.0 + 10 * half, 5.0 - 10 * half, 2.0), Vec3(half, half, 0.0), Vec3(-half, half, 0.0))
        val other = Solids.box(Vec3(10.0, 10.0, 6.0), "other", turned).orThrow()
        val edge = Aabb(Vec3(10.0, 5.0, 2.0), Vec3(10.0, 5.0, 8.0))
        val (whole, everyPair) = met(other, null)
        val (told, nearPairs) = met(other, nearAt(edge, one, other, Booleans.reachOf(one, other)))
        assertEquals(0.0, whole, 1e-9)
        assertEquals(whole, told, 1e-9)
        assertTrue(nearPairs < everyPair, "met $nearPairs pairs of faces told which come near, $everyPair told none")
    }

    /** A cube a third into the other: what both hold is the same, however few pairs of faces they meet. */
    @Test
    fun cubesCrossingShareTheSameMeetingOnlyTheFacesNear() {
        val other = Solids.box(cube, "other", Frame.WORLD.copy(origin = Vec3(7.0, 2.0, 3.0))).orThrow()
        val reach = Booleans.reachOf(one, other)
        // The faces of each that reach into the space both take up, or as far as its walls.
        val inBoth = one.bounds.intersection(other.bounds).grown(reach)
        val pairs = one.faces.filter { it.bounds.overlaps(inBoth) }.flatMap { face ->
            other.faces.filter { it.bounds.overlaps(inBoth) }.map { face.name to it.name }
        }.toSet()
        val near = FacesNear(reach, pairs, names(one), names(other))
        val (whole, _) = met(other, null)
        val (told, _) = met(other, near)
        assertEquals(3.0 * 8.0 * 7.0, whole, 1e-9)
        assertEquals(whole, told, 1e-9)
    }

    /** Told which faces come near within less than the intersection reaches, it meets every pair whose boxes meet. */
    @Test
    fun facesShownNearTooNarrowlyAreNotTaken() {
        val other = Solids.box(cube, "other", Frame.WORLD.copy(origin = Vec3(7.0, 2.0, 3.0))).orThrow()
        val (whole, everyPair) = met(other, null)
        val (narrowly, pairs) = met(other, FacesNear(0.0, emptySet(), names(one), names(other)))
        assertEquals(whole, narrowly, 1e-9)
        assertEquals(everyPair, pairs)
    }

    private fun names(body: Body) = body.faces.mapTo(HashSet()) { it.name }
}
