package com.passforge.service

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.passforge.PassForgeApplication
import com.passforge.R
import com.passforge.data.KeeEntry
import com.passforge.ui.UnlockActivity
import com.passforge.util.Debug

class PassForgeAutofillService : AutofillService() {

    private val repository by lazy {
        (application as PassForgeApplication).repository
    }

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        Debug.log("onFillRequest: starting")
        
        val structure = request.fillContexts.lastOrNull()?.structure ?: run {
            Debug.log("onFillRequest: no structure")
            callback.onSuccess(null)
            return
        }

        val parsedFields = parseStructure(structure)
        Debug.log("onFillRequest: usernameId=${parsedFields.usernameId}, passwordId=${parsedFields.passwordId}")
        
        if (parsedFields.usernameId == null && parsedFields.passwordId == null) {
            Debug.log("onFillRequest: no autofill fields found")
            callback.onSuccess(null)
            return
        }

        val packageName = structure.activityComponent?.packageName ?: ""
        Debug.log("onFillRequest: packageName=$packageName")
        
        val webDomain = extractWebDomain(structure)
        Debug.log("onFillRequest: webDomain=$webDomain")
        
        if (!repository.state.value.isUnlocked) {
            val unlockIntent = Intent(this, UnlockActivity::class.java).apply {
                putExtra(UnlockActivity.EXTRA_PACKAGE_NAME, packageName)
                putExtra(UnlockActivity.EXTRA_IS_AUTOFILL_REQUEST, true)
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                unlockIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            
            val presentation = RemoteViews(applicationContext.packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "Unlock PassForge")
            }
            
            val responseBuilder = FillResponse.Builder()
            
            parsedFields.usernameId?.let { usernameId ->
                responseBuilder.setAuthentication(
                    arrayOf(usernameId),
                    pendingIntent.intentSender,
                    presentation
                )
            } ?: parsedFields.passwordId?.let { passwordId ->
                responseBuilder.setAuthentication(
                    arrayOf(passwordId),
                    pendingIntent.intentSender,
                    presentation
                )
            }
            
            callback.onSuccess(responseBuilder.build())
            return
        }

        val entries = if (webDomain != null) {
            Debug.log("onFillRequest: searching by domain=$webDomain")
            repository.findEntriesForDomain(webDomain)
        } else {
            Debug.log("onFillRequest: searching by package=$packageName")
            repository.findEntriesForPackage(packageName)
        }
        
        Debug.log("onFillRequest: found ${entries.size} entries")
        
        if (entries.isEmpty()) {
            callback.onSuccess(null)
            return
        }

        val responseBuilder = FillResponse.Builder()
        
        for (entry in entries.take(5)) {
            Debug.log("onFillRequest: adding entry title='${entry.title}', user='${entry.username}'")
            val dataset = buildDataset(entry, parsedFields, packageName)
            if (dataset != null) {
                responseBuilder.addDataset(dataset)
            }
        }

        callback.onSuccess(responseBuilder.build())
    }
    
    private fun extractWebDomain(structure: AssistStructure): String? {
        for (i in 0 until structure.windowNodeCount) {
            val windowNode = structure.getWindowNodeAt(i)
            val domain = extractDomainFromNode(windowNode.rootViewNode)
            if (domain != null) return domain
        }
        return null
    }
    
    private fun extractDomainFromNode(node: AssistStructure.ViewNode): String? {
        node.webDomain?.let { return it }
        for (i in 0 until node.childCount) {
            val domain = extractDomainFromNode(node.getChildAt(i))
            if (domain != null) return domain
        }
        return null
    }

    private fun buildDataset(
        entry: KeeEntry,
        fields: ParsedFields,
        packageName: String
    ): Dataset? {
        val presentation = RemoteViews(applicationContext.packageName, android.R.layout.simple_list_item_2).apply {
            setTextViewText(android.R.id.text1, entry.title)
            setTextViewText(android.R.id.text2, entry.username)
        }

        val builder = Dataset.Builder(presentation)
        var hasValue = false

        fields.usernameId?.let { id ->
            builder.setValue(id, AutofillValue.forText(entry.username))
            hasValue = true
        }

        fields.passwordId?.let { id ->
            builder.setValue(id, AutofillValue.forText(entry.password))
            hasValue = true
        }

        return if (hasValue) builder.build() else null
    }

    private fun parseStructure(structure: AssistStructure): ParsedFields {
        var usernameId: AutofillId? = null
        var passwordId: AutofillId? = null

        for (i in 0 until structure.windowNodeCount) {
            val windowNode = structure.getWindowNodeAt(i)
            val viewNode = windowNode.rootViewNode
            parseNode(viewNode) { id, hints ->
                when {
                    hints.any { it.contains("username", ignoreCase = true) || 
                                it.contains("email", ignoreCase = true) ||
                                it.contains("login", ignoreCase = true) } -> {
                        if (usernameId == null) usernameId = id
                    }
                    hints.any { it.contains("password", ignoreCase = true) } -> {
                        if (passwordId == null) passwordId = id
                    }
                }
            }
        }

        return ParsedFields(usernameId, passwordId)
    }

    private fun parseNode(
        node: AssistStructure.ViewNode,
        onField: (AutofillId, List<String>) -> Unit
    ) {
        val autofillId = node.autofillId
        val hints = mutableListOf<String>()
        
        node.autofillHints?.let { hints.addAll(it) }
        node.hint?.let { hints.add(it) }
        node.idEntry?.let { hints.add(it) }
        node.text?.toString()?.let { if (it.isNotBlank()) hints.add(it) }
        
        if (autofillId != null && hints.isNotEmpty()) {
            onField(autofillId, hints)
        }
        
        val inputType = node.inputType
        if (autofillId != null && inputType != 0) {
            val typeHints = mutableListOf<String>()
            if (inputType and android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD != 0 ||
                inputType and android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD != 0 ||
                inputType and android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD != 0) {
                typeHints.add("password")
            }
            if (inputType and android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS != 0 ||
                inputType and android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS != 0) {
                typeHints.add("email")
            }
            if (typeHints.isNotEmpty()) {
                onField(autofillId, typeHints)
            }
        }

        for (i in 0 until node.childCount) {
            parseNode(node.getChildAt(i), onField)
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    private data class ParsedFields(
        val usernameId: AutofillId?,
        val passwordId: AutofillId?
    )
}
