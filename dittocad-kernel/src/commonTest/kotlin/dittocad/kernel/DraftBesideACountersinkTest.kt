package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.coneSolid
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A square pocket with a bore through its floor and a countersink about its mouth, stopped on a flat a little below
 * where it first cuts the pocket's walls: a strip of that flat is left at its foot in each wall.
 */
class DraftBesideACountersinkTest {
    private val block = box(SIZE, SIZE, TOP, Vec3(-SIZE / 2, -SIZE / 2, 0.0))
    private val about = Cone(Frame(Vec3(0.0, 0.0, TOP), Vec3.X, Vec3.Y), RIM, 1.0)
    private val cone = checkNotNull(coneSolid(about, block.bounds, SIZE, "cone", Tolerance.DEFAULT))
    private val body = listOf(
        box(2 * WALL, 2 * WALL, SIZE, Vec3(-WALL, -WALL, FLOOR), "pocket"),
        Booleans.intersect(cone, box(SIZE, SIZE, SIZE, Vec3(-SIZE / 2, -SIZE / 2, FOOT), "above")).orThrow(),
        cylinder(BORE, SIZE),
    ).fold(block) { left, tool -> less(left, tool) }

    private fun less(left: Body, tool: Body) = Booleans.subtract(left, tool).orThrow()

    /** Drafted, the wall fills the pocket and the bore up to its plane, flush below; the cone runs on across the strip. */
    @Test
    fun aWallBesideACountersinkFillsThePocketAndTheBoreFlush() {
        val wall = body.faces.filter { it.surface is Plane && abs(it.bounds.center.x - WALL) < HALF }.maxBy { it.bounds.size.z }
        val drafted = Shells.draft(body, setOf(wall.name), ANGLE, Frame(Vec3(0.0, WALL, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val far = 2 * WALL * tan(ANGLE)
        val outline = Profile.polygon(listOf(Vec2(WALL, -WALL), Vec2(WALL, WALL), Vec2(WALL - far, -WALL)))
        val wedge = Solids.extrude(outline, Frame.WORLD, TOP, "wedge").orThrow()
        val beside = Booleans.intersect(cone, box(SIZE, 2 * WALL, SIZE, Vec3(1.0, -WALL, 0.0), "beside")).orThrow()
        val wanted = less(Booleans.union(body, wedge).orThrow(), beside)
        assertNear(checkedProperties(wanted).volume, checkedProperties(drafted).volume, 1e-9, "filled to the drafted plane:")
        assertEquals(wanted.faces.size, drafted.faces.size)
    }

    private companion object {
        const val SIZE = 40.0
        const val TOP = 10.0
        const val WALL = 6.75
        const val FLOOR = 4.0
        const val RIM = 7.75
        const val FOOT = 9.02
        const val BORE = 4.5
        const val ANGLE = PI / 9
        const val HALF = 0.5
    }
}
