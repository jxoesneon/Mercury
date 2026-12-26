package dev.mercury.launcher

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import dev.mercury.launcher.core.backup.MercuryBackup
import dev.mercury.launcher.core.backup.MercuryBackupV1
import dev.mercury.launcher.core.backup.MercuryBackupV2
import dev.mercury.launcher.runtime.BackupIo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Backup import/export entry point (@MER-BKP-01).
 *
 *  - `ACTION_VIEW` / `ACTION_OPEN_DOCUMENT` on a `.mercury` / `.mbk` / `.nlb` / `.nlt`
 *    payload → decoded via [BackupIo] and applied to [dev.mercury.launcher.runtime.LauncherStateStore].
 *  - [ACTION_EXPORT_BACKUP] (internal) → SAF create-document flow that writes a ZIP archive.
 */
class BackupTransferActivity : ComponentActivity() {

    private val createDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri == null) {
            setResult(RESULT_CANCELED)
            finish()
        } else {
            lifecycleScope.launch { exportTo(uri) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (application !is MercuryApplication) {
            finish()
            return
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when {
            intent == null -> finish()
            intent.action == ACTION_EXPORT_BACKUP -> {
                createDocument.launch(EXPORT_FILE_NAME)
            }
            intent.data != null && (
                intent.action == Intent.ACTION_VIEW ||
                    intent.action == Intent.ACTION_OPEN_DOCUMENT ||
                    intent.action == Intent.ACTION_GET_CONTENT
                ) -> {
                importFrom(intent.data!!)
            }
            else -> finish()
        }
    }

    private var pendingBackup: MercuryBackup? = null
    private var confirmDialog: AlertDialog? = null

    override fun onDestroy() {
        // Rotation with the confirmation open must not leak the dialog
        // window or let a stale apply fire after the activity is gone.
        confirmDialog?.dismiss()
        confirmDialog = null
        pendingBackup = null
        super.onDestroy()
    }

    private fun importFrom(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use {
                        readCapped(it, MAX_IMPORT_BYTES)
                    } ?: throw IllegalArgumentException("Cannot read $uri")
                    BackupIo.decodeBackup(bytes, displayNameOf(uri), System.currentTimeMillis())
                }
            }
            result.fold(
                onSuccess = { backup ->
                    pendingBackup = backup
                    showImportConfirmation(backup)
                },
                onFailure = {
                    toast(getString(R.string.backup_import_failed))
                    setResult(RESULT_CANCELED)
                    finish()
                },
            )
        }
    }

    private fun backupCounts(backup: MercuryBackup): List<Int> = when (backup) {
        is MercuryBackupV1 -> listOf(backup.favorites.size, backup.folders.size, backup.hiddenApps.size, backup.renamedApps.size)
        is MercuryBackupV2 -> listOf(backup.favorites.size, backup.folders.size, backup.hiddenApps.size, backup.renamedApps.size)
    }

    private fun favoriteCountOf(backup: MercuryBackup): Int = when (backup) {
        is MercuryBackupV1 -> backup.favorites.size
        is MercuryBackupV2 -> backup.favorites.size
    }

    private fun showImportConfirmation(backup: MercuryBackup) {
        // A second import intent while one is pending must not stack dialogs.
        confirmDialog?.dismiss()
        val counts = getString(
            R.string.backup_confirm_counts,
            *backupCounts(backup).map { it as Any }.toTypedArray(),
        )
        confirmDialog = AlertDialog.Builder(this)
            .setTitle(R.string.backup_confirm_title)
            .setMessage("$counts\n\n${getString(R.string.backup_confirm_replaces)}")
            .setPositiveButton(R.string.backup_confirm_apply) { _, _ ->
                val pending = pendingBackup
                pendingBackup = null
                if (pending != null) {
                    (application as MercuryApplication).runtime.applyBackup(pending)
                    toast(getString(R.string.backup_imported, favoriteCountOf(pending)))
                    setResult(RESULT_OK)
                }
                finish()
            }
            .setNegativeButton(R.string.backup_confirm_cancel) { _, _ ->
                pendingBackup = null
                setResult(RESULT_CANCELED)
                finish()
            }
            .setOnCancelListener {
                pendingBackup = null
                setResult(RESULT_CANCELED)
                finish()
            }
            .show()
    }

    /**
     * Reads at most [maxBytes] + one chunk so an oversized file fails instead
     * of materializing unbounded bytes in memory.
     */
    private fun readCapped(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(READ_CHUNK_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("Backup exceeds $maxBytes bytes")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private suspend fun exportTo(uri: Uri) {
        val runtime = (application as MercuryApplication).runtime
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = BackupIo.encodeBackup(runtime.store.toBackup())
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
            }.getOrDefault(false)
        }
        toast(getString(if (ok) R.string.backup_exported else R.string.backup_export_failed))
        setResult(if (ok) RESULT_OK else RESULT_CANCELED)
        finish()
    }

    private fun displayNameOf(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            } ?: uri.lastPathSegment
        }.getOrNull() ?: uri.lastPathSegment
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val ACTION_EXPORT_BACKUP = "dev.mercury.launcher.action.EXPORT_BACKUP"
        const val EXPORT_FILE_NAME = "mercury-backup.mbk"

        /** Import cap: 10 MiB — larger files cannot be held safely in memory. */
        private const val MAX_IMPORT_BYTES = 10L * 1024L * 1024L
        private const val READ_CHUNK_BYTES = 8192
    }
}
