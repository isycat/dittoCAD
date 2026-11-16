package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertTrue

private const val INSIDE_OUT = "a shell is inside out"

/**
 * A solid of two lumps that overlap, as a bearing's shield a file writes pressed a little into its ring: each shell
 * faces outward, though a point of one lies inside the other. Its orientation was told by a ray counting both shells'
 * faces, and from a point of one inside the other it counted one too many: two bearings of a public RC buggy file were
 * found inside out (report 405). Each shell is told by its own faces; facing in, it is a void only where another holds
 * it whole.
 */
class OverlappingLumpsTest {
    private fun box(size: Double, at: Vec3, name: String) = Solids.box(Vec3(size, size, size), name, Frame(at, Vec3.X, Vec3.Y)).orThrow()

    private fun turned(body: Body) = body.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }

    private fun insideOut(body: Body) = BodyCheck.findings(body).map { it.message }.filter { INSIDE_OUT in it }

    @Test
    fun twoLumpsThatOverlapFaceOutward() {
        val body = Body(box(10.0, Vec3.ZERO, "a").faces + box(6.0, Vec3(2.0, 2.0, -1.0), "b").faces)
        assertTrue(insideOut(body).isEmpty(), "${insideOut(body)}")
    }

    @Test
    fun aVoidHeldWholeFacesIn() {
        val body = Body(box(10.0, Vec3.ZERO, "a").faces + turned(box(4.0, Vec3(3.0, 3.0, 3.0), "void")))
        assertTrue(insideOut(body).isEmpty(), "${insideOut(body)}")
    }

    /**
     * A lump resting in a void, touching its walls, as a bearing's balls touch the races of the cavity the file writes
     * between its rings: held by the solid and by the void, it faces outward. The point it was told by lay on the
     * void's wall, and the void was not counted as holding it: the balls of the RC buggy file's bearings were found
     * inside out.
     */
    @Test
    fun aLumpRestingInAVoidFacesOutward() {
        val lump = Solids.box(Vec3(6.0, 6.0, 3.0), "lump", Frame(Vec3(2.0, 2.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Body(box(10.0, Vec3.ZERO, "a").faces + turned(box(6.0, Vec3(2.0, 2.0, 2.0), "void")) + lump.faces)
        assertTrue(insideOut(body).isEmpty(), "${insideOut(body)}")
    }

    @Test
    fun aShellFacingInThatNoneHoldsIsInsideOut() {
        val body = Body(box(10.0, Vec3.ZERO, "a").faces + turned(box(4.0, Vec3(8.0, 3.0, 3.0), "half out")))
        assertTrue(insideOut(body).isNotEmpty(), "a shell facing in, half outside the other, is found")
    }
}
