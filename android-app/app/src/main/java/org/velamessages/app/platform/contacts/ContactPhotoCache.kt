package org.velamessages.app.platform.contacts

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.velamessages.app.data.DeviceContact
import org.velamessages.app.data.canonicalPhoneMatchKey

/**
 * Thread-safe contact avatar cache and device contact autocomplete query helper.
 */
object ContactPhotoCache {

    private const val MAX_CACHE_ENTRIES = 64
    private const val MAX_MISS_ENTRIES = 512
    private val cache = LruCache<String, ImageBitmap>(MAX_CACHE_ENTRIES)
    private val missCache = LruCache<String, Boolean>(MAX_MISS_ENTRIES)

    fun getCached(phoneNumber: String?): ImageBitmap? {
        val key = cacheKey(phoneNumber) ?: return null
        return cache.get(key)
    }

    fun clear() {
        cache.evictAll()
        missCache.evictAll()
    }

    /**
     * Synchronously resolves a phone number's display name via Android's indexed
     * `ContactsContract.PhoneLookup`. Safely returns `null` when `READ_CONTACTS` is denied.
     */
    fun lookupContactNameSync(context: Context, phoneNumber: String): String? {
        val trimmed = phoneNumber.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isLetter() }) return null
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return null

        return runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(trimmed)
            )
            context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
                } else null
            }
        }.getOrNull()
    }

    internal fun loadPhotoSync(context: Context, phoneNumber: String): ImageBitmap? {
        val key = cacheKey(phoneNumber) ?: return null
        cache.get(key)?.let { return it }
        if (missCache.get(key) == true) return null

        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return null

        val bitmap = runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber.trim())
            )
            val photoUriString = context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.PHOTO_URI),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            } ?: return@runCatching null

            context.contentResolver.openInputStream(Uri.parse(photoUriString))?.use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()

        if (bitmap != null) {
            cache.put(key, bitmap)
        } else {
            missCache.put(key, true)
        }
        return bitmap
    }

    private fun cacheKey(phoneNumber: String?): String? {
        val raw = phoneNumber?.trim().orEmpty()
        if (raw.isEmpty() || raw.any { it.isLetter() }) return null
        return canonicalPhoneMatchKey(raw).takeIf { it.isNotEmpty() }
    }
}

/**
 * Loads and remembers a contact photo for [phoneNumber] on `Dispatchers.IO`,
 * caching both hits and misses so list scrolling never repeats failed Contact queries.
 */
@Composable
fun rememberContactPhoto(phoneNumber: String?): ImageBitmap? {
    val context = LocalContext.current
    val initial = remember(phoneNumber) { ContactPhotoCache.getCached(phoneNumber) }
    var photo by remember(phoneNumber) { mutableStateOf(initial) }

    LaunchedEffect(context, phoneNumber) {
        if (phoneNumber.isNullOrBlank()) {
            photo = null
            return@LaunchedEffect
        }
        val cached = ContactPhotoCache.getCached(phoneNumber)
        if (cached != null) {
            photo = cached
            return@LaunchedEffect
        }
        photo = withContext(Dispatchers.IO) {
            ContactPhotoCache.loadPhotoSync(context, phoneNumber)
        }
    }
    return photo
}

/**
 * Builds an Android `ACTION_INSERT` intent that opens the native Contacts app editor
 * pre-filled with [phoneNumber] and optional [displayName]. Requires no `WRITE_CONTACTS`
 * permission and lets the user choose the target account (Google, SIM, or Device).
 */
fun buildSaveToPhoneContactsIntent(phoneNumber: String, displayName: String? = null): Intent {
    return Intent(ContactsContract.Intents.Insert.ACTION).apply {
        type = ContactsContract.RawContacts.CONTENT_TYPE
        putExtra(ContactsContract.Intents.Insert.PHONE, phoneNumber.trim())
        val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanName != null) {
            putExtra(ContactsContract.Intents.Insert.NAME, cleanName)
        }
    }
}

/**
 * Resolves contact display names for [phoneNumbers], keyed by [canonicalPhoneMatchKey].
 * Checks `PhoneLookup` first, then falls back to scanning `CommonDataKinds.Phone` for any
 * remaining canonical keys so differently formatted numbers always match.
 */
