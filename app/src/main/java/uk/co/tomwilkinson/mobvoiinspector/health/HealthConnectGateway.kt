package uk.co.tomwilkinson.mobvoiinspector.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record

interface HealthConnectGateway {
    fun availability(): HealthConnectAvailability
    suspend fun grantedPermissions(): Set<String>
    suspend fun insertRecords(records: List<Record>)
    suspend fun revokeAllPermissions()
    fun manageDataIntent(): Intent?
    fun installOrUpdateIntent(): Intent?
}

class AndroidHealthConnectGateway(context: Context) : HealthConnectGateway {
    private val appContext = context.applicationContext

    override fun availability(): HealthConnectAvailability {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return HealthConnectAvailability.UNAVAILABLE
        }
        return runCatching { HealthConnectClient.getSdkStatus(appContext) }
            .fold(
                onSuccess = { status ->
                    when (status) {
                        HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
                        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                            HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED
                        else -> HealthConnectAvailability.UNAVAILABLE
                    }
                },
                onFailure = { HealthConnectAvailability.UNAVAILABLE },
            )
    }

    override suspend fun grantedPermissions(): Set<String> =
        availableClient().permissionController.getGrantedPermissions()

    override suspend fun insertRecords(records: List<Record>) {
        availableClient().insertRecords(records)
    }

    override suspend fun revokeAllPermissions() {
        availableClient().permissionController.revokeAllPermissions()
    }

    override fun manageDataIntent(): Intent? = if (availability() == HealthConnectAvailability.AVAILABLE) {
        HealthConnectClient.getHealthConnectManageDataIntent(appContext).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    } else {
        null
    }

    override fun installOrUpdateIntent(): Intent? =
        if (availability() == HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED) {
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(PLAY_STORE_PACKAGE)
                data = Uri.parse(
                    "market://details?id=$HEALTH_CONNECT_PROVIDER_PACKAGE&url=healthconnect%3A%2F%2Fonboarding",
                )
                putExtra("overlay", true)
                putExtra("callerId", appContext.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            null
        }

    private fun availableClient(): HealthConnectClient {
        check(availability() == HealthConnectAvailability.AVAILABLE) {
            "Health Connect is not available on this device."
        }
        return HealthConnectClient.getOrCreate(appContext)
    }

    private companion object {
        const val HEALTH_CONNECT_PROVIDER_PACKAGE = "com.google.android.apps.healthdata"
        const val PLAY_STORE_PACKAGE = "com.android.vending"
    }
}
