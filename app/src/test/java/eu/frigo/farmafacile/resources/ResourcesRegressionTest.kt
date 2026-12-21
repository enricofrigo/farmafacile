package eu.frigo.farmafacile.resources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Verifies parity between base English (`values/strings.xml`) and Italian (`values-it/strings.xml`):
 * - identical string keys
 * - no empty values
 * - identical printf placeholders (`%1$s`, `%1$d`, etc.)
 */
class ResourcesRegressionTest {

    private val placeholderRegex = Regex("%\\d+\\$[sd]|[%]%|[%][sd]")

    @Test
    fun `english and italian strings have matching keys, non-empty values, and matching placeholders`() {
        val enFile = resolveResourceFile("src/main/res/values/strings.xml")
        val itFile = resolveResourceFile("src/main/res/values-it/strings.xml")

        assertTrue("Missing base strings.xml at ${enFile.absolutePath}", enFile.exists())
        assertTrue("Missing Italian strings.xml at ${itFile.absolutePath}", itFile.exists())

        val enStrings = parseStrings(enFile)
        val itStrings = parseStrings(itFile)

        assertEquals(
            "Key mismatch between values/strings.xml and values-it/strings.xml",
            enStrings.keys,
            itStrings.keys
        )

        enStrings.forEach { (key, enValue) ->
            val itValue = itStrings.getValue(key)
            assertTrue("Empty English string for key '$key'", enValue.isNotBlank())
            assertTrue("Empty Italian string for key '$key'", itValue.isNotBlank())

            val enPlaceholders = placeholderRegex.findAll(enValue).map { it.value }.sorted().toList()
            val itPlaceholders = placeholderRegex.findAll(itValue).map { it.value }.sorted().toList()
            assertEquals(
                "Placeholder mismatch for key '$key' (en='$enValue', it='$itValue')",
                enPlaceholders,
                itPlaceholders
            )
        }
    }

    private fun resolveResourceFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            map[element.getAttribute("name")] = element.textContent
        }
        return map
    }
}
