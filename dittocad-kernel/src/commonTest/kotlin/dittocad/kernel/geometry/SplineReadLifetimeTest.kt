package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

class SplineReadLifetimeTest {
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)
    private val net = listOf(listOf(Vec3.ZERO, Vec3.Y), listOf(Vec3.X, Vec3.X + Vec3.Y))
    private val base = BSplineSurface(1, 1, knots, knots, net)
    private val copy = base.readTo(base.fileAccuracy)

    @Test
    fun copiesReadOneSpreadAndBuildItAgainAfterRelease() {
        val first = Vec3(0.25, 0.5, 1.0)
        val second = Vec3(0.75, 0.5, 1.0)
        val a = base.parameters(first)
        val spread = assertNotNull(base.shapeRead.spread)
        val b = copy.parameters(second)
        assertSame(spread, copy.shapeRead.spread)

        base.shapeRead.forget()
        assertNull(copy.shapeRead.spread)
        assertEquals(b, base.parameters(second))
        val fresh = assertNotNull(base.shapeRead.spread)
        assertNotSame(spread, fresh)
        assertEquals(a, copy.parameters(first))
        assertSame(fresh, copy.shapeRead.spread)
    }

    @Test
    fun offsetsReuseOnlyMatchingStretchesAndLiveReadersFinishAfterRelease() {
        val line = Line(Vec3(0.25, 0.5, 1.0), Vec3.Z)
        val original = base.levelsAlong(CurveStretch(line, 0.0, 1.0, 2))
        val centre = original(1)
        val before = copy.searches
        val shifted = OffsetSurface(copy, 0.25).levelsAlong(CurveStretch(line, 0.0, 1.0, 2))
        assertEquals(centre - 0.25, shifted(1))
        assertEquals(before, copy.searches)
        assertEquals(1.25, base.levelsAlong(CurveStretch(line, 0.0, 1.0, 4))(1))
        assertEquals(1.5, base.levelsAlong(CurveStretch(line, 0.0, 2.0, 4))(1))
        base.shapeRead.forget()
        assertNull(base.shapeRead.along)
        assertEquals(2.0, original(2))
        assertEquals(1.75, shifted(2))
        assertNull(base.shapeRead.along)
    }

    @Test
    fun previousStretchesDoNotAccumulateOnTheSurface() {
        for (count in listOf(10, 1000)) {
            repeat(count) { i ->
                val height = i.toDouble()
                val line = Line(Vec3(0.5, 0.5, height), Vec3.Z)
                val values = base.levelsAlong(CurveStretch(line, 0.0, 1.0, 2))
                assertEquals(height, values(0))
            }
            assertEquals(3, assertNotNull(base.shapeRead.along).sampleCount)
            base.shapeRead.forget()
            assertNull(base.shapeRead.along)
        }
    }
}
