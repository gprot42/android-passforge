package com.passforge.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.input.pointer.pointerInput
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
        requestOverlayPermission()
        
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
    
    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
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
                val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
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
    var editingEntry by remember { mutableStateOf<KeeEntry?>(null) }
    var creatingEntry by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var isSavingEntry by remember { mutableStateOf(false) }
    var saveProgressText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val goBackOneScreen: () -> Unit = {
        when {
            creatingEntry -> creatingEntry = false
            editingEntry != null -> editingEntry = null
            selectedGroup != null -> selectedGroup = null
            searchQuery.isNotBlank() -> searchQuery = ""
            showSettings -> showSettings = false
            else -> repository.lock()
        }
    }

    BackHandler(enabled = true) {
        goBackOneScreen()
    }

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
                entry.notes.contains(searchQuery, ignoreCase = true) ||
                entry.groupPath.contains(searchQuery, ignoreCase = true)
            }
            selectedGroup != null -> groups[selectedGroup] ?: emptyList()
            else -> emptyList()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        var dragAccumulation by remember { mutableStateOf(0f) }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(editingEntry, selectedGroup, searchQuery, showSettings) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, dragAmount ->
                            if (dragAmount > 0f) {
                                dragAccumulation += dragAmount
                            }
                        },
                        onDragEnd = {
                            if (dragAccumulation > 120f) {
                                goBackOneScreen()
                            }
                            dragAccumulation = 0f
                        },
                        onDragCancel = {
                            dragAccumulation = 0f
                        }
                    )
                }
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

        saveError?.let {
            Text(
                text = it,
                color = Color(0xFFCF6679),
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
        }
        saveMessage?.let {
            Text(
                text = it,
                color = Color(0xFF4ADE80),
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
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
                    EntryCard(
                        entry, showUrl = showUrls,
                        onEdit = { editingEntry = it },
                        onDelete = { toDelete ->
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    repository.deleteEntryAndSave(toDelete)
                                }
                                if (result.isSuccess) {
                                    saveMessage = "Deleted."
                                    saveError = null
                                } else {
                                    saveError = result.exceptionOrNull()?.message ?: "Delete failed"
                                }
                            }
                        }
                    )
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

        Button(
            onClick = { creatingEntry = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
                .size(56.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A9EFF)),
            contentPadding = PaddingValues(0.dp)
        ) {
            Text("+", fontSize = 24.sp, color = Color.White)
        }
    }

        if (creatingEntry) {
            val blankEntry = KeeEntry(
                uuid = "",
                title = "",
                username = "",
                password = "",
                url = "",
                notes = "",
                groupPath = selectedGroup ?: ""
            )
            EntryEditDialog(
                entry = blankEntry,
                isNew = true,
                groupNames = groups.keys.toList(),
                errorMessage = saveError,
                isSaving = isSavingEntry,
                progressText = saveProgressText,
                onCancel = { creatingEntry = false; saveError = null },
                onSave = { newEntry ->
                    scope.launch {
                        isSavingEntry = true
                        saveProgressText = "Creating backup..."
                        val result = withContext(Dispatchers.IO) {
                            repository.addEntryAndSave(newEntry)
                        }
                        if (result.isSuccess) {
                            saveError = null
                            saveMessage = "Entry added."
                            saveProgressText = null
                            isSavingEntry = false
                            creatingEntry = false
                        } else {
                            saveError = result.exceptionOrNull()?.message ?: "Save failed"
                            saveProgressText = null
                            isSavingEntry = false
                        }
                    }
                }
            )
        }

        editingEntry?.let { entry ->
            EntryEditDialog(
                entry = entry,
                groupNames = groups.keys.toList(),
                errorMessage = saveError,
                isSaving = isSavingEntry,
                progressText = saveProgressText,
                onCancel = { editingEntry = null },
                onSave = { updated ->
                    scope.launch {
                        isSavingEntry = true
                        saveProgressText = "Creating backup..."
                        val result = withContext(Dispatchers.IO) {
                            repository.updateEntryAndSave(updated)
                        }
                        if (result.isSuccess) {
                            saveError = null
                            val backupPath = result.getOrNull()
                            saveMessage = if (!backupPath.isNullOrBlank()) {
                                "Saved. Backup: $backupPath"
                            } else {
                                "Saved."
                            }
                            saveProgressText = null
                            editingEntry = null
                        } else {
                            saveMessage = null
                            saveError = result.exceptionOrNull()?.message ?: "Failed to save changes"
                            saveProgressText = null
                        }
                        isSavingEntry = false
                    }
                }
            )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntryCard(entry: KeeEntry, showUrl: Boolean, onEdit: (KeeEntry) -> Unit, onDelete: (KeeEntry) -> Unit) {
    var showPassword by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {},
                onLongClick = { showDeleteConfirm = true }
            ),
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
                        text = "Edit",
                        color = Color(0xFF4A9EFF),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable { onEdit(entry) }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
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
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Edit",
                    color = Color(0xFF4A9EFF),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { onEdit(entry) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Entry") },
            text = { Text("Delete \"${entry.title.ifEmpty { "(Untitled)" }}\"? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDelete(entry)
                }) { Text("Delete", color = Color(0xFFCF6679)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            },
            containerColor = Color(0xFF1E1E1E),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFAAAAAA)
        )
    }
}

