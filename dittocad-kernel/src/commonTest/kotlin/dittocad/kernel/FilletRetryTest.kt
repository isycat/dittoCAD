package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.withRoundTries
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.BesideWatch
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.watchingBeside
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilletRetryTest {
    private fun box() = Solids.box(Vec3(4.0, 3.0, 2.0), "box").orThrow()

    private fun corner(body: Body) = Blends.edgesBetween(body, FaceName("box.side0"), FaceName("box.side1")).single()

    @Test
    fun layingBackAndCuttingAgainRollTheSameCornerOnce() {
        fun measured(count: Int): Long {
            val others = (1..count).flatMap { index ->
                val at = Frame(Vec3(-2.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val stock = Body(box().faces + others)
            val pick = corner(stock)
            val fresh = { Blends.filletMade(stock, listOf(pick), 0.5, "round", resized = true).orThrow() }
            val reference = fresh()
            val before = BlendWork.turns
            val made = withRoundTries {
                Blends.filletEach(stock, mapOf(pick to 0.5), "round", checkFolds = false).orThrow()
                val once = BlendWork.turns
                fresh().also { assertEquals(once, BlendWork.turns) }
            }
            val turns = BlendWork.turns - before
            assertTrue(turns > 0)
            assertEquals(reference.facesSince(stock).map { it.name }, made.facesSince(stock).map { it.name })
            assertEquals(reference.properties.volume, made.properties.volume, Tolerance.DEFAULT.linear)
            assertTrue(BodyCheck.findingsSince(made, listOf(stock), Tolerance.DEFAULT).isEmpty())
            return turns
        }
        assertEquals(measured(10), measured(1_000))
    }

    @Test
    fun changingTheRadiusOrWatchingAnotherEditRollsAgain() {
        val stock = box()
        val pick = corner(stock)
        fun checkRadius(radius: Double) {
            val before = BlendWork.turns
            val made = Blends.fillet(stock, listOf(pick), radius, "round").orThrow()
            assertTrue(BlendWork.turns > before)
            assertEquals(radius, made.facesSince(stock).mapNotNull { it.surface as? Cylinder }.single().radius)
        }
        withRoundTries {
            checkRadius(0.5)
            checkRadius(0.75)
            watchingBeside(BesideWatch()) { checkRadius(0.75) }
        }
        checkRadius(0.75)
    }
}
