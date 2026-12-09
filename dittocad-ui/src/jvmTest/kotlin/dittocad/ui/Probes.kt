package dittocad.ui

import org.junit.jupiter.api.Tag

/**
 * A probe of a real assembly: it measures the file given as -PassemblyFile=<file> and reports what it found. The build
 * runs it only when given one (the root build's `probeInputs`), never in the suite, where one given nothing would count
 * as passed having done nothing.
 */
@kotlin.annotation.Target(AnnotationTarget.CLASS)
@Tag("probe-assembly")
annotation class AssemblyProbe

/** A probe that picks the part named -PclickPart=<name> of the assembly given ([AssemblyProbe]): run only when given one. */
@kotlin.annotation.Target(AnnotationTarget.CLASS)
@Tag("probe-click")
annotation class ClickProbe
