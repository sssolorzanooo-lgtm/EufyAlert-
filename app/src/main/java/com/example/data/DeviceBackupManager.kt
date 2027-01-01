package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val TAG = "DeviceBackupManager"
private const val BACKUP_FOLDER_NAME = "EufyAlert"
private const val BACKUP_FILE_PREFIX = "eufyalert-backup-"
private const val BACKUP_FILE_EXTENSION = ".json"
private const val LEGACY_BACKUP_FILE_NAME = "devices_backup.json"
private const val BACKUP_DISPLAY_PATH =
    "Documents/$BACKUP_FOLDER_NAME/${BACKUP_FILE_PREFIX}yyyyMMdd-HHmmss$BACKUP_FILE_EXTENSION"
private const val BACKUP_VERSION = 3

data class AppBackupPayload(
    val devices: List<CameraPriorityEntity> = emptyList(),
    val rules: List<AppRuleEntity>? = null,
    val bundles: List<AlertBundleEntity>? = null,
    val events: List<CameraEventEntity>? = null,
    val preferences: UserPreferences? = null,
    val thumbnailsBase64: Map<String, String> = emptyMap()
) {
    val isFullBackup: Boolean
        get() = rules != null || preferences != null
}

sealed interface BackupResult {
    data class Success(
        val deviceCount: Int,
        val ruleCount: Int,
        val location: String
    ) : BackupResult

    data class Error(val message: String) : BackupResult
}

sealed interface RestoreResult {
    data class Success(
        val payload: AppBackupPayload,
        val location: String
    ) : RestoreResult

    data object NeedsPicker : RestoreResult
    data class Error(val message: String) : RestoreResult
}

object DeviceBackupManager {

    const val DISPLAY_PATH = BACKUP_DISPLAY_PATH

