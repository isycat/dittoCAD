package dittocad.ui

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Where the window's coroutines hand work off its thread: counted while it runs on the JVM ([OffWindow]), so a check
 * or a test waits until none is left instead of for a time.
 */
internal expect val offWindow: CoroutineDispatcher

/** Where the window's coroutines read and write files off its thread, counted as [offWindow] is. */
internal expect val offWindowFiles: CoroutineDispatcher
