package dev.mercury.launcher.platform.android

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat

/**
 * Offline/local search document produced by platform content sources. The app
 * lane maps these to `core.search.SearchDocument` (platform stays a library and
 * does not depend on :core).
 */
enum class LocalSearchKind {
    CONTACT,
    CALENDAR_EVENT,
    FILE,
    SHORTCUT,
}

data class LocalSearchDocument(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val kind: LocalSearchKind,
    val contentUri: String? = null,
    val usageWeight: Int = 0,
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(title.isNotBlank()) { "title must not be blank" }
    }
}

/**
 * A fail-closed offline content source. When the required permission is missing
 * or the provider/query is unavailable, [query] returns an empty list.
 */
interface LocalSearchSource {
    val requiredPermissions: List<String>
    fun hasAccess(context: Context): Boolean
    fun query(context: Context, query: String, limit: Int = 10): List<LocalSearchDocument>
}

fun Context.hasRuntimePermissions(permissions: List<String>): Boolean =
    permissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

private fun safeQuery(
    resolver: ContentResolver,
    uri: Uri,
    projection: Array<String>,
    selection: String?,
    args: Array<String>?,
    sortOrder: String?,
): android.database.Cursor? = runCatching {
    resolver.query(uri, projection, selection, args, sortOrder)
}.getOrNull()

/** Contacts via ContactsContract. Requires READ_CONTACTS. */
class ContactsSearchSource(
    private val maxResults: Int = 10,
) : LocalSearchSource {
    override val requiredPermissions = listOf(Manifest.permission.READ_CONTACTS)

    override fun hasAccess(context: Context): Boolean =
        context.hasRuntimePermissions(requiredPermissions)

    override fun query(context: Context, query: String, limit: Int): List<LocalSearchDocument> {
        if (query.isBlank() || !hasAccess(context)) return emptyList()
        val resolver = context.contentResolver ?: return emptyList()
        val cap = minOf(limit, maxResults).coerceAtLeast(1)
        val cursor = safeQuery(
            resolver,
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                ContactsContract.Contacts.HAS_PHONE_NUMBER,
            ),
            "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} LIKE ?",
            arrayOf("%${query.trim()}%"),
            "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} ASC",
        ) ?: return emptyList()
        return cursor.use { c ->
            val out = ArrayList<LocalSearchDocument>(cap)
            while (c.moveToNext() && out.size < cap) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val contactUri = android.content.ContentUris.withAppendedId(
                    ContactsContract.Contacts.CONTENT_URI,
                    id.toLongOrNull() ?: continue,
                ).toString()
                out += LocalSearchDocument(
                    id = "contact:$id",
                    title = name,
                    subtitle = contactUri,
                    kind = LocalSearchKind.CONTACT,
                    contentUri = contactUri,
                )
            }
            out
        }
    }
}

/** Calendar events via CalendarContract.Instances. Requires READ_CALENDAR. */
class CalendarEventsSearchSource(
    private val windowStartOffsetMs: Long = -86_400_000L,
    private val windowEndOffsetMs: Long = 30L * 86_400_000L,
    private val nowEpochMs: () -> Long = { System.currentTimeMillis() },
) : LocalSearchSource {
    override val requiredPermissions = listOf(Manifest.permission.READ_CALENDAR)

    override fun hasAccess(context: Context): Boolean =
        context.hasRuntimePermissions(requiredPermissions)

    override fun query(context: Context, query: String, limit: Int): List<LocalSearchDocument> {
        if (query.isBlank() || !hasAccess(context)) return emptyList()
        val resolver = context.contentResolver ?: return emptyList()
        val now = nowEpochMs()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath((now + windowStartOffsetMs).toString())
            .appendPath((now + windowEndOffsetMs).toString())
            .build()
        val cursor = safeQuery(
            resolver,
            uri,
            arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DTSTART,
            ),
            "${CalendarContract.Instances.TITLE} LIKE ?",
            arrayOf("%${query.trim()}%"),
            "${CalendarContract.Instances.DTSTART} ASC",
        ) ?: return emptyList()
        return cursor.use { c ->
            val out = ArrayList<LocalSearchDocument>(limit.coerceAtLeast(1))
            while (c.moveToNext() && out.size < limit) {
                val eventId = c.getLong(0)
                val title = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val location = c.getString(2).orEmpty()
                // Recurring events emit one row per instance; key by occurrence
                // so LazyColumn keys stay unique.
                out += LocalSearchDocument(
                    id = "event:$eventId:${c.getLong(3)}",
                    title = title,
                    subtitle = location,
                    kind = LocalSearchKind.CALENDAR_EVENT,
                    contentUri = android.content.ContentUris.withAppendedId(
                        CalendarContract.Events.CONTENT_URI, eventId,
                    ).toString(),
                )
            }
            out
        }
    }
}

