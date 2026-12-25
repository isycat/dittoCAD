package dittocad.ui

/**
 * Where a part's evaluations run (docs/threads.md): off the UI thread where the platform has a way, so the interface
 * never waits on the engine. A run started later supersedes every earlier one, whose result is then never handed over.
 */
interface Evaluations {
    /**
     * Runs [work] and hands its result to [done] on the UI thread, unless a later run supersedes it first. A fault that
     * stops the work is handed over as its result is, so whoever waits on the run always hears its end.
     */
    fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit)

    /**
     * Runs [work] as [run] does, but the UI thread waits for none of it, however soon it might come: what a drag asks
     * for, frame after frame, while the drag goes on.
     */
    fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) = run(work, done)

    /**
     * Stops what [run] and [runApart] were asked before now, within a step of the kernel's work: an edit the user took
     * back, which nothing waits on. One only followed by another edit runs on, as what it makes is kept for the next.
     */
    fun drop() = Unit

    /**
     * Runs [work] beside the engine, never superseded and never holding up an evaluation, and hands its result to [done]
     * on the UI thread: what the window works out about the model as it is, however long that takes, as how far a face
     * can be moved.
     */
    fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) = done(work())

    /**
     * Runs [work] behind everything else, and hands its result to [done] on the UI thread: work nobody asked for and
     * nobody waits on, as the search for collisions, which may take the kernel minutes. It holds up neither an evaluation
     * nor what the window asks aside ([runAside]).
     */
    fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) = runAside(work, done)

    /**
     * Runs [work] behind everything else as [runBehind] does, but beside it, on a thread of its own where there are
     * threads: what an opening finds of the file behind the engine, as its fillets, one solid after another. Each is
     * then never held up by a step of the search for collisions, nor holds one up: sharing a thread, the RC buggy's search
     * answered one pair for each solid looked at, 38 pairs in four minutes.
     */
    fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) = runBehind(work, done)

    /**
     * Whether [runAside] runs beside the engine, on a thread of its own. Where it does not, it runs on the caller's
     * thread, and work nobody asked for and nobody waits on, as the search for collisions, is not started there: it would
     * hold up whatever started it.
     */
    val hasBesides: Boolean get() = false

    /**
     * How many pieces of work behind everything else ([runBehind]) may run side by side, each on a thread of its own
     * ([Started]): how many pairs a search for collisions asks at once. One where nothing runs beside the caller.
     */
    val behindWidth: Int get() = 1

    /**
     * Evaluations of what is evaluated only to warm the app up as it opens (the interface warm-up's model): run where
     * [run] runs its work, so they warm what a file opened next uses, but never superseding a run nor superseded by one,
     * and never holding up the window's thread.
     */
    val warming: Evaluations get() = this

    /**
     * Evaluations of one document: a run there supersedes only that document's earlier runs, never another's, so
     * documents opened together (several files named at launch) each come, and an edit in one never leaves another
     * loading. Everything else is as here.
     */
    fun ofOneDocument(): Evaluations = this
}

/**
 * Evaluations on the caller's thread, at once: what tests use, so they stay deterministic, and what the browser uses
 * until its engine runs in a Web Worker.
 */
object EvaluateNow : Evaluations {
    override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(ended(work))
}

/** What [work] came to: its result, or the fault that stopped it. What is no exception, as memory running out, goes on up. */
internal fun <T> ended(work: () -> T): Result<T> = runCatching(work).onFailure { if (it !is Exception) throw it }
