package dittocad.drawing

import java.io.File

actual fun writeOut(name: String, text: String) {
    File("build/drawings").apply { mkdirs() }.resolve(name).writeText(text)
}