/**
 * Local files via MediaStore.Files. Requires READ_EXTERNAL_STORAGE below API 29
 * (scoped storage) and the per-media permissions do not gate Files on 33+ —
 * the query is still run inside a SecurityException guard so it fails closed.
 */
class MediaFilesSearchSource : LocalSearchSource {
    override val requiredPermissions: List<String>
        get() = when {
            Build.VERSION.SDK_INT < 29 -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            else -> emptyList()
        }

    override fun hasAccess(context: Context): Boolean =
        context.hasRuntimePermissions(requiredPermissions)

    override fun query(context: Context, query: String, limit: Int): List<LocalSearchDocument> {
        if (query.isBlank() || !hasAccess(context)) return emptyList()
        val resolver = context.contentResolver ?: return emptyList()
        val cursor = safeQuery(
            resolver,
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MIME_TYPE,
            ),
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("%${query.trim()}%"),
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
        ) ?: return emptyList()
        return cursor.use { c ->
            val out = ArrayList<LocalSearchDocument>(limit.coerceAtLeast(1))
            while (c.moveToNext() && out.size < limit) {
                val id = c.getLong(0)
                val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val mime = c.getString(2).orEmpty()
                out += LocalSearchDocument(
                    id = "file:$id",
                    title = name,
                    subtitle = mime,
                    kind = LocalSearchKind.FILE,
                    contentUri = android.content.ContentUris.withAppendedId(
                        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), id,
                    ).toString(),
                )
            }
            out
        }
    }
}

/**
 * App shortcuts via [LauncherApps.getShortcuts]. Requires no runtime
 * permission, but the platform only answers `getShortcuts()` for the active
 * home launcher — when the app is not the default launcher the call throws
 * `SecurityException` and [query] fails closed.
 *
 * Launch-data encoding (documented contract): instead of growing the
 * [LocalSearchDocument] schema, the shortcut's launch coordinates are encoded
 * in [LocalSearchDocument.contentUri] as
 * `shortcut://<packageName>/<shortcutId>?u=<userSerial>` built through
 * [Uri.Builder] so ids are path-encoded. The owning profile's user serial is
 * embedded in both the document id and the URI so the same shortcut id in two
 * profiles stays unique and [launchShortcut] can start it under the right
 * [UserHandle]. [launchShortcut] decodes that URI, keeping the document
 * schema untouched for the other kinds.
 *
 * [LauncherApps.getShortcuts] only answers for the active default launcher;
 * when the app is not the default launcher [query] returns empty rather than
 * surfacing [SecurityException] failures per profile.
 */
