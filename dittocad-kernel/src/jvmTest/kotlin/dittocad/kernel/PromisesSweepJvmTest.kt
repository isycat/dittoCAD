package dittocad.kernel

import dittocad.kernel.blend.Blends
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every set of edges a user picks on the [PromisedSolids], filleted at a small and a larger radius and held to what a
 * fillet promises. What is still open is counted per solid and radius: a count that rises is a new fault, and one that
 * falls is mended and lowered here.
 */
class PromisesSweepJvmTest {
    @Test
    fun filletsAreWhatTheyPromise() = assertEquals(BROKEN, made.filter { it.second.isNotEmpty() }.groupingBy { it.first }.eachCount())

    @Test
    fun oneExactFaceIsUsedWhereItFits() = assertEquals(BLENDED, made.filter { it.third.isNotEmpty() }.groupingBy { it.first }.eachCount())

    private companion object {
        val made by lazy {
            PromisedSolids.all.flatMap { (name, body) ->
                listOf(0.9, 2.5).flatMap { radius ->
                    PromisedSolids.picks(body).values.mapNotNull { edges ->
                        Blends.fillet(body, edges, radius, "f").orNull()?.let {
                            Triple(
                                "$name, $radius",
                                Promises.ofFillet(
                                    body,
                                    it,
                                    edges.associateWith {
                                        radius
                                    },
                                ),
                                Promises.blended(body, it),
                            )
                        }
                    }
                }
            }
        }

        /** Fillets that stand out of the solid, or whose face a ball of their radius doesn't fit. */
        val BROKEN = mapOf(
            // Six of them a round wider than the wall under it is high, which ends in the wall's foot and leaves no ledge there.
            "low step, 2.5" to 15,
            // One of them a run-out up the walls where the groove's ends stood flat, whose size is no ball's of the radius asked.
            "groove, 2.5" to 3,
            "pocket, uprights 1, 0.9" to 16,
        )

        /** Fillets with a free-form or eased face among theirs: run-outs beside rounded uprights, and corners of rounds. */
        val BLENDED = mapOf(
            "block, uprights 1, 0.9" to 28,
            "block, uprights 3, 0.9" to 28,
            "block, uprights 3, 2.5" to 28,
            "block, uprights 8, 0.9" to 28,
            "block, uprights 8, 2.5" to 28,
            "low step, 2.5" to 1,
            "groove, 2.5" to 3,
            "pocket, uprights 1, 0.9" to 32,
        )
    }
}
