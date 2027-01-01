package com.opentune.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun comparesNumberByNumber() {
        assertTrue(UpdateCheck.isNewer("1.10", "1.9"))
        assertTrue(UpdateCheck.isNewer("2.0.1", "2.0"))
        assertFalse(UpdateCheck.isNewer("1.0", "1.0.0"))
        assertFalse(UpdateCheck.isNewer("0.9", "1.0"))
    }

    private val release = Json.parseToJsonElement(
        """
        {"tag_name":"v0.3.0","html_url":"https://github.com/justshivv/Opentune/releases/tag/v0.3.0","body":"Notes",
         "assets":[
          {"name":"OpenTune-v0.3.0-armeabi-v7a.apk","browser_download_url":"https://x/v7a.apk","size":9000000},
          {"name":"OpenTune-v0.3.0-arm64-v8a.apk","browser_download_url":"https://x/arm64.apk","size":9300000},
          {"name":"OpenTune-v0.3.0-universal.apk","browser_download_url":"https://x/universal.apk","size":11800000},
          {"name":"SHA256SUMS.txt","browser_download_url":"https://x/sums","size":300}
         ]}
        """,
    ).jsonObject

    @Test fun picksTheApkForThePhonesProcessor() {
        val r = UpdateCheck.parse(release, listOf("arm64-v8a", "armeabi-v7a", "armeabi"))!!
        assertEquals("0.3.0", r.version)
        assertEquals("OpenTune-v0.3.0-arm64-v8a.apk", r.apk?.name)
        assertEquals(9_300_000L, r.apk?.bytes)
        assertEquals("SHA256SUMS.txt", r.sums?.name)
        assertEquals("Notes", r.notes)
    }

    @Test fun fallsBackToUniversal() {
        assertEquals("OpenTune-v0.3.0-universal.apk", UpdateCheck.parse(release, listOf("riscv64"))?.apk?.name)
    }

    @Test fun picksSvaraSingleApkAndDigest() {
        val svaraRelease = Json.parseToJsonElement(
            """
            {"tag_name":"v1.3.0","html_url":"https://github.com/ishubham1312/Svara/releases/tag/v1.3.0","body":"Changes",
             "assets":[
              {"name":"Svara-v1.3.0.apk","browser_download_url":"https://x/svara.apk","size":134554992,"digest":"sha256:322032ea3152f9ddcc9ea9de3915728c47f103a95acdf703ab0ae7cab21969b9"}
             ]}
            """,
        ).jsonObject
        val r = UpdateCheck.parse(svaraRelease, listOf("arm64-v8a"))!!
        assertEquals("1.3.0", r.version)
        assertEquals("Svara-v1.3.0.apk", r.apk?.name)
        assertEquals(134_554_992L, r.apk?.bytes)
        assertEquals("322032ea3152f9ddcc9ea9de3915728c47f103a95acdf703ab0ae7cab21969b9", r.apk?.sha256)
    }

    @Test fun snoozesLaterForOneDay() {
        val now = 1_000_000L
        val until = now + UpdateCheck.SNOOZE_MS
        assertTrue(UpdateCheck.isSnoozed("1.3.0", until, "1.3.0", now + 1000))
        assertFalse(UpdateCheck.isSnoozed("1.3.0", until, "1.3.0", until))
        assertFalse(UpdateCheck.isSnoozed("1.3.0", until, "1.4.0", now + 1000))
        assertFalse(UpdateCheck.isSnoozed(null, until, "1.3.0", now + 1000))
    }

    @Test fun readsTheVersionFromAnApkName() {
        assertEquals("0.5.0", Updater.versionOf("OpenTune-v0.5.0-arm64-v8a.apk"))
        assertEquals("0.4.10", Updater.versionOf("OpenTune-v0.4.10-universal.apk"))
        assertEquals("1.2", Updater.versionOf("OpenTune-v1.2-x86_64.apk"))
        assertEquals("1.2.0", Updater.versionOf("NepTune-v1.2.0-arm64-v8a.apk"))
        assertEquals("1.2.0", Updater.versionOf("Svara-v1.2.0.apk"))
        assertEquals("1.3.0", Updater.versionOf("Svara-v1.3.0-arm64-v8a.apk"))
        assertNull(Updater.versionOf("Svara-TV-v1.2.0.apk"))
        assertNull(Updater.versionOf("NepTune-TV-v1.2.0.apk"))
        assertNull(Updater.versionOf("OpenTune-v0.5.0-arm64-v8a.apk.part"))
        assertNull(Updater.versionOf("notes.txt"))
    }

    @Test fun readsSha256sumOutput() {
        val sums = """
            0f1e2d3c  OpenTune-v0.3.0-arm64-v8a.apk
            aabbccdd *OpenTune-v0.3.0-universal.apk
        """.trimIndent()
        assertEquals("0f1e2d3c", Updater.expectedSum(sums, "OpenTune-v0.3.0-arm64-v8a.apk"))
        assertEquals("aabbccdd", Updater.expectedSum(sums, "OpenTune-v0.3.0-universal.apk"))
        assertNull(Updater.expectedSum(sums, "OpenTune-v0.3.0-x86_64.apk"))
    }

    @Test fun readsTheLatestReleaseFromWhereTheReleasesPageLeads() {
        val r = UpdateCheck.fromPage("https://github.com/ishubham1312/Svara/releases/tag/v1.2.0", listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals("1.2.0", r.version)
        assertEquals("Svara-v1.2.0.apk", r.apk?.name)
        assertEquals("https://github.com/ishubham1312/Svara/releases/download/v1.2.0/Svara-v1.2.0.apk", r.apk?.url)
        assertEquals("https://github.com/ishubham1312/Svara/releases/download/v1.2.0/SHA256SUMS.txt", r.sums?.url)
        // No release yet: the page stays on the release list.
        assertNull(UpdateCheck.fromPage("https://github.com/ishubham1312/Svara/releases", listOf("arm64-v8a")))
    }
}
