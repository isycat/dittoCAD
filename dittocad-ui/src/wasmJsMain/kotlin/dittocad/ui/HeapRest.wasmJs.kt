package dittocad.ui

// The browser's own collector decides when a page's memory is handed back: a page has no way to ask.
internal actual fun handBackAtRest() = Unit
