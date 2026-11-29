package com.github.gbandszxc.lunariafiles.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubReleasesTest {
    private val releases = "/gbandszxc/lunaria-files/releases"

    @Test
    fun selectsHighestCompatibleVersionAcrossPagesWithNumericOrdering() {
        val pages = mapOf(
            releases to """
                ${fragment("0.9.0")}
                ${fragment("0.11.0")}
                ${fragment("0.20.0-rc.1")}
                <a class="next_page" rel="next" href="$releases?page=2">Next</a>
            """.trimIndent(),
            "$releases?page=2" to fragment("0.10.0"),
            "$releases/expanded_assets/0.11.0" to asset("0.11.0", "x86_64"),
            "$releases/expanded_assets/0.10.0" to
                asset("0.10.0", "universal") + asset("0.10.0", "arm64-v8a"),
        )

        assertEquals(ReleaseApk("0.10.0", "arm64-v8a"), findNewerRelease("0.9.0", "arm64-v8a", pages::getValue))
        assertEquals(ReleaseApk("0.10.0", "universal"), findNewerRelease("0.9.0", "armeabi-v7a", pages::getValue))
    }

    @Test
    fun ignoresCurrentAndOlderVersionsWithoutReadingTheirAssets() {
        assertNull(findNewerRelease("0.10.0-debug", "x86_64") { path ->
            assertEquals(releases, path)
            fragment("0.10.0") + fragment("0.9.9")
        })
    }

    private fun fragment(version: String) =
        """<include-fragment src="https://github.com$releases/expanded_assets/$version"></include-fragment>"""

    private fun asset(version: String, abi: String) =
        """<a href="$releases/download/$version/lunaria-files-release-$version-$abi.apk">APK</a>"""
}