    internal fun formatBackupFileName(timestampMillis: Long = System.currentTimeMillis()): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        return "$BACKUP_FILE_PREFIX${formatter.format(Date(timestampMillis))}$BACKUP_FILE_EXTENSION"
    }

    internal fun isBackupFileName(name: String): Boolean =
        (name.startsWith(BACKUP_FILE_PREFIX) && name.endsWith(BACKUP_FILE_EXTENSION)) ||
            name == LEGACY_BACKUP_FILE_NAME

    internal fun selectLatestBackupName(names: Collection<String>): String? {
        val latestTimestamped = names
            .filter { it.startsWith(BACKUP_FILE_PREFIX) && it.endsWith(BACKUP_FILE_EXTENSION) }
            .maxOrNull()
        if (latestTimestamped != null) return latestTimestamped
        return names.firstOrNull { it == LEGACY_BACKUP_FILE_NAME }
    }

    fun backupAll(context: Context, payload: AppBackupPayload): BackupResult {
        val nowMillis = System.currentTimeMillis()
        val fileName = formatBackupFileName(nowMillis)
        val displayLocation = "Documents/$BACKUP_FOLDER_NAME/$fileName"
        val sortedDevices = payload.devices.sortedBy { it.sortOrder }
        val finalPayload = payload.copy(
            devices = sortedDevices,
            bundles = null,
            events = null,
            thumbnailsBase64 = emptyMap()
        )
        val json = encodeBackupJson(finalPayload, exportedAtMillis = nowMillis)
        val bytes = json.toByteArray(Charsets.UTF_8)

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaMediaStore(context, fileName, bytes, displayLocation)
            } else {
                writeViaLegacyFile(context, fileName, bytes)
            }
            BackupResult.Success(
                deviceCount = sortedDevices.size,
                ruleCount = payload.rules?.size ?: 0,
                location = displayLocation
            )
        } catch (e: Exception) {
            Log.e(TAG, "Backup failed", e)
            BackupResult.Error(e.message ?: "Could not save backup to $displayLocation")
        }
    }

    fun restoreFromDocumentsFolder(context: Context): RestoreResult {
        return try {
            val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                readViaMediaStore(context)
            } else {
                readViaLegacyFile(context)
            }
            if (found == null) {
                RestoreResult.NeedsPicker
            } else {
                decodeAndMaterialize(found.first, found.second)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Direct restore failed; offering file picker", e)
            RestoreResult.NeedsPicker
        }
    }

    fun restoreFromUri(context: Context, uri: Uri): RestoreResult {
        return try {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: return RestoreResult.Error("Could not read selected file.")
            decodeAndMaterialize(content, uri.lastPathSegment ?: BACKUP_DISPLAY_PATH)
        } catch (e: Exception) {
            Log.e(TAG, "Restore from URI failed", e)
            RestoreResult.Error("Invalid backup file format.")
        }
    }

    private fun decodeAndMaterialize(
        content: String,
        location: String
    ): RestoreResult {
        val parsed = decodeBackupJson(content)
        val hasAnyData = parsed.devices.isNotEmpty() ||
            parsed.rules != null ||
            parsed.preferences != null
        if (!hasAnyData) {
            return RestoreResult.Error("Backup file contains no valid EufyAlert settings.")
        }
        return RestoreResult.Success(
            payload = parsed,
            location = location
        )
    }

    private fun writeViaMediaStore(
        context: Context,
        fileName: String,
        bytes: ByteArray,
        displayLocation: String
    ) {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")
        val relativePath = "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_FOLDER_NAME/"

        // Replace only an identical filename (same second) so previous timestamped backups are kept.
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        val selectionArgs = arrayOf(relativePath, fileName)
        runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) {
                    val existingId = cursor.getLong(idCol)
                    val existingUri = ContentUris.withAppendedId(collection, existingId)
                    resolver.delete(existingUri, null, null)
                }
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(collection, values)
            ?: error("MediaStore could not create $displayLocation")

        resolver.openOutputStream(itemUri, "w")?.use { out ->
            out.write(bytes)
            out.flush()
        } ?: error("Could not open output stream for $displayLocation")

        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(itemUri, values, null, null)
    }

    private fun readViaMediaStore(context: Context): Pair<String, String>? {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")
        val relativePath = "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_FOLDER_NAME/"
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND (" +
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} = ?)"
        val selectionArgs = arrayOf(
            relativePath,
            "$BACKUP_FILE_PREFIX%$BACKUP_FILE_EXTENSION",
            LEGACY_BACKUP_FILE_NAME
        )

        val candidates = mutableMapOf<String, Long>()
        resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            selection,
            selectionArgs,
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameCol) ?: continue
                if (!isBackupFileName(name)) continue
                val id = cursor.getLong(idCol)
                candidates.putIfAbsent(name, id)
            }
        }

        val chosenName = selectLatestBackupName(candidates.keys) ?: return null
        val chosenId = candidates[chosenName] ?: return null
        val uri = ContentUris.withAppendedId(collection, chosenId)
        val content = resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return null
        return content to "Documents/$BACKUP_FOLDER_NAME/$chosenName"
    }

    @Suppress("DEPRECATION")
    private fun writeViaLegacyFile(context: Context, fileName: String, bytes: ByteArray) {
        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val folder = File(docsDir, BACKUP_FOLDER_NAME)
        val created = folder.exists() || folder.mkdirs()
        val targetFile = if (created && folder.canWrite()) {
            File(folder, fileName)
        } else {
            val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), BACKUP_FOLDER_NAME)
            fallbackDir.mkdirs()
            File(fallbackDir, fileName)
        }
        FileOutputStream(targetFile, false).use { out ->
            out.write(bytes)
            out.flush()
        }
    }

    @Suppress("DEPRECATION")
    private fun readViaLegacyFile(context: Context): Pair<String, String>? {
        val publicFolder = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            BACKUP_FOLDER_NAME
        )
        readLatestFromFolder(publicFolder)?.let { return it }

        val appFolder = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS),
            BACKUP_FOLDER_NAME
        )
        return readLatestFromFolder(appFolder)
    }

    private fun readLatestFromFolder(folder: File): Pair<String, String>? {
        if (!folder.exists() || !folder.isDirectory) return null
        val files = folder.listFiles()
            ?.filter { it.isFile && it.canRead() && isBackupFileName(it.name) }
            .orEmpty()
        val chosenName = selectLatestBackupName(files.map { it.name }) ?: return null
        val chosenFile = files.firstOrNull { it.name == chosenName } ?: return null
        return chosenFile.readText(Charsets.UTF_8) to "Documents/$BACKUP_FOLDER_NAME/${chosenFile.name}"
    }

    internal fun encodeBackupJson(
        payload: AppBackupPayload,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val root = JSONObject().apply {
            put("app", "EufyAlert")
            put("version", BACKUP_VERSION)
            put("exportedAtMillis", exportedAtMillis)

            val devicesArray = JSONArray()
            payload.devices.forEachIndexed { index, device ->
                devicesArray.put(
                    JSONObject().apply {
                        put("id", device.id)
                        put("title", device.title)
                        put("sortOrder", index)
                        put("enabled", device.enabled)
                    }
                )
            }
            put("devices", devicesArray)

            if (payload.rules != null) {
                val rulesArray = JSONArray()
                payload.rules.forEach { rule ->
                    rulesArray.put(
                        JSONObject().apply {
                            put("id", rule.id)
                            put("appName", rule.appName)
                            put("packageName", rule.packageName)
                            put("iconKey", rule.iconKey.name)
                            put("accentHex", rule.accentHex)
                            put("enabled", rule.enabled)
                            put("windowSeconds", rule.windowSeconds)
                            put("minEventsToBundle", rule.minEventsToBundle)
                            put("thumbnailPriority", rule.thumbnailPriority.name)
                            put("autoNotify", rule.autoNotify)
                            put("showFullCollapsedImage", rule.showFullCollapsedImage)
                        }
                    )
                }
                put("rules", rulesArray)
            }

            if (payload.preferences != null) {
                val p = payload.preferences
                put(
                    "preferences",
                    JSONObject().apply {
                        put("defaultWindowSeconds", p.defaultWindowSeconds)
                        put("autoNotifyEnabled", p.autoNotifyEnabled)
                        put("hasRequestedNotificationPermission", p.hasRequestedNotificationPermission)
                        put("thumbnailSettleSeconds", p.thumbnailSettleSeconds)
                        put("autoDismissOriginals", p.autoDismissOriginals)
                        put("continueBundleWindowSeconds", p.continueBundleWindowSeconds)
                        put("autoDeleteDays", p.autoDeleteDays)
                        put("maxShadeExtraRows", p.maxShadeExtraRows)
                        put("showNotifOverflowLink", p.showNotifOverflowLink)
                        put("compactGridLargeBundles", p.compactGridLargeBundles)
                        put("hasCompletedInitialSetup", p.hasCompletedInitialSetup)
                        val triggersArray = JSONArray()
                        com.example.notifications.EufyNotificationFilter
                            .normalizeTriggerWords(p.bundleTriggerWords)
                            .forEach { triggersArray.put(it) }
                        put("bundleTriggerWords", triggersArray)
                        put("ringerIconKey", RingerIconOption.fromKey(p.ringerIconKey).key)
                        put("preferFacesForCover", p.preferFacesForCover)
                        put("devicesClearedByUser", p.devicesClearedByUser)
                    }
                )
            }
        }
        return root.toString(2)
    }

    internal fun decodeBackupJson(raw: String): AppBackupPayload {
        val root = JSONObject(raw)

        val devices = mutableListOf<CameraPriorityEntity>()
        val seenTitles = mutableSetOf<String>()
        root.optJSONArray("devices")?.let { array ->
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isEmpty()) continue
                val dedupeKey = title.lowercase()
                if (!seenTitles.add(dedupeKey)) continue
                val id = obj.optString("id").trim().ifBlank { "cam_${UUID.randomUUID().toString().take(8)}" }
                val enabled = obj.optBoolean("enabled", true)
                devices.add(
                    CameraPriorityEntity(
                        id = id,
                        title = title,
                        sortOrder = devices.size,
                        enabled = enabled
                    )
                )
            }
        }

        val rules: List<AppRuleEntity>? = if (root.has("rules")) {
            val array = root.optJSONArray("rules")
            buildList {
                if (array != null) {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim().ifBlank { continue }
                        val appName = obj.optString("appName").trim().ifBlank { continue }
                        val packageName = obj.optString("packageName").trim()
                        val iconKey = runCatching {
                            AppIconKey.valueOf(obj.optString("iconKey", AppIconKey.EUFY.name))
                        }.getOrDefault(AppIconKey.EUFY)
                        val priority = runCatching {
                            ThumbnailPriority.valueOf(
                                obj.optString("thumbnailPriority", ThumbnailPriority.PRIORITY_ORDER.name)
                            )
                        }.getOrDefault(ThumbnailPriority.PRIORITY_ORDER)
                        add(
                            AppRuleEntity(
                                id = id,
                                appName = appName,
                                packageName = packageName,
                                iconKey = iconKey,
                                accentHex = obj.optLong("accentHex", 0xFF14C8F8),
                                enabled = obj.optBoolean("enabled", true),
                                windowSeconds = obj.optInt("windowSeconds", 60).coerceAtLeast(1),
                                minEventsToBundle = obj.optInt("minEventsToBundle", 2).coerceAtLeast(1),
                                thumbnailPriority = priority,
                                autoNotify = obj.optBoolean("autoNotify", true),
                                showFullCollapsedImage = obj.optBoolean("showFullCollapsedImage", true)
                            )
                        )
                    }
                }
            }
        } else null

        val preferences: UserPreferences? = root.optJSONObject("preferences")?.let { p ->
            UserPreferences(
                defaultWindowSeconds = p.optInt("defaultWindowSeconds", 60).coerceAtLeast(1),
                autoNotifyEnabled = p.optBoolean("autoNotifyEnabled", true),
                hasRequestedNotificationPermission = p.optBoolean("hasRequestedNotificationPermission", false),
                thumbnailSettleSeconds = p.optInt(
                    "thumbnailSettleSeconds",
                    UserPreferences.DEFAULT_THUMBNAIL_SETTLE_SECONDS
                ).coerceIn(
                    UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
                    UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
                ),
                autoDismissOriginals = p.optBoolean("autoDismissOriginals", true),
                continueBundleWindowSeconds = p.optInt("continueBundleWindowSeconds", 180).coerceIn(60, 600),
                autoDeleteDays = p.optInt("autoDeleteDays", 7).coerceAtLeast(0),
                maxShadeExtraRows = p.optInt("maxShadeExtraRows", 6).coerceIn(2, 12),
                showNotifOverflowLink = p.optBoolean("showNotifOverflowLink", true),
                compactGridLargeBundles = p.optBoolean("compactGridLargeBundles", false),
                hasCompletedInitialSetup = p.optBoolean("hasCompletedInitialSetup", false),
                bundleTriggerWords = if (p.has("bundleTriggerWords")) {
                    val arr = p.optJSONArray("bundleTriggerWords")
                    val rawList = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val word = arr.optString(i)
                                if (word.isNotBlank()) add(word)
                            }
                        }
                    }
                    com.example.notifications.EufyNotificationFilter.normalizeTriggerWords(rawList)
                } else {
                    com.example.notifications.EufyNotificationFilter.DEFAULT_TRIGGER_WORDS
                },
                ringerIconKey = RingerIconOption.fromKey(
                    p.optString("ringerIconKey", RingerIconOption.DEFAULT.key)
                ).key,
                preferFacesForCover = p.optBoolean("preferFacesForCover", true),
                devicesClearedByUser = p.optBoolean("devicesClearedByUser", false)
            )
        }

        // Bundles, events, and thumbnails are intentionally excluded from backup & restore.
        return AppBackupPayload(
            devices = devices,
            rules = rules,
            bundles = null,
            events = null,
            preferences = preferences,
            thumbnailsBase64 = emptyMap()
        )
    }
}
