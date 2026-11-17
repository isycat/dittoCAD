package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.fail

/**
 * A round rolled anew along a middle line with no closed form, as the cup's rounds between a moved flat and the rounds
 * beside it are: a plate rounded into a chamfered peg lying sunk in it, its top pulled up. The round along the
 * chamfer's cone runs between the plate and a cone whose axis lies along the plate, so its middle line, where their
 * offsets meet, is a hyperbola, traced. The move was refused, the middle line "of another kind"; the rounds on the cone
 * then met the round on the peg's end by a search of the whole region, which ended where the two touch, at the plate.
 * Pulled up, the plate is as the same peg rounded into a plate that much thicker.
 */
class TracedRoundMoveTest {
    private fun peg(plate: Double): Body {
        val bar = cylinder(PEG, LENGTH, Frame(Vec3(-LENGTH / 2, 20.0, AXIS), Vec3.Y, Vec3.Z), "bar")
        val tip = Blends.chamfer(bar, Blends.edgesBetween(bar, FaceName("bar.top"), FaceName("bar.side0")), CHAMFER, "tip").orThrow()
        val joined = Booleans.union(box(40.0, 40.0, plate, Vec3(-20.0, 0.0, 0.0), "plate"), tip).orThrow()
        val top = joined.faces.first { it.name.value == "plate.top" }.edges.toSet()
        val junction = joined.faces.filterNot { it.name.value.startsWith("plate") }.flatMap { it.edges }.filter { it in top }.distinct()
        return Blends.fillet(joined, junction, ROUND, "r").orThrow()
    }

    @Test
    fun aPlateRoundedIntoAChamferedPegLyingInItMovesWithItsRoundRolledAnew() {
        val moved = when (val made = Shells.moveFace(peg(PLATE), FaceName("plate.top"), BY)) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> fail(made.failure.message)
        }
        val want = MassProperties.of(peg(PLATE + BY)).volume
        assertNear(want, checkedProperties(moved).volume, relative = 1e-9, what = "the plate pulled up:")
    }
}

private const val PEG = 4.0
private const val LENGTH = 20.0
private const val AXIS = 7.0
private const val CHAMFER = 1.5
private const val PLATE = 5.0
private const val ROUND = 1.0
private const val BY = 0.3
