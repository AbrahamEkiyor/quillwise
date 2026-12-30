package com.quillwise.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tool: String,
    val mode: String?,
    val inputText: String,
    val outputText: String,
    val model: String,
    val createdAt: Long,
)
