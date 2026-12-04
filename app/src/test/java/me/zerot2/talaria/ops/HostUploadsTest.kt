package me.zerot2.talaria.ops

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.auth.SignedInFixture
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostUploadsTest {
    private val fixture = SignedInFixture()
    private val disk = FakeFiles(fixture.dashboard)
    private var config = """{"terminal":{"backend":"local"}}"""
    private val uploads = HostUploads(FilesApi(fixture.api) { null }) { Json.decodeFromString<JsonObject>(config) }

    @After
    fun tearDown() = fixture.dashboard.close()

    private fun volumes(vararg entries: String): JsonObject =
        Json.decodeFromString("""{"terminal":{"docker_volumes":[${entries.joinToString(",") { "\"$it\"" }}]}}""")

    @Test
    fun aLargeFileGoesToTheUploadsFolderAndTheMessageGetsItsPath() = runBlocking {
        val plan = uploads.plan() as HostUploads.Plan.Ready
        assertEquals(HostUploads.Plan.Ready("/data/talaria-uploads", "/data/talaria-uploads"), plan)
        val bytes = ByteArray(300_000) { it.toByte() }
        val sent = uploads.upload(plan, "clip.mp4", "video/mp4", bytes.size.toLong(), open = { bytes.inputStream() })
        assertEquals(HostUploads.Uploaded("clip.mp4", "/data/talaria-uploads/clip.mp4", "/data/talaria-uploads/clip.mp4"), sent)
        assertArrayEquals(bytes, disk.files.getValue(sent.hostPath))
        assertEquals("`/data/talaria-uploads/clip.mp4`", HostUploads.mention(sent.agentPath))
        // Taken off the message: taken off the host too.
        uploads.discard(sent)
        assertNull(disk.files[sent.hostPath])
    }

    @Test
    fun aTakenNameIsKeptAndTheNewFileGoesBesideIt() = runBlocking {
        disk.files["/data/talaria-uploads/notes.zip"] = byteArrayOf(1)
        disk.files["/data/talaria-uploads/notes (1).zip"] = byteArrayOf(2)
        val plan = HostUploads.Plan.Ready("/data/talaria-uploads", "/data/talaria-uploads")
        val sent = uploads.upload(plan, "notes.zip", "application/zip", 3, open = { byteArrayOf(7, 8, 9).inputStream() })
        assertEquals("/data/talaria-uploads/notes (2).zip", sent.agentPath)
        assertArrayEquals(byteArrayOf(1), disk.files.getValue("/data/talaria-uploads/notes.zip"))
    }

    @Test
    fun aDockerAgentGetsTheFileThroughItsMountedFolder() = runBlocking {
        disk.backend = "docker"
        config = """{"terminal":{"backend":"docker","docker_volumes":["/data/shared:/mnt/shared"]}}"""
        val plan = uploads.plan() as HostUploads.Plan.Ready
        assertEquals(HostUploads.Plan.Ready("/data/shared/talaria-uploads", "/mnt/shared/talaria-uploads"), plan)
        val sent = uploads.upload(plan, "clip.mp4", "video/mp4", 2, open = { byteArrayOf(1, 2).inputStream() })
        // Written on the host, named as the container sees it.
        assertEquals("/mnt/shared/talaria-uploads/clip.mp4", sent.agentPath)
        assertArrayEquals(byteArrayOf(1, 2), disk.files.getValue("/data/shared/talaria-uploads/clip.mp4"))
    }

    @Test
    fun aChosenFolderIsUsedAndForDockerMustBeInAMountedOne() = runBlocking {
        assertEquals(HostUploads.Plan.Ready("/data/inbox", "/data/inbox"), uploads.plan("/data/inbox"))
        disk.backend = "docker"
        config = """{"terminal":{"docker_volumes":["/data/shared:/mnt/shared"]}}"""
        assertEquals(HostUploads.Plan.Ready("/data/shared/big", "/mnt/shared/big"), uploads.plan("/data/shared/big"))
        assertEquals(HostUploads.Plan.Ready("/data/shared", "/mnt/shared"), uploads.plan("/data/shared"))
        // Beside the mount, not in it: /data/sharedx is not /data/shared.
        assertEquals(HostUploads.Plan.NeedsVolume, uploads.plan("/data/sharedx"))
    }

    @Test
    fun aDockerAgentWithNothingMountedNeedsAVolume() = runBlocking {
        disk.backend = "docker"
        config = """{"terminal":{"backend":"docker","docker_volumes":[]}}"""
        assertEquals(HostUploads.Plan.NeedsVolume, uploads.plan())
    }

    @Test
    fun anAgentOnAnotherMachineCannotBeGivenAFile() = runBlocking {
        disk.backend = "ssh"
        assertEquals(HostUploads.Plan.Unsupported, uploads.plan())
    }

    @Test
    fun mountsAreReadAsHermesReadsThem() {
        // /workspace wins over an earlier mount; read-only and named volumes are left out.
        assertEquals("/srv/work" to "/workspace", HostUploads.dockerMount(volumes("/srv/a:/a", "/srv/work:/workspace/")))
        assertEquals("/srv/b" to "/b", HostUploads.dockerMount(volumes("/srv/a:/a:ro", "cache:/cache", "/srv/b:/b:rw")))
        assertEquals("~/hermes" to "/mnt/h", HostUploads.dockerMount(volumes("~/hermes:/mnt/h")))
        assertEquals("C:/data" to "/workspace", HostUploads.dockerMount(volumes("C:/data:/workspace")))
        assertNull(HostUploads.dockerMount(volumes("/srv/a:/a:ro,z", "named:/x")))
        // The terminal environment's form: the list as JSON text.
        val asText = Json.decodeFromString<JsonObject>("""{"terminal":{"docker_volumes":"[\"/srv/c:/c\"]"}}""")
        assertEquals("/srv/c" to "/c", HostUploads.dockerMount(asText))
        assertNull(HostUploads.dockerMount(Json.decodeFromString("""{"terminal":{}}""")))
    }
}
