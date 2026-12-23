package ai.manina.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** White-label UI audit: user-visible strings carry the new brand and the MIT credit is kept. */
class BrandStringsTest {
    private val moduleDir: File = listOf(File("."), File("android/app"), File("app"))
        .map { it.absoluteFile.normalize() }
        .firstOrNull { File(it, "src/main/res").isDirectory }
        ?: error("Cannot find src/main/res from ${File(".").absolutePath}")

    private val resDir = File(moduleDir, "src/main/res")
    private val repoRoot: File = generateSequence(moduleDir) { it.parentFile }
        .firstOrNull { File(it, "prompts/android/app-rules.md").isFile }
        ?: error("Cannot find repo root from ${moduleDir.absolutePath}")

    private val stringFiles: List<File> = (resDir.listFiles() ?: emptyArray())
        .filter { it.isDirectory && it.name.startsWith("values") }
        .flatMap { dir -> (dir.listFiles() ?: emptyArray()).filter { it.isFile && it.name.startsWith("strings") && it.name.endsWith(".xml") } }
        .sortedBy { it.path }

    private fun localeDir(name: String): File = File(resDir, name).also { assertTrue("Missing ${it.path}", it.isDirectory) }

    private fun stringMap(dir: File): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val strings = Regex("""<string\b[^>]*\bname="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        (dir.listFiles() ?: emptyArray()).filter { it.isFile && it.name.startsWith("strings") && it.name.endsWith(".xml") }.forEach { file ->
            val text = file.readText().replace(Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL), "")
            strings.findAll(text).forEach { m -> out[m.groupValues[1]] = m.groupValues[2] }
        }
        return out
    }

    @Test
    fun noManinaBrandInStringResources() {
        assertTrue("No strings*.xml found under $resDir", stringFiles.isNotEmpty())
        val offenders = stringFiles.mapNotNull { file ->
            val text = file.readText()
            if (text.contains("manina", ignoreCase = true)) file.relativeTo(repoRoot).path else null
        }
        assertTrue("String resources still mention Manina: $offenders", offenders.isEmpty())
    }

    @Test
    fun appAndAgentNameUseNewBrand() {
        listOf("values", "values-zh").forEach { locale ->
            val strings = stringMap(localeDir(locale))
            assertTrue("$locale app_name = ${strings["app_name"]}", strings["app_name"] == "新媒体获客助手")
            assertTrue("$locale agent_name = ${strings["agent_name"]}", strings["agent_name"] == "新媒体获客助手")
        }
    }

    @Test
    fun mitAttributionIsKept() {
        listOf("values", "values-zh").forEach { locale ->
            val strings = stringMap(localeDir(locale))
            val credit = strings["credit"].orEmpty()
            assertTrue("$locale credit = $credit", credit.contains("ESP32 iPhone Agent") && credit.contains("Henry Yuan") && credit.contains("MIT"))
            val ack = strings["s_ack_app"].orEmpty()
            assertTrue("$locale s_ack_app = $ack", ack.contains("Copyright (c) 2026 Henry Yuan"))
        }
    }

    @Test
    fun promptAvoidsOwnRebrandedApp() {
        val firstLine = File(repoRoot, "prompts/android/app-rules.md").readLines().first()
        assertFalse("Prompt still names Manina: $firstLine", firstLine.contains("Manina", ignoreCase = true))
        assertTrue("Prompt should name the new app: $firstLine", firstLine.contains("新媒体获客助手"))
    }
}
