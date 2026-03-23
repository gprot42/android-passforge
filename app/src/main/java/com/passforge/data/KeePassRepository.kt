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
import app.keemobile.kotpass.database.decode
import app.keemobile.kotpass.models.Entry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.UUID
import com.passforge.util.Debug

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "keeauth_prefs")

class KeePassRepository(private val context: Context) {
    
    private val _state = MutableStateFlow(DatabaseState())
    val state: StateFlow<DatabaseState> = _state
    
    private var database: KeePassDatabase? = null
    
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
            val credentials = app.keemobile.kotpass.database.Credentials.from(
                passphrase = app.keemobile.kotpass.cryptography.EncryptedValue.fromString(password)
            )
            Debug.log("unlock: decoding database (this may take a while for Argon2 key derivation)")
            database = KeePassDatabase.decode(inputStream, credentials)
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
        _state.value = _state.value.copy(isUnlocked = false, entries = emptyList())
    }
    
    fun findEntriesForDomain(domain: String): List<KeeEntry> {
        val normalizedDomain = domain.lowercase().removePrefix("www.")
        val baseDomain = extractBaseDomain(normalizedDomain)

        return _state.value.entries.filter { entry ->
            val entryDomain = try {
                Uri.parse(entry.url).host?.lowercase()?.removePrefix("www.") ?: ""
            } catch (_: Exception) {
                entry.url.lowercase()
            }
            if (entryDomain.isEmpty()) return@filter false

            val entryBase = extractBaseDomain(entryDomain)

            entryDomain == normalizedDomain ||
            normalizedDomain.endsWith(".$entryDomain") ||
            entryDomain.endsWith(".$normalizedDomain") ||
            (baseDomain.isNotEmpty() && entryBase == baseDomain)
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
}
