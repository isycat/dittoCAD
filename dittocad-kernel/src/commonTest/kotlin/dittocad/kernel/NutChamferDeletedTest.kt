package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A hex nut whose chamfer's circle just touches the flats: one corner's piece of the chamfer deleted leaves that corner sharp. */
class NutChamferDeletedTest {
    @Test
    fun aDeletedPieceLeavesItsCornerSharpWhereverTheNutLies() {
        val across = 6.5
        val corner = across / cos(PI / 6)
        val hex = Solids.extrude(
            Profile.polygon(List(6) { Vec2(corner * cos(PI / 3 * it), corner * sin(PI / 3 * it)) }),
            Frame.WORLD,
            6.5,
            name = "hex",
        ).orThrow()
        val turned = Solids.revolve(
            Profile.polygon(
                listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 6.5 - 3.5 * tan(PI / 6)), Vec2(across, 6.5), Vec2(0.0, 6.5)),
            ),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "turned",
        ).orThrow()
        val nut = Booleans.intersect(hex, turned).orThrow()
        val pieces = nut.faces.filter { it.surface is Cone }.map { it.name }
        assertEquals(6, pieces.size)
        val whole = volume(hex)
        val piece = (whole - volume(nut)) / 6
        for (by in PLACES) {
            val there = Body(nut.transformed(by).faces.map { Face(it.surface, it.forward, it.loops, it.name, it.origins) })
            for (name in pieces) {
                val made = Heals.deleteFaces(there, setOf(name)).orThrow()
                assertNear(volume(nut) + piece, volume(made), relative = 1e-6, what = "$name")
                assertEquals(emptyList(), BodyCheck.findings(made), "$name")
            }
        }
    }

    private fun volume(body: Body) = MassProperties.of(body).volume

    private companion object {
        val PLACES = listOf(
            Transform.IDENTITY,
            Transform.rotation(Vec3(3.0, 1.0, 2.0), 0.7, Vec3(1.0, 2.0, 0.5).normalized()),
            Transform.reflection(Vec3.ZERO, Vec3.X),
        )
    }
}
