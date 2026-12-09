package com.dexstudios.dex

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.dexstudios.dex.core.designsystem.theme.DeXTheme
import com.dexstudios.dex.network.DexService
import com.dexstudios.dex.network.KeepAliveWorker
import com.dexstudios.dex.network.PermissionManager
import com.dexstudios.dex.network.SafStorage
import com.dexstudios.dex.network.SharedFolderGrantState
import com.dexstudios.dex.network.checkHasMediaPermission
import com.dexstudios.dex.network.getMediaPermissions
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private val requestMultiplePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results: Map<String, Boolean> ->
        results.forEach { (permission, isGranted) ->
            if (!isGranted) {
                if (!ActivityCompat.shouldShowRequestPermissionRationale(this, permission)) {
                    when (permission) {
                        Manifest.permission.NEARBY_WIFI_DEVICES ->
                            PermissionManager.setNearbyPermanentlyDenied(true)

                        Manifest.permission.POST_NOTIFICATIONS ->
                            PermissionManager.setNotificationsPermanentlyDenied(true)

                        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                        Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                        ->
                            PermissionManager.setMediaPermanentlyDenied(true)
                    }
                }
            } else {
                when (permission) {
                    Manifest.permission.NEARBY_WIFI_DEVICES ->
                        PermissionManager.setNearbyPermanentlyDenied(false)

                    Manifest.permission.POST_NOTIFICATIONS ->
                        PermissionManager.setNotificationsPermanentlyDenied(false)

                    Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                    ->
                        PermissionManager.setMediaPermanentlyDenied(false)
                }
            }
        }
    }

    // PC File Explorer: grant a folder for remote browse + pull over the WebSocket
    private val sharedFolderGrantLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            SafStorage.addSharedFolder(this, uri)
        }
        SharedFolderGrantState.complete(
            uri,
            if (uri != null) SafStorage.sharedFolderName(this, uri) else "",
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Trigger permissions from the UI flow
        // Essentials: one combined system dialog for whichever of nearby/notifications is missing
        lifecycleScope.launch {
            PermissionManager.requestEssentials.collect {
                val missing = mutableListOf<String>()
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
                    missing.add(Manifest.permission.NEARBY_WIFI_DEVICES)
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    missing.add(Manifest.permission.POST_NOTIFICATIONS)
                }

                if (missing.isNotEmpty()) {
                    requestMultiplePermissionsLauncher.launch(missing.toTypedArray())
                }
            }
        }
        lifecycleScope.launch {
            PermissionManager.requestMedia.collect {
                if (!checkHasMediaPermission(this@MainActivity)) {
                    requestMultiplePermissionsLauncher.launch(getMediaPermissions())
                }
            }
        }

        // Handle grant requests triggered from the network layer (PC File Explorer)
        if (intent?.getBooleanExtra("REQUEST_SHARED_FOLDER_GRANT", false) == true) {
            sharedFolderGrantLauncher.launch(null)
        }

        // Start the DeX networking service
        val serviceIntent = Intent(this, DexService::class.java)
        runCatching { startForegroundService(serviceIntent) }

        // Background keep-alive: the periodic worker restarts the service if the OS killed the
        // process, so the phone stays reachable for PC pushes up to 6 hours after last use.
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            KeepAliveWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<KeepAliveWorker>(
                15,
                TimeUnit.MINUTES,
            ).build(),
        )

        enableEdgeToEdge()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        setContent {
            DeXTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Transparent) {
                    MainNavigation(
                        onDismiss = { moveTaskToBack(true) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Activate call monitoring right away if the user just granted READ_PHONE_STATE in Settings
        runCatching {
            org.koin.core.context.GlobalContext.getOrNull()
                ?.getOrNull<com.dexstudios.dex.network.CallMonitorManager>()
                ?.refreshPermissions()
        }
        // Refresh the keep-alive window: the phone stays reachable for 6h after the last app use
        getSharedPreferences(KeepAliveWorker.PREFS, MODE_PRIVATE)
            .edit {
                putLong(KeepAliveWorker.KEY_LAST_ACTIVE, System.currentTimeMillis())
            }
    }
}
