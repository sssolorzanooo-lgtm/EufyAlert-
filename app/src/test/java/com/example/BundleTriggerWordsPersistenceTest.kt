package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.UserPreferencesRepository
import com.example.notifications.EufyNotificationFilter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BundleTriggerWordsPersistenceTest {

    @Test
    fun `trigger words default, update, persist empty list, and encode phrases`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)

        try {
            // Default values before any edits.
            assertEquals(
                EufyNotificationFilter.DEFAULT_TRIGGER_WORDS,
                repo.preferences.first().bundleTriggerWords
            )

            // Add custom phrase and remove a default, then read via a fresh repository instance.
            val updated = listOf("human", "at the door", "door, bell")
            repo.setBundleTriggerWords(updated)
            val reopenedRepo = UserPreferencesRepository(context)
            assertEquals(updated, reopenedRepo.preferences.first().bundleTriggerWords)

            // Removing all words persists an empty list instead of reverting to defaults.
            reopenedRepo.setBundleTriggerWords(emptyList())
            val afterEmptyRestart = UserPreferencesRepository(context)
            assertEquals(emptyList<String>(), afterEmptyRestart.preferences.first().bundleTriggerWords)
        } finally {
            repo.setBundleTriggerWords(EufyNotificationFilter.DEFAULT_TRIGGER_WORDS)
        }
    }

    @Test
    fun `encode and decode trigger words preserve commas and empty list`() {
        val words = listOf("human", "package, left", "at the door")
        val encoded = UserPreferencesRepository.encodeTriggerWords(words)
        assertEquals(words, UserPreferencesRepository.decodeTriggerWords(encoded))
        assertEquals(
            emptyList<String>(),
            UserPreferencesRepository.decodeTriggerWords(
                UserPreferencesRepository.encodeTriggerWords(emptyList())
            )
        )
    }
}