suspend fun resolveContactNamesForNumbers(
    context: Context,
    phoneNumbers: Collection<String>
): Map<String, String> = withContext(Dispatchers.IO) {
    if (phoneNumbers.isEmpty()) return@withContext emptyMap()
    val hasPermission = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_CONTACTS
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission) return@withContext emptyMap()

    val targetsByKey = LinkedHashMap<String, String>()
    for (raw in phoneNumbers) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isLetter() }) continue
        val key = canonicalPhoneMatchKey(trimmed)
        if (key.isNotEmpty()) {
            targetsByKey.putIfAbsent(key, trimmed)
        }
    }
    if (targetsByKey.isEmpty()) return@withContext emptyMap()

    val resolved = LinkedHashMap<String, String>()
    for ((key, rawNumber) in targetsByKey) {
        val name = ContactPhotoCache.lookupContactNameSync(context, rawNumber)
        if (!name.isNullOrBlank()) {
            resolved[key] = name
        }
    }

    val unresolvedKeys = targetsByKey.keys - resolved.keys
    if (unresolvedKeys.isNotEmpty()) {
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext() && resolved.size < targetsByKey.size) {
                    val number = (if (numberIdx >= 0) cursor.getString(numberIdx) else null)?.trim().orEmpty()
                    if (number.isEmpty()) continue
                    val key = canonicalPhoneMatchKey(number)
                    if (key !in unresolvedKeys || key in resolved) continue
                    val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: continue
                    resolved[key] = name
                }
            }
        }
    }

    resolved
}

/**
 * Queries device contacts with phone numbers, deduplicated by [canonicalPhoneMatchKey].
 * Safely returns an empty list when `READ_CONTACTS` permission is denied.
 */
suspend fun queryDeviceContacts(
    context: Context,
    query: String = "",
    limit: Int = 500
): List<DeviceContact> = withContext(Dispatchers.IO) {
    if (limit <= 0) return@withContext emptyList()
    val hasPermission = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_CONTACTS
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission) return@withContext emptyList()

    val trimmedQuery = query.trim()
    val lowerQuery = trimmedQuery.lowercase()
    val digitQuery = trimmedQuery.filter { it.isDigit() }
    val seenKeys = HashSet<String>()
    val prefixMatches = ArrayList<DeviceContact>()
    val substringMatches = ArrayList<DeviceContact>()

    val projection = arrayOf(
        ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        ContactsContract.CommonDataKinds.Phone.NUMBER,
        ContactsContract.CommonDataKinds.Phone.PHOTO_URI
    )

    val selection: String?
    val selectionArgs: Array<String>?
    if (trimmedQuery.isNotEmpty()) {
        val numberPattern = if (digitQuery.isNotEmpty()) {
            "%" + digitQuery.toCharArray().joinToString("%") + "%"
        } else {
            "%$trimmedQuery%"
        }
        selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        selectionArgs = arrayOf("%$trimmedQuery%", numberPattern)
    } else {
        selection = null
        selectionArgs = null
    }

    runCatching {
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val lookupIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val photoIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_URI)

            while (cursor.moveToNext()) {
                val number = (if (numberIdx >= 0) cursor.getString(numberIdx) else null)?.trim().orEmpty()
                if (number.isEmpty()) continue
                val key = canonicalPhoneMatchKey(number)
                if (key.isEmpty() || !seenKeys.add(key)) continue

                val displayName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: number
                val lookupKey = (if (lookupIdx >= 0) cursor.getString(lookupIdx) else null).orEmpty()
                    .ifEmpty { key }
                val photoUri = (if (photoIdx >= 0) cursor.getString(photoIdx) else null)
                    ?.takeIf { it.isNotBlank() }

                val contact = DeviceContact(
                    lookupKey = lookupKey,
                    displayName = displayName,
                    phoneNumber = number,
                    photoUri = photoUri
                )

                if (lowerQuery.isEmpty()) {
                    prefixMatches.add(contact)
                    if (prefixMatches.size >= limit) break
                } else {
                    val lowerName = displayName.lowercase()
                    val lowerNumber = number.lowercase()
                    val digitsNumber = number.filter { it.isDigit() }
                    when {
                        lowerName.startsWith(lowerQuery) ||
                            lowerNumber.startsWith(lowerQuery) ||
                            (digitQuery.isNotEmpty() && digitsNumber.startsWith(digitQuery)) -> {
                            prefixMatches.add(contact)
                        }
                        lowerName.contains(lowerQuery) ||
                            lowerNumber.contains(lowerQuery) ||
                            (digitQuery.isNotEmpty() && digitsNumber.contains(digitQuery)) -> {
                            substringMatches.add(contact)
                        }
                    }
                }
            }
        }
    }

    (prefixMatches + substringMatches).take(limit)
}
