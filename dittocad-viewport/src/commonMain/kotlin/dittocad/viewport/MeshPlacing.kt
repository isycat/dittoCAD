package dittocad.viewport

/**
 * Reads how a body's mesh or volume is carried from where it stands to where the scene draws it. Only what draws
 * meshes, and what finds keys on them, reads it; whatever reads a pick asks its key, which answers where it is drawn.
 */
@RequiresOptIn("reads where a body's mesh is drawn from where it stands: ask a key where it is drawn", RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class MeshPlacing
