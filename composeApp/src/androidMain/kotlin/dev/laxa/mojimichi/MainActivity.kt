package dev.laxa.mojimichi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.laxa.mojimichi.platform.ActivityDocumentPicker
import dev.laxa.mojimichi.platform.ActivityPermissions
import dev.laxa.mojimichi.platform.ExternalLookup
import dev.laxa.mojimichi.platform.Permissions
import dev.laxa.mojimichi.ui.App
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity(), Permissions {
    private val picker: ActivityDocumentPicker by inject()
    private val lookup: ExternalLookup by inject()
    private val permissionHolder: ActivityPermissions by inject()
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        picker.attach(this)
        permissionHolder.activity = this
        handle(intent)
        setContent { App() }
    }

    override fun onDestroy() {
        if (permissionHolder.activity === this) permissionHolder.activity = null
        super.onDestroy()
    }

    override fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** "Look up" from the text-selection menu of any app, or text shared to Mojimichi. */
    private fun handle(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        if (!text.isNullOrBlank()) lookup.lookUp(text.toString())
    }
}
