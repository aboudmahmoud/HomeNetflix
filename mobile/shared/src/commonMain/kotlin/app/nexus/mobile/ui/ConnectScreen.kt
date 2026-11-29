package app.nexus.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nexus.mobile.api.Discovery
import app.nexus.mobile.api.FoundServer
import app.nexus.mobile.api.NexusApi
import app.nexus.mobile.platform.Platform
import kotlinx.coroutines.launch

/**
 * First screen: finds Nexus servers on the Wi-Fi automatically (no sign-in). The address can also be typed.
 * A previously used server is reconnected silently.
 */
@Composable
fun ConnectScreen(
    platform: Platform,
    savedServer: String?,
    onSavedChecked: () -> Unit,
    onConnected: (baseUrl: String, name: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundServer>>(emptyList()) }
    var scanned by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var connecting by remember { mutableStateOf(savedServer != null) }

    var denied by remember { mutableStateOf(false) }

    suspend fun allowed(): Boolean = platform.ensureLocalNetworkAccess().also { denied = !it }

    suspend fun tryConnect(baseUrl: String): Boolean {
        if (!allowed()) return false
        val client = NexusApi.defaultHttpClient(timeoutMs = 4_000)
        return try {
            val info = Discovery.probe(baseUrl, client)
            if (info != null) {
                onConnected(baseUrl, info.serverName)
                true
            } else false
        } finally {
            client.close()
        }
    }

    fun scan() {
        scope.launch {
            if (!allowed()) return@launch
            scanning = true
            error = null
            found = Discovery.scan(platform.subnetPrefixes(), platform.extraHosts())
            scanned = true
            scanning = false
        }
    }

    LaunchedEffect(Unit) {
        if (savedServer != null) {
            val ok = tryConnect(savedServer)
            onSavedChecked()
            connecting = false
            if (ok) return@LaunchedEffect
            address = savedServer.removePrefix("http://").removeSuffix("/").removeSuffix(":${Discovery.PORT}")
        }
        scan()
    }

    if (connecting) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = NexusColors.Accent)
            Spacer(Modifier.height(12.dp))
            Text("Connecting to your server…", color = NexusColors.Muted)
        }
        return
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        Text("NEXUS", color = NexusColors.Accent, fontSize = 36.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(20.dp))
        Text("Connect to your server", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Your phone must be on the same Wi-Fi as the PC running Nexus.",
            color = NexusColors.Muted,
        )
        Spacer(Modifier.height(24.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Servers on this network", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = NexusColors.Accent)
            else TextButton(onClick = ::scan) { Text("Search again", color = NexusColors.Muted) }
        }
        Spacer(Modifier.height(8.dp))
        if (denied) {
            Text(
                "Nexus needs permission to find devices on your local network. Tap \"Search again\" and allow it.",
                color = NexusColors.Muted,
            )
        } else         if (scanning && found.isEmpty()) {
            Text("Looking for Nexus servers…", color = NexusColors.Muted)
        } else if (scanned && found.isEmpty()) {
            Text(
                "No server answered. Check that the Nexus server is running and that Windows Firewall allows port ${Discovery.PORT}, " +
                    "or enter the PC's address below.",
                color = NexusColors.Muted,
            )
        }
        found.forEach { server ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .background(NexusColors.Surface, RoundedCornerShape(8.dp))
                    .clickable { onConnected(server.baseUrl, server.info.serverName) }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(NexusIcons.Server, contentDescription = null, tint = NexusColors.Accent)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(server.info.serverName, fontWeight = FontWeight.SemiBold)
                    Text(server.baseUrl.removePrefix("http://").removeSuffix("/"), color = NexusColors.Muted, fontSize = 13.sp)
                }
            }
        }

        Spacer(Modifier.height(28.dp))
        Text("Or enter the address", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        val connect: () -> Unit = {
            val url = Discovery.normalize(address)
            if (url == null) {
                error = "Enter the server PC's IP address, for example 192.168.1.20."
            } else {
                scope.launch {
                    error = null
                    if (!tryConnect(url)) error = "No Nexus server answered at ${address.trim()}."
                }
            }
        }
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            placeholder = { Text("192.168.1.20") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { connect() }),
        )
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = androidx.compose.ui.graphics.Color(0xFFFF6B6B))
        }
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Connect", onClick = connect)
    }
}
