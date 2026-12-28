package dittocad.kernel

import dittocad.kernel.math.Vec3
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals

class PatchFootJvmTest {
    @Test
    fun theCrossingRepeatsBitForBitOnOneAndTwoWorkers() {
        val expected = stripThroughWall(10).points
        for (workers in 1..2) {
            Executors.newFixedThreadPool(workers).use { pool ->
                val runs = List(workers * 2) { pool.submit<List<Vec3>> { stripThroughWall(10).points } }
                runs.forEach { assertEquals(expected, it.get()) }
            }
        }
    }
}
