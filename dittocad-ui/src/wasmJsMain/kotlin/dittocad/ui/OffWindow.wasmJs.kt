package dittocad.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val offWindow: CoroutineDispatcher = Dispatchers.Default

internal actual val offWindowFiles: CoroutineDispatcher = Dispatchers.Default
