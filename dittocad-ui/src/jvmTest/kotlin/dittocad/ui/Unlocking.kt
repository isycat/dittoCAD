package dittocad.ui

import dittocad.model.document.Part
import dittocad.model.document.withParameterDrivable

/** [this] part with its parameters [names] drivable, for a test of a drag or a value that sets them. */
internal fun Part.unlocking(vararg names: String): Part = names.fold(this) { part, name -> part.withParameterDrivable(name, true) }
