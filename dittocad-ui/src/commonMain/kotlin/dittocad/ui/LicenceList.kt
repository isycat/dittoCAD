package dittocad.ui

import com.isycat.compose.ditto.Licence

/**
 * The licences in [list], the file the build writes of what the app is packed with (buildSrc, dittocad.packing.Licences):
 * each begins with a record separator, its name on the first line and its text after it.
 */
fun licencesIn(list: String): List<Licence> =
    list.split(LICENCE_BEGINS).drop(1).map { Licence(it.substringBefore('\n'), it.substringAfter('\n').trimEnd('\n')) }

/** The list's file, in the desktop app's resources and beside the page. */
const val LICENCE_LIST = "licences.txt"

private const val LICENCE_BEGINS = '\u001E'
