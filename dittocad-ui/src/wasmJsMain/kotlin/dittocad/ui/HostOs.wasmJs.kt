package dittocad.ui

internal actual val HOST_OS: HostOs = HostOs.of(platform())

private fun platform(): String = js("navigator.platform || ''")
