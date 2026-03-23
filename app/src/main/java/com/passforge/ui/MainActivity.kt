package com.passforge.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.passforge.PassForgeApplication
import com.passforge.R
import com.passforge.data.DatabaseState
import com.passforge.data.KeeEntry
import com.passforge.data.KeePassRepository
import com.passforge.data.KeePassRepository.DatabaseType
import com.passforge.util.Debug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    
    private lateinit var repository: KeePassRepository
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repository = (application as PassForgeApplication).repository
        
        setContent {
            PassForgeTheme {
                MainScreen(
                    repository = repository,
                    onOpenAutofillSettings = { openAutofillSettings() },
                    onOpenCredentialSettings = { openCredentialSettings() }
                )
            }
        }
    }
    
    private fun openAutofillSettings() {
        startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
            data = Uri.parse("package:$packageName")
        })
    }
    
    private fun openCredentialSettings() {
        val intents = listOf(
            Intent("android.settings.CREDENTIAL_PROVIDER_SETTINGS").apply {
                putExtra(":settings:fragment_args_key", packageName)
                putExtra("package", packageName)
                data = Uri.parse("package:$packageName")
            },
            Intent("android.settings.SYNC_SETTINGS").apply {
                putExtra("authorities", arrayOf("com.android.credentialmanager"))
            },
            Intent(Settings.ACTION_SECURITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            try {
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                if (packageManager.resolveActivity(intent, 0) != null) {
                    startActivity(intent)
                    return
                }
            } catch (_: Exception) { }
        }
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@Composable
fun PassForgeTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Color(0xFF4A9EFF),
        onPrimary = Color.White,
        surface = Color(0xFF1A1A1A),
        onSurface = Color(0xFFE5E5E5),
        background = Color.Black,
        onBackground = Color.White,
        error = Color(0xFFCF6679)
    )
    
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
fun MainScreen(
    repository: KeePassRepository,
    onOpenAutofillSettings: () -> Unit,
    onOpenCredentialSettings: () -> Unit
) {
    val state by repository.state.collectAsState()
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isUnlocking by remember { mutableStateOf(false) }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileName by remember { mutableStateOf<String?>(null) }
    var fileType by remember { mutableStateOf(DatabaseType.KDBX) }
    val context = androidx.compose.ui.platform.LocalContext.current
    
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            try {
                val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(it, takeFlags)
            } catch (e: Exception) {
                Debug.error("Failed to take persistable URI permission", e)
            }
            selectedUri = it
            selectedFileName = repository.getDisplayName(it)
            val detectedType = repository.detectFileTypeFromUri(it)
            fileType = detectedType
            scope.launch {
                repository.saveDatabaseUri(it.toString(), detectedType)
                if (detectedType == DatabaseType.CSV) {
                    val result = repository.loadCsvWithUri(it)
                    if (result.isFailure) {
                        error = "Failed to load CSV file"
                    }
                }
            }
        }
    }
    
    LaunchedEffect(Unit) {
        repository.getSavedDatabaseUri()?.let { uriString ->
            val uri = Uri.parse(uriString)
            selectedUri = uri
            selectedFileName = repository.getDisplayName(uri)
            fileType = repository.getSavedDatabaseType()
            if (fileType == DatabaseType.KDBX) {
                fileType = repository.detectFileTypeFromUri(uri)
            }
            if (fileType == DatabaseType.CSV && !repository.state.value.isUnlocked) {
                val result = repository.loadCsvWithUri(uri)
                if (result.isFailure) {
                    error = "Failed to load CSV file"
                }
            }
        }
    }
    
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
    ) {
        if (state.isUnlocked) {
            UnlockedView(
                state = state,
                repository = repository,
                onOpenAutofillSettings = onOpenAutofillSettings,
                onOpenCredentialSettings = onOpenCredentialSettings
            )
        } else {
            LockedView(
                state = state,
                selectedUri = selectedUri,
                selectedFileName = selectedFileName,
                fileType = fileType,
                password = password,
                error = error,
                isUnlocking = isUnlocking,
                onPasswordChange = { password = it; error = null },
                onSelectFile = { filePicker.launch(arrayOf("*/*")) },
                onUnlock = {
                    selectedUri?.let { uri ->
                        isUnlocking = true
                        error = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                repository.unlockWithUri(uri, password)
                            }
                            if (result.isFailure) {
                                error = "Wrong password or corrupted database"
                            }
                            isUnlocking = false
                        }
                    }
                },
                onOpenAutofillSettings = onOpenAutofillSettings,
                onOpenCredentialSettings = onOpenCredentialSettings
            )
        }
    }
}

