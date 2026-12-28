package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FilletTail
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilletTailTest {
    private fun plate(): Body {
        val start = Vec2(0.0, 0.0)
        val path = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(30.0, 0.0)),
                Segment.LineTo(Vec2(30.0, 6.0)),
                Segment.ArcTo(Vec2(25.0, 5.0), Vec2(25.0, 18.0), false),
                Segment.LineTo(Vec2(0.0, 5.0)),
                Segment.LineTo(start),
            ),
        )
        return Solids.extrude(Profile(path), Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 60.0, "plate").orThrow()
    }

    private fun post(rounded: Boolean): Body {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "post").orThrow()
        if (!rounded) return block
        val upright = block.edges.single { it.midpoint == Vec3(40.0, 30.0, 10.0) }
        return Blends.fillet(block, listOf(upright), 6.0, "upright").orThrow()
    }

    private fun foot(rounded: Boolean): Body {
        val joined = Booleans.union(plate(), post(rounded)).orThrow()
        val edges = joined.edges.filter { edge ->
            val at = edge.midpoint
            at.x in 34.0..40.0 && at.y > 0.0 && at.y < 30.0 && at.z in 5.0..6.0
        }
        assertEquals(if (rounded) 3 else 2, edges.size, "the wall's foot on the flat and the rising part of the plate")
        return Blends.fillet(joined, edges, 1.0, "foot").orThrow()
    }

    @Test
    fun deletingAnUprightRoundCarriesTheFootFilletToTheBackOfThePlate() {
        val made = foot(rounded = true)
        val upright = made.faces.single { (it.surface as? Cylinder)?.radius == 6.0 }
        val deleted = Heals.deleteFaces(made, setOf(upright.name)).orThrow()
        val sharp = foot(rounded = false)
        assertEquals(emptyList(), BodyCheck.findings(deleted))
        assertEquals(sharp.properties.volume, deleted.properties.volume, 1e-6)
        assertEquals(sharp.faces.size, deleted.faces.size)
        val before = made.faces.mapTo(mutableSetOf()) { it.name }
        assertTrue(deleted.faces.all { face -> face.origins.any { it in before } })
    }

    @Test
    fun onlyEdgesAtTheOpenEndsAreRead() {
        val was = foot(rounded = true)
        val upright = was.faces.single { (it.surface as? Cylinder)?.radius == 6.0 }
        val missing = Rounds.withSwept(was).filter { upright.name in it.sides.first || upright.name in it.sides.second }
        val flat = Booleans.union(plate(), post(rounded = false)).orThrow()
        val wall = flat.faces.single { face -> face.edges.all { it.midpoint.x == 40.0 } }
        val base = wall.edges.single { it.midpoint.z == 5.0 }
        val rising = wall.edges.single { it.curve is Circle }
        fun reads(count: Int): Int {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (80.0 + 2.0 * i), "other$i") }
            val stock = Body(flat.faces + others.flatMap { it.faces })
            var visits = 0
            val tail = FilletTail(was, stock, Tolerance.DEFAULT) { vertex ->
                stock.edgesEnding(vertex).also { visits += it.size }
            }
            assertEquals(listOf(rising), tail.continued(listOf(base), missing))
            return visits
        }
        val local = reads(10)
        assertTrue(local > 0)
        assertEquals(local, reads(1000))
    }
}
