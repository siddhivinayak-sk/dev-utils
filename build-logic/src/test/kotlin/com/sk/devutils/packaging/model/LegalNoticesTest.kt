package com.sk.devutils.packaging.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LegalNoticesTest {

    @Test
    fun `license and notice files directly inside META-INF are notices`() {
        listOf("META-INF/LICENSE", "META-INF/NOTICE.txt", "META-INF/LICENSE-LGPL-3.txt", "META-INF/license.md", "meta-inf/Notice")
            .forEach { assertEquals(it.substringAfter('/'), LegalNotices.noticeFileName(it), it) }
    }

    @Test
    fun `other entries, nested entries, and directories are not notices`() {
        listOf(
            "LICENSE", "META-INF/MANIFEST.MF", "META-INF/", "META-INF/license/LICENSE.txt",
            "META-INF/maven/a/b/LICENSE", "com/example/LICENSE", "META-INF/..\\LICENSE",
        ).forEach { assertNull(LegalNotices.noticeFileName(it), it) }
    }

    @Test
    fun `names differing only in case keep the first entry`() {
        assertEquals(
            mapOf("META-INF/LICENSE" to "LICENSE", "META-INF/NOTICE" to "NOTICE"),
            LegalNotices.noticeFiles(listOf("META-INF/LICENSE", "a.class", "META-INF/license", "META-INF/NOTICE")),
        )
    }

    @Test
    fun `jar directory drops the jar extension`() {
        assertEquals("flatlaf-3.8", LegalNotices.jarDirectoryName("flatlaf-3.8.jar"))
    }
}