class AppShortcutsSearchSource(
    private val launcherAppsProvider: (Context) -> LauncherApps? = { ctx ->
        runCatching { ctx.getSystemService(LauncherApps::class.java) }.getOrNull()
    },
    private val profileHandlesProvider: (Context) -> List<UserHandle> = { ctx ->
        runCatching {
            ctx.getSystemService(UserManager::class.java)?.userProfiles
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(Process.myUserHandle())
    },
    private val userSerialProvider: (Context, UserHandle) -> Long = { ctx, handle ->
        runCatching {
            ctx.getSystemService(UserManager::class.java)?.getSerialNumberForUser(handle)
        }.getOrNull() ?: -1L
    },
    private val userHandleForSerialProvider: (Context, Long) -> UserHandle? = { ctx, serial ->
        runCatching {
            ctx.getSystemService(UserManager::class.java)?.getUserForSerialNumber(serial)
        }.getOrNull()
    },
    private val isDefaultLauncherProvider: (Context) -> Boolean = { ctx ->
        isDefaultHomeLauncher(ctx)
    },
) : LocalSearchSource {
    override val requiredPermissions: List<String> = emptyList()

    override fun hasAccess(context: Context): Boolean =
        launcherAppsProvider(context) != null

    override fun query(context: Context, query: String, limit: Int): List<LocalSearchDocument> {
        val needle = query.trim()
        if (needle.isEmpty() || !hasAccess(context)) return emptyList()
        val apps = launcherAppsProvider(context) ?: return emptyList()
        // getShortcuts throws SecurityException unless we are the default
        // launcher; fail closed with an empty result instead of per-call noise.
        if (!isDefaultLauncherProvider(context)) return emptyList()
        val shortcutQuery = shortcutQuery()
        val cap = limit.coerceAtLeast(1)
        val out = ArrayList<LocalSearchDocument>(cap)
        for (handle in profileHandlesProvider(context)) {
            val userSerial = userSerialProvider(context, handle)
            val shortcuts = runCatching { apps.getShortcuts(shortcutQuery, handle) }
                .getOrNull().orEmpty()
            for (info in shortcuts) {
                val shortLabel = runCatching { info.shortLabel?.toString() }.getOrNull()
                val longLabel = runCatching { info.longLabel?.toString() }.getOrNull()
                val matches = shortLabel?.contains(needle, ignoreCase = true) == true ||
                    longLabel?.contains(needle, ignoreCase = true) == true
                if (!matches) continue
                toDocument(info, userSerial)?.let { out += it }
                if (out.size >= cap) return out
            }
        }
        return out
    }

    /**
     * Every shortcut owned by [packageName] across the given profile [handles]
     * (all visible profiles when null), with no text filter — used by the app
     * pop-up sheet. Same default-launcher guard and URI encoding as [query],
     * so results launch through [launchShortcut] unchanged.
     */
    fun shortcutsForPackage(
        context: Context,
        packageName: String,
        handles: List<UserHandle>? = null,
        limit: Int = 10,
    ): List<LocalSearchDocument> {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || !hasAccess(context)) return emptyList()
        val apps = launcherAppsProvider(context) ?: return emptyList()
        if (!isDefaultLauncherProvider(context)) return emptyList()
        val shortcutQuery = shortcutQuery()
        val cap = limit.coerceAtLeast(1)
        val out = ArrayList<LocalSearchDocument>(cap)
        for (handle in handles ?: profileHandlesProvider(context)) {
            val userSerial = userSerialProvider(context, handle)
            val shortcuts = runCatching { apps.getShortcuts(shortcutQuery, handle) }
                .getOrNull().orEmpty()
            for (info in shortcuts) {
                val owner = runCatching { info.`package` }.getOrNull()
                if (owner != pkg) continue
                toDocument(info, userSerial)?.let { out += it }
                if (out.size >= cap) return out
            }
        }
        return out
    }

    private fun shortcutQuery(): LauncherApps.ShortcutQuery =
        LauncherApps.ShortcutQuery().setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
        )

    private fun toDocument(
        info: ShortcutInfo,
        userSerial: Long,
    ): LocalSearchDocument? {
        // Without the owning serial the launch cannot be routed back to the
        // correct profile; omit the document instead of risking a personal-profile launch.
        if (userSerial < 0) return null
        val shortLabel = runCatching { info.shortLabel?.toString() }.getOrNull()
        val longLabel = runCatching { info.longLabel?.toString() }.getOrNull()
        val title = shortLabel?.takeIf { it.isNotBlank() }
            ?: longLabel?.takeIf { it.isNotBlank() }
            ?: return null
        val pkg = runCatching { info.`package` }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        val shortcutId = runCatching { info.id }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        return LocalSearchDocument(
            id = "shortcut:$userSerial:$pkg:$shortcutId",
            title = title,
            subtitle = pkg,
            kind = LocalSearchKind.SHORTCUT,
            contentUri = shortcutUri(pkg, shortcutId, userSerial),
        )
    }

    /**
     * Launches the shortcut encoded in [doc]'s `shortcut://pkg/id?u=serial`
     * contentUri via [LauncherApps.startShortcut] under the owning profile's
     * [UserHandle]. Returns false for non-SHORTCUT documents, malformed URIs,
     * an unresolvable profile serial, a missing [LauncherApps] service, or
     * when the platform refuses (e.g. the app is not the default launcher).
     */
    fun launchShortcut(
        context: Context,
        doc: LocalSearchDocument,
    ): Boolean {
        if (doc.kind != LocalSearchKind.SHORTCUT) return false
        val target = decodeShortcutUri(doc.contentUri) ?: return false
        // Legacy serial-less URIs necessarily target the wrong profile for any
        // non-personal shortcut, so they are not launchable fail-closed.
        if (target.userSerial < 0) return false
        val apps = launcherAppsProvider(context) ?: return false
        val handle = resolveHandle(context, target.userSerial) ?: return false
        return runCatching {
            apps.startShortcut(target.packageName, target.shortcutId, null, null, handle)
            true
        }.getOrDefault(false)
    }

    private fun resolveHandle(context: Context, userSerial: Long): UserHandle? {
        if (userSerial < 0) return null
        userHandleForSerialProvider(context, userSerial)?.let { return it }
        // Fallback for providers that cannot map serials directly: match the
        // serial against the visible profile handles.
        return profileHandlesProvider(context).firstOrNull { handle ->
            userSerialProvider(context, handle) == userSerial
        }
    }

    companion object {
        /** URI scheme used to encode shortcut launch data in `contentUri`. */
        const val SHORTCUT_SCHEME = "shortcut"

        /** Query parameter carrying the owning profile's user serial. */
        const val USER_SERIAL_PARAM = "u"

        /** Decoded launch coordinates of a `shortcut://` content URI. */
        data class ShortcutTarget(
            val packageName: String,
            val shortcutId: String,
            val userSerial: Long,
        )

        /** `shortcut://<packageName>/<shortcutId>?u=<userSerial>`; id path-encoded. */
        fun shortcutUri(packageName: String, shortcutId: String, userSerial: Long): String =
            Uri.Builder()
                .scheme(SHORTCUT_SCHEME)
                .authority(packageName)
                .appendPath(shortcutId)
                .apply {
                    // -1 means "current user"; keep the URI clean for legacy callers.
                    if (userSerial >= 0) {
                        appendQueryParameter(USER_SERIAL_PARAM, userSerial.toString())
                    }
                }
                .build()
                .toString()

        /** Legacy two-argument form kept for callers/tests that predate serials. */
        fun shortcutUri(packageName: String, shortcutId: String): String =
            shortcutUri(packageName, shortcutId, -1L)

        /** [ShortcutTarget], or null when [uri] is not `shortcut://pkg/id`. */
        fun decodeShortcutUri(uri: String?): ShortcutTarget? {
            if (uri.isNullOrBlank()) return null
            val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return null
            if (parsed.scheme != SHORTCUT_SCHEME) return null
            val pkg = parsed.host?.takeIf { it.isNotBlank() } ?: return null
            val id = parsed.pathSegments
                ?.singleOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return null
            val serial = parsed.getQueryParameter(USER_SERIAL_PARAM)
                ?.toLongOrNull() ?: -1L
            return ShortcutTarget(pkg, id, serial)
        }
    }
}

