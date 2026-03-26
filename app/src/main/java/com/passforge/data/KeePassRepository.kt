package com.passforge.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.decode
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.database.modifiers.modifyEntry
import app.keemobile.kotpass.database.modifiers.modifyGroup
import app.keemobile.kotpass.database.modifiers.removeEntry
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.cryptography.EncryptedValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.passforge.util.Debug

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "keeauth_prefs")

class KeePassRepository(private val context: Context) {
    
    private val _state = MutableStateFlow(DatabaseState())
    val state: StateFlow<DatabaseState> = _state
    
    private var database: KeePassDatabase? = null
    private var credentials: Credentials? = null
    
    companion object {
        private val DATABASE_URI_KEY = stringPreferencesKey("database_uri")
        private val DATABASE_TYPE_KEY = stringPreferencesKey("database_type")
        private val SHOW_URLS_KEY = booleanPreferencesKey("show_urls")
        
        @Volatile
        private var INSTANCE: KeePassRepository? = null
        
        fun getInstance(context: Context): KeePassRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: KeePassRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
        
        fun detectFileType(uri: Uri, fileName: String?): DatabaseType {
            val name = fileName?.lowercase() ?: uri.lastPathSegment?.lowercase() ?: ""
            return when {
                name.endsWith(".csv") -> DatabaseType.CSV
                name.endsWith(".kdbx") -> DatabaseType.KDBX
                name.contains("csv") -> DatabaseType.CSV
                else -> DatabaseType.KDBX
            }
        }
    }
    
    fun detectFileTypeFromUri(uri: Uri): DatabaseType {
        val displayName = getDisplayName(uri)?.lowercase() ?: ""
        Debug.log("detectFileTypeFromUri: uri=$uri, displayName='$displayName'")
        val result = when {
            displayName.endsWith(".csv") -> DatabaseType.CSV
            displayName.endsWith(".kdbx") -> DatabaseType.KDBX
            else -> detectFileType(uri, uri.lastPathSegment)
        }
        Debug.log("detectFileTypeFromUri: result=$result")
        return result
    }
    
