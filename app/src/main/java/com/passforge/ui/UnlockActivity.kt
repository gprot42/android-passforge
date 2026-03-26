package com.passforge.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.passforge.util.Debug
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.passforge.PassForgeApplication
import com.passforge.data.KeePassRepository
import com.passforge.data.KeePassRepository.DatabaseType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UnlockActivity : ComponentActivity() {
    
    companion object {
        const val EXTRA_PACKAGE_NAME = "package_name"
        const val EXTRA_IS_AUTOFILL_REQUEST = "is_autofill"
        const val EXTRA_IS_CREDENTIAL_REQUEST = "is_credential"
        const val EXTRA_WEB_DOMAIN = "web_domain"
        const val EXTRA_USERNAME_IDS = "username_ids"
        const val EXTRA_PASSWORD_IDS = "password_ids"
    }
    
    private lateinit var repository: KeePassRepository
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = (application as PassForgeApplication).repository
        
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: ""
        val isAutofill = intent.getBooleanExtra(EXTRA_IS_AUTOFILL_REQUEST, false)
        val webDomain = intent.getStringExtra(EXTRA_WEB_DOMAIN)
        val usernameIds = intent.getParcelableArrayExtra(EXTRA_USERNAME_IDS)
            ?.filterIsInstance<AutofillId>() ?: emptyList()
        val passwordIds = intent.getParcelableArrayExtra(EXTRA_PASSWORD_IDS)
            ?.filterIsInstance<AutofillId>() ?: emptyList()
        
        if (isAutofill && repository.state.value.isUnlocked && (usernameIds.isNotEmpty() || passwordIds.isNotEmpty())) {
            Debug.log("UnlockActivity: DB already unlocked, fast path")
            val resultIntent = buildAutofillResult(webDomain, packageName, usernameIds, passwordIds)
            if (resultIntent != null) {
                Debug.log("UnlockActivity: fast path returning dataset")
                setResult(Activity.RESULT_OK, resultIntent)
            } else {
                setResult(Activity.RESULT_OK)
            }
            finish()
            return
        }
        
        setContent {
            PassForgeTheme {
                UnlockScreen(
                    repository = repository,
                    onUnlocked = {
                        if (isAutofill && (usernameIds.isNotEmpty() || passwordIds.isNotEmpty())) {
                            Debug.log("UnlockActivity: onUnlocked, building autofill result")
                            val resultIntent = buildAutofillResult(
                                webDomain, packageName, usernameIds, passwordIds
                            )
                            if (resultIntent != null) {
                                Debug.log("UnlockActivity: setting RESULT_OK with autofill data")
                                setResult(Activity.RESULT_OK, resultIntent)
                            } else {
                                Debug.log("UnlockActivity: no matching entries, setting RESULT_OK without data")
                                setResult(Activity.RESULT_OK)
                            }
                        } else {
                            Debug.log("UnlockActivity: onUnlocked, not autofill request")
                            setResult(Activity.RESULT_OK)
                        }
                        finish()
                    },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }
    
    private fun buildAutofillResult(
        webDomain: String?,
        packageName: String,
        usernameIds: List<AutofillId>,
        passwordIds: List<AutofillId>
    ): Intent? {
        Debug.log("buildAutofillResult: webDomain=$webDomain, packageName=$packageName, usernameIds=${usernameIds.size}, passwordIds=${passwordIds.size}")
        
        val entries = if (webDomain != null) {
            repository.findEntriesForDomain(webDomain)
        } else {
            repository.findEntriesForPackage(packageName)
        }
        
        Debug.log("buildAutofillResult: found ${entries.size} entries")
        
        if (entries.isEmpty()) return null

        val entry = pickBestEntry(entries, usernameIds, passwordIds)
        Debug.log("buildAutofillResult: adding entry '${entry.title}' user='${entry.username}'")
        
        val presentation = RemoteViews(applicationContext.packageName, android.R.layout.simple_list_item_2).apply {
            setTextViewText(android.R.id.text1, entry.title)
            setTextViewText(android.R.id.text2, entry.username)
        }
        val builder = Dataset.Builder(presentation)
        for (id in usernameIds) {
            builder.setValue(id, AutofillValue.forText(entry.username))
        }
        for (id in passwordIds) {
            builder.setValue(id, AutofillValue.forText(entry.password))
        }
        
        Debug.log("buildAutofillResult: returning Dataset directly")
        return Intent().apply {
            putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
        }
    }

    private fun pickBestEntry(
        entries: List<com.passforge.data.KeeEntry>,
        usernameIds: List<AutofillId>,
        passwordIds: List<AutofillId>
    ): com.passforge.data.KeeEntry {
        if (entries.size == 1) return entries.first()

        fun usernameScore(username: String): Int {
            val value = username.trim()
            val hasSpaces = value.contains(' ')
            val emailRegex = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
            return when {
                emailRegex.matches(value) -> 3
                !hasSpaces && value.contains("@") -> 2
                !hasSpaces -> 1
                else -> 0
            }
        }

        fun titlePenalty(title: String): Int {
            val t = title.lowercase()
            return when {
                t.contains("universal login") || t.contains("group travel") -> 2
                else -> 0
            }
        }

        fun effectiveScore(entry: com.passforge.data.KeeEntry): Int {
            return usernameScore(entry.username) - titlePenalty(entry.title)
        }

        return entries
            .sortedWith(
                compareByDescending<com.passforge.data.KeeEntry> { effectiveScore(it) }
                    .thenBy { it.username.length }
                    .thenBy { it.title.length }
            )
            .first()
    }
}

@Composable
fun UnlockScreen(
    repository: KeePassRepository,
    onUnlocked: () -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var databaseUri by remember { mutableStateOf<Uri?>(null) }
    var databaseType by remember { mutableStateOf(DatabaseType.KDBX) }
    var isLoading by remember { mutableStateOf(false) }
    
    LaunchedEffect(Unit) {
        repository.getSavedDatabaseUri()?.let { uriString ->
            databaseUri = Uri.parse(uriString)
            databaseType = repository.getSavedDatabaseType()
            if (databaseType == DatabaseType.CSV) {
                val result = repository.loadCsvWithUri(Uri.parse(uriString))
                if (result.isSuccess) {
                    onUnlocked()
                } else {
                    error = "Failed to load CSV"
                }
            }
        }
    }
    
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99000000)),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Unlock PassForge",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White
                )
                
                if (databaseUri == null) {
                    Text(
                        text = "No database configured. Open PassForge to select a file.",
                        color = Color(0xFFCF6679),
                        fontSize = 14.sp
                    )
                    
                    TextButton(onClick = onCancel) {
                        Text("Close", color = Color(0xFF4A9EFF))
                    }
                } else if (databaseType == DatabaseType.CSV) {
                    Text(
                        text = "Loading...",
                        color = Color(0xFF888888),
                        fontSize = 14.sp
                    )
                } else {
                    Text(
                        text = databaseUri?.lastPathSegment ?: "",
                        color = Color(0xFF888888),
                        fontSize = 14.sp
                    )
                    
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        label = { Text("Master Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (isLoading) return@KeyboardActions
                                scope.launch {
                                    isLoading = true
                                    error = null
                                    databaseUri?.let { uri ->
                                        val result = withContext(Dispatchers.IO) {
                                            repository.unlockWithUri(uri, password)
                                        }
                                        isLoading = false
                                        if (result.isSuccess) {
                                            onUnlocked()
                                        } else {
                                            error = "Wrong password"
                                        }
                                    }
                                }
                            }
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF4A9EFF),
                            unfocusedBorderColor = Color(0xFF333333)
                        ),
                        singleLine = true,
                        enabled = !isLoading
                    )
                    
                    error?.let {
                        Text(text = it, color = Color(0xFFCF6679), fontSize = 14.sp)
                    }
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    Button(
                        onClick = {
                            if (isLoading) return@Button
                            scope.launch {
                                isLoading = true
                                error = null
                                databaseUri?.let { uri ->
                                    val result = withContext(Dispatchers.IO) {
                                        repository.unlockWithUri(uri, password)
                                    }
                                    isLoading = false
                                    if (result.isSuccess) {
                                        onUnlocked()
                                    } else {
                                        error = "Wrong password"
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF4A9EFF)
                        ),
                        shape = RoundedCornerShape(8.dp),
                        enabled = !isLoading && password.isNotEmpty()
                    ) {
                        Text(if (isLoading) "Unlocking..." else "Unlock")
                    }
                    
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel", color = Color(0xFF888888))
                    }
                }
            }
        }
    }
}
