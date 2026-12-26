package dev.mercury.launcher.platform.android

import android.app.AppOpsManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.domain.model.NotificationPriority
import dev.mercury.launcher.domain.model.ProfileType
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAppOpsManager
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowNotificationListenerService
import org.robolectric.shadows.ShadowUserManager
import org.robolectric.Shadows
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformParityTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    // -- Helpers -----------------------------------------------------------

    private fun fakeUserHandle(userId: Int, appId: Int = 12345): UserHandle =
        UserHandle.getUserHandleForUid(userId * 100_000 + appId)

    /** Builds a real LauncherActivityInfo through the hidden wiring. */
    private fun newLauncherActivityInfo(
        packageName: String,
        activityName: String,
        user: UserHandle,
        label: String = "Test App",
    ): LauncherActivityInfo {
        val appInfo = ApplicationInfo().apply {
            this.packageName = packageName
            this.flags = this.flags or ApplicationInfo.FLAG_SYSTEM
        }
        val activityInfo = ActivityInfo().apply {
            this.packageName = packageName
            this.name = activityName
            this.applicationInfo = appInfo
            this.nonLocalizedLabel = label
        }
        val internalClass = Class.forName("android.content.pm.LauncherActivityInfoInternal")
        val internal = internalClass
            .getDeclaredConstructor(
                ActivityInfo::class.java,
                Class.forName("android.content.pm.IncrementalStatesInfo"),
                UserHandle::class.java,
            )
            .apply { isAccessible = true }
            .newInstance(activityInfo, null, user)
        return LauncherActivityInfo::class.java
            .getDeclaredConstructor(Context::class.java, internalClass)
            .apply { isAccessible = true }
            .newInstance(context, internal)
    }

    private fun newStatusBarNotification(
        packageName: String = "com.chat",
        id: Int = 1,
        title: String = "Alice",
        text: String = "Hi there",
        withReply: Boolean = false,
        priority: Int = Notification.PRIORITY_DEFAULT,
        ongoing: Boolean = false,
        groupSummary: Boolean = false,
    ): StatusBarNotification {
        val builder = Notification.Builder(context, "channel")
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(0)
        if (withReply) {
            val remoteInput = RemoteInput.Builder("key_text_reply").setLabel("Reply").build()
            val pi = PendingIntent.getBroadcast(
                context, id, Intent("dev.mercury.TEST_REPLY"), PendingIntent.FLAG_IMMUTABLE,
            )
            val action = Notification.Action.Builder(0, "Reply", pi)
                .addRemoteInput(remoteInput)
                .build()
            builder.addAction(action)
        }
        val notification = builder.build()
        @Suppress("DEPRECATION")
        notification.priority = priority
        if (ongoing) notification.flags = notification.flags or Notification.FLAG_ONGOING_EVENT
        if (groupSummary) notification.flags = notification.flags or Notification.FLAG_GROUP_SUMMARY
        return StatusBarNotification(
            packageName, packageName, id, null, 1000, 0, 0,
            notification, Process.myUserHandle(), 1_700_000_000_000L,
        )
    }

    // -- Profile scanner ----------------------------------------------------

    @Test
    fun profileScannerReportsSelfAsPersonal() {
        val scanner = ProfileScanner(context)
        val profiles = scanner.profiles()
        profiles.shouldNotBeNull()
        val self = profiles.firstOrNull { it.isSelf }
        self.shouldNotBeNull()
        self.type shouldBe ProfileType.PERSONAL
        scanner.classify(Process.myUserHandle()) shouldBe ProfileType.PERSONAL
    }

    @Test
    fun profileScannerMapsUserTypeStringsAndDefaultsWork() {
        val privateHandle = fakeUserHandle(10)
        val scanner = ProfileScanner(
            context,
            userTypeResolver = { handle ->
                if (handle == privateHandle) ProfileScanner.USER_TYPE_PROFILE_PRIVATE else null
            },
        )
        scanner.classify(privateHandle) shouldBe ProfileType.PRIVATE

        val managedScanner = ProfileScanner(
            context,
            userTypeResolver = { handle ->
                if (handle == privateHandle) ProfileScanner.USER_TYPE_PROFILE_MANAGED else null
            },
        )
        managedScanner.classify(privateHandle) shouldBe ProfileType.WORK

        val cloneScanner = ProfileScanner(
            context,
            userTypeResolver = { handle ->
                if (handle == privateHandle) ProfileScanner.USER_TYPE_PROFILE_CLONE else null
            },
        )
        cloneScanner.classify(privateHandle) shouldBe ProfileType.CLONE

        // Fail-closed: unknown non-self profiles degrade to WORK.
        val deafScanner = ProfileScanner(context, userTypeResolver = { null })
        deafScanner.classify(privateHandle) shouldBe ProfileType.WORK

        // Quiet-mode and running checks never throw for foreign handles.
        deafScanner.isQuietMode(privateHandle) shouldBe false
        deafScanner.requestQuietMode(privateHandle, false) shouldBe false
    }

    // -- LauncherApps catalog ------------------------------------------------

    @Test
    fun launcherAppsCatalogRefreshesAcrossProfilesAndFiltersPrivate() = runTest {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val shadowApps = Shadow.extract<ShadowLauncherApps>(launcherApps)
        val userManager = context.getSystemService(UserManager::class.java)
        val shadowUsers = Shadow.extract<ShadowUserManager>(userManager)

        val privateHandle = fakeUserHandle(10)
        shadowUsers.addUserProfile(privateHandle)

        val personal = newLauncherActivityInfo(
            "com.personal.app", "com.personal.app.Main", Process.myUserHandle(),
        )
        val privateApp = newLauncherActivityInfo(
            "com.private.app", "com.private.app.Main", privateHandle,
        )
        shadowApps.addActivity(Process.myUserHandle(), personal)
        shadowApps.addEnabledPackage(Process.myUserHandle(), "com.personal.app")
        shadowApps.addActivity(privateHandle, privateApp)
        shadowApps.addEnabledPackage(privateHandle, "com.private.app")

        val scanner = ProfileScanner(
            context,
            userTypeResolver = { handle ->
                if (handle == privateHandle) ProfileScanner.USER_TYPE_PROFILE_PRIVATE else null
            },
        )
        val inclusive = LauncherAppsCatalogAdapter(context, scanner = scanner)
        val all = inclusive.refreshCatalog()
        all.map { it.key.packageName }.contains("com.personal.app").shouldBeTrue()
        all.map { it.key.packageName }.contains("com.private.app").shouldBeTrue()
        all.first { it.key.packageName == "com.private.app" }.key.profileType shouldBe ProfileType.PRIVATE
        inclusive.apps.first().shouldHaveSize(all.size)

        val filtered = LauncherAppsCatalogAdapter(
            context,
            includePrivateProfileApps = false,
            scanner = scanner,
        ).refreshCatalog()
        filtered.map { it.key.packageName }.contains("com.personal.app").shouldBeTrue()
        filtered.none { it.key.packageName == "com.private.app" }.shouldBeTrue()

        // LauncherApps.startMainActivity path for the personal profile; on a real
        // device this launches, under Robolectric the call is a guarded no-op.
        // The launchApp pre-check consults isActivityEnabled first: a component
        // the shadow reports as disabled fails fast...
        inclusive.launchApp(
            dev.mercury.launcher.domain.model.AppKey("com.personal.app", "com.personal.app.Main"),
        ).shouldBeFalse()
        // ...while an enabled component proceeds to the launch attempt.
        shadowApps.setActivityEnabled(
            Process.myUserHandle(),
            ComponentName("com.personal.app", "com.personal.app.Main"),
        )
        inclusive.launchApp(
            dev.mercury.launcher.domain.model.AppKey("com.personal.app", "com.personal.app.Main"),
        ).shouldBeTrue()
        inclusive.unregisterCatalogCallback()
    }

    // -- Icons ----------------------------------------------------------------

    @Test
    fun iconLoaderParsesAppFilterAndFallsBackToMonogram() {
        val loader = PlatformIconLoader(context)
        val xml = """
            <resources>
              <item component="ComponentInfo{com.a/com.a.Main}" drawable="ic_a"/>
              <item drawable="ic_b" component="ComponentInfo{com.b/com.b.Main}"/>
              <iconback img2="back_img_alt" img1="back_img"/>
              <iconupon img1="upon_img" img2="upon_img_alt"/>
              <scale factor="0.8"/>
            </resources>
        """.trimIndent()
        val index = loader.parseAppFilter("com.pack", xml)
        index.componentToDrawable["com.a/com.a.Main"] shouldBe "ic_a"
        index.componentToDrawable["com.b/com.b.Main"] shouldBe "ic_b"
        index.iconBackName shouldBe "back_img"
        index.iconUponName shouldBe "upon_img"
        index.iconBackNames shouldBe listOf("back_img", "back_img_alt")
        index.iconUponNames shouldBe listOf("upon_img", "upon_img_alt")
        index.scaleFactor shouldBe 0.8f
        loader.parseAppFilter("com.pack", "<resources><item drawable='x'").componentToDrawable
            .isEmpty().shouldBeTrue()

        loader.loadIconPackIndex("com.nonexistent.pack").shouldBeNull()
        loader.packDrawable(index, "ic_a").shouldBeNull()

        val key = dev.mercury.launcher.domain.model.AppKey("com.a", "com.a.Main")
        val result = loader.resolve(key, "Alpha", defaultDrawable = null)
        result.shouldBeInstanceOf<AppIconResult.Monogram>()
        (result as AppIconResult.Monogram).letter shouldBe 'A'
        loader.monogramFor("   ") shouldBe '#'
        loader.monogramFor("zeta") shouldBe 'Z'

        // Pack mapping is honored even when the drawable itself cannot load.
        val packResult = loader.resolve(key, "Alpha", defaultDrawable = null, activePack = index)
        packResult.shouldBeInstanceOf<AppIconResult.PackIconUnavailable>()
    }

    @Test
    fun iconPackComposerScalesCentersAndCompositesLayers() {
        val composer = IconPackComposer()

        // Scale factor applied: 0.8 of a 100px tile -> centered 80px rect.
        val rect = composer.iconRect(100, 0.8f)
        rect.width() shouldBe 80
        rect.height() shouldBe 80
        rect.left shouldBe 10
        rect.top shouldBe 10
        // Full scale fills the tile; non-positive factors fall back to 1.0.
        composer.iconRect(100, 1.0f) shouldBe Rect(0, 0, 100, 100)
        composer.iconRect(100, 0f) shouldBe Rect(0, 0, 100, 100)
        // Oversized factors clamp so packs cannot overflow the tile.
        composer.iconRect(100, 1.4f) shouldBe Rect(0, 0, 100, 100)

        // Output size follows the largest layer, else the default tile size.
        val back = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        composer.outputSize(back, null, null) shouldBe 96
        composer.outputSize(null, null, null) shouldBe IconPackComposer.DEFAULT_OUTPUT_SIZE

        val app = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val mask = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val upon = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val composed = composer.compose(
            appIcon = app, back = back, mask = mask, upon = upon,
            scaleFactor = 0.8f, outputSize = 96,
        )
        composed.width shouldBe 96
        composed.height shouldBe 96

        // Layers are optional in any combination.
        composer.compose(app, back = null, mask = null, upon = null, outputSize = 96)
            .width shouldBe 96
        composer.compose(app, back = back, mask = null, upon = null, outputSize = 96)
            .width shouldBe 96
    }

    @Test
    fun iconLoaderMasksUnmappedAppsAndDegradesGracefully() {
        // Deliberately mdpi-sized: composition must normalize to the target
        // display density instead of keeping the source layer's 48px tile.
        val layer = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val loader = PlatformIconLoader(context) { _, name ->
            if (name in setOf("back_img", "mask_img", "upon_img")) layer else null
        }
        val index = IconPackIndex(
            packPackage = "com.pack",
            componentToDrawable = emptyMap(),
            iconBackName = "back_img",
            iconMaskName = "mask_img",
            iconUponName = "upon_img",
            scaleFactor = 0.75f,
        )
        index.hasMaskLayers.shouldBeTrue()

        val key = dev.mercury.launcher.domain.model.AppKey("com.unmapped", "com.unmapped.Main")
        val badgedHandles = mutableListOf<UserHandle>()
        loader.badgedIconApplier = { drawable, handle ->
            badgedHandles += handle
            drawable
        }
        val masked = loader.resolve(
            key, "Unmapped",
            defaultDrawable = ColorDrawable(0xFF0000FF.toInt()),
            activePack = index,
            targetDensityDpi = 320,
        )
        masked.shouldBeInstanceOf<AppIconResult.MaskedPackIcon>()
        (masked as AppIconResult.MaskedPackIcon).packPackage shouldBe "com.pack"
        masked.drawable.shouldBeInstanceOf<BitmapDrawable>()
        (masked.drawable as BitmapDrawable).bitmap?.width shouldBe 96
        badgedHandles shouldBe listOf(Process.myUserHandle())

        // Missing pack layer resources degrade to the default icon...
        val resourceless = PlatformIconLoader(context) { _, _ -> null }
        val fallback = resourceless.resolve(
            key, "Unmapped",
            defaultDrawable = ColorDrawable(0xFF00FF00.toInt()),
            activePack = index,
        )
        fallback.shouldBeInstanceOf<AppIconResult.DefaultIcon>()

        // ...or to a monogram when there is no default drawable either.
        val monogram = resourceless.resolve(
            key, "Unmapped", defaultDrawable = null, activePack = index,
        )
        monogram.shouldBeInstanceOf<AppIconResult.Monogram>()
        (monogram as AppIconResult.Monogram).letter shouldBe 'U'

        // A pack without any declared layers never masks.
        val barePack = index.copy(
            iconBackName = null, iconMaskName = null, iconUponName = null,
        )
        barePack.hasMaskLayers.shouldBeFalse()
        loader.resolve(
            key, "Unmapped",
            defaultDrawable = ColorDrawable(0xFF0000FF.toInt()),
            activePack = barePack,
        ).shouldBeInstanceOf<AppIconResult.DefaultIcon>()

        // Badged per-activity overload resolves without throwing.
        val info = newLauncherActivityInfo(
            "com.unmapped", "com.unmapped.Main", Process.myUserHandle(), "Unmapped",
        )
        loader.resolveForActivity(info, key, "Unmapped", activePack = index)
            .shouldNotBeNull()
        loader.resolveForActivity(info, key, "Unmapped", activePack = index)
            .shouldBeInstanceOf<AppIconResult>()
    }

    @Test
    fun iconLoaderCapsRasterizationAndEvictsPackLayers() {
        val loader = PlatformIconLoader(context)
        val rasterize = PlatformIconLoader::class.java
            .getDeclaredMethod("rasterize", android.graphics.drawable.Drawable::class.java, java.lang.Integer::class.java)
            .apply { isAccessible = true }
        val capped = rasterize.invoke(loader, ColorDrawable(0xFF0000FF.toInt()), 1024) as Bitmap
        capped.width shouldBe 512
        capped.height shouldBe 512

        var decodeCount = 0
        val layer = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val cachingLoader = PlatformIconLoader(context) { _, name ->
            if (name in setOf("back_img", "mask_img", "upon_img")) {
                decodeCount++
                layer
            } else {
                null
            }
        }
        val index = IconPackIndex(
            packPackage = "com.pack",
            componentToDrawable = emptyMap(),
            iconBackName = "back_img",
            iconMaskName = "mask_img",
            iconUponName = "upon_img",
        )
        val key = dev.mercury.launcher.domain.model.AppKey("com.unmapped", "com.unmapped.Main")
        repeat(2) {
            cachingLoader.resolve(
                key,
                "Unmapped",
                defaultDrawable = ColorDrawable(0xFF0000FF.toInt()),
                activePack = index,
                targetDensityDpi = 320,
            ).shouldBeInstanceOf<AppIconResult.MaskedPackIcon>()
        }
        decodeCount shouldBe 3
        cachingLoader.evictPackage("com.pack")
        cachingLoader.resolve(
            key,
            "Unmapped",
            defaultDrawable = ColorDrawable(0xFF0000FF.toInt()),
            activePack = index,
            targetDensityDpi = 320,
        ).shouldBeInstanceOf<AppIconResult.MaskedPackIcon>()
        decodeCount shouldBe 6

        // Throwing layer decoders are contained and degrade to the default icon.
        val throwingLoader = PlatformIconLoader(context) { _, _ ->
            throw RuntimeException("hostile pack decode")
        }
        throwingLoader.resolve(
            key,
            "Unmapped",
            defaultDrawable = ColorDrawable(0xFF0000FF.toInt()),
            activePack = index,
            targetDensityDpi = 320,
        ).shouldBeInstanceOf<AppIconResult.DefaultIcon>()
    }

    @Test
    fun themedIconResultHonestlyReportsNonAdaptiveBitmap() {
        val adaptive = AdaptiveIconDrawable(
            ColorDrawable(0xFF202020.toInt()),
            ColorDrawable(0xFF808080.toInt()),
            ColorDrawable(0xFFFFFFFF.toInt()),
        )
        val result = PlatformIconLoader(context).resolve(
            dev.mercury.launcher.domain.model.AppKey("com.a", "com.a.Main"),
            "Alpha",
            defaultDrawable = adaptive,
            preferMonochrome = true,
        )
        result.shouldBeInstanceOf<AppIconResult.DefaultIcon>()
        (result as AppIconResult.DefaultIcon).isAdaptive.shouldBeFalse()
    }

    // -- Notification bridge --------------------------------------------------

    @Test
    fun statusBarNotificationMapperCoversFieldsPriorityAndReply() {
        val plain = newStatusBarNotification(
            title = "Bob", text = "Ping", priority = Notification.PRIORITY_HIGH,
        )
        val item = StatusBarNotificationMapper.toItem(plain)
        item.shouldNotBeNull()
        item.packageName shouldBe "com.chat"
        item.title shouldBe "Bob"
        item.text shouldBe "Ping"
        item.priority shouldBe NotificationPriority.HIGH
        item.hasReplyAction.shouldBeFalse()

        val withReply = newStatusBarNotification(withReply = true)
        StatusBarNotificationMapper.toItem(withReply).shouldNotBeNull()
            .hasReplyAction.shouldBeTrue()

        val ongoing = newStatusBarNotification(ongoing = true)
        StatusBarNotificationMapper.toItem(ongoing).shouldNotBeNull()
            .isOngoing.shouldBeTrue()

        // Group summaries aggregate their children; surfacing them would show
        // a blank preview and inflate badge counts.
        val summary = newStatusBarNotification(groupSummary = true)
        StatusBarNotificationMapper.toItem(summary).shouldBeNull()
    }

    @Test
    fun notificationBridgeMaintainsFlowDismissReplyAndPurge() = runTest {
        ShadowNotificationListenerService.reset()
        val service = Robolectric.buildService(
            TestNotificationListenerService::class.java,
        ).create().get()
        val component = ComponentName(context, TestNotificationListenerService::class.java.name)
        val bridge = NotificationBridge(context, listenerComponent = component)
        NotificationBridgeRegistry.attachBridge(bridge)
        try {
            val sbn = newStatusBarNotification(id = 7, withReply = true)
            Shadow.extract<ShadowNotificationListenerService>(service).addActiveNotification(sbn)

            // Mirror what a bound listener does on connect: park itself in the
            // registry and push its active set into the bridge.
            NotificationBridgeRegistry.registerListener(service)
            bridge.replaceAll(service.activeNotifications?.toList().orEmpty())

            val items = bridge.notifications.first()
            items.shouldHaveSize(1)
            items[0].title shouldBe "Alice"

            // RemoteInput reply dispatch through the action's PendingIntent.
            bridge.sendReply(items[0].id, "On my way").shouldBeTrue()
            bridge.sendReply(items[0].id, "   ").shouldBeFalse()
            bridge.sendReply("missing", "hi").shouldBeFalse()

            // Dismiss removes locally and calls the listener.
            bridge.dismiss(items[0].id)
            bridge.notifications.first().shouldBeEmpty()

            // Lockdown purge clears memory.
            bridge.onNotificationPosted(sbn)
            bridge.notifications.first().shouldHaveSize(1)
            bridge.onLockdownPurge()
            bridge.notifications.first().shouldBeEmpty()

            // Rebind request hits the system API (recorded by the shadow).
            bridge.requestRebind()
            ShadowNotificationListenerService.getRebindRequestCount() shouldBe 1

            // Listener disconnect clears the registry slot.
            NotificationBridgeRegistry.unregisterListener(service)
            NotificationBridgeRegistry.activeListener.shouldBeNull()
        } finally {
            NotificationBridgeRegistry.detachBridge(bridge)
        }
    }

    @Test
    fun remoteInputReplyMarksFreeFormResultsSource() {
        val received = AtomicReference<Intent?>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                received.set(intent)
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter("dev.mercury.TEST_REPLY_SOURCE"),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        try {
            val replyPi = PendingIntent.getBroadcast(
                context,
                41,
                Intent("dev.mercury.TEST_REPLY_SOURCE"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            val remoteInput = RemoteInput.Builder("key_text_reply").setLabel("Reply").build()
            val action = Notification.Action.Builder(0, "Reply", replyPi)
                .addRemoteInput(remoteInput)
                .build()
            val notification = Notification.Builder(context, "channel")
                .setContentTitle("Alice")
                .setContentText("Hi")
                .setSmallIcon(0)
                .addAction(action)
                .build()
            val sbn = StatusBarNotification(
                "com.chat", "com.chat", 41, null, 1000, 0, 0,
                notification, Process.myUserHandle(), 1_700_000_000_000L,
            )

            RemoteInputDispatcher.reply(context, sbn, "On my way").shouldBeTrue()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            received.get().shouldNotBeNull()
            RemoteInput.getResultsSource(received.get()!!) shouldBe RemoteInput.SOURCE_FREE_FORM_INPUT
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    // -- Usage access + settings intents ---------------------------------------

    @Test
    fun usageAccessInspectorTracksAppOpsModeAndIntentsResolve() {
        val inspector = UsageAccessInspector(context)
        val appOps = Shadow.extract<ShadowAppOpsManager>(
            context.getSystemService(AppOpsManager::class.java),
        )
        appOps.setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
            AppOpsManager.MODE_ALLOWED,
        )
        inspector.hasUsageAccess().shouldBeTrue()
        appOps.setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
            AppOpsManager.MODE_IGNORED,
        )
        inspector.hasUsageAccess().shouldBeFalse()

        SystemSettingsIntents.usageAccessSettings().action shouldBe
            android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS
        SystemSettingsIntents.notificationListenerSettings().action shouldBe
            android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
        SystemSettingsIntents.homeSettings().action shouldBe
            android.provider.Settings.ACTION_HOME_SETTINGS
        SystemSettingsIntents.privateSpaceSettings().action shouldBe
            SystemSettingsIntents.ACTION_PRIVATE_SPACE_SETTINGS

        val usage = AndroidUsageStatsAdapter(context)
        usage.usageAccessSettingsIntent().action shouldBe
            android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS
    }

    // -- Wallpaper --------------------------------------------------------------

    @Test
    fun wallpaperAdapterRefreshesSafelyAndDefaults() = runTest {
        val adapter = AndroidWallpaperManagerAdapter(context)
        // No wallpaper service backing -> default palette, no crash.
        adapter.refresh()
        adapter.palette.first().shouldNotBeNull()
        adapter.wallpaperDrawable() // may be null; must not throw
        adapter.stopColorSync()
    }

    // -- Local search ------------------------------------------------------------

    @Test
    fun localSearchSourcesFailClosedWithoutPermissions() {
        val aggregator = LocalSearchAggregator()
        // No permissions granted -> nothing leaks out of fail-closed sources.
        val contacts = ContactsSearchSource()
        contacts.hasAccess(context).shouldBeFalse()
        contacts.query(context, "ali").shouldBeEmpty()

        val events = CalendarEventsSearchSource()
        events.hasAccess(context).shouldBeFalse()
        events.query(context, "standup").shouldBeEmpty()

        val files = MediaFilesSearchSource()
        files.query(context, "report").shouldBeEmpty()

        aggregator.query(context, "anything").shouldBeEmpty()
    }

    @Test
    fun appShortcutsSourceFailsClosedWithoutLauncherApps() {
        // Injected null provider simulates a missing LauncherApps service.
        val missing = AppShortcutsSearchSource(launcherAppsProvider = { null })
        missing.requiredPermissions.shouldBeEmpty()
        missing.hasAccess(context).shouldBeFalse()
        missing.query(context, "navigate").shouldBeEmpty()

        val doc = LocalSearchDocument(
            id = "shortcut:com.maps:id_home",
            title = "Home",
            subtitle = "com.maps",
            kind = LocalSearchKind.SHORTCUT,
            contentUri = AppShortcutsSearchSource.shortcutUri("com.maps", "id_home"),
        )
        doc.contentUri shouldBe "shortcut://com.maps/id_home"
        AppShortcutsSearchSource.decodeShortcutUri(doc.contentUri)!!.let { target ->
            target.packageName shouldBe "com.maps"
            target.shortcutId shouldBe "id_home"
            target.userSerial shouldBe -1L
        }
        missing.launchShortcut(context, doc).shouldBeFalse()

        // launchShortcut guards: wrong kind, missing/foreign-scheme URIs.
        val real = AppShortcutsSearchSource()
        real.hasAccess(context) // env-dependent; must not throw
        real.query(context, "navigate").shouldBeEmpty()
        real.launchShortcut(context, doc) // must not throw
        real.launchShortcut(
            context,
            LocalSearchDocument(id = "file:1", title = "f", kind = LocalSearchKind.FILE),
        ).shouldBeFalse()
        real.launchShortcut(context, doc.copy(contentUri = null)).shouldBeFalse()
        real.launchShortcut(
            context, doc.copy(contentUri = "content://x/y"),
        ).shouldBeFalse()
        real.launchShortcut(context, doc.copy(contentUri = "shortcut://")).shouldBeFalse()

        // Aggregator registers the source and delegates launch through it.
        val aggregator = LocalSearchAggregator()
        aggregator.launchShortcut(context, doc) // must not throw
        aggregator.launchShortcut(
            context,
            LocalSearchDocument(id = "x", title = "t", kind = LocalSearchKind.CONTACT),
        ).shouldBeFalse()
        LocalSearchAggregator(sources = emptyList())
            .launchShortcut(context, doc).shouldBeFalse()
    }

    @Test
    fun iconLoaderEnumeratesPackDrawableNamesWithAppFilterFallback() {
        val appFilter = """
            <resources>
              <item component="ComponentInfo{com.a/com.a.Main}" drawable="ic_a"/>
              <item component="ComponentInfo{com.b/com.b.Main}" drawable="ic_b"/>
              <iconback img1="back_img"/>
            </resources>
        """.trimIndent()

        // Fallback path: no drawable-list document -> appfilter values.
        val fallback = PlatformIconLoader(
            context,
            drawableListXmlProvider = { emptyList() },
            appFilterXmlProvider = { pkg -> if (pkg == "com.pack") appFilter else null },
        )
        fallback.listPackDrawableNames("com.pack") shouldBe
            listOf("back_img", "ic_a", "ic_b")

        // Primary path: drawable-list XML wins (text + attribute forms).
        val listed = PlatformIconLoader(
            context,
            drawableListXmlProvider = {
                listOf(
                    """<resources><item>icon_two</item><item>icon_one</item></resources>""",
                    """<resources><drawable name="icon_three"/><item>icon_one</item></resources>""",
                )
            },
        )
        listed.listPackDrawableNames("com.pack") shouldBe
            listOf("icon_one", "icon_three", "icon_two")
        listed.listPackDrawableNames("com.pack", limit = 2) shouldBe
            listOf("icon_one", "icon_three")

        // Pure parser handles both forms directly.
        PlatformIconLoader(context).parseDrawableNamesXml(
            """<resources><item>x</item><item drawable="y"/></resources>""",
        ) shouldBe listOf("x", "y")

        // Missing pack and unresolvable drawables fail closed.
        val real = PlatformIconLoader(context)
        real.listPackDrawableNames("com.nonexistent.pack").shouldBeEmpty()
        real.listPackDrawableNames("").shouldBeEmpty()
        real.listPackDrawables("com.nonexistent.pack").shouldBeEmpty()
        listed.listPackDrawables("com.pack").shouldBeEmpty() // names resolve, drawables don't
    }

    @Test
    fun quietModeToggleAndUnarchiveFailClosedGracefully() = runTest {
        val adapter = LauncherAppsCatalogAdapter(context)

        // No secondary profiles -> non-personal types cannot resolve a handle.
        adapter.setQuietMode(ProfileType.WORK, true).shouldBeFalse()
        adapter.setQuietMode(ProfileType.PRIVATE, true).shouldBeFalse()
        adapter.setQuietMode(ProfileType.CLONE, true).shouldBeFalse()
        // PERSONAL resolves to self; platform/shadow verdict is env-dependent.
        adapter.setQuietMode(ProfileType.PERSONAL, true)

        // requestUnarchive is API 35+; under the sdk=34 test matrix it is a
        // graceful false.
        adapter.requestUnarchive(
            dev.mercury.launcher.domain.model.AppKey("com.a", "com.a.Main"),
        ).shouldBeFalse()
    }

    // -- Quiet-profile catalog filtering (@MER-PROF quiet handling) --------------

    @Test
    fun quietProfilesHidePrivateAndUnknownButKeepPausedWork() = runTest {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val shadowApps = Shadow.extract<ShadowLauncherApps>(launcherApps)
        val userManager = context.getSystemService(UserManager::class.java)
        val shadowUsers = Shadow.extract<ShadowUserManager>(userManager)

        val self = Process.myUserHandle()
        val workHandle = fakeUserHandle(11)
        val privateHandle = fakeUserHandle(12)
        val unknownHandle = fakeUserHandle(13)
        listOf(workHandle, privateHandle, unknownHandle).forEach(shadowUsers::addUserProfile)

        // userTypeResolver leaves unknownHandle unresolved -> typeKnown=false.
        val scanner = ProfileScanner(
            context,
            userTypeResolver = { handle ->
                when (handle) {
                    workHandle -> ProfileScanner.USER_TYPE_PROFILE_MANAGED
                    privateHandle -> ProfileScanner.USER_TYPE_PROFILE_PRIVATE
                    else -> null
                }
            },
            quietModeProbe = { handle ->
                handle == workHandle || handle == privateHandle || handle == unknownHandle
            },
        )

        fun addApp(handle: UserHandle, pkg: String) {
            shadowApps.addActivity(handle, newLauncherActivityInfo(pkg, "$pkg.Main", handle))
            shadowApps.addEnabledPackage(handle, pkg)
        }
        addApp(self, "com.self.app")
        addApp(workHandle, "com.work.app")
        addApp(privateHandle, "com.private.app")
        addApp(unknownHandle, "com.unknown.app")

        val adapter = LauncherAppsCatalogAdapter(context, scanner = scanner)
        val packages = adapter.refreshCatalog().map { it.key.packageName }.toSet()

        packages shouldContain "com.self.app"
        // Paused WORK profiles stay visible while quiet.
        packages shouldContain "com.work.app"
        // Quiet PRIVATE is always hidden, and a quiet non-self profile whose
        // type cannot be resolved is hidden too (it might be private).
        packages.contains("com.private.app").shouldBeFalse()
        packages.contains("com.unknown.app").shouldBeFalse()

        val descriptors = adapter.profileDescriptors().associateBy { it.handle }
        descriptors.getValue(privateHandle).type shouldBe ProfileType.PRIVATE
        descriptors.getValue(privateHandle).isQuietMode.shouldBeTrue()
        descriptors.getValue(privateHandle).typeKnown.shouldBeTrue()
        descriptors.getValue(unknownHandle).typeKnown.shouldBeFalse()
        // classify() keeps the WORK fallback label; typeKnown is the fail-closed flag.
        descriptors.getValue(unknownHandle).type shouldBe ProfileType.WORK
    }

    @Test
    fun unknownTypeProfilesAreExcludedAndNeverResolvedAsWork() {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val shadowApps = Shadow.extract<ShadowLauncherApps>(launcherApps)
        val shadowUsers = Shadow.extract<ShadowUserManager>(
            context.getSystemService(UserManager::class.java),
        )
        val unknownA = fakeUserHandle(31)
        val unknownB = fakeUserHandle(32)
        shadowUsers.addUserProfile(unknownA)
        shadowUsers.addUserProfile(unknownB)
        shadowApps.addActivity(unknownA, newLauncherActivityInfo("com.a", "com.a.Main", unknownA))
        shadowApps.addActivity(unknownB, newLauncherActivityInfo("com.b", "com.b.Main", unknownB))

        val scanner = ProfileScanner(context, userTypeResolver = { null })
        val adapter = LauncherAppsCatalogAdapter(context, scanner = scanner)
        val entries = adapter.refreshCatalog()
        entries.none { it.key.packageName in setOf("com.a", "com.b") }.shouldBeTrue()
        // With no type-known managed profile, WORK must not resolve to either unknown user.
        adapter.userHandleForProfileType(ProfileType.WORK).shouldBeNull()
        // Unlock probes that cannot be answered fail closed rather than open.
        scanner.isUnlocked(unknownA).shouldBeFalse()
        ProfileScanner(
            context,
            unlockedProbe = { throw SecurityException("unlock state unavailable") },
        ).isUnlocked(unknownA).shouldBeFalse()
    }

    @Test
    fun personalLaunchFallbackUsesExplicitActivityComponent() = runTest {
        val started = AtomicReference<Intent?>()
        val noLauncherAppsContext = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.LAUNCHER_APPS_SERVICE) {
                    null
                } else {
                    super.getSystemService(name)
                }

            override fun startActivity(intent: Intent) {
                started.set(intent)
            }
        }
        val adapter = LauncherAppsCatalogAdapter(noLauncherAppsContext)
        adapter.launchApp(
            dev.mercury.launcher.domain.model.AppKey(
                "com.multi",
                "com.multi.SecondaryActivity",
                ProfileType.PERSONAL,
            ),
        ).shouldBeTrue()
        started.get().shouldNotBeNull()
        started.get()!!.component shouldBe ComponentName("com.multi", "com.multi.SecondaryActivity")
        started.get()!!.action shouldBe Intent.ACTION_MAIN
        started.get()!!.categories.contains(Intent.CATEGORY_LAUNCHER).shouldBeTrue()
    }

    @Test
    fun nonPersonalLaunchNeverFallsBackToPersonalStartActivity() = runTest {
        val workHandle = fakeUserHandle(33)
        Shadow.extract<ShadowUserManager>(context.getSystemService(UserManager::class.java))
            .addUserProfile(workHandle)
        val started = AtomicReference<Intent?>()
        val noLauncherAppsContext = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.LAUNCHER_APPS_SERVICE) null else super.getSystemService(name)

            override fun startActivity(intent: Intent) {
                started.set(intent)
            }
        }
        val scanner = ProfileScanner(
            noLauncherAppsContext,
            userTypeResolver = { handle ->
                if (handle == workHandle) ProfileScanner.USER_TYPE_PROFILE_MANAGED else null
            },
        )
        val adapter = LauncherAppsCatalogAdapter(noLauncherAppsContext, scanner = scanner)
        adapter.launchApp(
            dev.mercury.launcher.domain.model.AppKey(
                "com.work",
                "com.work.Main",
                ProfileType.WORK,
            ),
        ).shouldBeFalse()
        started.get().shouldBeNull()
    }

    @Test
    fun launcherAppsCallbacksCoalesceRefreshBursts() = runTest {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val shadowApps = Shadow.extract<ShadowLauncherApps>(launcherApps)
        val self = Process.myUserHandle()
        shadowApps.addActivity(
            self,
            newLauncherActivityInfo("com.batch", "com.batch.Main", self),
        )
        val scheduled = mutableListOf<() -> Unit>()
        val adapter = LauncherAppsCatalogAdapter(
            context,
            refreshScheduler = { action -> scheduled += action },
        )
        adapter.registerCatalogCallback().shouldBeTrue()

        shadowApps.notifyPackageAdded("com.batch")
        shadowApps.notifyPackageAdded("com.batch")
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        scheduled.shouldHaveSize(1)
        adapter.apps.first().shouldBeEmpty()

        scheduled.single().invoke()
        adapter.apps.first().map { it.key.packageName } shouldContain "com.batch"
        adapter.unregisterCatalogCallback()
    }

    // -- App shortcuts: profile-serial encoding + default-launcher guard ---------

    @Test
    fun appShortcutsEncodeOwningProfileSerialAndFailClosed() = runTest {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val shadowApps = Shadow.extract<ShadowLauncherApps>(launcherApps)

        val self = Process.myUserHandle()
        val workHandle = fakeUserHandle(21)
        val serials = mapOf(self to 10L, workHandle to 20L)
        // ShortcutInfo.Builder stamps the owning package from the Context.
        val gameContext = object : ContextWrapper(context) {
            override fun getPackageName(): String = "com.game"
        }
        shadowApps.addDynamicShortcut(
            ShortcutInfo.Builder(gameContext, "sc1")
                .setShortLabel("Play")
                .setActivity(ComponentName("com.game", "com.game.Main"))
                .build(),
        )

        val source = AppShortcutsSearchSource(
            profileHandlesProvider = { listOf(self, workHandle) },
            userSerialProvider = { _, handle -> serials.getValue(handle) },
            userHandleForSerialProvider = { _, serial ->
                serials.entries.firstOrNull { it.value == serial }?.key
            },
            isDefaultLauncherProvider = { true },
        )
        val docs = source.query(context, "play", limit = 10)
        // The shadow returns the same shortcut list per profile handle, so the
        // same shortcut surfaces once per profile with a serial-qualified id/URI.
        docs shouldHaveSize 2
        docs.map { it.id }.toSet() shouldBe
            setOf("shortcut:10:com.game:sc1", "shortcut:20:com.game:sc1")
        docs.map { it.kind }.toSet() shouldBe setOf(LocalSearchKind.SHORTCUT)
        val uris = docs.map { it.contentUri }.toSet()
        uris shouldBe setOf(
            "shortcut://com.game/sc1?u=10",
            "shortcut://com.game/sc1?u=20",
        )
        AppShortcutsSearchSource.decodeShortcutUri(
            uris.first { it?.endsWith("u=10") == true },
        )!!.let { target ->
            target.packageName shouldBe "com.game"
            target.shortcutId shouldBe "sc1"
            target.userSerial shouldBe 10L
        }

        // Not the default launcher -> empty result instead of SecurityException.
        AppShortcutsSearchSource(isDefaultLauncherProvider = { false })
            .query(context, "play", limit = 10).shouldBeEmpty()

        // Unknown owning serials are omitted rather than encoded as personal-profile launches.
        AppShortcutsSearchSource(
            profileHandlesProvider = { listOf(self) },
            userSerialProvider = { _, _ -> -1L },
            isDefaultLauncherProvider = { true },
        ).query(context, "play", limit = 10).shouldBeEmpty()

        // Legacy serial-less URIs refuse to launch even when LauncherApps and a
        // personal handle are available; the original owning profile is unknowable.
        val legacyDoc = LocalSearchDocument(
            id = "shortcut:legacy:com.game:sc1", title = "Play", subtitle = "com.game",
            kind = LocalSearchKind.SHORTCUT,
            contentUri = AppShortcutsSearchSource.shortcutUri("com.game", "sc1"),
        )
        AppShortcutsSearchSource(
            launcherAppsProvider = { launcherApps },
            userHandleForSerialProvider = { _, _ -> self },
            isDefaultLauncherProvider = { true },
        ).launchShortcut(context, legacyDoc).shouldBeFalse()

        // launchShortcut: wrong kind and unresolvable serials fail closed.
        source.launchShortcut(
            context,
            LocalSearchDocument(
                id = "c1", title = "t", subtitle = "s",
                kind = LocalSearchKind.CONTACT, contentUri = "content://x/y",
            ),
        ).shouldBeFalse()
        val unknownSerialDoc = LocalSearchDocument(
            id = "shortcut:99:com.game:sc1", title = "t", subtitle = "s",
            kind = LocalSearchKind.SHORTCUT,
            contentUri = "shortcut://com.game/sc1?u=99",
        )
        AppShortcutsSearchSource(
            launcherAppsProvider = { launcherApps },
            profileHandlesProvider = { emptyList() },
            userHandleForSerialProvider = { _, _ -> null },
            isDefaultLauncherProvider = { true },
        ).launchShortcut(context, unknownSerialDoc).shouldBeFalse()

        // Resolvable serial reaches LauncherApps.startShortcut; under
        // Robolectric the shadow throws UnsupportedOperationException, which
        // the source must swallow into a false result.
        source.launchShortcut(
            context,
            docs.first { it.id == "shortcut:10:com.game:sc1" },
        ).shouldBeFalse()
    }

    // -- Notification open (@MER-NOTIF inline previews) ---------------------------

    @Test
    fun notificationBridgeOpenNotificationFiresContentIntent() {
        val received = AtomicReference<Intent?>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                received.set(intent)
            }
        }
        val filter = IntentFilter("dev.mercury.TEST_OPEN_NOTIF")
        ContextCompat.registerReceiver(
            context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        try {
            val contentPi = PendingIntent.getBroadcast(
                context, 0,
                Intent("dev.mercury.TEST_OPEN_NOTIF"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = Notification.Builder(context, "channel")
                .setContentTitle("Alice")
                .setContentText("Hi there")
                .setSmallIcon(0)
                .setContentIntent(contentPi)
                .build()
            val sbn = StatusBarNotification(
                "com.chat", "com.chat", 9, null, 1000, 0, 0,
                notification, Process.myUserHandle(), 1_700_000_000_000L,
            )
            val bridge = NotificationBridge(context)
            bridge.onNotificationPosted(sbn)

            val id = StatusBarNotificationMapper.keyFor(sbn)
            bridge.openNotification(id).shouldBeTrue()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            received.get().shouldNotBeNull()
            received.get()!!.action shouldBe "dev.mercury.TEST_OPEN_NOTIF"

            // Unknown id and content-intent-less notifications fail closed.
            bridge.openNotification("missing").shouldBeFalse()
            val noIntentSbn = newStatusBarNotification(id = 10)
            bridge.onNotificationPosted(noIntentSbn)
            bridge.openNotification(
                StatusBarNotificationMapper.keyFor(noIntentSbn),
            ).shouldBeFalse()
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

}

/** Minimal listener for bridge tests; the stock bridged service was removed as dead code. */
internal class TestNotificationListenerService : NotificationListenerService()
