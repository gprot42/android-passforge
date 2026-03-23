package com.passforge.data

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class KeePassRepositoryTest {

    private lateinit var repository: KeePassRepository

    @Before
    fun setup() {
        repository = KeePassRepository(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun `initial state is locked with no entries`() {
        val state = repository.state.value
        assertFalse(state.isUnlocked)
        assertTrue(state.entries.isEmpty())
        assertNull(state.databasePath)
    }

    @Test
    fun `loadCsv parses headers and entries`() {
        val csv = """
            Title,Username,Password,URL,Notes
            Gmail,user@gmail.com,pass123,https://mail.google.com,My email
            GitHub,devuser,ghtoken,https://github.com,Code hosting
        """.trimIndent()

        val result = repository.loadCsv(ByteArrayInputStream(csv.toByteArray()))

        assertTrue(result.isSuccess)
        val state = repository.state.value
        assertTrue(state.isUnlocked)
        assertEquals(2, state.entries.size)

        val gmail = state.entries[0]
        assertEquals("Gmail", gmail.title)
        assertEquals("user@gmail.com", gmail.username)
        assertEquals("pass123", gmail.password)
        assertEquals("https://mail.google.com", gmail.url)
        assertEquals("My email", gmail.notes)

        val github = state.entries[1]
        assertEquals("GitHub", github.title)
        assertEquals("devuser", github.username)
    }

    @Test
    fun `loadCsv handles quoted fields with commas`() {
        val csv = """
            Title,Username,Password,URL,Notes
            "My, Site",admin,"p@ss,word",https://example.com,"some, notes"
        """.trimIndent()

        val result = repository.loadCsv(ByteArrayInputStream(csv.toByteArray()))

        assertTrue(result.isSuccess)
        assertEquals(1, repository.state.value.entries.size)
        val entry = repository.state.value.entries[0]
        assertEquals("My, Site", entry.title)
        assertEquals("p@ss,word", entry.password)
        assertEquals("some, notes", entry.notes)
    }

    @Test
    fun `loadCsv handles no-header CSV with default column order`() {
        val csv = """
            MyBank,bankuser,bankpass,https://bank.com,banking notes,Finance
        """.trimIndent()

        val result = repository.loadCsv(ByteArrayInputStream(csv.toByteArray()))

        assertTrue(result.isSuccess)
        assertEquals(1, repository.state.value.entries.size)
        val entry = repository.state.value.entries[0]
        assertEquals("MyBank", entry.title)
        assertEquals("bankuser", entry.username)
        assertEquals("bankpass", entry.password)
    }

    @Test
    fun `loadCsv handles empty input`() {
        val result = repository.loadCsv(ByteArrayInputStream("".toByteArray()))
        assertTrue(result.isSuccess)
        assertTrue(repository.state.value.entries.isEmpty())
    }

    @Test
    fun `findEntriesForDomain matches URL domain`() {
        loadTestEntries()

        val results = repository.findEntriesForDomain("github.com")
        assertEquals(1, results.size)
        assertEquals("GitHub", results[0].title)
    }

    @Test
    fun `findEntriesForDomain matches with www prefix`() {
        loadTestEntries()

        val results = repository.findEntriesForDomain("www.google.com")
        assertEquals(1, results.size)
        assertEquals("Gmail", results[0].title)
    }

    @Test
    fun `findEntriesForDomain returns empty for no match`() {
        loadTestEntries()
        val results = repository.findEntriesForDomain("unknown-site.org")
        assertTrue(results.isEmpty())
    }

    @Test
    fun `findEntriesForPackage matches by package name parts`() {
        loadTestEntries()

        val results = repository.findEntriesForPackage("com.google.android.gm")
        assertEquals(1, results.size)
        assertEquals("Gmail", results[0].title)
    }

    @Test
    fun `findEntriesForPackage returns empty for unrelated package`() {
        loadTestEntries()
        val results = repository.findEntriesForPackage("com.random.app")
        assertTrue(results.isEmpty())
    }

    @Test
    fun `lock clears entries and sets unlocked to false`() {
        loadTestEntries()
        assertTrue(repository.state.value.isUnlocked)

        repository.lock()

        assertFalse(repository.state.value.isUnlocked)
        assertTrue(repository.state.value.entries.isEmpty())
    }

    @Test
    fun `detectFileType identifies CSV`() {
        assertEquals(
            KeePassRepository.DatabaseType.CSV,
            KeePassRepository.detectFileType(Uri.parse("content://test/file.csv"), "file.csv")
        )
    }

    @Test
    fun `detectFileType identifies KDBX`() {
        assertEquals(
            KeePassRepository.DatabaseType.KDBX,
            KeePassRepository.detectFileType(Uri.parse("content://test/vault.kdbx"), "vault.kdbx")
        )
    }

    private fun loadTestEntries() {
        val csv = """
            Title,Username,Password,URL,Notes
            Gmail,user@gmail.com,pass123,https://mail.google.com,email
            GitHub,devuser,ghtoken,https://github.com,code
            Slack,slackuser,slackpass,https://slack.com,chat
        """.trimIndent()
        repository.loadCsv(ByteArrayInputStream(csv.toByteArray()))
    }
}
