package dittocad.viewport

/**
 * Reads a key's face, edge or vertex, or a scene body's volume, where its solid stands: in the frame of the part it is
 * a solid of, not where the scene draws it. What names it to a feature or finds it again reads it so; whatever reads
 * where it is drawn asks the key.
 */
@RequiresOptIn(
    "reads where a solid stands, not where it is drawn: ask the key, or bring a drawn point back with inPart",
    RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class InPart
