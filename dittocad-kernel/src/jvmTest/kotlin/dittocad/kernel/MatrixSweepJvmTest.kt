package dittocad.kernel

import kotlin.test.Test

/**
 * The whole size sweep ([MatrixSweep]) over every shape, a [SweepProbe] out of the normal run: it runs only where the environment
 * names how far apart the uprights' radii are, in tenths of a millimetre, as `DITTOCAD_SWEEP=1` for every tenth from
 * 0.2 to 4 mm (39 radii, 4 shares, a fillet and a chamfer, 4 walls, 3 shells: 3,861 cases a shape) or `3` for every
 * third of them, and the shapes and blends without closed forms ([MatrixProbe]: 119 cases a size on each of six
 * shapes). It fails nothing: it prints, for each shape, its table of refusals and wrong volumes by family and
 * cause, as lines starting SWEEP, which the test's report holds. The environment is no input of the test task, so run
 * it with `--rerun`: `DITTOCAD_SWEEP=1 gradlew :dittocad-kernel:jvmTest --rerun --tests dittocad.kernel.MatrixSweepJvmTest`.
 */
@SweepProbe
class MatrixSweepJvmTest {
    private fun sweep(shape: String) {
        val step = checkNotNull(System.getenv("DITTOCAD_SWEEP")?.toIntOrNull()) { "no sweep given: DITTOCAD_SWEEP=<tenths>" }
        val sweep = MatrixSweep(shape, MatrixSweep.SHAPES.getValue(shape))
        sweep.run((2..40 step step).map { it / 10.0 }, listOf(0.25, 0.5, 0.75, 1.0, 1.5), MatrixSweep::walls)
        val (wrong, refused) = sweep.findings.partition { it.wrong }
        val counts = "${sweep.tried} cases, ${sweep.compared} held against a closed form or a second route"
        println("SWEEP $shape: $counts, ${refused.size} refused, ${wrong.size} wrong")
        sweep.table().forEach { println("SWEEP $shape | $it") }
    }

    @Test
    fun block() = sweep("block")

    @Test
    fun hexagon() = sweep("hexagon")

    @Test
    fun parallelogram() = sweep("parallelogram")

    @Test
    fun triangle() = sweep("triangle")

    /** The shapes and blends without closed forms ([MatrixProbe]), over the same sizes, under walls of 0.5, 1, 2 and 3 mm. */
    private fun probe(shape: String) {
        val step = checkNotNull(System.getenv("DITTOCAD_SWEEP")?.toIntOrNull()) { "no sweep given: DITTOCAD_SWEEP=<tenths>" }
        val (body, open) = MatrixProbe.shapes().getValue(shape)
        val probe = MatrixProbe(shape, body, open)
        probe.run((2..40 step step).map { it / 10.0 }, listOf(0.5, 1.0, 2.0, 3.0))
        val (wrong, refused) = probe.findings.partition { it.wrong }
        val counts = "${probe.tried} cases, ${probe.compared} held against a second route"
        println("SWEEP probe $shape: $counts, ${refused.size} refused, ${wrong.size} wrong")
        probe.table().forEach { println("SWEEP probe $shape | $it") }
    }

    @Test
    fun probeBlock() = probe("block")

    @Test
    fun probeHexagon() = probe("hexagon")

    @Test
    fun probeParallelogram() = probe("parallelogram")

    @Test
    fun probeTriangle() = probe("triangle")

    @Test
    fun probeL() = probe("L")

    @Test
    fun probeDrilled() = probe("drilled")
}
