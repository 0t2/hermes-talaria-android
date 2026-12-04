package me.zerot2.talaria.management

import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okio.Buffer
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.*
import mockwebserver3.MockResponse
import org.junit.Assert.*
import org.junit.Test

class ArchivesTest {
    @Test fun anOverlappingBackupCannotReportCompletionForTheWrongProcess() = runBlocking {
        val fixture = SignedInFixture()
        fixture.dashboard.use { server ->
            server.api["/api/actions/backup/status"] = { FakeDashboard.json(200, """{"name":"backup","running":false,"pid":5,"exit_code":0}""") }
            val archives = Archives(fixture.api, "work")
            assertNull(archives.progress("backup", 6))
            assertEquals("0", archives.progress("backup", 5)?.get("exit_code").toString())
        }
    }

    @Test fun authenticatedArchiveTransfersUseTheSelectedProfileAndMultipartFile() = runBlocking {
        val fixture = SignedInFixture()
        fixture.dashboard.use { dashboard ->
            val archive = Archives(fixture.api, "alice")
            val bytes = ByteArrayOutputStream().also { stream ->
                ZipOutputStream(stream).use { zip ->
                    zip.putNextEntry(ZipEntry("fixture.txt"))
                    zip.write("fixture contents".toByteArray())
                    zip.closeEntry()
                }
            }.toByteArray()
            dashboard.routes["/api/ops/backup/download"] = { call ->
                assertEquals("/backups/test.zip", call.url.queryParameter("archive"))
                assertEquals("alice", call.url.queryParameter("profile"))
                MockResponse.Builder().body(Buffer().write(bytes)).build()
            }
            val target = File.createTempFile("archive-test-", ".zip")
            try {
                archive.download("/backups/test.zip", target)
                assertArrayEquals(bytes, target.readBytes())
                dashboard.routes["/api/ops/import-upload"] = { call ->
                    assertEquals("alice", call.url.queryParameter("profile"))
                    assertTrue(call.body.utf8().contains("name=\"file\"; filename=\"local.zip\""))
                    assertTrue(call.body.utf8().contains("name=\"force\""))
                    assertTrue(call.body.utf8().contains("fixture.txt"))
                    FakeDashboard.json(200, """{"started":true}""")
                }
                assertEquals("true", archive.restore("local.zip", target.length(), target::inputStream)["started"].toString())
            } finally { target.delete() }
        }
    }
}
