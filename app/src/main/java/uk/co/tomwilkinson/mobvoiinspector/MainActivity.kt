package uk.co.tomwilkinson.mobvoiinspector

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.health.connect.client.PermissionController
import uk.co.tomwilkinson.mobvoiinspector.ble.BlePermissions
import uk.co.tomwilkinson.mobvoiinspector.data.ExportedBleFile
import uk.co.tomwilkinson.mobvoiinspector.ui.MobvoiInspectorApp
import uk.co.tomwilkinson.mobvoiinspector.ui.theme.MobvoiInspectorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MobvoiInspectorTheme {
                val appViewModel: AppViewModel = viewModel()
                var permissionsGranted by remember { mutableStateOf(hasBlePermissions(this)) }
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    permissionsGranted = hasBlePermissions(this)
                }
                val healthConnectPermissionLauncher = rememberLauncherForActivityResult(
                    PermissionController.createRequestPermissionResultContract(),
                ) { grantedPermissions ->
                    appViewModel.onHealthConnectPermissionResult(grantedPermissions)
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            permissionsGranted = hasBlePermissions(this@MainActivity)
                            appViewModel.refreshHealthConnect()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                MobvoiInspectorApp(
                    viewModel = appViewModel,
                    permissionsGranted = permissionsGranted,
                    onRequestPermissions = { permissionLauncher.launch(BlePermissions.runtimePermissions()) },
                    onOpenPermissionSettings = {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:$packageName"),
                            ),
                        )
                    },
                    onRequestHealthConnectPermissions = {
                        healthConnectPermissionLauncher.launch(
                            appViewModel.healthConnectRequiredPermissions,
                        )
                    },
                    onOpenHealthConnect = {
                        appViewModel.healthConnectManageDataIntent()?.let(::startActivity)
                    },
                    onInstallHealthConnect = {
                        appViewModel.healthConnectInstallOrUpdateIntent()?.let(::startActivity)
                    },
                    onShareFile = { shareJson(this, it) },
                )
            }
        }
    }
}

private fun hasBlePermissions(context: Context): Boolean = BlePermissions.runtimePermissions().all {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

private fun shareJson(context: Context, exported: ExportedBleFile) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = exported.mimeType
        putExtra(Intent.EXTRA_STREAM, exported.uri)
        clipData = ClipData.newRawUri(exported.file.name, exported.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Export BLE evidence"))
}
