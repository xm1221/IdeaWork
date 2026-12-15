package cn.xm1221.ideawork

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets

class LocalizationParityTest {
    @Test
    fun `zh_cn and en_us language files share identical keys and placeholder counts`() {
        val zh = loadLang("assets/ideawork/lang/zh_cn.json")
        val en = loadLang("assets/ideawork/lang/en_us.json")

        assertFalse(zh.isEmpty(), "zh_cn.json must not be empty")
        assertEquals(en.keys, zh.keys, "zh_cn.json and en_us.json keys must match exactly")

        val placeholderRegex = Regex("%(?:\\d+\\$)?s")
        for ((key, enValue) in en) {
            val zhValue = zh.getValue(key)
            assertTrue(zhValue.isNotBlank(), "Blank translation in zh_cn.json for $key")
            assertTrue(enValue.isNotBlank(), "Blank translation in en_us.json for $key")
            val enCount = placeholderRegex.findAll(enValue).count()
            val zhCount = placeholderRegex.findAll(zhValue).count()
            assertEquals(enCount, zhCount, "Placeholder count mismatch for $key (en=$enCount, zh=$zhCount)")
        }
    }

    private fun loadLang(resourcePath: String): Map<String, String> {
        val stream = javaClass.classLoader.getResourceAsStream(resourcePath)
        assertNotNull(stream, "Missing classpath resource: $resourcePath")
        val raw = stream!!.use { it.readBytes().toString(StandardCharsets.UTF_8) }
        val obj = JsonParser.parseString(raw).asJsonObject
        return obj.entrySet().associate { (k, v) -> k to v.asString }
    }
}
