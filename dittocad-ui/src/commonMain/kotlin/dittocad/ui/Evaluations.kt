package dittocad.ui

/**
 * Where a part's evaluations run (docs/threads.md): off the UI thread where the platform has a way, so the interface
 * never waits on the engine. A run started later supersedes every earlier one, whose result is then never handed over.
 */
interface Evaluations {
    /** Runs [work] and hands its result to [done] on the UI thread, unless a later run supersedes it first. */
    fun <T : Any> run(work: () -> T, done: (T) -> Unit)

    /**
     * Runs [work] as [run] does, but the UI thread waits for none of it, however soon it might come: what a drag asks
     * for, frame after frame, while the drag goes on.
     */
    fun <T : Any> runApart(work: () -> T, done: (T) -> Unit) = run(work, done)

    /**
     * Runs [work] beside the engine, never superseded and never holding up an evaluation, and hands its result to [done]
     * on the UI thread: what the window works out about the model as it is, however long that takes, as how far a face
     * can be moved.
     */
    fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) = done(work())
}

/**
 * Evaluations on the caller's thread, at once: what tests use, so they stay deterministic, and what the browser uses
 * until its engine runs in a Web Worker.
 */
object EvaluateNow : Evaluations {
    override fun <T : Any> run(work: () -> T, done: (T) -> Unit) = done(work())
}
