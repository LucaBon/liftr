package com.liftr.ui.screens.about

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Keeps the legal texts honest: the copies the About screen reads (`res/raw`) have to equal the
 * repository files, and NOTICE has to name the bundled models. The Maven groups of NOTICE are
 * checked against the release classpath by `scripts/checks.d/notice-groups.sh`.
 */
class AboutDocumentsTest {

    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() }

    private val shippedModels = listOf("pose_landmarker_full.task", "pose_landmarker_heavy.task")

    @Test
    fun noticeNamesTheBundledModelsAndOnlyThose() {
        val bundled = File(root, "app/src/main/assets").listFiles { f -> f.extension == "task" }
            .orEmpty().map { it.name }.sorted()
        assertEquals(shippedModels, bundled)
        val notice = File(root, "NOTICE").readText()
        shippedModels.forEach { assertTrue("NOTICE lacks $it", notice.contains(it)) }
    }

    @Test
    fun noticeCopyInAppEqualsRootFile() = assertSameBytes("NOTICE", "app/src/main/res/raw/notice.txt")

    @Test
    fun privacyCopyInAppEqualsRootFile() =
        assertSameBytes("PRIVACY.md", "app/src/main/res/raw/privacy_policy.md")

    @Test
    fun apacheCopyInAppEqualsLicensesFile() =
        assertSameBytes("LICENSES/Apache-2.0.txt", "app/src/main/res/raw/license_apache_2_0.txt")

    @Test
    fun agplCopyInAppEqualsLicenseFile() = assertSameBytes("LICENSE", "app/src/main/res/raw/license_agpl_3_0.txt")

    @Test
    fun bsdCopyInAppEqualsLicensesFile() =
        assertSameBytes("LICENSES/BSD-3-Clause.txt", "app/src/main/res/raw/license_bsd_3_clause.txt")

    @Test
    fun bsd2CopyInAppEqualsLicensesFile() =
        assertSameBytes("LICENSES/BSD-2-Clause.txt", "app/src/main/res/raw/license_bsd_2_clause.txt")

    @Test
    fun mitCopyInAppEqualsLicensesFile() =
        assertSameBytes("LICENSES/MIT.txt", "app/src/main/res/raw/license_mit.txt")

    private fun assertSameBytes(rootPath: String, copyPath: String) {
        val original = File(root, rootPath)
        val copy = File(root, copyPath)
        assertTrue("$copyPath is missing: copy $rootPath to it", copy.exists())
        assertTrue(
            "$copyPath differs from $rootPath: copy it again (cp $rootPath $copyPath)",
            original.readBytes().contentEquals(copy.readBytes())
        )
    }
}
