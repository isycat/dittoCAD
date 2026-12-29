package dittocad.ui

import androidx.compose.runtime.compositionLocalOf

/** The names of the part's parameters, which a value shows as links to them. */
val LocalParameterNames = compositionLocalOf<Set<String>> { emptySet() }

/** What a parameter's name in a value looks like. */
internal val NAME = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
