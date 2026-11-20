package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Several faces' handles pulled as one: each face's own numbers move by the same distance, nothing else (pure, no session). */
class PulledTogetherTest {
    private fun handle(length: Double, vararg terms: Term, reach: ClosedFloatingPointRange<Double>? = null, locked: String? = null) =
        Handle("Distance", Vec3.ZERO, Vec3.Z, length, Moves.Numbers(terms.toList()), reach = reach, locked = locked)

    private val a = FeatureId("F1")
    private val b = FeatureId("F2")
    private fun size(of: FeatureId) = Target.Of(of, Target.Size(SizeField.DISTANCE))

    @Test
    fun eachFaceMovesByItsOwnNumberAsFarAsTheOneDragged() {
        val first = handle(20.0, Term(size(a), 20.0, 1.0))
        val second = handle(40.0, Term(size(b), 40.0, 1.0))
        val changes = pulledTogether(listOf(first to a, second to b)).drag(25.0)
        assertEquals(listOf(Change(size(a), "25 mm"), Change(size(b), "45 mm")), changes)
    }

    @Test
    fun twoFacesOfOneFeatureMoveItsNumberByBoth() {
        // A block's top (its distance) and bottom (its distance and its origin) both pulled out 2: 4 taller, 2 lower.
        val origin = Target.Of(a, Target.Origin(2))
        val top = handle(20.0, Term(size(a), 20.0, 1.0))
        val bottom = handle(20.0, Term(size(a), 20.0, 1.0), Term(origin, 0.0, -1.0))
        assertEquals(listOf(Change(size(a), "24 mm"), Change(origin, "-2 mm")), pulledTogether(listOf(top to a, bottom to a)).drag(22.0))
    }

    @Test
    fun aParameterTwoFeaturesShareMovesOnce() {
        val shared = Target.Parameter("t")
        val changes = pulledTogether(listOf(handle(10.0, Term(shared, 10.0, 1.0)) to a, handle(10.0, Term(shared, 10.0, 1.0)) to b))
            .drag(13.0)
        assertEquals(listOf(Change(shared, "13 mm")), changes)
    }

    @Test
    fun itGoesOnlyAsFarAsEveryFaceCanAndIsLockedWhereAnyIs() {
        val first = handle(20.0, Term(size(a), 20.0, 1.0), reach = 0.0..100.0)
        val second = handle(5.0, Term(size(b), 5.0, 1.0), reach = 1.0..8.0)
        val together = pulledTogether(listOf(first to a, second to b))
        assertEquals(16.0..23.0, together.reach)
        assertNull(pulledTogether(listOf(first to a, handle(5.0, Term(size(b), 5.0, 1.0), locked = "t") to b)).drag(21.0))
    }
}