@Composable
fun UnlockedView(
    state: DatabaseState,
    repository: KeePassRepository,
    onOpenAutofillSettings: () -> Unit,
    onOpenCredentialSettings: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showUrls by remember { mutableStateOf(true) }
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        showUrls = repository.getShowUrls()
    }

    val groups = remember(state.entries) {
        state.entries.groupBy { it.groupPath.ifEmpty { "Ungrouped" } }
            .toSortedMap()
    }

    val isSearching = searchQuery.isNotBlank()

    val displayEntries = remember(searchQuery, selectedGroup, state.entries) {
        when {
            isSearching -> state.entries.filter { entry ->
                entry.title.contains(searchQuery, ignoreCase = true) ||
                entry.username.contains(searchQuery, ignoreCase = true) ||
                entry.url.contains(searchQuery, ignoreCase = true) ||
                entry.groupPath.contains(searchQuery, ignoreCase = true)
            }
            selectedGroup != null -> groups[selectedGroup] ?: emptyList()
            else -> emptyList()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectedGroup != null && !isSearching) {
                Text(
                    text = "<",
                    color = Color(0xFF4A9EFF),
                    fontSize = 22.sp,
                    modifier = Modifier
                        .clickable { selectedGroup = null }
                        .padding(end = 12.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (selectedGroup != null && !isSearching)
                        selectedGroup!!.substringAfterLast("/")
                    else "PassForge",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Light,
                    color = Color.White,
                    letterSpacing = 2.sp
                )
                Text(
                    text = when {
                        isSearching -> "${displayEntries.size} results"
                        selectedGroup != null -> "${displayEntries.size} passwords"
                        else -> "${groups.size} groups \u00B7 ${state.entries.size} passwords"
                    },
                    color = Color(0xFF4ADE80),
                    fontSize = 13.sp
                )
            }
            IconButton(onClick = { showSettings = !showSettings }) {
                Text(
                    text = if (showSettings) "X" else "\u2699",
                    color = Color(0xFF888888),
                    fontSize = 20.sp
                )
            }
            IconButton(onClick = { repository.lock() }) {
                Text(
                    text = "\uD83D\uDD12",
                    fontSize = 18.sp
                )
            }
        }

        if (showSettings) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ServiceRow("Autofill Service", onOpenAutofillSettings)
                ServiceRow("Credential Manager", onOpenCredentialSettings)

                var debugEnabled by remember { mutableStateOf(Debug.enabled) }
                SettingsToggle("Debug Logging", debugEnabled) { debugEnabled = it; Debug.enabled = it }
                SettingsToggle("Show URLs", showUrls) {
                    showUrls = it
                    scope.launch { repository.setShowUrls(it) }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search entries...", color = Color(0xFF666666)) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color(0xFF4A9EFF),
                unfocusedBorderColor = Color(0xFF333333),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = Color(0xFF4A9EFF)
            ),
            singleLine = true,
            shape = RoundedCornerShape(8.dp)
        )

        Spacer(modifier = Modifier.height(4.dp))

        if (isSearching || selectedGroup != null) {
            if (displayEntries.isEmpty()) {
                Text(
                    text = if (isSearching) "No matches for \"$searchQuery\"" else "No entries in this group",
                    color = Color(0xFF666666),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                )
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(displayEntries) { entry ->
                    EntryCard(entry, showUrl = showUrls)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(groups.entries.toList()) { (groupName, entries) ->
                    GroupCard(
                        name = groupName,
                        entryCount = entries.size,
                        onClick = { selectedGroup = groupName }
                    )
                }
            }
        }
    }
}

@Composable
fun GroupCard(name: String, entryCount: Int, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "\uD83D\uDCC1",
                fontSize = 20.sp,
                modifier = Modifier.padding(end = 12.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name.substringAfterLast("/"),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
                if (name.contains("/")) {
                    Text(
                        text = name,
                        color = Color(0xFF555555),
                        fontSize = 12.sp
                    )
                }
            }
            Text(
                text = "$entryCount",
                color = Color(0xFF888888),
                fontSize = 14.sp
            )
            Text(
                text = " >",
                color = Color(0xFF555555),
                fontSize = 14.sp
            )
        }
    }
}

