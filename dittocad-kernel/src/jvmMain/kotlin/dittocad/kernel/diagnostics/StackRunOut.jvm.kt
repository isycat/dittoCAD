package dittocad.kernel.diagnostics

// The JVM raises a stack run out as an error a caller can catch.
internal actual typealias StackRunOut = StackOverflowError

internal actual fun nameOf(fault: Throwable): String = fault.javaClass.name.substringAfterLast('.')

// Each frame written from its own fields: a frame's toString loads the class that tells modules apart on first use.
internal actual fun traceOf(fault: Throwable, lines: Int): String = (
    listOf("${fault.javaClass.name}: ${fault.message}") +
        fault.stackTrace.take(lines - 1).map { "\tat ${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
    )
    .joinToString("\n")
