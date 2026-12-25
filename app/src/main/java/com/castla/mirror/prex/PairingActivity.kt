package com.castla.mirror.prex

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.castla.mirror.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** First run (or after revocation): link this phone to the PREX server on the PC. */
class PairingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = PrexSettings(this)
        val revoked = intent.getBooleanExtra(EXTRA_REVOKED, false)
        setContent {
            KnightTheme {
                PairingScreen(settings.serverOrigin, revoked) { origin, deviceId, token ->
                    settings.savePairing(origin, deviceId, token)
                    startActivity(Intent(this, VoiceboxActivity::class.java))
                    finish()
                }
            }
        }
    }

    companion object {
        const val EXTRA_REVOKED = "revoked"
    }
}

@Composable
private fun PairingScreen(initialOrigin: String, revoked: Boolean, onPaired: (String, String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    // Never suggest a loopback address: it only works over USB during development.
    val suggested = initialOrigin.takeUnless { "://localhost" in it || "://127.0.0.1" in it }.orEmpty()
    // The grey hint looked like a filled-in address (the driver thought it was written); start with it typed.
    val hint = stringResource(R.string.prex_pair_url_hint)
    var url by remember { mutableStateOf(suggested.removePrefix("https://").ifEmpty { hint }) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val revokedText = stringResource(R.string.prex_pair_revoked)
    var message by remember { mutableStateOf(if (revoked) revokedText else null) }
    val invalidUrl = stringResource(R.string.prex_pair_invalid_url)
    val wrongPassword = stringResource(R.string.prex_pair_wrong_password)
    val limit = stringResource(R.string.prex_pair_limit)
    val tooMany = stringResource(R.string.prex_pair_too_many)
    val empty = stringResource(R.string.prex_pair_empty)

    // Always enabled, and it checks on press (with some keyboards the fields' state arrives late); the keyboard's ✓
    // pairs too.
    fun submit() {
        if (busy) return
        val secret = password.trim()
        if (url.isBlank() || secret.isEmpty()) { message = empty; return }
        val origin = PrexUrl.normalize(url)
        if (origin == null) { message = invalidUrl; return }
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                PrexPairing.pair(origin, secret, Build.MODEL.take(40))
            }
            busy = false
            when (result) {
                is PairingResult.Paired -> { password = ""; onPaired(origin, result.deviceId, result.token) }
                PairingResult.WrongPassword -> message = wrongPassword
                PairingResult.DeviceLimit -> message = limit
                is PairingResult.TooManyAttempts -> message = tooMany.format(result.retryAfterSeconds)
                is PairingResult.Failed -> message = result.detail
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Knight.Black).padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ScannerBar(Modifier.fillMaxWidth().height(14.dp))
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.prex_pair_title), color = Knight.Red, fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold, fontSize = 20.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.prex_pair_subtitle), color = Knight.TextDim, fontSize = 13.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = url, onValueChange = { url = it; message = null }, singleLine = true,
            label = { Text(stringResource(R.string.prex_pair_url)) },
            placeholder = { Text(stringResource(R.string.prex_pair_url_hint)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password, onValueChange = { password = it; message = null }, singleLine = true,
            label = { Text(stringResource(R.string.prex_pair_password)) },
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            trailingIcon = {
                TextButton(onClick = { visible = !visible }) {
                    Text(stringResource(if (visible) R.string.prex_pair_hide else R.string.prex_pair_show), color = Knight.TextDim)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
        Button(
            enabled = !busy,
            onClick = { submit() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text(stringResource(R.string.prex_pair_button), fontFamily = FontFamily.Monospace)
        }
        message?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = Knight.Amber, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}
