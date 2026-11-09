package dittocad.kernel.diagnostics

import dittocad.kernel.math.Vec3
import dittocad.numbers.Message

/** [at] as a size in a message: a point, each coordinate a length written in the reader's units. */
internal fun pointAt(at: Vec3): Message.Size = Message.Size.Point(at.x, at.y, at.z)
