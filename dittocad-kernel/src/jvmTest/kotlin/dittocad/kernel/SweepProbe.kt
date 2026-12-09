package dittocad.kernel

import org.junit.jupiter.api.Tag

/**
 * A probe that sweeps in the steps given as DITTOCAD_SWEEP=<tenths> and reports what it found. The build runs it only
 * when given one (the root build's `probeInputs`), never in the suite, where one given nothing would count as passed
 * having done nothing.
 */
@kotlin.annotation.Target(AnnotationTarget.CLASS)
@Tag("probe-sweep")
annotation class SweepProbe
