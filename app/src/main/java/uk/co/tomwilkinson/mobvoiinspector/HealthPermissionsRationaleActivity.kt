package uk.co.tomwilkinson.mobvoiinspector

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uk.co.tomwilkinson.mobvoiinspector.ui.theme.MobvoiInspectorTheme

class HealthPermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MobvoiInspectorTheme {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Text("Health Connect privacy", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Health Connect is optional. If you enable it, this app writes only a completed treadmill walking session, its measured treadmill steps, and validated treadmill distance after a confirmed STOP.",
                    )
                    Text(
                        "The data stays in Health Connect on your device. This app does not request permission to read your health history and has no Internet permission, account, analytics, or cloud service.",
                    )
                    Text(
                        "You can deny or revoke access at any time without affecting treadmill controls. Failed or interrupted walks are not written. Removing permission does not automatically delete records already stored in Health Connect; you can delete them in Health Connect.",
                    )
                    Button(onClick = {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(PRIVACY_POLICY_URL),
                            ),
                        )
                    }) {
                        Text("VIEW FULL PRIVACY POLICY")
                    }
                    Button(onClick = ::finish) { Text("DONE") }
                }
            }
        }
    }

    private companion object {
        const val PRIVACY_POLICY_URL =
            "https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller/blob/main/PRIVACY.md"
    }
}
