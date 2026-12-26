package dev.mercury.launcher.platform.android.font

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FontManagerTest {

    private lateinit var context: Context
    private lateinit var root: File

    /** Minimal bytes that pass the sfnt magic check: 0x00010000 header + padding. */
    private fun fakeTtfBytes(totalSize: Int = 4096): ByteArray =
        ByteArray(totalSize).also { bytes ->
            bytes[0] = 0x00; bytes[1] = 0x01; bytes[2] = 0x00; bytes[3] = 0x00
        }

    private fun manager(
        assetBytes: Map<String, ByteArray> = emptyMap(),
        connectionFactory: (String) -> HttpURLConnection = { url ->
            java.net.URL(url).openConnection() as HttpURLConnection
        },
    ): FontManager {
        val opener: (Context, String) -> InputStream? = { _, path ->
            assetBytes[path]?.inputStream()
        }
        return FontManager(
            ioDispatcher = Dispatchers.IO,
            filesRootOverride = root,
            assetOpener = opener,
            connectionFactory = connectionFactory,
        )
    }


    /** Minimal loopback HTTP responder built on java.base only. */
    private class TinyHttpServer(private val payload: ByteArray?) {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val url: String = "http://127.0.0.1:${socket.localPort}/font.ttf"
        @Volatile private var running = true

        private val thread = Thread {
            while (running) {
                try {
                    val client = socket.accept()
                    Thread {
                        client.use { c ->
                            runCatching {
                                c.getInputStream().read(ByteArray(4096))
                                val out = c.getOutputStream()
                                if (payload != null) {
                                    out.write(
                                        ("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\n" +
                                            "Connection: close\r\n\r\n").toByteArray(),
                                    )
                                    out.write(payload)
                                } else {
                                    out.write(
                                        ("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n" +
                                            "Connection: close\r\n\r\n").toByteArray(),
                                    )
                                }
                                out.flush()
                            }
                        }
                    }.apply { isDaemon = true }.start()
                } catch (closed: SocketException) {
                    break
                }
            }
        }.apply { isDaemon = true; start() }

        fun stop() {
            running = false
            socket.close()
        }
    }

    private fun bundledAssetMap(): Map<String, ByteArray> =
        FontCatalog.bundledFonts.associate { it.assetPath to fakeTtfBytes() }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        root = createTempDir("fontmanager-test")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun systemAndUnknownIdsResolveToNullWithoutTouchingDisk() = runTest {
        val fm = manager(assetBytes = bundledAssetMap())
        fm.resolve(context, "system").shouldBeNull()
        fm.resolve(context, "bundled:does-not-exist").shouldBeNull()
        fm.resolve(context, "").shouldBeNull()
        File(root, "fonts").exists().shouldBeFalse()
    }

    @Test
    fun bundledFontIsCopiedOnceAndCached() = runTest {
        var openCount = 0
        val bytes = fakeTtfBytes()
        val opener: (Context, String) -> InputStream? = { _, path ->
            if (path == "fonts/bundled/manrope.ttf") {
                openCount++
                bytes.inputStream()
            } else {
                null
            }
        }
        val fm = FontManager(Dispatchers.IO, root, opener)
        val first = fm.resolve(context, "bundled:manrope")
        first.shouldNotBeNull()
        val copied = File(root, "fonts/bundled/manrope.v${FontManager.SCHEMA_VERSION}.ttf")
        copied.isFile.shouldBeTrue()
        copied.length() shouldBe bytes.size.toLong()

        val second = fm.resolve(context, "bundled:manrope")
        second.shouldNotBeNull()
        openCount shouldBe 1
    }

    @Test
    fun corruptBundledCopyIsDeletedAndRecopiedOnNextResolve() = runTest {
        val fm = manager(assetBytes = bundledAssetMap())
        fm.clearMemoryCache()
        val target = File(root, "fonts/bundled/lexend.v${FontManager.SCHEMA_VERSION}.ttf")
        target.parentFile?.mkdirs()
        target.writeBytes(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()))

        val resolved = fm.resolve(context, "bundled:lexend")
        resolved.shouldNotBeNull()
        // The corrupt bytes must have been replaced by a fresh asset copy.
        target.readBytes().copyOfRange(0, 4).toList() shouldBe listOf(0x00.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte())
    }

    @Test
    fun garbageAssetFailsToNullWithoutThrowingAndLeavesNoFile() = runTest {
        val garbage = mapOf("fonts/bundled/nunito.ttf" to byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14))
        val fm = manager(assetBytes = garbage)
        fm.resolve(context, "bundled:nunito").shouldBeNull()
        File(root, "fonts/bundled/nunito.v${FontManager.SCHEMA_VERSION}.ttf").exists().shouldBeFalse()
    }

    @Test
    fun missingDownloadableFontResolvesNullImmediately() = runTest {
        val fm = manager()
        fm.resolve(context, "dl:montserrat").shouldBeNull()
        fm.downloadState("dl:montserrat").first() shouldBe FontDownloadState.NotDownloaded
    }

    @Test
    fun presentSizeValidDownloadResolvesAndReportsReady() = runTest {
        val font = FontCatalog.downloadableByName.getValue("sacramento")
        val target = File(root, "fonts/dl/sacramento.ttf")
        target.parentFile?.mkdirs()
        target.writeBytes(fakeTtfBytes(font.minBytes.toInt()))
        val fm = manager()
        fm.resolve(context, "dl:sacramento").shouldNotBeNull()
        fm.downloadState("dl:sacramento").first() shouldBe FontDownloadState.Ready
        fm.isDownloaded(context, "dl:sacramento").shouldBeTrue()
    }

    @Test
    fun outOfBoundsDownloadedFileIsRejected() = runTest {
        val target = File(root, "fonts/dl/sacramento.ttf")
        target.parentFile?.mkdirs()
        target.writeBytes(fakeTtfBytes(64)) // far below the 38k floor
        val fm = manager()
        fm.resolve(context, "dl:sacramento").shouldBeNull()
        fm.isDownloaded(context, "dl:sacramento").shouldBeFalse()
    }

    @Test
    fun downloadWritesAtomicallyAndEndsReadyWithNoPartialFiles() = runTest {
        val font = FontCatalog.downloadableByName.getValue("sacramento")
        val payload = fakeTtfBytes((font.minBytes + 1024).toInt())
        val server = TinyHttpServer(payload)
        try {
            val url = server.url
            val fm = manager(connectionFactory = { java.net.URL(url).openConnection() as HttpURLConnection })
            fm.download(context, "dl:sacramento").shouldBeTrue()

            val target = File(root, "fonts/dl/sacramento.ttf")
            target.isFile.shouldBeTrue()
            target.length() shouldBe payload.size.toLong()
            File(root, "fonts/dl").list().orEmpty().none { it.endsWith(".part") }.shouldBeTrue()
            fm.downloadState("dl:sacramento").first() shouldBe FontDownloadState.Ready
            fm.resolve(context, "dl:sacramento").shouldNotBeNull()
        } finally {
            server.stop()
        }
    }

    @Test
    fun undersizedDownloadFailsValidationAndLeavesNoFiles() = runTest {
        val payload = fakeTtfBytes(128) // below every catalog floor
        val server = TinyHttpServer(payload)
        try {
            val url = server.url
            val fm = manager(connectionFactory = { java.net.URL(url).openConnection() as HttpURLConnection })
            fm.download(context, "dl:sacramento").shouldBeFalse()
            fm.downloadState("dl:sacramento").first().shouldBeInstanceOf<FontDownloadState.Error>()
            val dir = File(root, "fonts/dl")
            dir.exists().shouldBeTrue()
            dir.list().orEmpty().toList() shouldBe emptyList()
        } finally {
            server.stop()
        }
    }

    @Test
    fun httpErrorLeavesNoFilesAndReportsError() = runTest {
        val server = TinyHttpServer(null) // always 404
        try {
            val url = server.url
            val fm = manager(connectionFactory = { java.net.URL(url).openConnection() as HttpURLConnection })
            fm.download(context, "dl:poppins").shouldBeFalse()
            fm.downloadState("dl:poppins").first().shouldBeInstanceOf<FontDownloadState.Error>()
            File(root, "fonts/dl/poppins.ttf").exists().shouldBeFalse()
        } finally {
            server.stop()
        }
    }

    @Test
    fun unreachableHostNeverThrowsAndReportsError() = runTest {
        // Port 1 on loopback refuses connections fast and deterministically.
        val fm = manager(connectionFactory = {
            java.net.URL("http://127.0.0.1:1/x.ttf").openConnection() as HttpURLConnection
        })
        fm.download(context, "dl:poppins").shouldBeFalse()
        fm.downloadState("dl:poppins").first().shouldBeInstanceOf<FontDownloadState.Error>()
        fm.resolve(context, "dl:poppins").shouldBeNull()
    }

    @Test
    fun downloadOfUnknownOrBundledIdIsRejected() = runTest {
        val fm = manager()
        fm.download(context, "system").shouldBeFalse()
        fm.download(context, "bundled:manrope").shouldBeFalse()
        fm.download(context, "dl:not-a-font").shouldBeFalse()
    }

    @Test
    fun deleteDownloadRemovesFileAndResetsState() = runTest {
        val target = File(root, "fonts/dl/dm-sans.ttf")
        target.parentFile?.mkdirs()
        val font = FontCatalog.downloadableByName.getValue("dm-sans")
        target.writeBytes(fakeTtfBytes(font.minBytes.toInt()))
        val fm = manager()
        fm.isDownloaded(context, "dl:dm-sans").shouldBeTrue()
        fm.deleteDownload(context, "dl:dm-sans").shouldBeTrue()
        target.exists().shouldBeFalse()
        fm.downloadState("dl:dm-sans").first() shouldBe FontDownloadState.NotDownloaded
    }
}
