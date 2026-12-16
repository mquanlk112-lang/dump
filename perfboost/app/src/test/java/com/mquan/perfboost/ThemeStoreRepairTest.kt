package com.mquan.perfboost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeStoreRepairTest {

    private val updatedDump = """
        Packages:
          Package [com.heytap.themestore] (b1c2d3):
            userId=10333
            pkg=Package{8f0 com.heytap.themestore}
            codePath=/data/app/~~AbC==/com.heytap.themestore-XyZ==/base.apk
            resourcePath=/data/app/~~AbC==/com.heytap.themestore-XyZ==/base.apk
            versionName=16.1.0_expt_cn
            versionCode=16100 minSdk=31 targetSdk=34
            flags=[ HAS_CODE ALLOW_CLEAR_USER_DATA UPDATED_SYSTEM_APP ]
            installerPackageName=com.android.shell
    """.trimIndent()

    private val systemDump = """
        Packages:
          Package [com.heytap.themestore] (b1c2d3):
            userId=10333
            codePath=/product/oplus/app/ThemeStore/ThemeStore.apk
            versionName=15.4.0_expt_eu_gp
            versionCode=15400 minSdk=31 targetSdk=34
            flags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]
    """.trimIndent()

    @Test
    fun detectsSideloadedUpdate() {
        val info = ThemeStoreRepair.parseDumpsys("com.heytap.themestore", updatedDump, true)
        assertTrue(info != null)
        assertEquals("16.1.0_expt_cn", info!!.versionName)
        assertEquals("16100", info.versionCode)
        assertTrue(info.updated)
        assertEquals("com.android.shell", info.installer)
        assertEquals("bản cài đè trong /data/app", info.label)
    }

    @Test
    fun detectsFactoryBuild() {
        val info = ThemeStoreRepair.parseDumpsys("com.heytap.themestore", systemDump, true)
        assertTrue(info != null)
        assertEquals("15400", info!!.versionCode)
        assertFalse(info.updated)
        assertEquals("bản gốc trên phân vùng ROM", info.label)
    }

    @Test
    fun ignoresOtherPackagesAndNonSystemInstall() {
        assertNull(ThemeStoreRepair.parseDumpsys("com.heytap.themestore", "Package [com.other] (x):", true))
        val info = ThemeStoreRepair.parseDumpsys("com.heytap.themestore", updatedDump, false)
        assertTrue(info!!.updated)
        assertEquals("bản cài đè trong /data/app", info.label)
    }

    @Test
    fun cdataInDescriptionXmlIsUnwrapped() {
        assertEquals("Aguskurniawan", MiuiTheme.clean("<![CDATA[Aguskurniawan]]>"))
        assertEquals("Aguskurniawan", MiuiTheme.clean("<![[CDATA[Aguskurniawan]]>"))
        assertEquals("Aguskurniawan", MiuiTheme.clean("<![CDATA[Aguskurniawan]]"))
        assertEquals("Port ColorOS 7", MiuiTheme.clean("  <![CDATA[Port\n  ColorOS 7]]>  "))
        assertEquals("A & B", MiuiTheme.clean("<![CDATA[A &amp; B]]>"))
        // <author locale="en_US">X</author> inside <authors> must not leak the tag itself
        assertEquals("X", MiuiTheme.clean("""<author locale="en_US"><![CDATA[X]]></author>"""))
    }

    @Test
    fun parsesAllAndroidUsers() {
        val out = """
            Users:
                UserInfo{0:Owner:c13} running
                UserInfo{10:Work profile:30} running
                UserInfo{0:Owner:c13} running
        """.trimIndent()
        assertEquals(listOf(0, 10), ThemeStoreRepair.parseUsers(out))
        assertEquals(emptyList<Int>(), ThemeStoreRepair.parseUsers("error"))
    }

    @Test
    fun removesSideloadedStoreOnlyWhenFactoryStoreExists() {
        val factory = ThemeStoreRepair.StoreInfo(
            packageName = "com.oplus.themestore",
            isSystemApp = true,
            paths = listOf("/product/priv-app/KeKeOplusThemeStore-CN/KeKeOplusThemeStore-CN.apk"),
            versionName = "15.4.0",
            versionCode = "15400"
        )
        val sideload = ThemeStoreRepair.StoreInfo(
            packageName = "com.heytap.themestore",
            isSystemApp = false,
            paths = listOf("/data/app/~~AbC==/com.heytap.themestore-XyZ==/base.apk"),
            versionName = "16.1.0_expt_cn",
            versionCode = "16100"
        )

        val both = ThemeStoreRepair.plan(listOf(sideload, factory))
        assertEquals(listOf(factory), both.system)
        assertEquals(listOf(sideload), both.dataOnly)
        assertEquals(listOf(sideload), both.remove)
        assertEquals("app cài ngoài trong /data/app", sideload.label)
        assertFalse(sideload.updated)

        val onlySideload = ThemeStoreRepair.plan(listOf(sideload))
        assertEquals(emptyList<ThemeStoreRepair.StoreInfo>(), onlySideload.system)
        assertEquals(emptyList<ThemeStoreRepair.StoreInfo>(), onlySideload.remove)
    }
}
