package com.passforge.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.credentials.PasswordCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.passforge.PassForgeApplication
import com.passforge.data.KeeEntry
import com.passforge.data.KeePassRepository
import com.passforge.util.Debug

class CredentialPickerActivity : ComponentActivity() {
    
    companion object {
        const val EXTRA_ENTRY_UUID = "entry_uuid"
        const val EXTRA_PACKAGE_NAME = "package_name"
    }
    
    private lateinit var repository: KeePassRepository
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = (application as PassForgeApplication).repository
        
        val entryUuid = intent.getStringExtra(EXTRA_ENTRY_UUID)
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: ""
        
        if (entryUuid != null) {
            val entry = repository.state.value.entries.find { it.uuid == entryUuid }
            if (entry != null) {
                returnCredential(entry)
                return
            }
        }
        
        setContent {
            PassForgeTheme {
                CredentialPickerScreen(
                    repository = repository,
                    packageName = packageName,
                    onEntrySelected = { entry -> returnCredential(entry) },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }
    
    private fun returnCredential(entry: KeeEntry) {
        Debug.log("returnCredential: title='${entry.title}', username='${entry.username}', password length=${entry.password.length}")

        val credential = PasswordCredential(entry.username, entry.password)
        val response = androidx.credentials.GetCredentialResponse(credential)

        val resultData = Intent()
        PendingIntentHandler.setGetCredentialResponse(resultData, response)

        Debug.log("returnCredential: sending response")
        setResult(Activity.RESULT_OK, resultData)
        finish()
    }
}

@Composable
fun CredentialPickerScreen(
    repository: KeePassRepository,
    packageName: String,
    onEntrySelected: (KeeEntry) -> Unit,
    onCancel: () -> Unit
) {
    val state by repository.state.collectAsState()
    val matchingEntries = repository.findEntriesForPackage(packageName)
    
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
                    text = "Select Credential",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White
                )
                
                Text(
                    text = "for $packageName",
                    color = Color(0xFF888888),
                    fontSize = 14.sp
                )
                
                if (matchingEntries.isEmpty()) {
                    Text(
                        text = "No matching entries found",
                        color = Color(0xFF888888),
                        fontSize = 14.sp
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(matchingEntries.take(10)) { entry ->
                            CredentialEntryCard(
                                entry = entry,
                                onClick = { onEntrySelected(entry) }
                            )
                        }
                    }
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

@Composable
fun CredentialEntryCard(
    entry: KeeEntry,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2A2A2A)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = entry.title.ifEmpty { "(Untitled)" },
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = entry.username,
                color = Color(0xFF888888),
                fontSize = 14.sp
            )
        }
    }
}