@Composable
fun EntryEditDialog(
    entry: KeeEntry,
    isNew: Boolean = false,
    groupNames: List<String> = emptyList(),
    errorMessage: String?,
    isSaving: Boolean,
    progressText: String?,
    onCancel: () -> Unit,
    onSave: (KeeEntry) -> Unit
) {
    var title by remember(entry.uuid) { mutableStateOf(entry.title) }
    var username by remember(entry.uuid) { mutableStateOf(entry.username) }
    var password by remember(entry.uuid) { mutableStateOf(entry.password) }
    var url by remember(entry.uuid) { mutableStateOf(entry.url) }
    var notes by remember(entry.uuid) { mutableStateOf(entry.notes) }
    var groupPath by remember(entry.uuid) { mutableStateOf(entry.groupPath) }
    var groupExpanded by remember { mutableStateOf(false) }
    var customGroup by remember { mutableStateOf(false) }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF121212)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(if (isNew) "Add Password" else "Edit Entry", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium)

                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                if (groupNames.isNotEmpty() && !customGroup) {
                    Box {
                        OutlinedTextField(
                            value = groupPath.ifEmpty { "(Select Group)" },
                            onValueChange = {},
                            label = { Text("Group") },
                            readOnly = true,
                            modifier = Modifier.fillMaxWidth().clickable { groupExpanded = true },
                            trailingIcon = {
                                Text(if (groupExpanded) "^" else "v", color = Color(0xFF888888), modifier = Modifier.clickable { groupExpanded = !groupExpanded })
                            }
                        )
                        DropdownMenu(expanded = groupExpanded, onDismissRequest = { groupExpanded = false }) {
                            groupNames.forEach { name ->
                                DropdownMenuItem(
                                    text = { Text(name) },
                                    onClick = { groupPath = if (name == "Ungrouped") "" else name; groupExpanded = false }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("+ New Group", color = Color(0xFF4A9EFF)) },
                                onClick = { customGroup = true; groupPath = ""; groupExpanded = false }
                            )
                        }
                    }
                } else {
                    OutlinedTextField(value = groupPath, onValueChange = { groupPath = it }, label = { Text("Group (new)") }, modifier = Modifier.fillMaxWidth())
                    if (groupNames.isNotEmpty()) {
                        TextButton(onClick = { customGroup = false }) { Text("Select existing group", color = Color(0xFF4A9EFF), fontSize = 12.sp) }
                    }
                }

                if (isSaving) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF4A9EFF)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = progressText ?: "Saving...",
                            color = Color(0xFFAAAAAA),
                            fontSize = 12.sp
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = Color(0xFFCF6679),
                        fontSize = 12.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onCancel, enabled = !isSaving) { Text("Cancel") }
                    Button(
                        enabled = !isSaving,
                        onClick = {
                            onSave(
                                entry.copy(
                                    title = title,
                                    username = username,
                                    password = password,
                                    url = url,
                                    notes = notes,
                                    groupPath = groupPath
                                )
                            )
                        }
                    ) {
                        Text(if (isSaving) "Saving..." else "Save")
                    }
                }
            }
        }
    }
}
