package me.zerot2.talaria.ui

import me.zerot2.talaria.ui.account.ComponentLicence
import me.zerot2.talaria.ui.account.LicensedComponent
import me.zerot2.talaria.ui.account.OpenSourceLicences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenSourceLicencesTest {
    // The shape the build's OpenSourceLicensesTask writes: a module, and a file bundled as an asset.
    private val index = """
        {"components":[
          {"name":"okhttp","coordinates":"com.squareup.okhttp3:okhttp-android","version":"5.5.1","url":"https://square.github.io/okhttp/",
           "organization":null,"licenses":[{"name":"Apache License 2.0","url":"https://www.apache.org/licenses/LICENSE-2.0.txt"}],
           "texts":["texts/apache.txt"]},
          {"name":"xterm.js","coordinates":null,"version":"6.0.0","url":"https://github.com/xtermjs/xterm.js","organization":null,
           "licenses":[{"name":"MIT License","url":null}],"texts":["texts/xterm.txt"],"later":"ignored"}
        ]}
    """.trimIndent()

    @Test
    fun readsModulesAndBundledFiles() {
        val components = OpenSourceLicences.parse(index)
        assertEquals(2, components.size)
        val okhttp = components[0]
        assertEquals("com.squareup.okhttp3:okhttp-android", okhttp.key)
        assertEquals(listOf(ComponentLicence("Apache License 2.0", "https://www.apache.org/licenses/LICENSE-2.0.txt")), okhttp.licenses)
        assertEquals("com.squareup.okhttp3:okhttp-android 5.5.1 · Apache License 2.0", OpenSourceLicences.summary(okhttp))
        val xterm = components[1]
        assertNull(xterm.coordinates)
        // A bundled file has no module coordinates and is told by its name.
        assertEquals("xterm.js", xterm.key)
        assertEquals("6.0.0 · MIT License", OpenSourceLicences.summary(xterm))
    }

    @Test
    fun searchMatchesEveryWordInNameModuleOrLicence() {
        val component = LicensedComponent(
            name = "Compose UI",
            coordinates = "androidx.compose.ui:ui-android",
            licenses = listOf(ComponentLicence("Apache License 2.0")),
        )
        assertTrue(OpenSourceLicences.matches(component, ""))
        assertTrue(OpenSourceLicences.matches(component, "compose apache"))
        assertTrue(OpenSourceLicences.matches(component, "  androidx.compose  "))
        assertFalse(OpenSourceLicences.matches(component, "compose mit"))
    }

    @Test
    fun cutsTextsIntoParagraphs() {
        val text = "Apache License\r\n  Version 2.0\n\n   \nTERMS AND CONDITIONS\n\n\n1. Definitions.\n"
        assertEquals(
            listOf("Apache License\n  Version 2.0", "TERMS AND CONDITIONS", "1. Definitions."),
            OpenSourceLicences.splitParagraphs(text),
        )
    }
}
