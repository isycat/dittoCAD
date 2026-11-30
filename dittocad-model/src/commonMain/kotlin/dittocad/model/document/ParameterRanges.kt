package dittocad.model.document

/** Assembly [assembly]'s parameter [name] given [min] and [max], each null for none. */
fun Document.withAssemblyParameterRange(assembly: AssemblyId, name: String, min: String?, max: String?): Document =
    updatingAssemblyParameters(assembly) { it.ranging(name, min, max) }

/** The part with its parameter [name] given [min] and [max], each null for none. */
fun Part.withParameterRange(name: String, min: String?, max: String?): Part = copy(parameters = parameters.ranging(name, min, max))

/** The document with its parameter [name] given [min] and [max], each null for none. */
fun Document.withParameterRange(name: String, min: String?, max: String?): Document = copy(parameters = parameters.ranging(name, min, max))

private fun List<Parameter>.ranging(name: String, min: String?, max: String?): List<Parameter> =
    map { if (it.name == name) it.copy(min = min, max = max) else it }
