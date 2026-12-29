package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.State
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

/** [declared], found anew only where the inputs of it that [which] takes would show something else: what shows those alone reads this. */
@Composable
internal fun rememberThose(declared: State<DeclaredInputs?>, which: (ToolInput) -> Boolean): State<DeclaredInputs?> =
    remember(declared) { derivedStateOf(ShownOf(which)) { declared.value } }

/** Inputs alike where those of them that [which] takes show the same. */
private class ShownOf(private val which: (ToolInput) -> Boolean) : SnapshotMutationPolicy<DeclaredInputs?> {
    override fun equivalent(a: DeclaredInputs?, b: DeclaredInputs?) = a?.let(::shown) == b?.let(::shown)

    private fun shown(inputs: DeclaredInputs) = inputs.those(which).map { (at, input) -> at to input.shown }
}
