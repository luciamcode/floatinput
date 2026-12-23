package com.example.data.repository

import com.example.data.local.SentHistoryDao
import com.example.data.local.SentHistoryEntity
import com.example.domain.DeliveryMethod
import kotlinx.coroutines.flow.Flow

class HistoryRepository(
    private val dao: SentHistoryDao
) {
    val historyFlow: Flow<List<SentHistoryEntity>> = dao.observeAll()

    suspend fun recordSentText(
        content: String,
        deliveryMethod: DeliveryMethod,
        targetLabel: String
    ) {
        val normalized = content.trimEnd()
        if (normalized.isBlank()) return

        val now = System.currentTimeMillis()
        val existing = dao.findByExactContent(normalized)
        if (existing != null) {
            dao.update(
                existing.copy(
                    deliveryMethod = deliveryMethod.name,
                    targetLabel = targetLabel,
                    useCount = existing.useCount + 1,
                    lastUsedAt = now
                )
            )
        } else {
            dao.insert(
                SentHistoryEntity(
                    content = normalized,
                    deliveryMethod = deliveryMethod.name,
                    targetLabel = targetLabel,
                    isPinned = false,
                    useCount = 1,
                    createdAt = now,
                    lastUsedAt = now
                )
            )
        }
    }

    suspend fun togglePin(id: Long, currentlyPinned: Boolean) {
        dao.setPinned(id = id, pinned = !currentlyPinned)
    }

    suspend fun deleteById(id: Long) {
        dao.deleteById(id)
    }

    suspend fun clearUnpinned() {
        dao.deleteUnpinned()
    }
}
