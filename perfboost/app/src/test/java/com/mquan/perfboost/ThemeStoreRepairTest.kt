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

    private val sideload = ThemeStoreRepair.StoreInfo(
        packageName = "com.heytap.themestore",
        isSystemApp = false,
        paths = listOf("/data/app/~~AbC==/com.heytap.themestore-XyZ==/base.apk"),
        versionName = "17.24.0",
        versionCode = "1724003"
    )

    private val factorySystem = ThemeStoreRepair.StoreInfo(
        packageName = "com.oplus.themestore",
        isSystemApp = true,
        paths = listOf("/product/priv-app/KeKeOplusThemeStore-CN/KeKeOplusThemeStore-CN.apk"),
        versionName = "9.3.5",
        versionCode = "90354"
    )

    private val factoryApk = ThemeStoreRepair.FactoryApk(
        packageName = "com.heytap.themestore",
        path = "/my_heytap/del-app/KeKeThemeSpace/KeKeThemeSpace.apk",
        versionName = "9.3.5",
        versionCode = "90354"
    )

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
    fun planRestoresDataStoreWhenFactoryApkHasSamePackage() {
        val both = ThemeStoreRepair.plan(
            listOf(sideload, factorySystem),
            factoryPackages = setOf("com.heytap.themestore")
        )
        assertEquals(listOf(factorySystem), both.system)
        assertEquals(listOf(sideload), both.dataOnly)
        assertEquals(listOf(sideload), both.restore)
        assertEquals(emptyList<ThemeStoreRepair.StoreInfo>(), both.remove)
        assertFalse(sideload.updated)
        assertEquals("app cài ngoài trong /data/app", sideload.label)
    }

    @Test
    fun planRemovesDataStoreOnlyWhenAnotherSystemStoreExistsAndNoFactoryMatch() {
        val both = ThemeStoreRepair.plan(listOf(sideload, factorySystem))
        assertEquals(listOf(sideload), both.remove)
        assertEquals(emptyList<ThemeStoreRepair.StoreInfo>(), both.restore)

        val onlySideload = ThemeStoreRepair.plan(listOf(sideload))
        assertEquals(emptyList<ThemeStoreRepair.StoreInfo>(), onlySideload.system)
        assertEquals(emptyList<ThemeStoreRepair.StoreInfo>(), onlySideload.remove)
        assertEquals(emptyList<ThemeStoreRepair.StoreInfo>(), onlySideload.restore)
    }

    @Test
    fun factoryCandidatesContainKnownFullThemeStoreApk() {
        val candidates = ThemeStoreRepair.factoryCandidates("com.heytap.themestore")
        assertTrue(candidates.isNotEmpty())
        assertEquals("/my_heytap/del-app/KeKeThemeSpace/KeKeThemeSpace.apk", candidates.first().path)
        assertEquals("90354", candidates.first().versionCode)
    }

    @Test
    fun factoryApkIsOnlyAcceptedWhenManifestPackageMatches() {
        val ok = ThemeStoreRepair.factoryFromArchive(
            pkg = "com.heytap.themestore",
            path = "/my_heytap/del-app/KeKeThemeSpace/KeKeThemeSpace.apk",
            archivePackage = "com.heytap.themestore",
            archiveVersionName = "9.3.5",
            archiveVersionCode = 90354L
        )
        assertEquals("com.heytap.themestore", ok!!.packageName)
        assertEquals("90354", ok.versionCode)

        assertNull(
            ThemeStoreRepair.factoryFromArchive(
                "com.heytap.themestore",
                "/my_heytap/del-app/Other/Other.apk",
                "com.oplus.themestore",
                "9.3.5",
                90354L
            )
        )
        assertNull(
            ThemeStoreRepair.factoryFromArchive(
                "com.heytap.themestore",
                "/my_heytap/del-app/Other/Other.apk",
                "com.heytap.themestore",
                "9.3.5",
                0L
            )
        )
    }

    @Test
    fun knownFactoryPathCanFallbackToRomMetadataIfAppCannotReadArchive() {
        val factory = ThemeStoreRepair.factoryFromArchive(
            pkg = "com.heytap.themestore",
            path = "/my_heytap/del-app/KeKeThemeSpace/KeKeThemeSpace.apk",
            archivePackage = null,
            archiveVersionName = null,
            archiveVersionCode = null,
            fallbackVersionName = "9.3.5",
            fallbackVersionCode = "90354"
        )
        assertEquals("90354", factory!!.versionCode)
        assertNull(
            ThemeStoreRepair.factoryFromArchive(
                "com.heytap.themestore",
                "/my_heytap/del-app/Other/Other.apk",
                null,
                null,
                null
            )
        )
    }

    @Test
    fun restoresSideloadedStoreWithDifferentFactoryVersion() {
        assertTrue(ThemeStoreRepair.needsFactoryRestore(sideload, factoryApk))
        assertFalse(
            ThemeStoreRepair.needsFactoryRestore(
                sideload.copy(versionCode = "90354"),
                factoryApk
            )
        )
        assertFalse(ThemeStoreRepair.needsFactoryRestore(factorySystem, factoryApk))
        assertFalse(ThemeStoreRepair.needsFactoryRestore(sideload, null))
    }

    @Test
    fun replacementVerificationChecksVersionAndDataAppPath() {
        val after = sideload.copy(
            versionName = "9.3.5",
            versionCode = "90354",
            paths = listOf("/data/app/~~New==/com.heytap.themestore-New==/base.apk")
        )
        assertTrue(ThemeStoreRepair.replacementVerified(sideload, factoryApk, after))
        assertFalse(
            ThemeStoreRepair.replacementVerified(
                sideload,
                factoryApk,
                after.copy(versionCode = "1724003")
            )
        )
        assertFalse(
            ThemeStoreRepair.replacementVerified(
                sideload,
                factoryApk,
                after.copy(paths = listOf("/product/priv-app/ThemeStore/ThemeStore.apk"))
            )
        )
        assertFalse(ThemeStoreRepair.replacementVerified(sideload, factoryApk, null))
    }

    @Test
    fun shellCannotClearSystemStoreButCanClearDataStore() {
        assertEquals(
            ThemeStoreRepair.ClearDecision.SKIP_PROTECTED_SHELL,
            ThemeStoreRepair.clearDecision(factorySystem, asRoot = false)
        )
        assertEquals(
            ThemeStoreRepair.ClearDecision.CLEAR,
            ThemeStoreRepair.clearDecision(factorySystem, asRoot = true)
        )
        assertEquals(
            ThemeStoreRepair.ClearDecision.CLEAR,
            ThemeStoreRepair.clearDecision(sideload, asRoot = false)
        )
    }

    @Test
    fun installSuccessNeedsSuccessOutputAndNoFailure() {
        assertTrue(ThemeStoreRepair.installSucceeded(0, "Success"))
        assertTrue(ThemeStoreRepair.installSucceeded(0, "Warning: something\nSuccess\n"))
        assertFalse(ThemeStoreRepair.installSucceeded(0, "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"))
        assertFalse(ThemeStoreRepair.installSucceeded(1, "Success"))
        assertFalse(ThemeStoreRepair.installSucceeded(0, "Success\nFailure [x]"))
    }

    @Test
    fun launchSuccessNeedsInjectedMonkeyEvent() {
        assertTrue(ThemeStoreRepair.monkeyLaunchSucceeded(0, "Events injected: 1"))
        assertFalse(ThemeStoreRepair.monkeyLaunchSucceeded(0, "** No activities found to run, monkey aborted."))
        assertFalse(ThemeStoreRepair.monkeyLaunchSucceeded(1, "Events injected: 1"))
    }

    @Test
    fun summaryNeverClaimsSuccessWhenRepairFailed() {
        val failed = ThemeStoreRepair.summaryFor(
            repaired = false,
            fullyWiped = false,
            targetPackage = "com.heytap.themestore",
            targetVersion = "17.24.0",
            restoredFromFactory = false,
            skippedPackages = emptyList(),
            failedClearPackages = listOf("com.heytap.themestore"),
            failedPackages = listOf("com.heytap.themestore"),
            gateWarning = false,
            opened = false
        )
        assertTrue(failed.startsWith("✗"))
        assertTrue(failed.contains("com.heytap.themestore"))
        assertFalse(failed.contains("✓"))
    }

    @Test
    fun summaryReportsSkippedSystemStoreInsteadOfPretendingFullWipe() {
        val partial = ThemeStoreRepair.summaryFor(
            repaired = true,
            fullyWiped = false,
            targetPackage = "com.heytap.themestore",
            targetVersion = "9.3.5",
            restoredFromFactory = true,
            skippedPackages = listOf("com.oplus.themestore"),
            failedClearPackages = emptyList(),
            failedPackages = emptyList(),
            gateWarning = false,
            opened = true
        )
        assertTrue(partial.startsWith("✓"))
        assertTrue(partial.contains("bản factory đầy đủ trong ROM"))
        assertTrue(partial.contains("Bỏ qua xóa dữ liệu com.oplus.themestore"))
        assertTrue(partial.contains("Shizuku"))
        assertFalse(partial.contains("mọi gói Theme Store"))
    }

    @Test
    fun summaryReportsFullWipeOnlyWhenEveryStoreWasCleared() {
        val full = ThemeStoreRepair.summaryFor(
            repaired = true,
            fullyWiped = true,
            targetPackage = "com.heytap.themestore",
            targetVersion = "9.3.5",
            restoredFromFactory = true,
            skippedPackages = emptyList(),
            failedClearPackages = emptyList(),
            failedPackages = emptyList(),
            gateWarning = false,
            opened = true
        )
        assertTrue(full.contains("xóa dữ liệu của mọi gói Theme Store"))
        assertFalse(full.contains("Bỏ qua"))
    }

    @Test
    fun summaryFailsWhenUnofficialDialogStillAppearsInLog() {
        val gate = ThemeStoreRepair.summaryFor(
            repaired = false,
            fullyWiped = false,
            targetPackage = "com.heytap.themestore",
            targetVersion = "9.3.5",
            restoredFromFactory = true,
            skippedPackages = emptyList(),
            failedClearPackages = emptyList(),
            failedPackages = emptyList(),
            gateWarning = true,
            opened = true
        )
        assertTrue(gate.startsWith("✗"))
        assertTrue(gate.contains("unofficial source"))
    }
}
