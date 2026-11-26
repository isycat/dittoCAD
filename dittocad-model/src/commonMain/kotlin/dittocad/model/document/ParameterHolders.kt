package dittocad.model.document

/**
 * The parameters [part]'s expressions read beside its own: its document's, each overridden by one of the same name of an
 * assembly the part is in, the assembly nearest the part deciding.
 */
fun Document.parametersAbove(part: PartId): List<Parameter> = partFound(part)?.assembly.let { assembly ->
    parametersByLevel[assembly] ?: parametersIn(assembly)
}

/**
 * The parameters what stands in [assembly], or at the document's own level where null, reads: the document's, each
 * overridden by one of the same name of [assembly] or of an assembly it is in, the innermost deciding.
 */
fun Document.parametersIn(assembly: AssemblyId?): List<Parameter> {
    LevelsRead.count++
    return holding(assembly).reversed().fold(parameters) { outer, id ->
        val inner = assemblies.firstOrNull { it.id == id }?.parameters.orEmpty()
        outer.filter { o -> inner.none { it.name == o.name } } + inner
    }
}

/** [assembly] and the assemblies it is in, the nearest first. */
private fun Document.holding(assembly: AssemblyId?): List<AssemblyId> =
    generateSequence(assembly) { at -> assemblies.firstOrNull { it.id == at }?.parent }.take(assemblies.size + 1).toList()

/** The document with assembly [assembly]'s parameter [name] set to [expression], added where it has none. */
fun Document.withAssemblyParameter(assembly: AssemblyId, name: String, expression: String): Document =
    updatingAssemblyParameters(assembly) { it.setting(name, expression) }

/** The document with assembly [assembly]'s parameter [name] [drivable], or locked. */
fun Document.withAssemblyParameterDrivable(assembly: AssemblyId, name: String, drivable: Boolean): Document =
    updatingAssemblyParameters(assembly) { it.driving(name, drivable) }

/** The document without assembly [assembly]'s parameter [name]. */
fun Document.removingAssemblyParameter(assembly: AssemblyId, name: String): Document =
    updatingAssemblyParameters(assembly) { list -> list.filterNot { it.name == name } }

private fun Document.updatingAssemblyParameters(assembly: AssemblyId, change: (List<Parameter>) -> List<Parameter>): Document =
    copy(assemblies = assemblies.map { if (it.id == assembly) it.copy(parameters = change(it.parameters)) else it })

/** The part with its own parameter [name] [drivable], or locked. */
fun Part.withParameterDrivable(name: String, drivable: Boolean): Part = copy(parameters = parameters.driving(name, drivable))

/** The document with its parameter [name] [drivable], or locked. */
fun Document.withParameterDrivable(name: String, drivable: Boolean): Document = copy(parameters = parameters.driving(name, drivable))

/** These parameters with [name] [drivable], or locked. */
internal fun List<Parameter>.driving(name: String, drivable: Boolean): List<Parameter> =
    map { if (it.name == name) it.copy(drivable = drivable) else it }

/**
 * The names of the parameters [part]'s expressions read that are locked: its own, and those it reads of the assemblies
 * it is in and of its document that it does not give one of the same name.
 */
fun Document.lockedIn(part: Part): Set<String> {
    val own = part.parameters.map { it.name }.toSet()
    val above = if (parts.any { it.id == part.id }) parametersAbove(part.id) else parameters
    return (part.parameters + above.filter { it.name !in own }).filterNot { it.drivable }.map { it.name }.toSet()
}

/** How many times the parameters a level reads have been worked out: work, counted and never timed. */
object LevelsRead {
    var count = 0L
        internal set
}
