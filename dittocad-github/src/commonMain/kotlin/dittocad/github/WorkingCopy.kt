package dittocad.github

import kotlinx.serialization.Serializable

/** Where a project is on GitHub: the repository's [number], which stays when it is renamed, its [name] and the [branch]. */
@Serializable
data class Link(val number: Long, val name: String, val branch: String)

/** A file changed: [blob] names what it holds now, null where it is gone. */
@Serializable
data class Edit(val blob: String?)

/**
 * A repository's files as a person has them open: as they stand in the commit [base], [staged] to be committed, and as
 * [edited] since, each only where it differs from the one before. Nothing in it is a credential, so it is kept between
 * sessions as it is ([KeptCopy]) and no edit is lost before it is committed.
 */
@Serializable
data class WorkingCopy(
    val link: Link,
    val base: String? = null,
    val files: Map<String, String> = emptyMap(),
    val staged: Map<String, Edit> = emptyMap(),
    val edited: Map<String, Edit> = emptyMap(),
    /** The files edited here and changed on GitHub as well, each with what it holds there: a side is to be chosen. */
    val conflicts: Map<String, Edit> = emptyMap(),
) {
    /** The paths of the files there are now. */
    val paths: Set<String>
        get() = files.keys.filterTo(mutableSetOf()) { (edited[it] ?: staged[it])?.let { edit -> edit.blob != null } ?: true } +
            (staged + edited).filterValues { it.blob != null }.keys

    /** Every blob this copy names. */
    val blobs: Set<String>
        get() = files.values.toSet() + (staged.values + edited.values + conflicts.values).mapNotNull(Edit::blob)

    val clean: Boolean get() = staged.isEmpty() && edited.isEmpty()

    /** [path] holding [blob] now, null where it goes; one that holds what is staged, or else committed, is no edit. */
    fun write(path: String, blob: String?): WorkingCopy {
        val stands = staged[path]?.blob ?: files[path].takeIf { path !in staged }
        return copy(edited = if (stands == blob) edited - path else edited + (path to Edit(blob)))
    }

    fun stage(paths: Collection<String>): WorkingCopy {
        val moved = edited.filterKeys { it in paths && it !in conflicts }
        return copy(staged = staged + moved, edited = edited - moved.keys)
    }

    /** Takes [paths] out of what is to be committed; what they hold stays edited. */
    fun unstage(paths: Collection<String>): WorkingCopy {
        val back = staged.filterKeys { it in paths }
        return copy(staged = staged - back.keys, edited = back + edited)
    }

    fun discard(paths: Collection<String>): WorkingCopy =
        copy(edited = edited - paths.toSet(), conflicts = conflicts - paths.toSet())

    /** Keeps this side of [path], or where not [ours], GitHub's. */
    fun resolve(path: String, ours: Boolean): WorkingCopy = when {
        path !in conflicts -> this
        ours -> copy(conflicts = conflicts - path)
        else -> copy(conflicts = conflicts - path, edited = edited - path, staged = staged - path)
    }
}
