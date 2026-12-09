package ai.antigem.ui.settings

import ai.antigem.data.proxy.ProxyConfig
import ai.antigem.data.proxy.ProxyFeature
import ai.antigem.data.proxy.ProxyKind
import ai.antigem.data.proxy.ProxyLinkParser
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Settings → Proxy. Telegram-style: one switch; everything else is just the server to connect to. */
@Composable
internal fun ProxySettingsScreen(cardBg: androidx.compose.ui.graphics.Color, cardBorder: BorderStroke) {
    val context = LocalContext.current
    val enabled by ProxyFeature.on.collectAsState()
    val config by ProxyFeature.config.collectAsState()
    var link by remember { mutableStateOf("") }
    var badLink by remember { mutableStateOf(false) }
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)

    fun update(change: (ProxyConfig) -> ProxyConfig) = ProxyFeature.save(context, change(config))

    // config edits update the running env/OkHttp immediately; refresh the fallback shell files when leaving the page
    DisposableEffect(enabled) {
        onDispose { if (enabled) ProxyFeature.syncProfiles(context) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
            Column(
                Modifier.fillMaxWidth().searchableSetting(
                    SettingsSection.PROXY, L.proxy.screen.on, hint = L.proxy.screen.onHint, keywords = "socks http proxy tunnel"
                ).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(L.proxy.screen.on, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        Text(L.proxy.screen.onHint, fontSize = 12.sp, color = dim)
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { ProxyFeature.setOn(context, it) },
                        modifier = Modifier.semantics { contentDescription = L.proxy.screen.on }
                    )
                }
                Text(L.proxy.screen.limits, fontSize = 12.sp, color = dim)
                Text(L.proxy.screen.privacy, fontSize = 12.sp, color = dim)
                if (enabled && !config.isUsable) Text(L.proxy.screen.needServer, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
        }

        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(L.proxy.screen.server, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                Row(
                    Modifier.searchableSetting(SettingsSection.PROXY, L.proxy.screen.type, hint = L.proxy.screen.type, keywords = "socks5 http"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(L.proxy.screen.type, fontSize = 12.sp, color = dim)
                    FilterChip(
                        selected = config.kind == ProxyKind.HTTP,
                        onClick = { update { it.copy(kind = ProxyKind.HTTP) } },
                        label = { Text("HTTP") }
                    )
                    FilterChip(
                        selected = config.kind == ProxyKind.SOCKS5,
                        onClick = { update { it.copy(kind = ProxyKind.SOCKS5) } },
                        label = { Text("SOCKS5") }
                    )
                }
                OutlinedTextField(
                    value = config.host,
                    singleLine = true,
                    label = { Text(L.proxy.screen.host) },
                    placeholder = { Text("127.0.0.1") },
                    onValueChange = { update { c -> c.copy(host = it) } },
                    modifier = Modifier.fillMaxWidth().searchableSetting(
                        SettingsSection.PROXY, L.proxy.screen.host, hint = L.proxy.screen.host, keywords = "address domain ip"
                    )
                )
                OutlinedTextField(
                    value = if (config.port == 0) "" else config.port.toString(),
                    singleLine = true,
                    label = { Text(L.proxy.screen.port) },
                    placeholder = { Text("1080") },
                    onValueChange = { value ->
                        update { c -> c.copy(port = value.toIntOrNull()?.takeIf { it in 1..65535 } ?: 0) }
                    },
                    modifier = Modifier.fillMaxWidth().searchableSetting(
                        SettingsSection.PROXY, L.proxy.screen.port, hint = L.proxy.screen.port, keywords = "port number"
                    )
                )
                OutlinedTextField(
                    value = config.user,
                    singleLine = true,
                    label = { Text(L.proxy.screen.user) },
                    onValueChange = { update { c -> c.copy(user = it) } },
                    modifier = Modifier.fillMaxWidth().searchableSetting(
                        SettingsSection.PROXY, L.proxy.screen.user, hint = L.proxy.screen.user, keywords = "login username"
                    )
                )
                OutlinedTextField(
                    value = config.password,
                    singleLine = true,
                    label = { Text(L.proxy.screen.password) },
                    visualTransformation = PasswordVisualTransformation(),
                    onValueChange = { update { c -> c.copy(password = it) } },
                    modifier = Modifier.fillMaxWidth().searchableSetting(
                        SettingsSection.PROXY, L.proxy.screen.password, hint = L.proxy.screen.password, keywords = "password secret"
                    )
                )
            }
        }

        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cardBg), border = cardBorder) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = link,
                    singleLine = true,
                    label = { Text(L.proxy.screen.link) },
                    placeholder = { Text(L.proxy.screen.linkHint) },
                    onValueChange = { link = it; badLink = false },
                    modifier = Modifier.fillMaxWidth().searchableSetting(
                        SettingsSection.PROXY, L.proxy.screen.link, hint = L.proxy.screen.linkHint, keywords = "paste share url"
                    )
                )
                Button(onClick = {
                    val parsed = ProxyLinkParser.parse(link)
                    if (parsed != null) {
                        ProxyFeature.save(context, parsed)
                        link = ""
                        badLink = false
                    } else {
                        badLink = true
                        link = "" // never leave a pasted user:pass@host link on screen after an error
                    }
                }) { Text(L.proxy.screen.useLink) }
                if (badLink) Text(L.proxy.screen.invalidLink, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
