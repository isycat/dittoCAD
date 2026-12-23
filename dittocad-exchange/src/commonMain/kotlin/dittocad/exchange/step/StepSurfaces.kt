package dittocad.exchange.step

/**
 * The surface bodies of a STEP file: open shells that bound no volume, as a skin modelled beside the solids it covers.
 * They are not read, only volumes are, so whoever opens the file says which were left out.
 */
object StepSurfaces {
    /** The name of each surface body of [file], in the order the file numbers them; empty where the file names it nowhere. */
    fun namesIn(file: StepFile): List<String> {
        val models = file.ofTypes(MODELS)
        if (models.isEmpty()) return emptyList()
        val representations = representationsIn(file)
        return models.map { model ->
            // Many writers name the representation the body stands in, after its product, and leave the body itself unnamed.
            sequenceOf(model.records.values.first(), representations[model.id]).filterNotNull()
                .firstNotNullOfOrNull { attributes -> (attributes.firstOrNull() as? StepValue.Text)?.label()?.ifBlank { null } }.orEmpty()
        }
    }

    /** The attributes of the representation each geometric item is in, by the item's id. */
    private fun representationsIn(file: StepFile): Map<Int, List<StepValue>> =
        file.ofTypes(file.types.filter { it.endsWith("SHAPE_REPRESENTATION") }).flatMap { it.records.values }.flatMap { attributes ->
            val items = (attributes.getOrNull(1) as? StepValue.Items)?.values.orEmpty().filterIsInstance<StepValue.Reference>()
            items.map { it.id to attributes }
        }.toMap()

    private val MODELS = listOf("SHELL_BASED_SURFACE_MODEL", "FACE_BASED_SURFACE_MODEL")
}
