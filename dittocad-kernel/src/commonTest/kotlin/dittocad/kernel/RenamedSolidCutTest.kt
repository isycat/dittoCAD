package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A solid with its faces renamed, as a file's solid named into a part is, shares what was worked out of the faces it
 * renames, and is cut as that solid is: its faces are worked out in pieces of their own, under their own names, never
 * the other solid's faces or pieces named as those. A pocket cut into a renamed ball's dome was refused as meeting itself
 * (RC buggy front suspension, 2026-12-03).
 */
class RenamedSolidCutTest {
    private val radius = 5.0

    // A dome on a disc: half a ball turned about its upright axis, cut off at its middle.
    private val dome: Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(radius, 0.0)),
                    Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        ),
        Frame.WORLD,
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * kotlin.math.PI,
        "dome",
    ).orThrow()

    private val named: Body = dome.renamed { FaceName("P1/${it.value}") }

    @Test
    fun aRenamedSolidsFacesAreWorkedOutUnderTheirOwnNames() {
        // The file's solid worked out first, as opening it does, so what the renamed one shares is there already.
        dome.faces.forEach { it.tiles }
        named.faces.forEach { face ->
            assertTrue(face.tiles.all { it.name == face.name }, "${face.name}: its pieces are named as it is")
            assertTrue(face.tiles.none { tile -> dome.faces.any { it === tile } }, "${face.name}: no piece is the other solid's face")
        }
    }

    @Test
    fun aPocketInARenamedDomeIsCutAsInTheDome() {
        dome.faces.forEach { it.tiles }
        val pocket = Solids.cylinder(radius / 4, radius, "pocket", Frame(Vec3(radius / 2, 0.0, radius / 2), Vec3.X, Vec3.Y)).orThrow()
        val fromDome = Booleans.subtract(dome, pocket, Tolerance.DEFAULT).orThrow()
        val fromNamed = Booleans.subtract(named, pocket, Tolerance.DEFAULT).orThrow()
        assertEquals(fromDome.faces.size, fromNamed.faces.size, "as many faces")
        assertTrue(kotlin.math.abs(fromDome.properties.volume - fromNamed.properties.volume) < 1e-9, "the same volume")
        val kept = fromNamed.faces.map { it.name.value }.filterNot { it.startsWith("pocket") || "pocket" in it }
        assertTrue(kept.all { "P1/" in it }, "the renamed solid's faces keep its names: $kept")
    }
}
