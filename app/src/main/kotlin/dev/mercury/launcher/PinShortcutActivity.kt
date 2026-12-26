package dev.mercury.launcher

import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.IntentCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme

/**
 * System pin-shortcut confirmation flow: when another app calls
 * `ShortcutManager.requestPinShortcut` while Mercury is the default launcher,
 * the platform starts this activity (action
 * `android.content.pm.action.CONFIRM_PIN_SHORTCUT`) with a
 * [LauncherApps.PinItemRequest] extra. The user sees a small confirm
 * dialog in the app's dialog styling; accepting completes the system request
 * AND persists a `PinnedShortcutEntry` in the store, declining simply
 * finishes (the request expires unaccepted, exactly like a stock launcher).
 *
 * Fail-closed throughout: no usable request or no shortcut-host permission
 * (Mercury not the home app) ends the flow without accepting anything.
 */
class PinShortcutActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = (application as? MercuryApplication)?.runtime
        if (runtime == null) {
            finish()
            return
        }
        val request: LauncherApps.PinItemRequest? = IntentCompat.getParcelableExtra(
            intent,
            LauncherApps.EXTRA_PIN_ITEM_REQUEST,
            LauncherApps.PinItemRequest::class.java,
        )
        val info = runtime.pinShortcutSupport.describe(request)
        // The host-permission check doubles as the home-role check: only the
        // default launcher may accept pins, so a stale/manual launch of this
        // exported activity can never accept a request it shouldn't.
        if (request == null || info == null || !runtime.pinShortcutSupport.supportsPinShortcuts()) {
            if (request != null && !runtime.pinShortcutSupport.supportsPinShortcuts()) {
                Toast.makeText(this, R.string.pin_shortcut_unsupported, Toast.LENGTH_LONG).show()
            }
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text(getString(R.string.pin_shortcut_label)) },
                    text = { Text(getString(R.string.pin_shortcut_title, info.label)) },
                    confirmButton = {
                        TextButton(onClick = {
                            // Accept + persist atomically from the user's point
                            // of view; the runtime handles ordering (system
                            // accept first, then store persistence).
                            if (!runtime.acceptPinItemRequest(request, info)) {
                                android.widget.Toast.makeText(
                                    this@PinShortcutActivity,
                                    getString(R.string.shortcut_open_failed),
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                            finish()
                        }) {
                            Text(getString(R.string.pin_shortcut_accept))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { finish() }) {
                            Text(getString(R.string.pin_shortcut_decline))
                        }
                    },
                )
            }
        }
    }

    companion object {
        /** Intent action the platform uses to deliver pin requests to the default launcher. */
        const val ACTION_CONFIRM_PIN_SHORTCUT = "android.content.pm.action.CONFIRM_PIN_SHORTCUT"

        fun matchesAction(intent: Intent?): Boolean = intent?.action == ACTION_CONFIRM_PIN_SHORTCUT
    }
}
