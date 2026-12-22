package dittocad.kernel.topology

import dittocad.kernel.Alone
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.retainedBytes
import dittocad.kernel.geometry.retainedOf
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

@Alone
class LatestBodyResultJvmTest {
    private data class Height(val size: Double)

    private data class Width(val size: Double)

    private data class Group(val sizes: List<Double>)

    private fun box(height: Double, width: Double = 1.0) = Solids.box(Vec3(width, 1.0, height), "block")

    @Test
    fun changingOneDimensionKeepsOnlyItsLastResultAndLeavesTheOtherAlone() {
        fun held(changes: Int): Long {
            val body = box(1.0).orThrow()
            val wide = body.latestResult(Width(2.0)) { box(1.0, 2.0) }
            var made = 0
            repeat(changes) { step ->
                val height = (changes - step + 1).toDouble()
                val result = body.latestResult(Height(height)) {
                    made++
                    box(height)
                }
                assertSame(result, body.latestResult(Height(height)) { error("repeated height") })
            }
            assertEquals(changes, made)
            assertSame(wide, body.latestResult(Width(2.0)) { error("unchanged width") })
            assertEquals(3, retainedOf(body, "Body"), "source, last height and last width")
            return retainedBytes(body)
        }
        assertEquals(held(10), held(1_000))
    }

    @Test
    fun theSpaceForOneAnswerDoesNotGrowWithUnrelatedSolids() {
        fun held(count: Int): Long {
            val source = Body(
                (0 until count).flatMap { index ->
                    val at = Frame(Vec3(3.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                    Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", at).orThrow().faces
                },
            )
            val result = box(2.0)
            val apart = listOf(source.faces, result)
            val before = retainedBytes(source, apart)
            source.latestResult(Height(2.0)) { result }
            return retainedBytes(source, apart) - before
        }
        assertEquals(held(10), held(1_000))
    }

    @Test
    fun noAnswerForOneGroupOrderDoesNotRuleOutTheOther() {
        val body = box(1.0).orThrow()
        val key = Group(listOf(1.0, 2.0))
        assertNull(body.latestResultOrNull(key) { null })
        assertNull(body.latestResultOrNull(key.copy()) { error("repeated group") })
        val result = box(2.0)
        assertSame(result, body.latestResultOrNull(Group(key.sizes.reversed())) { result })
        assertSame(result, body.latestResultOrNull(key) { result })
    }

    @Test
    fun addingFacesCarriesOnlyAnAnswerReadFromUnchangedFaces() {
        val body = box(1.0).orThrow()
        val key = Height(2.0)
        val changed = body.latestResult(key) { box(key.size) }
        val face = body.faces.first()
        body.keptOrCarried(face.name) { face to setOf(face) }
        val extra = Solids.box(Vec3(1.0, 1.0, 1.0), "other", Frame(Vec3(3.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val more = carriedBody(body, emptyMap(), extra.faces)
        assertSame(face, more.keptOrCarried<Face>(face.name) { error("unchanged face") })
        val result = more.latestResult(key) { Outcome.Done(Body(changed.orThrow().faces + extra.faces)) }
        assertEquals(more.faces.size, result.orThrow().faces.size)
    }
}
