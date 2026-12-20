package com.ember.reader.core.repository

import android.content.Context
import com.ember.reader.core.database.dao.BookDao
import com.ember.reader.core.database.dao.ServerDao
import com.ember.reader.core.database.entity.ServerEntity
import com.ember.reader.core.grimmory.GrimmoryEndpointFallback
import com.ember.reader.core.grimmory.GrimmoryAppClient
import com.ember.reader.core.grimmory.GrimmoryClient
import com.ember.reader.core.grimmory.GrimmoryTokenManager
import com.ember.reader.core.model.Server
import com.ember.reader.core.network.CredentialEncryption
import com.ember.reader.core.opds.OpdsClient
import com.ember.reader.core.readium.BookOpener
import com.ember.reader.core.sync.KosyncClient
import com.ember.reader.core.sync.SyncStatusRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MockKExtension::class)
class ServerRepositoryTest {

    @MockK
    private lateinit var context: Context

    @MockK
    private lateinit var serverDao: ServerDao

    @MockK
    private lateinit var bookDao: BookDao

    @MockK
    private lateinit var bookOpener: BookOpener

    @MockK
    private lateinit var opdsClient: OpdsClient

    @MockK
    private lateinit var kosyncClient: KosyncClient

    @MockK
    private lateinit var grimmoryClient: GrimmoryClient

    @MockK
    private lateinit var grimmoryAppClient: GrimmoryAppClient

    @MockK
    private lateinit var grimmoryTokenManager: GrimmoryTokenManager

    @MockK
    private lateinit var credentialEncryption: CredentialEncryption

    private val syncStatusRepository = SyncStatusRepository(
        com.ember.reader.core.testutil.FakeSyncStatusDao(),
        java.time.Clock.systemUTC()
    )

    private lateinit var repository: ServerRepository

    @BeforeEach
    fun setUp() {
        repository = ServerRepository(
            context, serverDao, bookDao, bookOpener, opdsClient, kosyncClient,
            grimmoryClient, grimmoryAppClient, grimmoryTokenManager, GrimmoryEndpointFallback(), credentialEncryption,
            syncStatusRepository
        )
    }

    @Test
    fun `save stores passwords via CredentialEncryption`() = runTest {
        val server = Server(
            id = 0,
            name = "Test Server",
            url = "http://localhost",
            opdsUsername = "opds_user",
            opdsPassword = "opds_pass",
            kosyncUsername = "kosync_user",
            kosyncPassword = "kosync_pass"
        )
        coEvery { serverDao.insert(any()) } returns 5L
        every { credentialEncryption.storePassword(any(), any()) } returns Unit

        val id = repository.save(server)

        assertEquals(5L, id)
        verify {
            credentialEncryption.storePassword(
                CredentialEncryption.opdsPasswordKey(5L),
                "opds_pass"
            )
        }
        verify {
            credentialEncryption.storePassword(
                CredentialEncryption.kosyncPasswordKey(5L),
                "kosync_pass"
            )
        }
    }

    @Test
    fun `delete removes passwords from CredentialEncryption`() = runTest {
        val tempDir = java.io.File.createTempFile("test", "dir").apply {
            delete()
            mkdirs()
        }
        every { context.filesDir } returns tempDir
        coEvery { bookDao.getDownloadedBooksForServer(10L) } returns emptyList()
        coEvery { serverDao.deleteById(10L) } returns Unit
        every { credentialEncryption.removePassword(any()) } returns Unit
        every { grimmoryTokenManager.logout(10L) } returns Unit

        repository.delete(10L)

        coVerify { serverDao.deleteById(10L) }
        verify { credentialEncryption.removePassword(CredentialEncryption.opdsPasswordKey(10L)) }
        verify { credentialEncryption.removePassword(CredentialEncryption.kosyncPasswordKey(10L)) }
    }

    @Test
    fun `getById hydrates passwords from CredentialEncryption`() = runTest {
        val entity = ServerEntity(
            id = 7L,
            name = "My Server",
            url = "http://example.com",
            opdsUsername = "opds_user",
            kosyncUsername = "kosync_user"
        )
        coEvery { serverDao.getById(7L) } returns entity
        every {
            credentialEncryption.getPassword(CredentialEncryption.opdsPasswordKey(7L))
        } returns "stored_opds_pass"
        every {
            credentialEncryption.getPassword(CredentialEncryption.kosyncPasswordKey(7L))
        } returns "stored_kosync_pass"
        every {
            credentialEncryption.getPassword("grimmory_password_7")
        } returns ""

        val server = repository.getById(7L)

        assertNotNull(server)
        assertEquals("stored_opds_pass", server!!.opdsPassword)
        assertEquals("stored_kosync_pass", server.kosyncPassword)
    }

