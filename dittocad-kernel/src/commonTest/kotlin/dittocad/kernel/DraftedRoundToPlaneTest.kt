package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test

/**
 * A block with one of its top edges rounded, and the round drafted about the block's top: it lies along the top there,
 * so it is drafted to a plane.
 */
class DraftedRoundToPlaneTest {
    private val body = run {
        val block = box(SIZE, SIZE, HEIGHT)
        val edge = block.edges.single { it.curve is Line && it.midpoint.distanceTo(Vec3(SIZE / 2, 0.0, HEIGHT)) < 1e-9 }
        Blends.fillet(block, listOf(edge), ROUND, "round").orThrow()
    }

    /**
     * The plane leans out from the round's upper edge, so all of the round lies outside it and is cut away, down to
     * the level the round runs into the block's side at: the side stays as it was. A section of what is taken is the
     * quarter disc less the sliver between the plane and the upright.
     */
    @Test
    fun theRoundIsCutAlongThePlaneDownToTheSideItRunsInto() {
        val round = body.faces.single { it.surface is Cylinder }
        val neutral = Frame(Vec3(0.0, 0.0, HEIGHT), Vec3.X, Vec3.Y)
        val drafted = Shells.draft(body, setOf(round.name), ANGLE, neutral).orThrow()
        val taken = SIZE * (PI * ROUND * ROUND / 4 - ROUND * ROUND * tan(ANGLE) / 2)
        assertNear(checkedProperties(body).volume - taken, checkedProperties(drafted).volume, 1e-9, "the round cut away along the plane:")
    }

    private companion object {
        const val SIZE = 20.0
        const val HEIGHT = 10.0
        const val ROUND = 2.0
        const val ANGLE = PI / 60
    }
}
