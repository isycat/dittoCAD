package dittocad.github

/**
 * Has the copy stand on [branch], its edits brought along. Where one is of a file that differs there, or a merge is not
 * finished, nothing changes and [GitHubFailure.NotCommitted] says so.
 */
suspend fun Repository.switchTo(branch: String) = change { switched(it, branch) }

private suspend fun Repository.switched(copy: WorkingCopy, branch: String): WorkingCopy {
    val head = api.head(branch) ?: throw GitHubFailure.NotAllowed()
    val files = if (head == copy.base) copy.files else api.files(api.commit(head).tree)
    return copy.movedTo(branch, head, files) ?: throw GitHubFailure.NotCommitted()
}

/** Makes the branch [name] on GitHub at [at], a branch, tag or commit, or else where the copy stands; where [switch], the copy goes there. */
suspend fun Repository.makeBranch(name: String, at: String?, switch: Boolean) = change { copy ->
    api.makeBranch(name, standsAt(copy, at))
    if (switch) switched(copy, name) else copy
}

suspend fun Repository.makeTag(name: String, at: String?) = change { copy ->
    api.makeTag(name, standsAt(copy, at))
    copy
}

/** The commit [at] names, or else the one [copy] stands on; a repository without a commit has none to give. */
private suspend fun Repository.standsAt(copy: WorkingCopy, at: String?): String =
    at?.let { api.commitAt(it) } ?: copy.base ?: throw GitHubFailure.NotCommitted()

/** Deletes [branch] on GitHub; where it has commits the copy's branch does not have, only by [force]. */
suspend fun Repository.deleteBranch(branch: String, force: Boolean) {
    if (!force) {
        val tip = api.head(branch) ?: throw GitHubFailure.NotAllowed()
        if (copy.base?.let { api.beside(it, tip).ahead } != 0) throw GitHubFailure.NotMerged()
    }
    api.deleteBranch(branch)
}

suspend fun Repository.deleteTag(name: String) = api.deleteTag(name)

suspend fun Repository.renameBranch(branch: String, to: String) = change { copy ->
    api.renameBranch(branch, to)
    if (copy.link.branch == branch) copy.copy(link = copy.link.copy(branch = to)) else copy
}

suspend fun Repository.branches(): List<Named> = api.branches()

suspend fun Repository.tags(): List<Named> = api.tags()

/**
 * Merges [branch] into the copy's, by whole files. Where no file changed on both sides it is on GitHub at once; else each
 * such file waits for a side to be chosen, and the next commit finishes the merge.
 */
suspend fun Repository.merge(branch: String) = change { copy ->
    val base = standing(copy)
    val theirs = api.head(branch) ?: throw GitHubFailure.NotAllowed()
    val beside = api.beside(base, theirs)
    when {
        beside.ahead == 0 -> copy
        beside.common == base -> {
            api.move(copy.link.branch, theirs)
            copy.copy(base = theirs, files = api.files(api.commit(theirs).tree))
        }
        else -> {
            val files = api.files(api.commit(theirs).tree)
            val taken = copy.taking(from = api.files(api.commit(beside.common).tree), to = files)
                .copy(merging = Merging(branch, theirs, files.values.toSet()))
            finished(taken, "Merge branch '$branch' into ${copy.link.branch}")
        }
    }
}

/** Takes back what the commit [sha] changed, in a commit of its own; a file changed since waits for a side to be chosen. */
suspend fun Repository.revert(sha: String) = change { copy ->
    standing(copy)
    val undone = api.commit(sha)
    val before = undone.parents.firstOrNull()?.let { api.files(api.commit(it).tree) }.orEmpty()
    val taken = copy.taking(from = api.files(undone.tree), to = before)
    if (taken.clean) copy else finished(taken, "Revert \"${undone.message.lineSequence().first()}\"\n\nThis reverts commit $sha.")
}

/** The commit [copy] stands on, which is to have no edits and be the branch's newest. */
private suspend fun Repository.standing(copy: WorkingCopy): String {
    val base = copy.base?.takeIf { copy.clean } ?: throw GitHubFailure.NotCommitted()
    if (api.head(copy.link.branch) != base) throw GitHubFailure.Moved()
    return base
}

/** [copy] committed at once where no side is to be chosen in it. */
private suspend fun Repository.finished(copy: WorkingCopy, message: String) =
    if (copy.conflicts.isEmpty()) committed(copy, message) else copy
