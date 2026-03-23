package com.passforge.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.PasswordCredentialEntry
import com.passforge.PassForgeApplication
import com.passforge.data.DatabaseState
import com.passforge.data.KeeEntry
import com.passforge.data.KeePassRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PassForgeApplication::class)
class CredentialServiceTest {

    private lateinit var service: PassForgeCredentialService
    private lateinit var mockRepository: KeePassRepository
    private val stateFlow = MutableStateFlow(DatabaseState())

    @Before
    fun setup() {
        mockRepository = mock {
            on { state } doReturn stateFlow
        }

        service = Robolectric.setupService(PassForgeCredentialService::class.java)

        val appField = PassForgeCredentialService::class.java.getDeclaredField("repository\$delegate")
        appField.isAccessible = true
        val lazyField = appField.get(service)
        val lazyImpl = lazyField.javaClass.getDeclaredField("_value")
        lazyImpl.isAccessible = true
        lazyImpl.set(lazyField, mockRepository)
    }

    @Test
    fun `returns empty response when no password options in request`() {
        stateFlow.value = DatabaseState(isUnlocked = true, entries = testEntries())

        val request: BeginGetCredentialRequest = mock {
            on { callingAppInfo } doReturn null
            on { beginGetCredentialOptions } doReturn emptyList()
        }

        var response: BeginGetCredentialResponse? = null
        val callback = object : OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> {
            override fun onResult(result: BeginGetCredentialResponse) { response = result }
            override fun onError(error: GetCredentialException) { fail("Should not error") }
        }

        service.onBeginGetCredentialRequest(request, CancellationSignal(), callback)

        assertNotNull(response)
        assertTrue(response!!.credentialEntries.isEmpty())
    }

    @Test
    fun `returns authentication action when database is locked`() {
        stateFlow.value = DatabaseState(isUnlocked = false)

        val passwordOption: BeginGetPasswordOption = mock()
        val request: BeginGetCredentialRequest = mock {
            on { callingAppInfo } doReturn null
            on { beginGetCredentialOptions } doReturn listOf(passwordOption)
        }

        var response: BeginGetCredentialResponse? = null
        val callback = object : OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> {
            override fun onResult(result: BeginGetCredentialResponse) { response = result }
            override fun onError(error: GetCredentialException) { fail("Should not error") }
        }

        service.onBeginGetCredentialRequest(request, CancellationSignal(), callback)

        assertNotNull(response)
        assertTrue(response!!.authenticationActions.isNotEmpty())
    }

    @Test
    fun `queries repository for matching entries when unlocked`() {
        val entries = testEntries()
        stateFlow.value = DatabaseState(isUnlocked = true, entries = entries)

        whenever(mockRepository.findEntriesForPackage(any())).thenReturn(entries)

        val passwordOption: BeginGetPasswordOption = mock {
            on { candidateQueryData } doReturn Bundle()
        }
        val request: BeginGetCredentialRequest = mock {
            on { callingAppInfo } doReturn null
            on { beginGetCredentialOptions } doReturn listOf(passwordOption)
        }

        var response: BeginGetCredentialResponse? = null
        var error: GetCredentialException? = null
        val callback = object : OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> {
            override fun onResult(result: BeginGetCredentialResponse) { response = result }
            override fun onError(e: GetCredentialException) { error = e }
        }

        try {
            service.onBeginGetCredentialRequest(request, CancellationSignal(), callback)
        } catch (_: android.content.res.Resources.NotFoundException) {
            // Icon resource lookup fails in Robolectric service context
            // but verifying the repository was queried proves the flow reached entry building
        }

        verify(mockRepository).findEntriesForPackage("")
    }

    @Test
    fun `lock clears credential state`() {
        service.onClearCredentialStateRequest(
            mock(),
            CancellationSignal(),
            object : OutcomeReceiver<Void?, androidx.credentials.exceptions.ClearCredentialException> {
                override fun onResult(result: Void?) {}
                override fun onError(error: androidx.credentials.exceptions.ClearCredentialException) {
                    fail("Should not error")
                }
            }
        )

        verify(mockRepository).lock()
    }

    private fun testEntries() = listOf(
        KeeEntry("uuid1", "Gmail", "user@gmail.com", "pass1", "https://mail.google.com", "", ""),
        KeeEntry("uuid2", "GitHub", "devuser", "ghtoken", "https://github.com", "", "")
    )
}
