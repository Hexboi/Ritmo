package it.timeapp

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class TranslationsTest {
    private val res = File("src/main/res")
    private val xml = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder()

    private fun Element.children() = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    // Read the sources so Android's normal resource fallback cannot hide untranslated text.
    private fun catalog(folder: String): Map<String, String> = buildMap {
        for (file in res.resolve(folder).listFiles().orEmpty().filter { it.extension == "xml" }) {
            for (entry in xml.parse(file).documentElement.children()) {
                if (entry.getAttribute("translatable") == "false") continue
                val name = entry.getAttribute("name")
                when (entry.tagName) {
                    "string" -> put(name, entry.textContent)
                    "plurals" -> for (item in entry.children()) {
                        put(name + "/" + item.getAttribute("quantity"), item.textContent)
                    }
                }
            }
        }
    }

    @Test fun androidAndPickerOfferAllTranslatedLanguages() {
        val locales = xml.parse(res.resolve("xml/locales_config.xml")).documentElement.children()
        assertEquals(supportedLanguages.toSet(), locales.map { it.getAttribute("android:name") }.toSet())
        val folders = res.listFiles().orEmpty().map { it.name }.filter { it.matches(Regex("values-[a-z]{2}")) }
        assertEquals(supportedLanguages.toSet(), folders.map { it.removePrefix("values-") }.toSet())
    }

    @Test fun everyLanguageHasTheFullCatalogAndMatchingFormatArguments() {
        val fallback = catalog("values")
        assertTrue(fallback.isNotEmpty())
        assertEquals(catalog("values-en"), fallback)
        val placeholder = Regex("%[0-9]+[$][a-zA-Z]")
        fun arguments(value: String) = placeholder.findAll(value).map { it.value }.sorted().toList()
        for (tag in supportedLanguages) {
            val translations = catalog("values-$tag")
            val expected = fallback.keys.toMutableSet()
            if (tag in listOf("it", "fr", "es")) {
                expected += expected.filter { it.endsWith("/other") }.map { it.removeSuffix("/other") + "/many" }
            }
            assertEquals(tag, expected, translations.keys)
            for ((key, text) in translations) {
                val reference = fallback.getValue(key.replace("/many", "/other"))
                assertTrue("$tag/$key", text.isNotBlank())
                assertEquals("$tag/$key", arguments(reference), arguments(text))
            }
        }
    }
}
