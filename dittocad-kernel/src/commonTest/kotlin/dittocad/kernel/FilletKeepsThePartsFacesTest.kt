package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The clean-up after a fillet takes off the ends of its cutter, never a face the part had before. */
class FilletKeepsThePartsFacesTest {
    @Test
    fun aSlopedWallMergedWithTheCuttersEndStays() {
        val (part, bend) = slopedWallOverARound()
        // The names decide which one a merged face keeps, so one comes before the part's own and one after.
        for (name in listOf("a", "z")) {
            val made = Blends.filletMade(part, listOf(bend), 0.5, name).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(made).map { it.message })
            val removed = volume(part) - volume(made)
            assertTrue(removed > 0.0 && removed < 0.5, "fillet $name rounds an edge by 0.5 but removed $removed")
        }
    }

    /** A floor rounded into a wall below a round ceiling, ending at a wall that leans one way below and another above. */
    private fun slopedWallOverARound(): Pair<Body, Edge> {
        val outline = listOf(Vec2(-10.0, -10.0), Vec2(20.0, -10.0), Vec2(20.0, 0.0), Vec2(0.0, 0.0), Vec2(0.0, 11.0), Vec2(-10.0, 11.0))
        val block = prism(outline, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 20.0, "block")
        val root = block.edges.filter { it.midpoint.distanceTo(Vec3(10.0, 0.0, 0.0)) < 1e-9 }
        val rounded = Blends.fillet(block, root, 2.0, "root").orThrow()
        val (below, above) = tan(26 * PI / 180) to tan(10 * PI / 180)
        val slopes =
            listOf(Vec2(5.0 - 12 * below, -12.0), Vec2(40.0, -12.0), Vec2(40.0, 14.0), Vec2(5.0 + 14 * above, 14.0), Vec2(5.0, 0.0))
        val keep = prism(slopes, Frame(Vec3(0.0, 40.0, 0.0), Vec3.X, Vec3.Z), 80.0, "keep")
        val ceiling = Booleans.subtract(cylinder(2.5, 60.0, Frame.fromZ(Vec3(-10.0, -2.5, 2.0), Vec3.X), "roof"), keep).orThrow()
        val low = Booleans.subtract(box(60.0, 40.0, 14.0, Vec3(-10.0, -4.5, -12.0), "low"), keep).orThrow()
        val part = Booleans.subtract(Booleans.subtract(rounded, ceiling).orThrow(), low).orThrow()
        val bend = part.edges.single { e ->
            val names = part.facesOn(e).map { it.name.value }
            names.any { it.startsWith("root") } && names.any { it.startsWith("keep") }
        }
        return part to bend
    }

    private fun prism(outline: List<Vec2>, frame: Frame, height: Double, name: String): Body =
        Solids.extrude(Profile.polygon(outline), frame, height, name).orThrow()

    private fun volume(body: Body) = checkedProperties(body).volume
}
