package com.castla.mirror.prex

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.castla.mirror.BuildConfig
import com.castla.mirror.MainActivity
import com.castla.mirror.R
import com.castla.mirror.security.AccessPhrase

/** Everything configurable lives here, away from the voicebox. */
class PrexSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = PrexSettings(this)
        setContent {
            KnightTheme {
                SettingsScreen(
                    settings,
                    onRepair = {
                        settings.forgetPairing()
                        PrexCastService.stop(this)
                        startActivity(Intent(this, PairingActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    },
                    onClassic = { startActivity(Intent(this, MainActivity::class.java)) },
                )
            }
        }
    }
}

@Composable
private fun SettingsScreen(settings: PrexSettings, onRepair: () -> Unit, onClassic: () -> Unit) {
    var hasPhrase by remember { mutableStateOf(settings.hasAccessPhrase) }
    var shownPhrase by remember { mutableStateOf<List<String>?>(null) }
    var teslaUrl by remember { mutableStateOf(settings.teslaUrl) }
    var port by remember { mutableStateOf(settings.mirrorPort.toString()) }
    var maxSide by remember { mutableIntStateOf(settings.castMaxSide) }
    var fps by remember { mutableIntStateOf(settings.castFps) }
    var quality by remember { mutableIntStateOf(settings.castQuality) }

    Column(
        Modifier.fillMaxSize().background(Knight.Black).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScannerBar(Modifier.fillMaxWidth().height(8.dp))

        Section(stringResource(R.string.prex_settings_server))
        Text(settings.serverOrigin, color = Knight.Text, fontFamily = FontFamily.Monospace)
        Dim(stringResource(R.string.prex_settings_device, settings.deviceId.ifEmpty { "—" }))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onRepair) { Text(stringResource(R.string.prex_settings_repair)) }
            TextButton(onClick = onRepair) { Text(stringResource(R.string.prex_settings_forget), color = Knight.Amber) }
        }

        Section(stringResource(R.string.prex_settings_tesla))
        Dim(stringResource(if (hasPhrase) R.string.prex_settings_phrase_set else R.string.prex_settings_phrase_missing))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val generated = AccessPhrase.create()
                settings.saveAccessPhrase(generated.encrypted)
                shownPhrase = generated.words
                hasPhrase = true
            }) {
                Text(stringResource(if (hasPhrase) R.string.prex_settings_phrase_regenerate else R.string.prex_settings_phrase_generate))
            }
            if (hasPhrase) OutlinedButton(onClick = {
                shownPhrase = if (shownPhrase == null) settings.accessPhraseWords() else null
            }) {
                Text(stringResource(if (shownPhrase == null) R.string.prex_settings_phrase_reveal else R.string.prex_settings_phrase_hide))
            }
        }
        shownPhrase?.let { words ->
            Dim(stringResource(R.string.prex_settings_phrase_show))
            Text(PhraseFormat.numbered(words), color = Knight.Red, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
        }
        OutlinedTextField(
            value = teslaUrl, singleLine = true, modifier = Modifier.fillMaxWidth(),
            onValueChange = { teslaUrl = it; settings.teslaUrl = it },
            label = { Text(stringResource(R.string.prex_settings_tesla_url)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = port, singleLine = true, modifier = Modifier.fillMaxWidth(),
            onValueChange = { value ->
                port = value.filter(Char::isDigit).take(5)
                port.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { settings.mirrorPort = it }
            },
            label = { Text(stringResource(R.string.prex_settings_port)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )

        Section(stringResource(R.string.prex_settings_tunnel))
        TunnelSettings(settings)

        Section(stringResource(R.string.prex_settings_appearance))
        var theme by remember { mutableStateOf(settings.voiceboxTheme) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrexSettings.THEMES.forEach { option ->
                val color = if (option == "prex") androidx.compose.ui.graphics.Color(0xFF2457FF) else Knight.Red
                OutlinedButton(onClick = { theme = option; settings.voiceboxTheme = option }) {
                    Text(if (option == "prex") "COCHE" else option.uppercase(), color = if (option == theme) color else Knight.TextDim, fontFamily = FontFamily.Monospace,
                        fontWeight = if (option == theme) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Dim(stringResource(R.string.prex_settings_appearance_note))

        // What FUEL sounds like. Takes effect the next time FUEL is switched on.
        Section("SONIDO DE FUEL")
        var fuel by remember { mutableStateOf(settings.fuelSound) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("turbina" to "TURBINA", "v8" to "V8 TRANS AM").forEach { (option, label) ->
                OutlinedButton(onClick = { fuel = option; settings.fuelSound = option }) {
                    Text(label, color = if (option == fuel) Knight.Red else Knight.TextDim, fontFamily = FontFamily.Monospace,
                        fontWeight = if (option == fuel) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Dim(Idioma.de("El V8 sigue al motor con un cambio automático de 4 marchas simulado. Se aplica la próxima vez que enciendas FUEL.", "The V8 follows the motor with a simulated 4-speed automatic gearbox. Applied the next time you turn on FUEL."))

        // «prepara auto» sin conexión (Vosk en el móvil). Apagado = como la 1.0.2.
        Section("SIN CONEXIÓN")
        var offline by remember { mutableStateOf(settings.offlineMode) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Idioma.de("«Prepara auto» sin red", "«Prepara auto» without a network"), color = Knight.Text, modifier = Modifier.weight(1f))
            Switch(checked = offline, onCheckedChange = { offline = it; settings.offlineMode = it })
        }
        Dim(Idioma.de("Cuando no hay enlace con KnightCorp OS, la app abre su propia copia del voicebox (datos del coche, turbina), y la orden «prepara auto» por voz, entendida en el propio móvil; vuelve sola a KnightCorp OS cuando responde. Apagado, la pantalla de sin enlace es la de siempre.",
            "With no link to KnightCorp OS, the app opens its own copy of the voicebox (car data, turbine) and understands «prepara auto» on the phone itself; it goes back to KnightCorp OS when it answers. Off, you get the usual no-link screen."))

        Section(stringResource(R.string.prex_settings_video))
        var castMode by remember { mutableStateOf(settings.castMode) }
        Row {
            listOf("video" to "VÍDEO", "ligero" to "LIGERO").forEach { (option, label) ->
                OutlinedButton(onClick = { castMode = option; settings.castMode = option }) {
                    Text(label, color = if (option == castMode) Knight.Red else Knight.TextDim, fontFamily = FontFamily.Monospace,
                        fontWeight = if (option == castMode) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Dim(Idioma.de("Vídeo: la imagen de siempre (≈1,5 GB/h de datos). Ligero: el Tesla dibuja la Voicebox (unos MB/h); si falla vuelve solo a vídeo. Se aplica al volver a transmitir.",
            "Video: the usual picture (≈1.5 GB/h of data). Light: the Tesla draws the voicebox itself (a few MB/h); if it fails it goes back to video. Applied the next time you send."))
        Dim(stringResource(R.string.prex_settings_resolution, maxSide))
        Slider(value = maxSide.toFloat(), valueRange = 640f..1920f, steps = 3,
            onValueChange = { maxSide = (it / 320).toInt() * 320; settings.castMaxSide = maxSide })
        Dim(stringResource(R.string.prex_settings_fps, fps))
        Slider(value = fps.toFloat(), valueRange = 2f..30f,
            onValueChange = { fps = it.toInt(); settings.castFps = fps })
        Dim(stringResource(R.string.prex_settings_quality, quality))
        Slider(value = quality.toFloat(), valueRange = 30f..95f,
            onValueChange = { quality = it.toInt(); settings.castQuality = quality })
        Dim(stringResource(R.string.prex_settings_video_note))
        Dim(stringResource(R.string.prex_settings_cast_restart))

        Section(stringResource(R.string.prex_settings_obd))
        ObdSettings(settings)
        Dim(stringResource(R.string.prex_settings_cast_restart))

        Section(stringResource(R.string.prex_settings_advanced))
        ConfigButtons(settings)
        TextButton(onClick = onClassic) { Text(stringResource(R.string.prex_settings_classic)) }
        Dim(stringResource(R.string.prex_settings_version, BuildConfig.VERSION_NAME))
    }
}

@Composable
private fun ObdSettings(settings: PrexSettings) {
    var enabled by remember { mutableStateOf(settings.obdEnabled) }
    var name by remember { mutableStateOf(settings.obdName) }
    var panels by remember { mutableStateOf(settings.panelsEnabled) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.prex_settings_panels_on), color = Knight.Text, modifier = Modifier.weight(1f))
        Switch(checked = panels, onCheckedChange = { panels = it; settings.panelsEnabled = it })
    }
    Dim(stringResource(R.string.prex_settings_panels_note))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.prex_settings_obd_on), color = Knight.Text, modifier = Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = { enabled = it; settings.obdEnabled = it })
    }
    Dim(stringResource(R.string.prex_settings_obd_note))
    OutlinedTextField(
        value = name, singleLine = true, modifier = Modifier.fillMaxWidth(),
        onValueChange = { name = it; settings.obdName = it },
        label = { Text(stringResource(R.string.prex_settings_obd_name)) },
    )
    if (CarModels.ALL.size > 1) CarSettings(settings)
}

/** Which car the frames belong to. Only shown when there is more than one to choose from. */
@Composable
private fun CarSettings(settings: PrexSettings) {
    var chosen by remember { mutableStateOf(settings.carModel.key) }
    Dim(stringResource(R.string.prex_settings_car))
    for (model in CarModels.ALL) {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { chosen = model.key; settings.carModel = model }) {
            Text((if (model.key == chosen) "● " else "") + "${model.name} · ${model.years}", color = Knight.Text)
        }
    }
}

@Composable
private fun TunnelSettings(settings: PrexSettings) {
    var enabled by remember { mutableStateOf(settings.tunnelEnabled) }
    var saved by remember { mutableStateOf(settings.hasTunnelToken) }
    var draft by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    var protocol by remember { mutableStateOf(settings.tunnelProtocol) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.prex_settings_tunnel_on), color = Knight.Text, modifier = Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = { enabled = it; settings.tunnelEnabled = it })
    }
    Dim(stringResource(if (saved) R.string.prex_settings_tunnel_saved else R.string.prex_settings_tunnel_missing))
    OutlinedTextField(
        value = draft, singleLine = true, modifier = Modifier.fillMaxWidth(),
        onValueChange = { draft = it; invalid = false },
        label = { Text(stringResource(R.string.prex_settings_tunnel_token)) },
        placeholder = { Text(stringResource(R.string.prex_settings_tunnel_token_hint)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
    )
    if (invalid) Text(stringResource(R.string.prex_settings_tunnel_invalid), color = Knight.Amber, fontSize = 13.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = draft.isNotBlank(), onClick = {
            if (TunnelCommand.looksLikeToken(draft)) {
                settings.saveTunnelToken(draft)
                draft = ""
                saved = true
            } else invalid = true
        }) { Text(stringResource(R.string.prex_settings_tunnel_save)) }
        if (saved) TextButton(onClick = { settings.clearTunnelToken(); saved = false }) {
            Text(stringResource(R.string.prex_settings_tunnel_clear), color = Knight.Amber)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Dim(stringResource(R.string.prex_settings_tunnel_protocol, protocol))
        TunnelCommand.PROTOCOLS.forEach { option ->
            TextButton(onClick = { protocol = option; settings.tunnelProtocol = option }) {
                Text(option, color = if (option == protocol) Knight.Red else Knight.TextDim, fontFamily = FontFamily.Monospace)
            }
        }
    }
    Dim(stringResource(R.string.prex_settings_tunnel_note, settings.mirrorPort))
}

@Composable
private fun ConfigButtons(settings: PrexSettings) {
    val context = LocalContext.current
    val done = stringResource(R.string.prex_settings_export_done)
    val imported = stringResource(R.string.prex_settings_import_done)
    val bad = stringResource(R.string.prex_settings_import_bad)
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        context.contentResolver.openOutputStream(uri)?.use { it.write(ConfigTransfer.toJson(settings.snapshot()).toByteArray()) }
        Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(64 * 1024).toByteArray().decodeToString() }
        val parsed = text?.let { ConfigTransfer.fromJson(it, settings.snapshot()) }
        if (parsed == null) Toast.makeText(context, bad, Toast.LENGTH_LONG).show()
        else { settings.apply(parsed); Toast.makeText(context, imported, Toast.LENGTH_LONG).show() }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { exporter.launch("prex-config.json") }) { Text(stringResource(R.string.prex_settings_export)) }
        OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain")) }) { Text(stringResource(R.string.prex_settings_import)) }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(8.dp))
    Text(title.uppercase(), color = Knight.Red, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    HorizontalDivider(color = Knight.RedDim)
}

@Composable
private fun Dim(text: String) {
    Text(text, color = Knight.TextDim, fontSize = 13.sp)
}
