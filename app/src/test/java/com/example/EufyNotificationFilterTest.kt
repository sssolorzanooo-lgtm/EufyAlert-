package com.example

import com.example.data.AppIconKey
import com.example.data.AppRuleEntity
import com.example.data.CameraPriorityEntity
import com.example.notifications.EufyNotificationFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EufyNotificationFilterTest {

    private val defaultDevices = listOf(
        CameraPriorityEntity(id = "d1", title = "Human Sensor", sortOrder = 0, enabled = true),
        CameraPriorityEntity(id = "d2", title = "Front Yard", sortOrder = 1, enabled = true),
        CameraPriorityEntity(id = "d3", title = "Stranger Cam", sortOrder = 2, enabled = true),
        CameraPriorityEntity(id = "d4", title = "Patio", sortOrder = 3, enabled = false),
        CameraPriorityEntity(id = "d5", title = "Alarm Panel", sortOrder = 4, enabled = true)
    )

    @Test
    fun `default trigger words match requested list`() {
        assertEquals(
            listOf("human", "person", "someone", "stranger", "ringing", "spotted", "pet", "vehicle"),
            EufyNotificationFilter.DEFAULT_TRIGGER_WORDS
        )
    }

    @Test
    fun `safety blocked words match requested list`() {
        assertEquals(
            listOf(
                "alarm",
                "alarms",
                "siren",
                "triggered",
                "tamper",
                "smoke",
                "carbon monoxide",
                "intruder",
                "emergency"
            ),
            EufyNotificationFilter.SAFETY_BLOCKED_WORDS_AND_PHRASES
        )
    }

    @Test
    fun `safety words always block even when device and trigger word match`() {
        val samples = listOf(
            "Front Yard" to "Human detected - Alarm active",
            "Front Yard" to "Someone near door - multiple alarms",
            "Front Yard" to "Stranger detected, SIREN sounding",
            "Front Yard" to "Doorbell ringing - sensor triggered",
            "Front Yard" to "Human detected - Tamper warning",
            "Front Yard" to "Someone detected with smoke nearby",
            "Front Yard" to "Human detected: Carbon Monoxide level high",
            "Front Yard" to "Stranger detected - INTRUDER alert",
            "Front Yard" to "Someone ringing - emergency response",
            "ALARM" to "Front Yard human detected",
            "Alarm Panel" to "Someone detected"
        )

        samples.forEach { (title, caption) ->
            assertFalse(
                "Expected safety rule to block ($title / $caption)",
                EufyNotificationFilter.shouldBundle(
                    title = title,
                    caption = caption,
                    searchText = "$title $caption",
                    orderedPriorities = defaultDevices
                )
            )
        }
    }

    @Test
    fun `safety word in searchText alone still blocks`() {
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "Someone detected",
                searchText = "Front Yard Someone detected carbon  monoxide",
                orderedPriorities = defaultDevices
            )
        )
    }

    @Test
    fun `safety check enforces whole words and phrases`() {
        val allowed = listOf(
            "Someone had an alarming hat",
            "Human walked by the smokehouse",
            "Stranger carried an untampered box"
        )
        allowed.forEach { caption ->
            assertTrue(
                "Expected '$caption' NOT to be blocked by partial safety match",
                EufyNotificationFilter.shouldBundle(
                    title = "Front Yard",
                    caption = caption,
                    searchText = "Front Yard $caption",
                    orderedPriorities = defaultDevices
                )
            )
        }
    }

    @Test
    fun `empty or blank trigger word list bundles nothing`() {
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "Human detected",
                searchText = "Front Yard Human detected",
                orderedPriorities = defaultDevices,
                triggerWords = emptyList()
            )
        )
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "Doorbell is ringing",
                searchText = "Front Yard Doorbell is ringing",
                orderedPriorities = defaultDevices,
                triggerWords = listOf("", "   ")
            )
        )
    }

    @Test
    fun `requires both enabled device name and trigger word`() {
        // Device only, no trigger word -> NOT bundled
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "Motion detected",
                searchText = "Front Yard Motion detected",
                orderedPriorities = defaultDevices
            )
        )
        // Trigger word only, no device name -> NOT bundled
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Garage Cam",
                caption = "Human detected",
                searchText = "Garage Cam Human detected",
                orderedPriorities = defaultDevices
            )
        )
        // Ringing without an enabled device name -> NOT bundled
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Unknown Doorbell",
                caption = "Someone is ringing",
                searchText = "Unknown Doorbell Someone is ringing",
                orderedPriorities = defaultDevices
            )
        )
        // Disabled device name with trigger word -> NOT bundled
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Patio",
                caption = "Someone spotted",
                searchText = "Patio Someone spotted",
                orderedPriorities = defaultDevices
            )
        )
        // Both enabled device and trigger word -> BUNDLED
        assertTrue(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "STRANGER detected",
                searchText = "Front Yard STRANGER detected",
                orderedPriorities = defaultDevices
            )
        )
        // Device name in body text, trigger word in title -> BUNDLED
        assertTrue(
            EufyNotificationFilter.shouldBundle(
                title = "Someone spotted",
                caption = "Near Front Yard walkway",
                searchText = "Someone spotted Near Front Yard walkway",
                orderedPriorities = defaultDevices
            )
        )
        // Newly added default trigger words: person, spotted, pet, vehicle -> BUNDLED
        listOf("Person detected", "Spotted near gate", "Pet detected", "Vehicle approaching").forEach { caption ->
            assertTrue(
                "Expected '$caption' to bundle with enabled device",
                EufyNotificationFilter.shouldBundle(
                    title = "Front Yard",
                    caption = caption,
                    searchText = "Front Yard $caption",
                    orderedPriorities = defaultDevices
                )
            )
        }
    }

    @Test
    fun `ignores device name itself when looking for trigger words`() {
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Human Sensor",
                caption = "Motion detected",
                searchText = "Eufy Security Human Sensor Motion detected",
                orderedPriorities = defaultDevices
            )
        )
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Stranger Cam",
                caption = "Motion detected",
                searchText = "Stranger Cam Motion detected",
                orderedPriorities = defaultDevices
            )
        )
        // Same device WITH an actual trigger word outside its name IS bundled.
        assertTrue(
            EufyNotificationFilter.shouldBundle(
                title = "Human Sensor",
                caption = "Someone walked past",
                searchText = "Human Sensor Someone walked past",
                orderedPriorities = defaultDevices
            )
        )
    }

    @Test
    fun `supports custom phrases and whole-word case-insensitive trigger matching`() {
        val customTriggers = listOf("at the door", "package left")
        assertTrue(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "Delivery is AT  THE DOOR now",
                searchText = "Front Yard Delivery is AT  THE DOOR now",
                orderedPriorities = defaultDevices,
                triggerWords = customTriggers
            )
        )
        assertFalse(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "Human detected",
                searchText = "Front Yard Human detected",
                orderedPriorities = defaultDevices,
                triggerWords = customTriggers
            )
        )
        // Partial trigger word lookalikes must NOT match.
        listOf(
            "Superhuman speed",
            "Inhumane behavior",
            "Bringing groceries",
            "Strangers nearby"
        ).forEach { caption ->
            assertFalse(
                "Expected partial trigger match '$caption' NOT to bundle",
                EufyNotificationFilter.shouldBundle(
                    title = "Front Yard",
                    caption = caption,
                    searchText = "Front Yard $caption",
                    orderedPriorities = defaultDevices
                )
            )
        }
    }

    @Test
    fun `matches human alert in searchText even if displayed title was stripped`() {
        assertTrue(
            EufyNotificationFilter.shouldBundle(
                title = "Front Yard",
                caption = "Motion detected",
                searchText = "Human alert - Front Yard Motion detected",
                orderedPriorities = defaultDevices
            )
        )
    }

    @Test
    fun `normalizeTriggerWords trims collapses spaces and deduplicates case insensitively`() {
        val normalized = EufyNotificationFilter.normalizeTriggerWords(
            listOf("  Human ", "human", "", "at   the  door", "At The Door", "RINGING")
        )
        assertEquals(listOf("Human", "at the door", "RINGING"), normalized)
    }

    @Test
    fun `identifies eufy rules properly`() {
        val eufy = AppRuleEntity(
            id = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            iconKey = AppIconKey.EUFY
        )
        val ring = AppRuleEntity(
            id = "rule_ring",
            appName = "Ring",
            packageName = "com.ringapp",
            iconKey = AppIconKey.RING
        )
        assertTrue(EufyNotificationFilter.isEufyRule(eufy, "com.oceanwing.battery.cam"))
        assertFalse(EufyNotificationFilter.isEufyRule(ring, "com.ringapp"))
    }
}
