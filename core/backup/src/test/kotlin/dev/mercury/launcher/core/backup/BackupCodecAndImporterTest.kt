package dev.mercury.launcher.core.backup

import dev.mercury.launcher.domain.model.ContextMode
import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupCodecAndImporterTest {

    private fun widget() = BackupWidgetSlotStructure(
        providerPackageName = "com.weather",
        providerClassName = "WeatherProvider",
        minWidthDp = 240,
        minHeightDp = 120,
        columnSpan = 2,
        rowSpan = 1,
        pageIndex = 1,
        sourceAppWidgetId = 42,
    )

    private fun sampleV2(): MercuryBackupV2 = MercuryBackupV2(
        createdAtEpochMs = 1_760_000_000_000L,
        handedness = Handedness.LEFT,
        activeProfileId = "work",
        activePosture = DisplayPosture.FOLDABLE_INNER,
        favorites = listOf("com.mail/Main#PERSONAL", "com.maps/Main#PERSONAL"),
        folders = listOf(
            BackupFolderV2(
                id = "f1",
                name = "Commute",
                appKeys = listOf("com.maps/Main#PERSONAL"),
                hideMembersFromAllApps = true,
                hostLocalWidgetIds = listOf(7),
            ),
        ),
        hiddenApps = listOf("com.bloat/Main#PERSONAL"),
        renamedApps = mapOf("com.mail/Main#PERSONAL" to "Inbox"),
        widgetSlots = listOf(widget()),
        profiles = listOf(
            BackupProfileV2(
                id = "work",
                name = "Work",
                mode = ContextMode.WORK,
                triggerTag = "tasker:work",
                postureLayouts = listOf(
                    BackupPostureLayoutV2(
                        posture = DisplayPosture.FOLDABLE_COVER,
                        favoriteKeys = listOf("com.mail/Main#PERSONAL"),
                        columnCount = 2,
                        handedness = Handedness.LEFT,
                        widgetSlots = listOf(widget()),
                    ),
                    BackupPostureLayoutV2(
                        posture = DisplayPosture.PHONE_PORTRAIT,
                        favoriteKeys = listOf("com.maps/Main#PERSONAL"),
                        columnCount = 1,
                        handedness = Handedness.RIGHT,
                    ),
                ),
            ),
        ),
        notificationRules = BackupNotificationRules(
            digestIntervalMinutes = 120,
            whitelistMode = true,
            whitelistedPackages = listOf("com.signal"),
            mutedPackages = listOf("com.promo"),
            showMinimalBadgesOnly = true,
        ),
        wellbeingConfig = BackupWellbeingConfig(
            enabled = true,
            gentleNudgeMinutes = 20,
            strictLaunchDelaySeconds = 10,
            strictPackages = listOf("com.social"),
            quietStartHour = 22,
            quietEndHour = 7,
        ),
        searchBangs = listOf(BackupSearchBang("!gh", "GitHub", "https://github.com/search?q={q}")),
        iconPack = BackupIconPackConfig(
            activePackPackage = "com.pack",
            perAppOverrides = mapOf(
                "com.mail/Main#PERSONAL" to BackupIconOverride("com.pack", "ic_mail"),
            ),
            monochromeEnabled = true,
            monochromeOptOutPackages = listOf("com.camera"),
        ),
        privateSpace = BackupPrivateSpaceConfig(
            hasPrivateProfile = true,
            isLocked = true,
            entryPointHiddenWhenLocked = false,
        ),
    )

    private fun sampleV1(): MercuryBackupV1 = MercuryBackupV1(
        createdAtEpochMs = 1_760_000_000_000L,
        handedness = Handedness.LEFT,
        favorites = listOf("com.mail/Main#PERSONAL"),
        folders = listOf(BackupFolder("f1", "Commute", listOf("com.maps/Main#PERSONAL"), true)),
        hiddenApps = listOf("com.bloat/Main#PERSONAL"),
        renamedApps = mapOf("com.mail/Main#PERSONAL" to "Inbox"),
        profiles = listOf(BackupProfile("p1", "Cover", DisplayPosture.FOLDABLE_COVER, listOf("com.mail/Main#PERSONAL"))),
        notificationRules = BackupNotificationRules(120, true, listOf("com.signal"), listOf("com.promo")),
        wellbeingConfig = BackupWellbeingConfig(true, 20, 10, listOf("com.social")),
        searchBangs = listOf(BackupSearchBang("!gh", "GitHub", "https://github.com/search?q={q}")),
    )

    @Test
    fun `v2 JSON and ZIP round-trip every schema field losslessly`() = runTest {
        val sample = sampleV2()
        val encodedJson = MercuryBackupCodec.encodeJson(sample)
        encodedJson shouldContain "\"format\":\"mercury-backup-v2\""
        encodedJson shouldContain "\"schemaVersion\":2"
        encodedJson shouldContain "\"providerPackageName\":\"com.weather\""
        MercuryBackupCodec.decodeJson(encodedJson) shouldBe sample
        MercuryBackupCodec.decodeZip(MercuryBackupCodec.encodeZip(sample)) shouldBe sample

        checkAll(
            iterations = 30,
            Arb.long(0L..9_999_999_999L),
            Arb.enum<Handedness>(),
            Arb.enum<DisplayPosture>(),
            Arb.int(15..1440),
        ) { epoch, hand, posture, interval ->
            val candidate = sample.copy(
                createdAtEpochMs = epoch,
                handedness = hand,
                activePosture = posture,
                notificationRules = sample.notificationRules.copy(digestIntervalMinutes = interval),
            )
            MercuryBackupCodec.decodeZip(MercuryBackupCodec.encodeZip(candidate)) shouldBe candidate
        }
    }

    @Test
    fun `compatibility export from v1 model writes v2 archive`() {
        val legacy = sampleV1()
        val encoded = MercuryBackupCodec.encodeJson(legacy)
        encoded shouldContain "\"format\":\"mercury-backup-v2\""
        val upgraded = MercuryBackupCodec.decodeZip(MercuryBackupCodec.encodeZip(legacy))
            .shouldBeInstanceOf<MercuryBackupV2>()
        upgraded.schemaVersion shouldBe 2
        upgraded.favorites shouldBe legacy.favorites
        upgraded.activeProfileId shouldBe "p1"
        upgraded.activePosture shouldBe DisplayPosture.FOLDABLE_COVER
        upgraded.profiles.single().postureLayouts.single().favoriteKeys shouldBe listOf("com.mail/Main#PERSONAL")
    }

    @Test
    fun `decoder reads v1 with defaults and tolerates missing fields bad enums and unknown keys`() {
        val decoded = MercuryBackupCodec.decodeJson(
            """
            {
              "schemaVersion": 1,
              "createdAtEpochMs": 12,
              "handedness": "NOT_A_HAND",
              "unknownFutureField": {"ignored": true},
              "folders": [
                {"id":"ok","name":"Folder","appKeys":["a/b#PERSONAL"],"hideMembersFromAllApps":true},
                {"name":"missing id"},
                42
              ],
              "profiles": [{"id":"p","name":"P","posture":"BAD","favoriteKeys":[]}],
              "notificationRules": {"digestIntervalMinutes": 99999, "whitelistMode": "bad"},
              "wellbeingConfig": {"gentleNudgeMinutes": -2, "strictLaunchDelaySeconds": 999},
              "searchBangs": [
                {"trigger":"!g","name":"Google","urlTemplate":"https://g?q={q}"},
                {"trigger":"bad","name":"Bad","urlTemplate":"https://g?q={q}"}
              ]
            }
            """.trimIndent(),
        ).shouldBeInstanceOf<MercuryBackupV1>()

        decoded.createdAtEpochMs shouldBe 12L
        decoded.handedness shouldBe Handedness.RIGHT
        decoded.favorites shouldBe emptyList()
        decoded.folders.map { it.id } shouldBe listOf("ok")
        decoded.profiles.single().posture shouldBe DisplayPosture.PHONE_PORTRAIT
        decoded.notificationRules.digestIntervalMinutes shouldBe 360
        decoded.notificationRules.whitelistMode shouldBe false
        decoded.wellbeingConfig.gentleNudgeMinutes shouldBe 15
        decoded.wellbeingConfig.strictLaunchDelaySeconds shouldBe 0
        decoded.searchBangs.single().trigger shouldBe "!g"
    }

    @Test
    fun `v2 decoder tolerates bad field types by defaulting or skipping invalid children`() {
        val decoded = MercuryBackupCodec.decodeJson(
            """
            {
              "format":"mercury-backup-v2",
              "schemaVersion":2,
              "createdAtEpochMs":"bad",
              "handedness":"bad",
              "activeProfileId":" ",
              "activePosture":"bad",
              "favorites":"bad",
              "folders":[{"id":"f","name":"F","sourceHostWidgetIds":[3,-1,"bad"]},{"id":"x"}],
              "hiddenApps":["z","a"],
              "renamedApps":{"a/b#PERSONAL":"A","":"drop"},
              "widgetSlots":[
                {"providerPackageName":"pkg","providerClassName":"Cls","minWidthDp":0,"minHeightDp":0,"columnSpan":0,"rowSpan":0,"pageIndex":-3,"sourceAppWidgetId":9},
                {"providerClassName":"missing package"}
              ],
              "profiles":[
                {"id":"p","name":"P","mode":"BAD","triggerTag":"tag","postureLayouts":[{"posture":"BAD","columnCount":99,"handedness":"BAD"}]},
                {"id":"bad","name":"Bad","postureLayouts":[]}
              ],
              "notificationRules":{"digestIntervalMinutes":1,"whitelistedPackages":["z","a"],"mutedPackages":"bad","showMinimalBadgesOnly":true},
              "wellbeingConfig":{"quietStartHour":99,"quietEndHour":-1},
              "searchBangs":[{"trigger":"!x","name":"X","urlTemplate":"https://x?q={q}"}],
              "iconPack":{"activePackPackage":" ","perAppOverrides":{"a":{"packPackage":"p","drawableName":"d"},"bad":{"packPackage":"p"}},"monochromeOptOutPackages":["z","a"]},
              "privateSpace":{"hasPrivateProfile":true,"isLocked":"bad","entryPointHiddenWhenLocked":false}
            }
            """.trimIndent(),
        ).shouldBeInstanceOf<MercuryBackupV2>()

        decoded.createdAtEpochMs shouldBe 0L
        decoded.handedness shouldBe Handedness.RIGHT
        decoded.activeProfileId shouldBe "default"
        decoded.activePosture shouldBe DisplayPosture.PHONE_PORTRAIT
        decoded.folders.single().hostLocalWidgetIds shouldBe listOf(3)
        decoded.hiddenApps shouldBe listOf("a", "z")
        decoded.renamedApps shouldBe mapOf("a/b#PERSONAL" to "A")
        decoded.widgetSlots.single().minWidthDp shouldBe 1
        decoded.widgetSlots.single().columnSpan shouldBe 1
        decoded.widgetSlots.single().pageIndex shouldBe 0
        decoded.profiles.single().mode shouldBe ContextMode.DEFAULT
        decoded.profiles.single().postureLayouts.single().columnCount shouldBe 4
        decoded.notificationRules.digestIntervalMinutes shouldBe 360
        decoded.notificationRules.whitelistedPackages shouldBe listOf("a", "z")
        decoded.notificationRules.showMinimalBadgesOnly shouldBe true
        decoded.wellbeingConfig.quietStartHour shouldBe 22
        decoded.wellbeingConfig.quietEndHour shouldBe 7
        decoded.iconPack.activePackPackage shouldBe null
        decoded.iconPack.perAppOverrides.keys shouldBe setOf("a")
        decoded.iconPack.monochromeOptOutPackages shouldBe listOf("a", "z")
        decoded.privateSpace.hasPrivateProfile shouldBe true
        decoded.privateSpace.isLocked shouldBe false
        decoded.privateSpace.entryPointHiddenWhenLocked shouldBe false
    }

    @Test
    fun `corrupt unsupported truncated and zip-bomb inputs fail cleanly as null`() {
        MercuryBackupCodec.decodeJson("not json").shouldBeNull()
        MercuryBackupCodec.decodeJson("[]").shouldBeNull()
        MercuryBackupCodec.decodeJson("""{"schemaVersion":99}""").shouldBeNull()
        MercuryBackupCodec.decodeJson("""{"schemaVersion":2,"format":"wrong"}""").shouldBeNull()
        MercuryBackupCodec.decodeZip(byteArrayOf(1, 2, 3)).shouldBeNull()

        val missingEntry = zipBytes("other.txt", "hello".toByteArray())
        MercuryBackupCodec.decodeZip(missingEntry).shouldBeNull()

        val bomb = ByteArrayOutputStream()
        ZipOutputStream(bomb).use { zos ->
            zos.putNextEntry(ZipEntry(MercuryBackupCodec.BACKUP_ENTRY_V2))
            val chunk = ByteArray(1024 * 1024)
            repeat(MercuryBackupCodec.MAX_DECOMPRESSED_BYTES / chunk.size + 1) {
                zos.write(chunk)
            }
            zos.closeEntry()
        }
        bomb.size() shouldBeLessThan 1024 * 1024
        MercuryBackupCodec.decodeZip(bomb.toByteArray()).shouldBeNull()
    }

    @Test
    fun `v2 schema model validates invariants`() {
        val sample = sampleV2()
        shouldThrow<IllegalArgumentException> { sample.copy(format = "bad") }
        shouldThrow<IllegalArgumentException> { sample.copy(schemaVersion = 1) }
        shouldThrow<IllegalArgumentException> { sample.copy(createdAtEpochMs = -1) }
        shouldThrow<IllegalArgumentException> { sample.copy(activeProfileId = " ") }
        shouldThrow<IllegalArgumentException> { sample.copy(notificationRules = sample.notificationRules.copy(digestIntervalMinutes = 5)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(gentleNudgeMinutes = 0)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(strictLaunchDelaySeconds = 121)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(quietStartHour = 24)) }
        shouldThrow<IllegalArgumentException> { widget().copy(providerPackageName = " ") }
        shouldThrow<IllegalArgumentException> { widget().copy(minWidthDp = 0) }
        shouldThrow<IllegalArgumentException> { widget().copy(columnSpan = 0) }
        shouldThrow<IllegalArgumentException> { widget().copy(pageIndex = -1) }
        shouldThrow<IllegalArgumentException> { widget().copy(sourceAppWidgetId = -1) }
        shouldThrow<IllegalArgumentException> { sample.folders.single().copy(id = " ") }
        shouldThrow<IllegalArgumentException> { sample.folders.single().copy(hostLocalWidgetIds = listOf(-1)) }
        shouldThrow<IllegalArgumentException> { sample.profiles.single().postureLayouts.first().copy(columnCount = 5) }
        shouldThrow<IllegalArgumentException> { sample.profiles.single().postureLayouts.first().copy(columnCount = 0) }
        shouldThrow<IllegalArgumentException> { sample.profiles.single().copy(postureLayouts = emptyList()) }
        shouldThrow<IllegalArgumentException> { BackupIconOverride("", "d") }
        shouldThrow<IllegalArgumentException> { BackupIconOverride("p", " ") }
        shouldThrow<IllegalArgumentException> { sampleV1().copy(schemaVersion = 2) }
    }

    @Test
    fun `imports Nova JSON and Niagara nlb formats and appends personal profile when missing`() {
        val nova = """{"dockApps":["com.a/.Main","com.a/Main#WORK"],"folders":[{"title":"Tools","apps":["com.b/.Main"]}]}"""
        val fromNova = LauncherMigrationImporter.importNovaJson(nova, 1000L)
        fromNova.favorites shouldBe listOf("com.a/.Main#PERSONAL", "com.a/Main#WORK")
        fromNova.folders.single().appKeys shouldBe listOf("com.b/.Main#PERSONAL")

        LauncherMigrationImporter.importNovaJson("not json", 1000L).favorites shouldBe emptyList()
        LauncherMigrationImporter.importNovaJson("{}", 1000L).folders shouldBe emptyList()

        val nlb = """
            favorite=com.mail/.Main
            hidden=com.carrier/Main#PERSONAL
            rename=com.mail/.Main->Inbox
            rename=malformed_without_arrow
        """.trimIndent()
        val fromNlb = LauncherMigrationImporter.importNiagaraNlb(nlb, 2000L)
        fromNlb.favorites shouldBe listOf("com.mail/.Main#PERSONAL")
        fromNlb.hiddenApps shouldBe listOf("com.carrier/Main#PERSONAL")
        fromNlb.renamedApps shouldBe mapOf("com.mail/.Main#PERSONAL" to "Inbox")
    }

    @Test
    fun `tolerant decoder exercises malformed and valid branches across the complete v2 tree`() {
        val rich = """
        {
          "schemaVersion":2,
          "createdAtEpochMs":"not-a-number",
          "handedness":"BOGUS",
          "activeProfileId":" ",
          "activePosture":"BOGUS",
          "favorites":["", "com.good/Main#PERSONAL", 3, null],
          "hiddenApps":["", "com.hidden/Main#PERSONAL", false],
          "renamedApps":{"":"blank-key","good":"Name","nullValue":null,"numeric":4},
          "folders":[
            null,
            {},
            {"id":1,"name":2},
            {"id":" ","name":"x"},
            {"id":"missing-name"},
            {"id":"bad-name","name":" "},
            {"id":"wrong-types","name":"Wrong","appKeys":"bad","sourceHostWidgetIds":"bad"},
            {"id":"ok","name":"Okay","appKeys":["", "com.a/Main#PERSONAL", 3, null],"hideMembersFromAllApps":"bad","sourceHostWidgetIds":[-1,0,2,"bad",null]}
          ],
          "widgetSlots":[
            null,
            {},
            {"providerPackageName":1},
            {"providerPackageName":" "},
            {"providerPackageName":"wrong","providerClassName":1,"minWidthDp":"bad","minHeightDp":"bad","columnSpan":"bad","rowSpan":"bad","pageIndex":"bad","sourceAppWidgetId":"bad"},
            {"providerPackageName":"negative-source","providerClassName":"C","sourceAppWidgetId":-2},
            {"providerPackageName":"complete","providerClassName":"C","minWidthDp":2,"minHeightDp":3,"columnSpan":2,"rowSpan":2,"pageIndex":1,"sourceAppWidgetId":9}
          ],
          "profiles":[
            null,
            {},
            {"id":" ","name":"x","postureLayouts":[{}]},
            {"id":"missing-name","postureLayouts":[{}]},
            {"id":"bad-name","name":" ","postureLayouts":[{}]},
            {"id":"empty-layouts","name":"Empty","postureLayouts":[]},
            {"id":"rich","name":"Rich","mode":"BOGUS","triggerTag":" ","postureLayouts":[
              null,
              {},
              {"posture":"BOGUS","favoriteKeys":["", "com.layout/Main#PERSONAL", 2],"columnCount":0,"handedness":"BOGUS","widgetSlots":"bad"},
              {"posture":"PHONE_PORTRAIT","favoriteKeys":"bad","columnCount":5,"handedness":"LEFT","widgetSlots":[{"providerPackageName":"p","providerClassName":"c"}]},
              {"posture":"FOLDABLE_INNER","favoriteKeys":["com.inner/Main#PERSONAL"],"columnCount":2,"handedness":"RIGHT","widgetSlots":[]}
            ]},
            {"id":"valid","name":"Valid","mode":"WORK","triggerTag":"nfc","postureLayouts":[{"posture":"PHONE_PORTRAIT"}]}
          ],
          "notificationRules":{"digestIntervalMinutes":5000,"whitelistMode":"bad","whitelistedPackages":["", "com.white", 2],"mutedPackages":"bad","showMinimalBadgesOnly":"bad"},
          "wellbeingConfig":{"enabled":"bad","gentleNudgeMinutes":0,"strictLaunchDelaySeconds":999,"strictPackages":["", "com.strict", null],"quietStartHour":24,"quietEndHour":-1},
          "searchBangs":[
            null,
            {},
            {"trigger":"x","name":"Name","urlTemplate":"https://x/{q}"},
            {"trigger":"!","name":"Name","urlTemplate":"https://x/{q}"},
            {"trigger":"!x","name":" ","urlTemplate":"https://x/{q}"},
            {"trigger":"!x","name":"Name","urlTemplate":" "},
            {"trigger":"!x","name":"Name","urlTemplate":"https://x/no-placeholder"},
            {"trigger":"!x","name":"Name","urlTemplate":"https://x/{q}"},
            {"trigger":1,"name":2,"urlTemplate":3}
          ],
          "iconPack":{
            "activePackPackage":" ",
            "monochromeEnabled":"bad",
            "monochromeOptOutPackages":["", "com.optout", 4],
            "perAppOverrides":{
              "":{"packPackage":"p","drawableName":"d"},
              "nullEntry":null,
              "badShape":3,
              "missingPack":{"drawableName":"d"},
              "blankPack":{"packPackage":" ","drawableName":"d"},
              "missingDrawable":{"packPackage":"p"},
              "blankDrawable":{"packPackage":"p","drawableName":" "},
              "good":{"packPackage":"pack","drawableName":"drawable"}
            }
          },
          "privateSpace":{"hasPrivateProfile":"bad","isLocked":true,"entryPointHiddenWhenLocked":false}
        }
        """.trimIndent()
        val decodedRich = MercuryBackupCodec.decodeJson(rich).shouldBeInstanceOf<MercuryBackupV2>()
        // Exactly one bang survives the malformed matrix: trigger dedupe keeps the first
        // valid "!x" row, which is the placeholder-free static bookmark. Placeholder-free
        // templates are legitimate bangs; only blank templates are dropped.
        decodedRich.searchBangs.single().urlTemplate shouldBe "https://x/no-placeholder"
        MercuryBackupCodec.decodeJson("""{"schemaVersion":2}""").shouldBeInstanceOf<MercuryBackupV2>()
        MercuryBackupCodec.decodeJson("""{"schemaVersion":2,"format":"mercury-backup-v2"}""").shouldBeInstanceOf<MercuryBackupV2>()
        MercuryBackupCodec.decodeJson("""{"schemaVersion":0,"format":"mercury-backup-v2"}""").shouldBeInstanceOf<MercuryBackupV2>()
        MercuryBackupCodec.decodeJson("""{"schemaVersion":2,"format":3}""").shouldBeInstanceOf<MercuryBackupV2>()
        MercuryBackupCodec.decodeJson("""{"schemaVersion":"bad","format":"mercury-backup-v2"}""").shouldBeInstanceOf<MercuryBackupV2>()

        val wrongTypes = """
        {"schemaVersion":2,"createdAtEpochMs":{},"handedness":3,"activeProfileId":3,"activePosture":false,
         "favorites":{},"folders":{},"hiddenApps":{},"renamedApps":[],"widgetSlots":{},"profiles":{},
         "notificationRules":[],"wellbeingConfig":[],"searchBangs":{},"iconPack":[],"privateSpace":[]}
        """.trimIndent()
        MercuryBackupCodec.decodeJson(wrongTypes).shouldBeInstanceOf<MercuryBackupV2>()

        val v1Entry = zipBytes(MercuryBackupCodec.BACKUP_ENTRY_V1, MercuryBackupCodec.encodeJson(sampleV1()).toByteArray())
        MercuryBackupCodec.decodeZip(v1Entry).shouldBeInstanceOf<MercuryBackupV2>()
        val invalidEntryPayload = zipBytes(MercuryBackupCodec.BACKUP_ENTRY_V2, "not json".toByteArray())
        MercuryBackupCodec.decodeZip(invalidEntryPayload).shouldBeNull()
    }

    @Test
    fun `tolerant decoder exercises malformed and valid branches across the legacy v1 tree`() {
        val richV1 = """
        {
          "schemaVersion":1,
          "createdAtEpochMs":"bad",
          "handedness":"BOGUS",
          "favorites":["", "com.good/Main#PERSONAL", 3, null],
          "folders":[
            null,
            {},
            {"id":1,"name":2},
            {"id":" ","name":"x"},
            {"id":"missing-name"},
            {"id":"bad-name","name":" "},
            {"id":"wrong-types","name":"Wrong","appKeys":"bad"},
            {"id":"ok","name":"Okay","appKeys":["", "com.a/Main#PERSONAL", 3, null],"hideMembersFromAllApps":"bad"}
          ],
          "hiddenApps":["", "com.hidden/Main#PERSONAL", false],
          "renamedApps":{"":"blank-key","good":"Name","nullValue":null,"numeric":4},
          "profiles":[
            null,
            {},
            {"id":" ","name":"x"},
            {"id":"missing-name"},
            {"id":"bad-name","name":" "},
            {"id":"wrong-types","name":"Wrong","posture":3,"favoriteKeys":"bad"},
            {"id":"ok","name":"Okay","posture":"BOGUS","favoriteKeys":["", "com.profile/Main#PERSONAL", 2, null]}
          ],
          "notificationRules":{"digestIntervalMinutes":"bad","whitelistMode":"bad","whitelistedPackages":"bad","mutedPackages":["", "com.muted", 3]},
          "wellbeingConfig":{"enabled":"bad","gentleNudgeMinutes":"bad","strictLaunchDelaySeconds":"bad","strictPackages":"bad"},
          "searchBangs":[
            null,
            {},
            {"trigger":"x","name":"Name","urlTemplate":"https://x/{q}"},
            {"trigger":"!","name":"Name","urlTemplate":"https://x/{q}"},
            {"trigger":"!x","name":" ","urlTemplate":"https://x/{q}"},
            {"trigger":"!x","name":"Name","urlTemplate":"https://x/no-placeholder"},
            {"trigger":"!ok","name":"Okay","urlTemplate":"https://x/{q}"}
          ]
        }
        """.trimIndent()
        val decoded = MercuryBackupCodec.decodeJson(richV1)
        decoded.shouldBeInstanceOf<MercuryBackupV1>()
        decoded.folders.map { it.id } shouldBe listOf("wrong-types", "ok")
        decoded.profiles.map { it.id } shouldBe listOf("wrong-types", "ok")
        // The placeholder-free "!x" static bookmark is legitimate and survives decode
        // alongside the regular "!ok" search bang.
        decoded.searchBangs.map { it.trigger } shouldBe listOf("!x", "!ok")
        decoded.searchBangs.first().urlTemplate shouldBe "https://x/no-placeholder"
        MercuryBackupCodec.decodeJson("""{"schemaVersion":1}""").shouldBeInstanceOf<MercuryBackupV1>()
    }

    @Test
    fun `compatibility export covers empty legacy profiles and absent archival widget ids`() {
        val emptyProfilesV1 = sampleV1().copy(profiles = emptyList())
        val upgraded = MercuryBackupCodec.decodeJson(MercuryBackupCodec.encodeJson(emptyProfilesV1)) as MercuryBackupV2
        upgraded.activeProfileId shouldBe "default"
        upgraded.activePosture shouldBe DisplayPosture.PHONE_PORTRAIT

        val noSourceWidget = sampleV2().copy(widgetSlots = listOf(widget().copy(sourceAppWidgetId = null)))
        val encoded = MercuryBackupCodec.encodeJson(noSourceWidget)
        (MercuryBackupCodec.decodeJson(encoded) as MercuryBackupV2).widgetSlots.single().sourceAppWidgetId shouldBe null

        MercuryBackupCodec.decodeJson("""{"schemaVersion":0}""").shouldBeNull()
        MercuryBackupCodec.decodeJson("""{"schemaVersion":0,"format":"wrong"}""").shouldBeNull()
    }

    @Test
    fun `schema models reject every invariant boundary`() {
        val sample = sampleV2()
        shouldThrow<IllegalArgumentException> { sample.copy(notificationRules = sample.notificationRules.copy(digestIntervalMinutes = 1441)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(gentleNudgeMinutes = 481)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(strictLaunchDelaySeconds = -1)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(quietEndHour = 24)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(quietStartHour = -1)) }
        shouldThrow<IllegalArgumentException> { sample.copy(wellbeingConfig = sample.wellbeingConfig.copy(quietEndHour = -1)) }
        shouldThrow<IllegalArgumentException> { widget().copy(minHeightDp = 0) }
        shouldThrow<IllegalArgumentException> { widget().copy(rowSpan = 0) }
        shouldThrow<IllegalArgumentException> { sample.folders.single().copy(name = " ") }
        shouldThrow<IllegalArgumentException> { sample.profiles.single().copy(id = " ") }
        shouldThrow<IllegalArgumentException> { sample.profiles.single().copy(name = " ") }
        shouldThrow<IllegalArgumentException> { sampleV1().copy(createdAtEpochMs = -1) }
        shouldThrow<IllegalArgumentException> {
            sampleV1().copy(notificationRules = sampleV1().notificationRules.copy(digestIntervalMinutes = 5))
        }
        shouldThrow<IllegalArgumentException> {
            sampleV1().copy(notificationRules = sampleV1().notificationRules.copy(digestIntervalMinutes = 1441))
        }
        shouldThrow<IllegalArgumentException> {
            sampleV1().copy(wellbeingConfig = sampleV1().wellbeingConfig.copy(gentleNudgeMinutes = 0))
        }
        shouldThrow<IllegalArgumentException> {
            sampleV1().copy(wellbeingConfig = sampleV1().wellbeingConfig.copy(gentleNudgeMinutes = 481))
        }
        shouldThrow<IllegalArgumentException> {
            sampleV1().copy(wellbeingConfig = sampleV1().wellbeingConfig.copy(strictLaunchDelaySeconds = -1))
        }
        shouldThrow<IllegalArgumentException> {
            sampleV1().copy(wellbeingConfig = sampleV1().wellbeingConfig.copy(strictLaunchDelaySeconds = 121))
        }
    }

    @Test
    fun `Nova importer tolerates malformed optional sections`() {
        val malformed = """
        {"dockApps":["com.a/.Main",3,null],"folders":[
          null,
          3,
          {},
          {"title":null,"apps":"bad"},
          {"title":"Mixed","apps":["com.b/.Main",3,null]}
        ]}
        """.trimIndent()
        val imported = LauncherMigrationImporter.importNovaJson(malformed, 3L)
        imported.favorites shouldBe listOf("com.a/.Main#PERSONAL")
        imported.folders.map { it.appKeys }.last() shouldBe listOf("com.b/.Main#PERSONAL")

        LauncherMigrationImporter.importNovaJson("""{"dockApps":{},"folders":{}}""", 4L).folders shouldBe emptyList()
        LauncherMigrationImporter.importNovaJson("""{"dockApps":[3],"folders":[{}]}""", 4L).favorites shouldBe emptyList()
        LauncherMigrationImporter.importNovaJson("[]", 4L).favorites shouldBe emptyList()
        LauncherMigrationImporter.importNiagaraNlb("\nunknown=x\nrename=a->\nrename=->b\n", 5L).renamedApps.size shouldBe 1
    }

    private fun zipBytes(name: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry(name))
            zos.write(payload)
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    private infix fun Int.shouldBeLessThan(max: Int) {
        require(this < max) { "Expected $this < $max" }
    }
}
