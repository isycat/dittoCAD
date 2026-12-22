package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.OutwardShells
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShellSpindleAndOpeningTest {
    @Test
    fun openingATangentEndPreservesTheOuterRound() {
        val radius = 3.0
        val height = 8.0
        val round = 0.75
        val wall = 0.5
        fun top(body: Body) = body.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        fun rounded(extra: Double): Body {
            val frame = Frame(Vec3.Z * -extra, Vec3.X, Vec3.Y)
            val stock = cylinder(radius + extra, height + 2 * extra, frame)
            val side = stock.faces.single { it.surface is Cylinder }
            val rim = Blends.edgesBetween(stock, top(stock).name, side.name)
            return Blends.fillet(stock, rim, round + extra, "rim").orThrow()
        }
        val stock = rounded(0.0)
        val outside = rounded(wall)
        val mouth = setOf(top(stock).name)
        val bore = radius - round
        val expected = checkedProperties(outside).volume - checkedProperties(stock).volume - PI * bore * bore * wall
        listOf(
            DeMorganShell.outward(stock, wall, mouth, "wall", Tolerance.DEFAULT),
            DeMorganShell.openClosedOutside(stock to outside, wall, mouth, "open", Tolerance.DEFAULT),
        ).forEach { made ->
            val shell = assertNotNull(made)
            assertNear(expected, checkedProperties(shell).volume)
            assertNear(height + wall, shell.bounds.max.z)
            assertEquals(1, shell.shells.size)
            assertEquals(emptyList(), newCreases(stock, shell))
        }
        val both = stock.faces.filter { it.surface is Plane }.mapTo(mutableSetOf()) { it.name }
        val through = assertNotNull(DeMorganShell.openClosedOutside(stock to outside, wall, both, "both", Tolerance.DEFAULT))
        assertNear(expected - PI * (radius + wall) * (radius + wall) * wall, checkedProperties(through).volume)
        assertNear(0.0, through.bounds.min.z)
        assertNear(height + wall, through.bounds.max.z)
    }

    private fun newCreases(before: Body, after: Body): List<Double> {
        val oldEdges = before.edges.toSet()
        val fof = after.facesOf
        return after.edges.mapNotNull { edge ->
            if (edge in oldEdges) return@mapNotNull null
            val faces = fof[edge].orEmpty()
            if (faces.size != 2) return@mapNotNull null
            val p = edge.midpoint
            val deg = acos((faces[0].normalAt(p) dot faces[1].normalAt(p)).coerceIn(-1.0, 1.0)) * 180.0 / PI
            deg.takeIf { it in 0.5..10.0 }
        }
    }

    /** A convex torus fillet whose outward offset crosses the revolution axis clips cleanly to the axis without failing. */
    @Test
    fun aConvexSpindleTorusOutwardShellClipsCleanlyAtTheAxis() {
        val boss = cylinder(2.0, 6.0)
        val top = boss.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val wall = boss.faces.single { it.surface is Cylinder }
        val rim = Blends.edgesBetween(boss, top.name, wall.name)
        val filleted = Blends.fillet(boss, rim, 1.5, "fil").orThrow()
        val bottom = filleted.faces.filter { it.surface is Plane }.minBy { it.bounds.center.z }
        val openShelled = OutwardShells.shell(filleted, 0.8, setOf(bottom.name), "s").orThrow()
        assertEquals(1, openShelled.shells.size, "open outward spindle-torus shell is a single solid")
        assertTrue(checkedProperties(openShelled).volume > 0.0)
        assertEquals(emptyList(), newCreases(filleted, openShelled), "open outward spindle-torus shell should have no creases")
        val closedShelled = OutwardShells.shell(filleted, 0.8, emptySet(), "s").orThrow()
        assertEquals(2, closedShelled.shells.size, "closed outward spindle-torus shell has outer and inner shells")
        assertTrue(checkedProperties(closedShelled).volume > 0.0)
        assertEquals(emptyList(), newCreases(filleted, closedShelled), "closed outward spindle-torus shell should have no creases")
    }

    /** Opening the flat end of a filleted tapered cone avoids creating a shallow opening crease against the leaning wall. */
    @Test
    fun anInwardShellOpenedAtAFilletedTaperedEndHasNoOpeningCrease() {
        val trapezoid = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(Segment.LineTo(Vec2(10.0, 0.0)), Segment.LineTo(Vec2(9.0, 12.0)), Segment.LineTo(Vec2(0.0, 12.0))),
            ),
        )
        val frustum = Solids.revolve(
            trapezoid,
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "frustum",
        ).orThrow()
        val top = frustum.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val cone = frustum.faces.single { it.surface is Cone }
        val rim = Blends.edgesBetween(frustum, top.name, cone.name)
        val filleted = Blends.fillet(frustum, rim, 0.3, "fil").orThrow()
        val openTop = filleted.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }
        val baseVol = checkedProperties(filleted).volume
        val shelled = Shells.shell(filleted, 0.6, setOf(openTop.name), "s").orThrow()
        val vol = checkedProperties(shelled).volume
        assertEquals(1, shelled.shells.size, "open inward tapered shell is a single solid")
        assertTrue(vol > 0.0 && vol < baseVol, "shell removes cavity volume: $vol vs $baseVol")
        assertEquals(emptyList(), newCreases(filleted, shelled), "filleted tapered opening should have no opening crease")
    }
}
