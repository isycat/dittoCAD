package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A gear's tooth, its flank a round face standing on the root's cylinder, with a shallow cone bevelling its top's outer rim: the
 * edge between bevel and flank stops at a kink where the flat top begins. Its chamfer cuts on across the flat top, which lies under
 * the cone carried on, and ends on the root.
 */
class ChamferPastAKinkTest {
    private fun tooth(): Body {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(TIP, 0.0), Vec2(TIP, HEIGHT - DROP), Vec2(FLAT, HEIGHT), Vec2(0.0, HEIGHT))
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val blank = Solids.revolve(Profile.polygon(outline), upright, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "blank").orThrow()
        val root = Solids.cylinder(ROOT, HEIGHT, "root", Frame.WORLD).orThrow()
        val flank = Solids.cylinder(FLANK, HEIGHT, "flank", Frame(Vec3(3.6, 7.6, 0.0), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.intersect(blank, Booleans.union(root, flank).orThrow()).orThrow()
    }

    private fun Body.cylinders(radius: Double): List<Face> = faces.filter { (it.surface as? Cylinder)?.radius == radius }

    @Test
    fun aBevelsEdgeIsChamferedOnAcrossTheTopToTheRoot() {
        val body = tooth()
        val bevel = body.faces.single { it.surface is Cone }
        val edge = body.cylinders(FLANK).flatMap { it.edges }.filter { it in bevel.edges }.maxBy { it.midpoint.x }
        val made = Blends.chamfer(body, listOf(edge), SIZE, "chamfer").orThrow()
        val before = checkedProperties(body)
        val after = checkedProperties(made)
        val cut = made.faces.single { face -> body.faces.none { it.name == face.name } }
        assertEquals(body.faces.map { it.name }.toSet() + cut.name, made.faces.map { it.name }.toSet(), "every face keeps its name")
        assertEquals(body.faces.size + 1, made.faces.size, "the chamfer's face alone is new")
        assertTrue(made.cylinders(ROOT).any { it in made.facesBeside(cut) }, "it ends on the root")
        assertTrue(after.volume < before.volume, "it takes some of the tooth away")
    }

    private companion object {
        const val TIP = 8.5
        const val FLAT = 7.5
        const val DROP = 0.176
        const val HEIGHT = 6.0
        const val ROOT = 6.25
        const val FLANK = 7.0
        const val SIZE = 0.5
    }
}
