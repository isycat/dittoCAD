package dittocad.ui

internal actual val HOST_OS: HostOs = HostOs.of(System.getProperty("os.name").orEmpty())