    @Test
    fun `testOpdsConnection delegates to OpdsClient`() = runTest {
        coEvery {
            opdsClient.testConnection("http://example.com", "user", "pass")
        } returns Result.success("Library")

        val result = repository.testOpdsConnection("http://example.com", "user", "pass")

        assertTrue(result.isSuccess)
        assertEquals("Library", result.getOrNull())
        coVerify { opdsClient.testConnection("http://example.com", "user", "pass") }
    }

    @Test
    fun `testKosyncConnection delegates to KosyncClient`() = runTest {
        coEvery {
            kosyncClient.authenticate("http://example.com", "user", "pass")
        } returns Result.success(Unit)

        val result = repository.testKosyncConnection("http://example.com", "user", "pass")

        assertTrue(result.isSuccess)
        coVerify { kosyncClient.authenticate("http://example.com", "user", "pass") }
    }

    @Test
    fun `save then getById round-trips opdsEnabled and kosyncEnabled`() = runTest {
        val server = Server(
            id = 0,
            name = "Test Server",
            url = "http://localhost",
            opdsUsername = "opds_user",
            opdsPassword = "opds_pass",
            kosyncUsername = "kosync_user",
            kosyncPassword = "kosync_pass",
            opdsEnabled = true,
            kosyncEnabled = false
        )
        coEvery { serverDao.insert(any()) } returns 9L
        every { credentialEncryption.storePassword(any(), any()) } returns Unit
        coEvery { serverDao.getById(9L) } returns com.ember.reader.core.database.entity.ServerEntity(
            id = 9L,
            name = "Test Server",
            url = "http://localhost",
            opdsUsername = "opds_user",
            kosyncUsername = "kosync_user",
            opdsEnabled = true,
            kosyncEnabled = false
        )
        every { credentialEncryption.getPassword(any()) } returns ""

        val savedId = repository.save(server)
        val loaded = repository.getById(savedId)

        assertNotNull(loaded)
        assertTrue(loaded!!.opdsEnabled)
        assertFalse(loaded.kosyncEnabled)
    }

    private fun stubExistingServer(id: Long, url: String, opdsPassword: String) {
        coEvery { serverDao.getById(id) } returns ServerEntity(
            id = id,
            name = "Server",
            url = url,
            opdsUsername = "user",
            kosyncUsername = ""
        )
        // The catch-all for the other passwords is stubbed by the test, before this: a later
        // catch-all would win over this specific answer.
        every {
            credentialEncryption.getPassword(CredentialEncryption.opdsPasswordKey(id))
        } returns opdsPassword
        every { credentialEncryption.storePassword(any(), any()) } returns Unit
        coEvery { serverDao.update(any()) } returns Unit
    }

    private fun editedServer(id: Long, name: String = "Server", url: String, opdsPassword: String) = Server(
        id = id,
        name = name,
        url = url,
        opdsUsername = "user",
        opdsPassword = opdsPassword,
        kosyncUsername = "",
        kosyncPassword = ""
    )

    @Test
    fun `saving a server with a new address reports a connection change`() = runTest {
        every { credentialEncryption.getPassword(any()) } returns ""
        stubExistingServer(3L, url = "http://old", opdsPassword = "pw")
        val changes = mutableListOf<Unit>()
        val collecting = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.observeConnectionChanges(3L).toList(changes)
        }

        repository.save(editedServer(3L, url = "http://new", opdsPassword = "pw"))

        assertEquals(1, changes.size)
        collecting.cancel()
    }

    @Test
    fun `saving a server with only a new password reports a connection change`() = runTest {
        every { credentialEncryption.getPassword(any()) } returns ""
        stubExistingServer(3L, url = "http://old", opdsPassword = "pw")
        val changes = mutableListOf<Unit>()
        val collecting = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.observeConnectionChanges(3L).toList(changes)
        }

        repository.save(editedServer(3L, url = "http://old", opdsPassword = "different"))

        assertEquals(1, changes.size)
        collecting.cancel()
    }

    @Test
    fun `renaming a server reports nothing, and neither does another server's edit`() = runTest {
        every { credentialEncryption.getPassword(any()) } returns ""
        stubExistingServer(3L, url = "http://old", opdsPassword = "pw")
        stubExistingServer(4L, url = "http://other", opdsPassword = "pw")
        val changes = mutableListOf<Unit>()
        val collecting = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.observeConnectionChanges(3L).toList(changes)
        }

        repository.save(editedServer(3L, name = "Renamed", url = "http://old", opdsPassword = "pw"))
        repository.save(editedServer(4L, url = "http://moved", opdsPassword = "pw"))

        assertTrue(changes.isEmpty())
        collecting.cancel()
    }
}
