package com.mquan.perfboost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class FontEngineTest {

    @Test
    fun parsesColorOsLikeFontsXml() {
        val xml = """
            <familyset version="23">
              <family name="sans-serif">
                <font weight="400" style="normal">OPPOSans-Regular.ttf</font>
                <font weight="700" style="normal">OPPOSans-Bold.ttf</font>
              </family>
              <family name="sans-serif" lang="zh-Hans">
                <font weight="400" style="normal">NotoSansCJK-Regular.ttc</font>
              </family>
              <family name="serif">
                <font weight="400" style="normal">NotoSerif-Regular.ttf</font>
              </family>
            </familyset>
        """.trimIndent()
        val p = FontEngine.plan(xml)
        assertEquals(listOf("OPPOSans-Regular.ttf", "OPPOSans-Bold.ttf"), p.files)
        assertEquals(listOf("NotoSansCJK-Regular.ttc"), p.skipped)
    }

    @Test
    fun parsesAospFontsXml() {
        val f = File("/tmp/fonts.xml")
        assumeTrue("AOSP fonts.xml not available", f.exists())
        val p = FontEngine.plan(f.readText())
        println("FILES ${p.files} SKIPPED ${p.skipped}")
        assertTrue(p.files.contains("Roboto-Regular.ttf"))
        assertTrue(p.files.none { it.endsWith(".ttc") })
    }

    @Test
    fun buildsModuleWithAllFontFiles() {
        val tmp = File(System.getProperty("java.io.tmpdir"), "fontmod-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val font = File(tmp, "font.ttf").apply { writeBytes(ByteArray(2048) { 7 }) }
        val plan = FontEngine.Plan(listOf("A.ttf", "B.ttf"), emptyList())
        val zip = FontEngine.buildModule(File(tmp, "out"), "Super Duo", font, plan)!!
        ZipFile(zip).use { z ->
            val names = z.entries().asSequence().map { it.name }.toList()
            println("ZIP $names")
            assertTrue(names.contains("module.prop"))
            assertTrue(names.contains("system/fonts/A.ttf"))
            assertTrue(names.contains("system/fonts/B.ttf"))
            assertEquals(2048, z.getEntry("system/fonts/A.ttf").size)
            val prop = z.getInputStream(z.getEntry("module.prop")).readBytes().toString(Charsets.UTF_8)
            assertTrue(prop.contains("id=perfboost_font"))
        }
    }
}
