package com.mquan.perfboost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ThemePatchTest {

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((n, b) in entries) {
                z.putNextEntry(ZipEntry(n))
                if (b.isNotEmpty()) z.write(b)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun theme(): File {
        val info = """
            <?xml version="1.0" encoding="utf-8"?>
            <OplusSmartPhoneThemeInfo>
              <Author>tester</Author>
              <Summary>Converted</Summary>
              <EditorVersion>16000</EditorVersion>
              <UUID>OLD</UUID>
              <PackageName>OLD</PackageName>
              <packageInfo>
                <package name="wallpaper" version="001"/>
              </packageInfo>
              <resolutionInfo>
                <resolution>1920*1080</resolution>
              </resolutionInfo>
            </OplusSmartPhoneThemeInfo>
        """.trimIndent().toByteArray()
        val f = File(Files.createTempDirectory("patch").toFile(), "in.theme")
        f.writeBytes(
            zip(
                "themeInfo.xml" to info,
                "wallpaper" to "WP".toByteArray(),
                "icons" to "IC".toByteArray(),
                "lockscreen/lockstyle" to "LS".toByteArray(),
                "com.android.contacts_003" to "CT".toByteArray(),
                "picture/res/drawable-xxhdpi/preview_lock.png" to byteArrayOf(1, 2, 3)
            )
        )
        return f
    }

    @Test
    fun patchesEditorVersionUuidAndModuleDeclarations() {
        val src = theme()
        val dst = File(src.parentFile, "out.theme")
        val res = ThemePatch.patch(src, dst, "NEWUUID123", "17000", 2400, 1080, "2026-12-15 10:00:00")
        assertNotNull(res)
        res!!
        assertEquals("NEWUUID123", res.uuid)
        assertEquals("17000", res.editorVersion)
        assertEquals(listOf("001"), res.modules["wallpaper"])
        assertEquals(listOf("001"), res.modules["icons"])
        assertEquals(listOf("001"), res.modules["lockscreen"])
        assertEquals(listOf("003"), res.modules["com.android.contacts"])
        assertTrue(res.modules.keys.none { it.startsWith("picture") })

        ZipFile(dst).use { z ->
            val info = z.getInputStream(z.getEntry("themeInfo.xml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(info.contains("<EditorVersion>17000</EditorVersion>"))
            assertTrue(info.contains("<UUID>NEWUUID123</UUID>"))
            assertTrue(info.contains("<PackageName>NEWUUID123</PackageName>"))
            assertTrue(info.contains("<IsGlobalTheme>1</IsGlobalTheme>"))
            assertTrue(info.contains("<AutoGenerate>0</AutoGenerate>"))
            assertTrue(info.contains("<VersionName>1.0.0</VersionName>"))
            assertTrue(info.contains("<package name=\"wallpaper\" version=\"001\"/>"))
            assertTrue(info.contains("<package name=\"icons\" version=\"001\"/>"))
            assertTrue(info.contains("<package name=\"lockscreen\" version=\"001\"/>"))
            assertTrue(info.contains("<package name=\"com.android.contacts\" version=\"003\"/>"))
            assertTrue(info.contains("<resolution>2400*1080</resolution>"))
            assertTrue(info.contains("<resolution>1920*1080</resolution>"))
            assertTrue(info.contains("<resolution>960*540</resolution>"))
            // untouched entries survive the copy
            assertEquals("WP", z.getInputStream(z.getEntry("wallpaper")).readBytes().toString(Charsets.UTF_8))
            assertEquals("IC", z.getInputStream(z.getEntry("icons")).readBytes().toString(Charsets.UTF_8))
            assertEquals("LS", z.getInputStream(z.getEntry("lockscreen/lockstyle")).readBytes().toString(Charsets.UTF_8))
            assertEquals("CT", z.getInputStream(z.getEntry("com.android.contacts_003")).readBytes().toString(Charsets.UTF_8))
            assertNotNull(z.getEntry("picture/res/drawable-xxhdpi/preview_lock.png"))
        }
        assertTrue(ThemePatch.wellFormed(ZipFile(dst).use { z ->
            z.getInputStream(z.getEntry("themeInfo.xml")).readBytes().toString(Charsets.UTF_8)
        }))
    }

    @Test
    fun isGlobalThemeIsPreservedOrInferredFromModules() {
        // explicit values survive patching untouched
        val partial = ThemePatch.patchInfo(
            "<OplusSmartPhoneThemeInfo><IsGlobalTheme>0</IsGlobalTheme>" +
                "<packageInfo><package name=\"wallpaper\" version=\"001\"/></packageInfo></OplusSmartPhoneThemeInfo>",
            "U", "17000", 1080, 2400, "now"
        )
        assertTrue(partial.contains("<IsGlobalTheme>0</IsGlobalTheme>"))
        // missing value: app modules -> global, wallpaper-only -> partial
        val full = ThemePatch.patchInfo(
            "<OplusSmartPhoneThemeInfo><packageInfo>" +
                "<package name=\"com.android.contacts\" version=\"003\"/></packageInfo></OplusSmartPhoneThemeInfo>",
            "U", "17000", 1080, 2400, "now"
        )
        assertTrue(full.contains("<IsGlobalTheme>1</IsGlobalTheme>"))
        val wallOnly = ThemePatch.patchInfo(
            "<OplusSmartPhoneThemeInfo><packageInfo>" +
                "<package name=\"wallpaper\" version=\"001\"/><package name=\"icons\" version=\"001\"/></packageInfo></OplusSmartPhoneThemeInfo>",
            "U", "17000", 1080, 2400, "now"
        )
        assertTrue(wallOnly.contains("<IsGlobalTheme>0</IsGlobalTheme>"))
        assertEquals("1", ThemePatch.inferIsGlobalTheme(listOf("wallpaper", "com.android.systemui")))
        assertEquals("0", ThemePatch.inferIsGlobalTheme(listOf("wallpaper", "lockscreen", "icons", "picture")))
    }

    @Test
    fun rejectsZipWithoutThemeInfo() {
        val f = File(Files.createTempDirectory("patch").toFile(), "bad.theme")
        f.writeBytes(zip("wallpaper" to "WP".toByteArray()))
        assertNull(ThemePatch.patch(f, File(f.parentFile, "x.theme"), "U", "17000", 1080, 2400, "now"))
    }

    @Test
    fun alignDropsMissingModulesButKeepsRealPictureModule() {
        val xml = "<OplusSmartPhoneThemeInfo><packageInfo>" +
            "<package name=\"fonts\" version=\"001,002\"/>" +
            "<package name=\"picture\" version=\"003\"/>" +
            "</packageInfo></OplusSmartPhoneThemeInfo>"
        val out = ThemePatch.align(
            xml,
            listOf("themeInfo.xml", "wallpaper", "icons", "picture/res/drawable-xxhdpi/thumbnail.png")
        )
        assertTrue(!out.contains("name=\"fonts\""))
        assertTrue(out.contains("<package name=\"picture\" version=\"003\"/>"))
        assertTrue(out.contains("<package name=\"wallpaper\" version=\"001\"/>"))
        assertTrue(out.contains("<package name=\"icons\" version=\"001\"/>"))
        assertTrue(ThemePatch.wellFormed(out))
    }
}