    fun getDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }
    
    enum class DatabaseType { KDBX, CSV }
    
    suspend fun getSavedDatabaseUri(): String? {
        return context.dataStore.data.map { prefs ->
            prefs[DATABASE_URI_KEY]
        }.first()
    }
    
    suspend fun getSavedDatabaseType(): DatabaseType {
        return context.dataStore.data.map { prefs ->
            when (prefs[DATABASE_TYPE_KEY]) {
                "CSV" -> DatabaseType.CSV
                else -> DatabaseType.KDBX
            }
        }.first()
    }
    
    suspend fun saveDatabaseUri(uri: String, type: DatabaseType) {
        context.dataStore.edit { prefs ->
            prefs[DATABASE_URI_KEY] = uri
            prefs[DATABASE_TYPE_KEY] = type.name
        }
    }

    suspend fun getShowUrls(): Boolean {
        return context.dataStore.data.map { prefs ->
            prefs[SHOW_URLS_KEY] ?: true
        }.first()
    }

    suspend fun setShowUrls(show: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[SHOW_URLS_KEY] = show
        }
    }
    
    fun unlock(inputStream: InputStream, password: String): Result<Unit> {
        return try {
            Debug.log("unlock: creating credentials")
            val dbCredentials = app.keemobile.kotpass.database.Credentials.from(
                passphrase = app.keemobile.kotpass.cryptography.EncryptedValue.fromString(password)
            )
            Debug.log("unlock: decoding database (this may take a while for Argon2 key derivation)")
            database = KeePassDatabase.decode(inputStream, dbCredentials)
            credentials = dbCredentials
            Debug.log("unlock: database decoded, extracting entries")
            val entries = extractEntries(database!!)
            Debug.log("unlock: extracted ${entries.size} entries")
            _state.value = DatabaseState(
                isUnlocked = true,
                databasePath = _state.value.databasePath,
                entries = entries
            )
            Debug.log("unlock: state updated, isUnlocked=true")
            Result.success(Unit)
        } catch (e: Exception) {
            Debug.error("unlock: failed", e)
            Result.failure(e)
        }
    }
    
    fun loadCsv(inputStream: InputStream): Result<Unit> {
        return try {
            Debug.log("loadCsv: Starting CSV parse")
            val entries = parseCsvEntries(inputStream)
            Debug.log("loadCsv: Parsed ${entries.size} entries")
            _state.value = DatabaseState(
                isUnlocked = true,
                databasePath = _state.value.databasePath,
                entries = entries
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Debug.error("loadCsv: Failed", e)
            Result.failure(e)
        }
    }
    
    private fun parseCsvEntries(inputStream: InputStream): List<KeeEntry> {
        val reader = BufferedReader(InputStreamReader(inputStream))
        val entries = mutableListOf<KeeEntry>()
        var headerIndices: HeaderIndices? = null
        var lineCount = 0
        
        reader.forEachLine { line ->
            lineCount++
            Debug.log("CSV line $lineCount: '${line.take(100)}${if (line.length > 100) "..." else ""}'")
            
            val fields = parseCsvLine(line)
            Debug.log("CSV line $lineCount: parsed ${fields.size} fields")
            
            if (lineCount == 1) {
                val potentialHeaders = fields.map { it.lowercase().trim() }
                val knownHeaders = setOf("title", "name", "account", "username", "user", "login", "email", "password", "pass", "url", "website", "web site", "login_uri", "notes", "comments", "group", "folder")
                val hasHeaders = potentialHeaders.any { it in knownHeaders }
                
                if (hasHeaders) {
                    val h = potentialHeaders.mapIndexed { i, header -> header to i }.toMap()
                    headerIndices = HeaderIndices(
                        title = h["title"] ?: h["name"] ?: h["account"] ?: -1,
                        username = h["username"] ?: h["user"] ?: h["login"] ?: h["email"] ?: -1,
                        password = h["password"] ?: h["pass"] ?: -1,
                        url = h["url"] ?: h["website"] ?: h["web site"] ?: h["login_uri"] ?: -1,
                        notes = h["notes"] ?: h["comments"] ?: -1,
                        group = h["group"] ?: h["folder"] ?: -1
                    )
                    Debug.log("CSV has headers: $headerIndices")
                } else {
                    headerIndices = HeaderIndices(title = 0, username = 1, password = 2, url = 3, notes = 4, group = 5)
                    Debug.log("CSV has NO headers, using default column order: Title,Username,Password,URL,Notes,Group")
                    entries.add(createEntry(fields, headerIndices!!))
                }
            } else if (headerIndices != null && fields.isNotEmpty()) {
                entries.add(createEntry(fields, headerIndices!!))
            }
        }
        
        Debug.log("CSV parsing complete: $lineCount lines, ${entries.size} entries")
        return entries
    }
    
    private data class HeaderIndices(
        val title: Int, val username: Int, val password: Int,
        val url: Int, val notes: Int, val group: Int
    )
    
    private fun createEntry(fields: List<String>, h: HeaderIndices): KeeEntry {
        val entry = KeeEntry(
            uuid = UUID.randomUUID().toString(),
            title = fields.getOrNull(h.title)?.trim() ?: "",
            username = fields.getOrNull(h.username)?.trim() ?: "",
            password = fields.getOrNull(h.password)?.trim() ?: "",
            url = fields.getOrNull(h.url)?.trim() ?: "",
            notes = fields.getOrNull(h.notes)?.trim() ?: "",
            groupPath = fields.getOrNull(h.group)?.trim() ?: ""
        )
        Debug.log("CSV entry: title='${entry.title}', user='${entry.username}'")
        return entry
    }
    
    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && !inQuotes -> inQuotes = true
                c == '"' && inQuotes -> {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                }
                c == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        result.add(current.toString())
        return result
    }
    
    fun unlockWithUri(uri: Uri, password: String): Result<Unit> {
        Debug.log("unlockWithUri: uri=$uri")
        return try {
            val inputStream = context.contentResolver.openInputStream(uri)
            if (inputStream == null) {
                Debug.error("unlockWithUri: Cannot open file - inputStream is null")
                return Result.failure(Exception("Cannot open file"))
            }
            Debug.log("unlockWithUri: inputStream opened successfully")
            _state.value = _state.value.copy(databasePath = uri.toString())
            inputStream.use { unlock(it, password) }
        } catch (e: Exception) {
            Debug.error("unlockWithUri: failed", e)
            Result.failure(e)
        }
    }
    
    fun loadCsvWithUri(uri: Uri): Result<Unit> {
        Debug.log("loadCsvWithUri: uri=$uri")
        return try {
            val inputStream = context.contentResolver.openInputStream(uri)
            if (inputStream == null) {
                Debug.error("loadCsvWithUri: Cannot open file - inputStream is null")
                return Result.failure(Exception("Cannot open file"))
            }
            Debug.log("loadCsvWithUri: inputStream opened successfully")
            _state.value = _state.value.copy(databasePath = uri.toString())
            inputStream.use { loadCsv(it) }
        } catch (e: Exception) {
            Debug.error("loadCsvWithUri: Exception", e)
            Result.failure(e)
        }
    }
    
    private fun extractEntries(db: KeePassDatabase): List<KeeEntry> {
        val entries = mutableListOf<KeeEntry>()
        
        fun processGroup(group: app.keemobile.kotpass.models.Group, path: String) {
            for (entry in group.entries) {
                entries.add(entryToKeeEntry(entry, path))
            }
            for (childGroup in group.groups) {
                val childPath = if (path.isEmpty()) childGroup.name else "$path/${childGroup.name}"
                processGroup(childGroup, childPath)
            }
        }
        
        processGroup(db.content.group, db.content.group.name)
        return entries
    }
    
    private fun entryToKeeEntry(entry: Entry, groupPath: String): KeeEntry {
        val fields = entry.fields
        return KeeEntry(
            uuid = entry.uuid.toString(),
            title = fields.title?.content ?: "",
            username = fields.userName?.content ?: "",
            password = fields.password?.content ?: "",
            url = fields.url?.content ?: "",
            notes = fields.notes?.content ?: "",
            groupPath = groupPath
        )
    }
    
    fun lock() {
        database = null
        credentials = null
        _state.value = _state.value.copy(isUnlocked = false, entries = emptyList())
    }
    
    fun findEntriesForDomain(domain: String): List<KeeEntry> {
        val normalizedDomain = domain.lowercase().removePrefix("www.").trimEnd('/')

        val baseDomain = extractBaseDomain(normalizedDomain)

        val ranked = _state.value.entries.mapNotNull { entry ->
            val entryDomain = extractDomainFromUrl(entry.url)
            if (entryDomain.isEmpty()) return@mapNotNull null

            val entryBase = extractBaseDomain(entryDomain)
            val score = when {
                entryDomain == normalizedDomain -> 100
                normalizedDomain.endsWith(".$entryDomain") -> 60
                entryDomain.endsWith(".$normalizedDomain") -> 50
                baseDomain.isNotEmpty() && entryBase == baseDomain -> 10
                else -> 0
            }

            if (score > 0) RankedDomainMatch(score, entryDomain, entry) else null
        }

        val sorted = ranked.sortedWith(
            compareByDescending<RankedDomainMatch> { it.score }
                .thenByDescending { it.entryDomain.length }
                .thenBy { it.entry.title.lowercase() }
        )

        if (sorted.isNotEmpty()) {
            Debug.log(
                "findEntriesForDomain: domain=$normalizedDomain, matches=" +
                    sorted.take(5).joinToString(" | ") {
                        "${it.entry.title.ifEmpty { "(untitled)" }}@${it.entryDomain}#${it.score}"
                    }
            )
        }

        return sorted.map { it.entry }
    }

    private data class RankedDomainMatch(
        val score: Int,
        val entryDomain: String,
        val entry: KeeEntry
    )

    private fun extractDomainFromUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        return try {
            Uri.parse(withScheme).host?.lowercase()?.removePrefix("www.")?.trimEnd('/') ?: ""
        } catch (_: Exception) {
            trimmed.lowercase()
                .removePrefix("http://").removePrefix("https://")
                .removePrefix("www.")
                .split("/").firstOrNull()?.trimEnd('/') ?: ""
        }
    }

    private fun extractBaseDomain(domain: String): String {
        val parts = domain.split(".")
        return if (parts.size >= 2) {
            "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        } else {
            domain
        }
    }
    
    fun findEntriesForPackage(packageName: String): List<KeeEntry> {
        val parts = packageName.split(".")
        val searchTerms = listOfNotNull(
            parts.getOrNull(1),
            parts.lastOrNull()
        ).filter { it.length > 2 }
        
        return _state.value.entries.filter { entry ->
            searchTerms.any { term ->
                entry.title.contains(term, ignoreCase = true) ||
                entry.url.contains(term, ignoreCase = true)
            }
        }
    }

    suspend fun updateEntryAndSave(updatedEntry: KeeEntry): Result<String?> {
        val currentState = _state.value
        val index = currentState.entries.indexOfFirst { it.uuid == updatedEntry.uuid }
        if (index < 0) {
            return Result.failure(IllegalArgumentException("Entry not found"))
        }
        val originalEntry = currentState.entries[index]

        val updatedEntries = currentState.entries.toMutableList().also { it[index] = updatedEntry }
        _state.value = currentState.copy(entries = updatedEntries)

        val uriString = currentState.databasePath
            ?: return Result.failure(IllegalStateException("No open database path"))
        val dbType = getSavedDatabaseType()
        val uri = Uri.parse(uriString)

        return when (dbType) {
            DatabaseType.CSV -> {
                val backupResult = createBackup(uri)
                if (backupResult.isFailure) {
                    return Result.failure(backupResult.exceptionOrNull() ?: Exception("Backup failed"))
                }
                val saveResult = saveCsvToUri(uri, updatedEntries)
                if (saveResult.isFailure) {
                    return Result.failure(saveResult.exceptionOrNull() ?: Exception("Save failed"))
                }
                Result.success(backupResult.getOrNull())
            }
            DatabaseType.KDBX -> {
                if (updatedEntry.groupPath != originalEntry.groupPath) {
                    return Result.failure(UnsupportedOperationException("Changing group is not supported yet for .kdbx"))
                }
                val backupResult = createBackup(uri)
                if (backupResult.isFailure) {
                    return Result.failure(backupResult.exceptionOrNull() ?: Exception("Backup failed"))
                }
                val saveResult = saveKdbxEntryToUri(uri, updatedEntry)
                if (saveResult.isFailure) {
                    return Result.failure(saveResult.exceptionOrNull() ?: Exception("Save failed"))
                }
                Result.success(backupResult.getOrNull())
            }
        }
    }

    suspend fun addEntryAndSave(newEntry: KeeEntry): Result<String?> {
        val currentState = _state.value
        val uriString = currentState.databasePath
            ?: return Result.failure(IllegalStateException("No open database path"))
        val dbType = getSavedDatabaseType()
        val uri = Uri.parse(uriString)

        val entryWithUuid = if (newEntry.uuid.isBlank()) {
            newEntry.copy(uuid = UUID.randomUUID().toString())
        } else newEntry

        val updatedEntries = currentState.entries + entryWithUuid
        _state.value = currentState.copy(entries = updatedEntries)

        return when (dbType) {
            DatabaseType.CSV -> {
                val backupResult = createBackup(uri)
                if (backupResult.isFailure) {
                    return Result.failure(backupResult.exceptionOrNull() ?: Exception("Backup failed"))
                }
                val saveResult = saveCsvToUri(uri, updatedEntries)
                if (saveResult.isFailure) {
                    _state.value = currentState
                    return Result.failure(saveResult.exceptionOrNull() ?: Exception("Save failed"))
                }
                Result.success(backupResult.getOrNull())
            }
            DatabaseType.KDBX -> {
                val backupResult = createBackup(uri)
                if (backupResult.isFailure) {
                    return Result.failure(backupResult.exceptionOrNull() ?: Exception("Backup failed"))
                }
                val saveResult = addKdbxEntry(uri, entryWithUuid)
                if (saveResult.isFailure) {
                    _state.value = currentState
                    return Result.failure(saveResult.exceptionOrNull() ?: Exception("Save failed"))
                }
                Result.success(backupResult.getOrNull())
            }
        }
    }

    private fun addKdbxEntry(uri: Uri, newEntry: KeeEntry): Result<Unit> {
        return try {
            val currentDb = database ?: return Result.failure(Exception("Database is not loaded"))
            val currentCredentials = credentials ?: return Result.failure(Exception("Database credentials are unavailable"))

            val targetGroupUuid = findGroupUuidByPath(currentDb.content.group, currentDb.content.group.name, newEntry.groupPath)
                ?: currentDb.content.group.uuid

            val entryFields = EntryFields(mapOf(
                "Title" to EntryValue.Plain(newEntry.title),
                "UserName" to EntryValue.Plain(newEntry.username),
                "Password" to EntryValue.Encrypted(EncryptedValue.fromString(newEntry.password)),
                "URL" to EntryValue.Plain(newEntry.url),
                "Notes" to EntryValue.Plain(newEntry.notes)
            ))

            val kdbxEntry = Entry(
                uuid = UUID.fromString(newEntry.uuid),
                fields = entryFields
            )

            val modifiedDb = currentDb.modifyGroup(targetGroupUuid) {
                copy(entries = entries + kdbxEntry)
            }

            val output = context.contentResolver.openOutputStream(uri, "w")
                ?: return Result.failure(Exception("Cannot open destination for saving"))
            output.use { stream ->
                modifiedDb.encode(stream)
            }

            val reloaded = context.contentResolver.openInputStream(uri)
                ?: return Result.failure(Exception("Saved but failed to reopen database"))
            reloaded.use { stream ->
                database = KeePassDatabase.decode(stream, currentCredentials)
            }
            _state.value = _state.value.copy(entries = extractEntries(database!!))
            Result.success(Unit)
        } catch (e: Exception) {
            Debug.error("addKdbxEntry: save failed", e)
            Result.failure(e)
        }
    }

    private fun findGroupUuidByPath(group: app.keemobile.kotpass.models.Group, currentPath: String, targetPath: String): UUID? {
        if (currentPath == targetPath) return group.uuid
        for (child in group.groups) {
            val childPath = if (currentPath.isEmpty()) child.name else "$currentPath/${child.name}"
            val found = findGroupUuidByPath(child, childPath, targetPath)
            if (found != null) return found
        }
        return null
    }

    suspend fun deleteEntryAndSave(entry: KeeEntry): Result<String?> {
        val currentState = _state.value
        val uriString = currentState.databasePath
            ?: return Result.failure(IllegalStateException("No open database path"))
        val dbType = getSavedDatabaseType()
        val uri = Uri.parse(uriString)

        val updatedEntries = currentState.entries.filter { it.uuid != entry.uuid }
        if (updatedEntries.size == currentState.entries.size) {
            return Result.failure(IllegalArgumentException("Entry not found"))
        }

        val backupResult = createBackup(uri)
        if (backupResult.isFailure) {
            return Result.failure(backupResult.exceptionOrNull() ?: Exception("Backup failed"))
        }

        return when (dbType) {
            DatabaseType.CSV -> {
                val saveResult = saveCsvToUri(uri, updatedEntries)
                if (saveResult.isFailure) {
                    return Result.failure(saveResult.exceptionOrNull() ?: Exception("Save failed"))
                }
                _state.value = currentState.copy(entries = updatedEntries)
                Result.success(backupResult.getOrNull())
            }
            DatabaseType.KDBX -> {
                try {
                    val currentDb = database ?: return Result.failure(Exception("Database is not loaded"))
                    val currentCredentials = credentials ?: return Result.failure(Exception("Credentials unavailable"))
                    val entryUuid = UUID.fromString(entry.uuid)
                    val modifiedDb = currentDb.removeEntry(entryUuid)
                    val output = context.contentResolver.openOutputStream(uri, "w")
                        ?: return Result.failure(Exception("Cannot open destination for saving"))
                    output.use { stream -> modifiedDb.encode(stream) }
                    val reloaded = context.contentResolver.openInputStream(uri)
                        ?: return Result.failure(Exception("Saved but failed to reopen database"))
                    reloaded.use { stream ->
                        database = KeePassDatabase.decode(stream, currentCredentials)
                    }
                    _state.value = _state.value.copy(entries = extractEntries(database!!))
                    Result.success(backupResult.getOrNull())
                } catch (e: Exception) {
                    Debug.error("deleteEntryAndSave: failed", e)
                    Result.failure(e)
                }
            }
        }
    }

    private fun saveKdbxEntryToUri(uri: Uri, updatedEntry: KeeEntry): Result<Unit> {
        return try {
            val currentDb = database ?: return Result.failure(Exception("Database is not loaded"))
            val currentCredentials = credentials ?: return Result.failure(Exception("Database credentials are unavailable"))
            val entryUuid = try {
                UUID.fromString(updatedEntry.uuid)
            } catch (e: Exception) {
                return Result.failure(Exception("Invalid entry UUID"))
            }

            val modifiedDb = currentDb.modifyEntry(entryUuid) {
                copy(fields = buildUpdatedKdbxFields(fields, updatedEntry))
            }

            val output = context.contentResolver.openOutputStream(uri, "w")
                ?: return Result.failure(Exception("Cannot open destination for saving"))
            output.use { stream ->
                modifiedDb.encode(stream)
            }

            val reloaded = context.contentResolver.openInputStream(uri)
                ?: return Result.failure(Exception("Saved but failed to reopen database"))
            reloaded.use { stream ->
                database = KeePassDatabase.decode(stream, currentCredentials)
            }
            _state.value = _state.value.copy(entries = extractEntries(database!!))
            Result.success(Unit)
        } catch (e: Exception) {
            Debug.error("saveKdbxEntryToUri: save failed", e)
            Result.failure(e)
        }
    }

    private fun buildUpdatedKdbxFields(fields: EntryFields, updated: KeeEntry): EntryFields {
        var out = fields
        out = setKdbxField(out, listOf("Title"), updated.title)
        out = setKdbxField(out, listOf("UserName", "Username"), updated.username)
        out = setKdbxField(out, listOf("Password"), updated.password, forceEncrypted = true)
        out = setKdbxField(out, listOf("URL", "Url"), updated.url)
        out = setKdbxField(out, listOf("Notes"), updated.notes)
        return out
    }

    private fun setKdbxField(
        fields: EntryFields,
        candidateKeys: List<String>,
        value: String,
        forceEncrypted: Boolean = false
    ): EntryFields {
        val exactKey = candidateKeys.firstOrNull { fields.containsKey(it) }
        val key = exactKey ?: fields.keys.firstOrNull { existing ->
            candidateKeys.any { it.equals(existing, ignoreCase = true) }
        } ?: candidateKeys.first()

        val existingValue = fields[key]
        val newValue = when {
            forceEncrypted -> EntryValue.Encrypted(EncryptedValue.fromString(value))
            existingValue is EntryValue.Encrypted -> EntryValue.Encrypted(EncryptedValue.fromString(value))
            else -> EntryValue.Plain(value)
        }
        return fields + (key to newValue)
    }

    private fun createBackup(uri: Uri): Result<String> {
        return try {
            val backupDir = File(context.filesDir, "backups")
            if (!backupDir.exists()) {
                backupDir.mkdirs()
            }
            val sourceName = (getDisplayName(uri) ?: "database").replace(Regex("[^A-Za-z0-9._-]"), "_")
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val backupFile = File(backupDir, "${sourceName}.${stamp}.bak")

            val input = context.contentResolver.openInputStream(uri)
                ?: return Result.failure(Exception("Cannot open source for backup"))
            input.use { inStream ->
                backupFile.outputStream().use { outStream ->
                    inStream.copyTo(outStream)
                }
            }
            trimBackups(backupDir, sourceName, keep = 3)
            Result.success(backupFile.absolutePath)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun trimBackups(backupDir: File, sourceName: String, keep: Int) {
        val backups = backupDir.listFiles { file ->
            file.isFile && file.name.startsWith("$sourceName.") && file.name.endsWith(".bak")
        }?.sortedByDescending { it.lastModified() } ?: return

        backups.drop(keep).forEach { old ->
            try {
                old.delete()
            } catch (_: Exception) {
                // ignore cleanup failures
            }
        }
    }

    private fun saveCsvToUri(uri: Uri, entries: List<KeeEntry>): Result<Unit> {
        return try {
            Debug.log("saveCsvToUri: writing ${entries.size} entries to $uri")
            val output = context.contentResolver.openOutputStream(uri, "wt")
                ?: return Result.failure(Exception("Cannot open destination for saving"))
            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("title,username,password,url,notes,group")
                writer.newLine()
                for (entry in entries) {
                    val row = listOf(
                        entry.title,
                        entry.username,
                        entry.password,
                        entry.url,
                        entry.notes,
                        entry.groupPath
                    ).joinToString(",") { escapeCsv(it) }
                    writer.write(row)
                    writer.newLine()
                }
            }
            Debug.log("saveCsvToUri: save success")
            Result.success(Unit)
        } catch (e: Exception) {
            Debug.error("saveCsvToUri: save failed", e)
            Result.failure(e)
        }
    }

    private fun escapeCsv(value: String): String {
        if (!value.contains(',') && !value.contains('"') && !value.contains('\n') && !value.contains('\r')) {
            return value
        }
        return "\"${value.replace("\"", "\"\"")}\""
    }
}
