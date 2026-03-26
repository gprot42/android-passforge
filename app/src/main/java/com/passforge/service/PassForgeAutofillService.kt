package com.passforge.service

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.app.slice.Slice
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.Presentations
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import com.passforge.PassForgeApplication
import com.passforge.R
import com.passforge.data.KeeEntry
import com.passforge.ui.UnlockActivity
import com.passforge.ui.AutofillAuthActivity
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

        Debug.log(
            "onFillRequest: detected fields usernameId=${parsedFields.usernameId != null}, passwordId=${parsedFields.passwordId != null}"
        )
        
        val usernameIds = parsedFields.usernameCandidateIds.plus(listOfNotNull(parsedFields.usernameId)).distinct()
        val passwordIds = parsedFields.passwordCandidateIds.plus(listOfNotNull(parsedFields.passwordId)).distinct()

        if (!repository.state.value.isUnlocked) {
            val allIds = (usernameIds + passwordIds).distinct()
            if (allIds.isEmpty()) {
                callback.onSuccess(null)
                return
            }

            val reqCode = System.currentTimeMillis().toInt()
            val unlockIntent = Intent(this, UnlockActivity::class.java).apply {
                putExtra(UnlockActivity.EXTRA_PACKAGE_NAME, packageName)
                putExtra(UnlockActivity.EXTRA_IS_AUTOFILL_REQUEST, true)
                putExtra(UnlockActivity.EXTRA_WEB_DOMAIN, webDomain)
                putExtra(UnlockActivity.EXTRA_USERNAME_IDS, usernameIds.toTypedArray())
                putExtra(UnlockActivity.EXTRA_PASSWORD_IDS, passwordIds.toTypedArray())
                data = android.net.Uri.parse("passforge://autofill/$reqCode")
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                reqCode,
                unlockIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            
            val presentation = RemoteViews(applicationContext.packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "Unlock PassForge")
            }
            
            val datasetBuilder = Dataset.Builder(presentation)
            for (id in usernameIds) {
                datasetBuilder.setValue(id, AutofillValue.forText("placeholder"))
            }
            for (id in passwordIds) {
                datasetBuilder.setValue(id, AutofillValue.forText("placeholder"))
            }
            datasetBuilder.setAuthentication(pendingIntent.intentSender)
            
            val responseBuilder = FillResponse.Builder()
            responseBuilder.addDataset(datasetBuilder.build())
            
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

        if (entries.isNotEmpty()) {
            Debug.log(
                "onFillRequest: top matches=" + entries.take(5).joinToString(" | ") { e ->
                    "${e.title.ifEmpty { "(untitled)" }}@${e.url.ifEmpty { "no-url" }}"
                }
            )
        }
        
        Debug.log("onFillRequest: found ${entries.size} entries")
        
        if (entries.isEmpty()) {
            callback.onSuccess(null)
            return
        }

        val responseBuilder = FillResponse.Builder()

        val reqCode = System.currentTimeMillis().toInt()
        val unlockIntent = Intent(this, UnlockActivity::class.java).apply {
            putExtra(UnlockActivity.EXTRA_PACKAGE_NAME, packageName)
            putExtra(UnlockActivity.EXTRA_IS_AUTOFILL_REQUEST, true)
            putExtra(UnlockActivity.EXTRA_WEB_DOMAIN, webDomain)
            putExtra(UnlockActivity.EXTRA_USERNAME_IDS, usernameIds.toTypedArray())
            putExtra(UnlockActivity.EXTRA_PASSWORD_IDS, passwordIds.toTypedArray())
            data = android.net.Uri.parse("passforge://autofill/$reqCode")
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            reqCode,
            unlockIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val bestEntry = entries.first()
        Debug.log("onFillRequest: adding entry title='${bestEntry.title}', user='${bestEntry.username}'")

        val shortTitle = if (bestEntry.username.isNotEmpty()) {
            "PassForge: ${bestEntry.username}"
        } else {
            "PassForge: ${bestEntry.title.take(30)}"
        }
        val presentation = RemoteViews(applicationContext.packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, shortTitle)
        }

        val builder = Dataset.Builder(presentation)
        for (id in usernameIds) {
            builder.setValue(id, AutofillValue.forText("placeholder"))
        }
        for (id in passwordIds) {
            builder.setValue(id, AutofillValue.forText("placeholder"))
        }
        builder.setAuthentication(pendingIntent.intentSender)
        responseBuilder.addDataset(builder.build())

        Debug.log("onFillRequest: returning 1 dataset with UnlockActivity auth")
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
        packageName: String,
        inlineSpec: InlinePresentationSpec? = null
    ): Dataset? {
        val presentation = RemoteViews(applicationContext.packageName, android.R.layout.simple_list_item_2).apply {
            setTextViewText(android.R.id.text1, entry.title)
            setTextViewText(android.R.id.text2, entry.username)
        }

        val usernameIds = mutableListOf<AutofillId>()
        val passwordIds = mutableListOf<AutofillId>()

        fields.usernameId?.let { usernameIds.add(it) }
        for (id in fields.usernameCandidateIds) {
            if (id != fields.usernameId) usernameIds.add(id)
        }
        fields.passwordId?.let { passwordIds.add(it) }
        for (id in fields.passwordCandidateIds) {
            if (id != fields.passwordId) passwordIds.add(id)
        }

        val allIds = usernameIds + passwordIds
        if (allIds.isEmpty()) return null

        Debug.log("buildDataset: usernameIds=${usernameIds.size}, passwordIds=${passwordIds.size}")

        val builder = Dataset.Builder(presentation)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineSpec != null) {
            try {
                val pendingIntent = PendingIntent.getActivity(
                    applicationContext, 0,
                    Intent(),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
                ) ?: PendingIntent.getActivity(
                    applicationContext, entry.hashCode(),
                    Intent(applicationContext, AutofillAuthActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE
                )
                val slice = android.app.slice.Slice.Builder(
                    Uri.parse("content://com.passforge.inline/${entry.hashCode()}"),
                    android.app.slice.SliceSpec("type/test", 1)
                ).addText(entry.title, null, listOf("title"))
                 .addText(entry.username, null, listOf("subtitle"))
                 .addIcon(
                     Icon.createWithResource(applicationContext, R.mipmap.ic_launcher),
                     null, listOf("icon")
                 ).build()
                val inlinePresentation = InlinePresentation(slice, inlineSpec, false)
                builder.setInlinePresentation(inlinePresentation)
                Debug.log("buildDataset: added inline presentation for '${entry.title}'")
            } catch (e: Exception) {
                Debug.error("buildDataset: inline presentation failed", e)
            }
        }

        for (id in usernameIds) {
            builder.setValue(id, AutofillValue.forText(entry.username))
        }
        for (id in passwordIds) {
            builder.setValue(id, AutofillValue.forText(entry.password))
        }

        return builder.build()
    }

    private fun parseStructure(structure: AssistStructure): ParsedFields {
        var usernameId: AutofillId? = null
        var passwordId: AutofillId? = null
        var candidateCount = 0
        val sampleHints = mutableListOf<String>()
        val usernameCandidates = linkedMapOf<AutofillId, Int>()
        val passwordCandidates = linkedMapOf<AutofillId, Int>()

        for (i in 0 until structure.windowNodeCount) {
            val windowNode = structure.getWindowNodeAt(i)
            val viewNode = windowNode.rootViewNode
            parseNode(viewNode) { id, hints ->
                candidateCount++
                if (sampleHints.size < 8) {
                    val sample = hints.joinToString("|").take(120)
                    sampleHints.add(sample)
                }
                val score = scoreHints(hints)
                when {
                    hints.any { it.contains("password", ignoreCase = true) } -> {
                        if (score > 0) {
                            passwordCandidates[id] = maxOf(passwordCandidates[id] ?: 0, score + 20)
                        }
                        if (passwordId == null) passwordId = id
                    }
                    hints.any { it.contains("username", ignoreCase = true) || 
                                it.contains("email", ignoreCase = true) ||
                                it.contains("login", ignoreCase = true) } -> {
                        if (score > 0) {
                            usernameCandidates[id] = maxOf(usernameCandidates[id] ?: 0, score)
                        }
                        if (usernameId == null) usernameId = id
                    }
                }
            }
        }

        if (usernameCandidates.isNotEmpty()) {
            usernameId = usernameCandidates.maxByOrNull { it.value }?.key ?: usernameId
        }
        if (passwordCandidates.isNotEmpty()) {
            passwordId = passwordCandidates.maxByOrNull { it.value }?.key ?: passwordId
        }

        Debug.log("parseStructure: candidates=$candidateCount, usernameId=$usernameId, passwordId=$passwordId")
        if (usernameCandidates.isNotEmpty() || passwordCandidates.isNotEmpty()) {
            Debug.log(
                "parseStructure: usernameCandidates=${usernameCandidates.size}, passwordCandidates=${passwordCandidates.size}"
            )
        }
        if (usernameId == null && passwordId == null && sampleHints.isNotEmpty()) {
            Debug.log("parseStructure: sampleHints=${sampleHints.joinToString(" || ")}")
        }

        return ParsedFields(
            usernameId = usernameId,
            passwordId = passwordId,
            usernameCandidateIds = usernameCandidates.keys.toList(),
            passwordCandidateIds = passwordCandidates.keys.toList()
        )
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
        node.htmlInfo?.attributes?.forEach { attr ->
            hints.add(attr.first)
            hints.add(attr.second)
        }
        node.className?.let { hints.add(it) }
        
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

        if (autofillId != null && inputType != 0) {
            val lowHints = hints.joinToString(" ").lowercase()
            val strongerHints = mutableListOf<String>()

            if (
                lowHints.contains("email") ||
                lowHints.contains("user") ||
                lowHints.contains("login") ||
                lowHints.contains("identifier") ||
                lowHints.contains("account") ||
                lowHints.contains("phone")
            ) {
                strongerHints.add("email")
            }
            if (
                lowHints.contains("pass") ||
                lowHints.contains("pwd") ||
                lowHints.contains("secret")
            ) {
                strongerHints.add("password")
            }

            if (strongerHints.isNotEmpty()) {
                onField(autofillId, strongerHints)
            }
        }

        for (i in 0 until node.childCount) {
            parseNode(node.getChildAt(i), onField)
        }
    }

    private fun scoreHints(hints: List<String>): Int {
        val text = hints.joinToString(" ").lowercase()
        var score = 0

        if (text.contains("email")) score += 7
        if (text.contains("username") || text.contains("user_name") || text.contains("user")) score += 6
        if (text.contains("login") || text.contains("identifier") || text.contains("account")) score += 5
        if (text.contains("password") || text.contains("pass") || text.contains("pwd")) score += 7
        if (text.contains("input") || text.contains("edit")) score += 2
        if (text.contains("hidden")) score -= 3

        if (text.contains("password") || text.contains("pass") || text.contains("pwd")) score += 20
        if (text.contains("email") || text.contains("username") || text.contains("login")) score += 10

        return score
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    private data class ParsedFields(
        val usernameId: AutofillId?,
        val passwordId: AutofillId?,
        val usernameCandidateIds: List<AutofillId> = emptyList(),
        val passwordCandidateIds: List<AutofillId> = emptyList()
    )
}
