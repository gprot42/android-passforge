package com.passforge.ui

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import kotlinx.coroutines.launch

class UnlockActivity : ComponentActivity() {
    
    companion object {
        const val EXTRA_PACKAGE_NAME = "package_name"
        const val EXTRA_IS_AUTOFILL_REQUEST = "is_autofill"
        const val EXTRA_IS_CREDENTIAL_REQUEST = "is_credential"
    }
    
    private lateinit var repository: KeePassRepository
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = (application as PassForgeApplication).repository
        
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: ""
        
        setContent {
            PassForgeTheme {
                UnlockScreen(
                    repository = repository,
                    onUnlocked = {
                        setResult(Activity.RESULT_OK)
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
                                scope.launch {
                                    isLoading = true
                                    databaseUri?.let { uri ->
                                        val result = repository.unlockWithUri(uri, password)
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
                            scope.launch {
                                isLoading = true
                                databaseUri?.let { uri ->
                                    val result = repository.unlockWithUri(uri, password)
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
