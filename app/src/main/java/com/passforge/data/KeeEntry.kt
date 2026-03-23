package com.passforge.data

data class KeeEntry(
    val uuid: String,
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val groupPath: String
)

data class DatabaseState(
    val isUnlocked: Boolean = false,
    val databasePath: String? = null,
    val entries: List<KeeEntry> = emptyList()
)
