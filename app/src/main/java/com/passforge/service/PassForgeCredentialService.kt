package com.passforge.service

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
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
import com.passforge.data.KeeEntry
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

        val origin = extractOriginFromRequest(request)
        Debug.log("onBeginGetCredential: origin=$origin")

        val domainHints = extractDomainHintsFromRequest(request)
        if (domainHints.isNotEmpty()) {
            Debug.log("onBeginGetCredential: domainHints=${domainHints.joinToString()}")
        }

        val entries = resolveEntriesForRequest(callingPackage, origin, domainHints)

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

    private fun resolveEntriesForRequest(callingPackage: String, origin: String?, domainHints: List<String>): List<KeeEntry> {
        if (!origin.isNullOrBlank()) {
            val domain = try {
                Uri.parse(origin).host ?: origin
            } catch (_: Exception) {
                origin
            }
            Debug.log("onBeginGetCredential: searching by domain=$domain")
            val byDomain = repository.findEntriesForDomain(domain)
            if (byDomain.isNotEmpty()) {
                Debug.log("onBeginGetCredential: domain matches=${byDomain.size}")
                return byDomain
            }
            Debug.log("onBeginGetCredential: no domain matches, falling back")
        }

        if (domainHints.isNotEmpty()) {
            val hinted = linkedSetOf<KeeEntry>()
            for (hint in domainHints) {
                val byHint = repository.findEntriesForDomain(hint)
                if (byHint.isNotEmpty()) {
                    hinted.addAll(byHint)
                }
            }
            if (hinted.isNotEmpty()) {
                Debug.log("onBeginGetCredential: hint-domain matches=${hinted.size}")
                return hinted.toList()
            }
        }

        Debug.log("onBeginGetCredential: searching by package=$callingPackage")
        val byPackage = repository.findEntriesForPackage(callingPackage)
        if (byPackage.isNotEmpty()) {
            Debug.log("onBeginGetCredential: package matches=${byPackage.size}")
            return byPackage
        }

        if (isBrowserPackage(callingPackage)) {
            val all = repository.state.value.entries
            if (domainHints.isNotEmpty()) {
                val filtered = all.filter { entry ->
                    val haystack = "${entry.url} ${entry.title} ${entry.notes}".lowercase()
                    domainHints.any { hint ->
                        val h = hint.lowercase()
                        haystack.contains(h) || haystack.contains(h.substringAfter("www."))
                    }
                }
                if (filtered.isNotEmpty()) {
                    Debug.log("onBeginGetCredential: browser textual hint matches=${filtered.size}")
                    return filtered
                }
            }
            Debug.log("onBeginGetCredential: browser fallback, returning top entries=${all.size}")
            return all
        }

        return emptyList()
    }

    private fun extractOriginFromRequest(request: BeginGetCredentialRequest): String? {
        val keysToTry = listOf(
            "com.android.browser.origin",
            "origin",
            "androidx.credentials.BUNDLE_KEY_ORIGIN",
            "androidx.credentials.provider.BUNDLE_KEY_ORIGIN",
            "request_origin",
            "calling_origin",
            "web_origin"
        )

        for (option in request.beginGetCredentialOptions) {
            val bundle = option.candidateQueryData
            for (key in keysToTry) {
                val v = bundle.getString(key)
                if (!v.isNullOrBlank()) {
                    Debug.log("onBeginGetCredential: origin found with key=$key")
                    return v
                }
            }
        }

        return null
    }

    private fun extractDomainHintsFromRequest(request: BeginGetCredentialRequest): List<String> {
        val hints = linkedSetOf<String>()

        for (option in request.beginGetCredentialOptions) {
            val bundle = option.candidateQueryData
            for (key in bundle.keySet()) {
                val value = bundle.get(key)?.toString() ?: continue
                collectDomainHintsFromText(value).forEach { hints.add(it) }
            }
        }

        return hints.toList()
    }

    private fun collectDomainHintsFromText(text: String): List<String> {
        val out = linkedSetOf<String>()

        val urlRegex = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
        urlRegex.findAll(text).forEach { match ->
            val host = try {
                Uri.parse(match.value).host
            } catch (_: Exception) {
                null
            }
            if (!host.isNullOrBlank()) out.add(host.lowercase())
        }

        val domainRegex = Regex("(?<!@)\\b(?:[a-z0-9-]+\\.)+[a-z]{2,}\\b", RegexOption.IGNORE_CASE)
        domainRegex.findAll(text).forEach { match ->
            out.add(match.value.lowercase())
        }

        return out.toList()
    }

    private fun isBrowserPackage(packageName: String): Boolean {
        val p = packageName.lowercase()
        return p.contains("brave") || p.contains("chrome") || p.contains("firefox") ||
            p.contains("opera") || p.contains("edge") || p.contains("vanadium") ||
            p.contains("bromite") || p.contains("cromite") || p.contains("browser")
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
