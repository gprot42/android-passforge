package com.passforge.service

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import com.passforge.PassForgeApplication
import com.passforge.R
import com.passforge.ui.CredentialPickerActivity
import com.passforge.ui.UnlockActivity
import com.passforge.util.Debug

class PassForgeCredentialService : CredentialProviderService() {

    private val repository by lazy {
        (application as PassForgeApplication).repository
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>
    ) {
        val callingPackage = request.callingAppInfo?.packageName ?: ""
        Debug.log("onBeginGetCredential: callingPackage=$callingPackage")

        val passwordOptions = request.beginGetCredentialOptions.filterIsInstance<BeginGetPasswordOption>()
        Debug.log("onBeginGetCredential: passwordOptions count=${passwordOptions.size}")

        if (passwordOptions.isEmpty()) {
            callback.onResult(BeginGetCredentialResponse())
            return
        }

        if (!repository.state.value.isUnlocked) {
            Debug.log("onBeginGetCredential: database not unlocked")
            val unlockIntent = Intent(this, UnlockActivity::class.java).apply {
                putExtra(UnlockActivity.EXTRA_PACKAGE_NAME, callingPackage)
                putExtra(UnlockActivity.EXTRA_IS_CREDENTIAL_REQUEST, true)
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                System.currentTimeMillis().toInt(),
                unlockIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            callback.onResult(
                BeginGetCredentialResponse(
                    authenticationActions = listOf(AuthenticationAction("Unlock PassForge", pendingIntent))
                )
            )
            return
        }

        var origin: String? = null
        for (option in request.beginGetCredentialOptions) {
            val optionOrigin = option.candidateQueryData.getString("com.android.browser.origin")
                ?: option.candidateQueryData.getString("origin")
            if (optionOrigin != null) {
                origin = optionOrigin
                break
            }
        }
        Debug.log("onBeginGetCredential: origin=$origin")

        val entries = if (origin != null) {
            val domain = android.net.Uri.parse(origin).host ?: origin
            Debug.log("onBeginGetCredential: searching by domain=$domain")
            repository.findEntriesForDomain(domain)
        } else {
            Debug.log("onBeginGetCredential: searching by package=$callingPackage")
            repository.findEntriesForPackage(callingPackage)
        }

        Debug.log("onBeginGetCredential: found ${entries.size} entries")

        if (entries.isEmpty()) {
            callback.onResult(BeginGetCredentialResponse())
            return
        }

        val option = passwordOptions.first()
        val credentialEntries = entries.take(10).mapIndexed { index, entry ->
            val intent = Intent(this, CredentialPickerActivity::class.java).apply {
                putExtra(CredentialPickerActivity.EXTRA_ENTRY_UUID, entry.uuid)
                putExtra(CredentialPickerActivity.EXTRA_PACKAGE_NAME, callingPackage)
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                index,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            PasswordCredentialEntry.Builder(
                this,
                entry.username,
                pendingIntent,
                option
            )
                .setDisplayName(entry.title.ifEmpty { entry.username })
                .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                .build()
        }

        callback.onResult(
            BeginGetCredentialResponse(credentialEntries = credentialEntries)
        )
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>
    ) {
        callback.onError(
            androidx.credentials.exceptions.CreateCredentialCustomException(
                "TYPE_UNSUPPORTED",
                "Creating credentials not supported"
            )
        )
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>
    ) {
        repository.lock()
        callback.onResult(null)
    }
}
