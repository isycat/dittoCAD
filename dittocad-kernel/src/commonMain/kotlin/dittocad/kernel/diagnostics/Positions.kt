package dittocad.kernel.diagnostics

import dittocad.kernel.math.Vec3
import dittocad.numbers.Notation

/** [at] as a message writes a position: each coordinate a length, through the one formatter. */
internal fun Notation.position(at: Vec3): String = "(${length(at.x)}, ${length(at.y)}, ${length(at.z)})"
