package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy

/**
 * What [read] finds in [session], read so that only a change of what it finds composes its reader again: an
 * evaluation made anew every frame of a drag that leaves this as it was composes nothing.
 */
@Composable
internal fun <T> watched(session: Session, vararg keys: Any?, read: () -> T): T =
    remember(session, *keys) { derivedStateOf(structuralEqualityPolicy(), read) }.value