/**
 * True when this package currently holds the HOME role — the same check the
 * catalog adapters use. [AppShortcutsSearchSource] consults it before calling
 * [LauncherApps.getShortcuts], which the platform only serves to the default
 * launcher.
 */
internal fun isDefaultHomeLauncher(context: Context): Boolean {
    val roleManager = context.getSystemService(android.app.role.RoleManager::class.java)
    if (roleManager != null && roleManager.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
        if (roleManager.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)) return true
    }
    val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
    return resolved?.activityInfo?.packageName == context.packageName
}

/** Aggregates the local sources that currently have access. */
class LocalSearchAggregator(
    private val sources: List<LocalSearchSource> = listOf(
        ContactsSearchSource(),
        CalendarEventsSearchSource(),
        MediaFilesSearchSource(),
        AppShortcutsSearchSource(),
    ),
) {
    fun accessibleSources(context: Context): List<LocalSearchSource> =
        sources.filter { runCatching { it.hasAccess(context) }.getOrDefault(false) }

    fun query(context: Context, query: String, limitPerSource: Int = 10): List<LocalSearchDocument> =
        accessibleSources(context).flatMap { source ->
            runCatching { source.query(context, query, limitPerSource) }.getOrDefault(emptyList())
        }

    /**
     * Launches a [LocalSearchKind.SHORTCUT] document through the registered
     * [AppShortcutsSearchSource] under the profile encoded in its URI.
     * Returns false when no shortcut source is registered or the launch is
     * refused.
     */
    fun launchShortcut(
        context: Context,
        doc: LocalSearchDocument,
    ): Boolean = sources.filterIsInstance<AppShortcutsSearchSource>()
        .firstOrNull()
        ?.launchShortcut(context, doc)
        ?: false

    /**
     * Shortcuts owned by [packageName] under the given profile handles —
     * the app pop-up sheet's shortcut source. Empty when Mercury is not the
     * default launcher or no shortcut source is registered.
     */
    fun shortcutsForPackage(
        context: Context,
        packageName: String,
        handles: List<UserHandle>? = null,
        limit: Int = 10,
    ): List<LocalSearchDocument> =
        sources.filterIsInstance<AppShortcutsSearchSource>()
            .firstOrNull()
            ?.shortcutsForPackage(context, packageName, handles, limit)
            ?: emptyList()

    /**
     * True when Mercury currently holds the HOME role. Shortcut APIs only
     * answer for the default launcher; UIs use this to explain an empty
     * shortcut area instead of showing nothing.
     */
    fun isDefaultLauncher(context: Context): Boolean = isDefaultHomeLauncher(context)
}
