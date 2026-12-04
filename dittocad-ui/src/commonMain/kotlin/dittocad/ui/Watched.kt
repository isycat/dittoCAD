package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import dittocad.code.units.Quantity

/** The parameters in scope, by value: an evaluation that leaves them as they were composes none of their readers again. */
@Composable
internal fun parametersInScope(session: Session): Map<String, Quantity> = watched(session) { session.evaluation.parameters.inScope }

/**
 * What [read] finds in [session], read so that only a change of what it finds composes its reader again: an
 * evaluation made anew every frame of a drag that leaves this as it was composes nothing.
 */
@Composable
internal fun <T> watched(session: Session, vararg keys: Any?, read: () -> T): T =
    remember(session, *keys) { derivedStateOf(structuralEqualityPolicy(), read) }.value