@Composable
fun SettingsToggle(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = Color.White, modifier = Modifier.weight(1f), fontSize = 14.sp)
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF4A9EFF),
                    checkedTrackColor = Color(0xFF1A3A5C)
                )
            )
        }
    }
}

@Composable
fun ServiceRow(label: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = Color.White, modifier = Modifier.weight(1f), fontSize = 14.sp)
            Text(">", color = Color(0xFF888888))
        }
    }
}

@Composable
fun LockedView(
    state: DatabaseState,
    selectedUri: Uri?,
    selectedFileName: String?,
    fileType: KeePassRepository.DatabaseType,
    password: String,
    error: String?,
    isUnlocking: Boolean,
    onPasswordChange: (String) -> Unit,
    onSelectFile: () -> Unit,
    onUnlock: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    onOpenCredentialSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "PassForge",
            fontSize = 32.sp,
            fontWeight = FontWeight.Light,
            color = Color.White,
            letterSpacing = 4.sp
        )

        Spacer(modifier = Modifier.height(8.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("Database", fontSize = 12.sp, color = Color(0xFF888888), letterSpacing = 2.sp)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = selectedFileName ?: selectedUri?.lastPathSegment ?: "No database selected",
                    color = Color.White,
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onSelectFile,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Select .kdbx or .csv file")
                }
            }
        }

        if (selectedUri != null && fileType == KeePassRepository.DatabaseType.KDBX) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text("Unlock", fontSize = 12.sp, color = Color(0xFF888888), letterSpacing = 2.sp)
                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = password,
                        onValueChange = onPasswordChange,
                        enabled = !isUnlocking,
                        label = { Text("Master Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { onUnlock() }),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF4A9EFF),
                            unfocusedBorderColor = Color(0xFF333333)
                        ),
                        singleLine = true
                    )

                    error?.let {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = it, color = Color(0xFFCF6679), fontSize = 14.sp)
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = onUnlock,
                        enabled = !isUnlocking,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A9EFF)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(if (isUnlocking) "Unlocking..." else "Unlock")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text("Services", fontSize = 12.sp, color = Color(0xFF888888), letterSpacing = 2.sp)
        ServiceRow("Autofill Service", onOpenAutofillSettings)
        ServiceRow("Credential Manager", onOpenCredentialSettings)

        var debugEnabled by remember { mutableStateOf(Debug.enabled) }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Row(
                modifier = Modifier.padding(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Debug Logging", color = Color.White)
                    Text("View with: adb logcat -s PassForge:D", color = Color(0xFF666666), fontSize = 12.sp)
                }
                Switch(
                    checked = debugEnabled,
                    onCheckedChange = { debugEnabled = it; Debug.enabled = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF4A9EFF),
                        checkedTrackColor = Color(0xFF1A3A5C)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "PassForge v${com.passforge.BuildConfig.VERSION_NAME}",
            color = Color(0xFF666666),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun EntryCard(entry: KeeEntry, showUrl: Boolean) {
    var showPassword by remember { mutableStateOf(false) }
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = entry.title.ifEmpty { "(Untitled)" },
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            if (entry.username.isNotEmpty()) {
                Text(
                    text = entry.username,
                    color = Color(0xFF888888),
                    fontSize = 14.sp
                )
            }
            if (entry.groupPath.isNotEmpty()) {
                Text(
                    text = entry.groupPath,
                    color = Color(0xFF555555),
                    fontSize = 12.sp
                )
            }
            if (showUrl && entry.url.isNotEmpty()) {
                Text(
                    text = entry.url,
                    color = Color(0xFF4A7A9E),
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }

            if (entry.password.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (showPassword) entry.password else "\u2022".repeat(entry.password.length.coerceAtMost(16)),
                        color = if (showPassword) Color(0xFFCCCCCC) else Color(0xFF555555),
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                    Text(
                        text = if (showPassword) "Hide" else "Show",
                        color = Color(0xFF4A9EFF),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable { showPassword = !showPassword }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "Copy",
                        color = Color(0xFF4ADE80),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable {
                                clipboardManager.setText(
                                    androidx.compose.ui.text.AnnotatedString(entry.password)
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
