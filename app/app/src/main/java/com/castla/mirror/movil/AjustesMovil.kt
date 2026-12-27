package com.castla.mirror.movil

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.castla.mirror.prex.Dim
import com.castla.mirror.prex.Idioma
import com.castla.mirror.prex.Knight
import com.castla.mirror.prex.PairingResult
import com.castla.mirror.prex.PrexPairing
import com.castla.mirror.prex.PrexUrl
import com.castla.mirror.prex.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** «Cerebro y voz»: las claves de cada uno, cómo conversa, qué voz y cuánto lleva gastado. */
@Composable
fun AjustesMovil() {
    val c = LocalContext.current
    val s = remember { MovilSettings(c) }
    val nube = remember { Nube({ s.claveOpenAI }, { s.claveEleven }, s.baseOpenAI, s.baseEleven) }
    var openai by remember { mutableStateOf(s.claveOpenAI != null) }
    var eleven by remember { mutableStateOf(s.claveEleven != null) }
    var r by remember { mutableStateOf(s.elegido) }
    var voces by remember { mutableStateOf<List<Nube.Voz>>(emptyList()) }

    Section(Idioma.de("Cerebro y voz", "Brain and voice"), "inicio")
    Clave("OpenAI", "openai", openai, Idioma.de("Escucha y piensa. Se crea en platform.openai.com; ponle allí un límite de gasto.",
        "Listens and thinks. Create it at platform.openai.com and set a spending limit there."),
        guardar = { s.guardarOpenAI(it).also { _ -> openai = s.claveOpenAI != null } },
        probar = { nube.probarOpenAI(); Idioma.de("La clave funciona", "The key works") })
    var groq by remember { mutableStateOf(s.hayGroq) }
    Clave("Groq", "groq", groq, Idioma.de("Gratis: escucha y piensa, con un tope de uso al día. Con esta sola ya puedes hablar. No es Grok, el de Elon Musk.",
        "Free: listens and thinks, with a daily usage cap. This one alone is enough to talk. It is not Grok, Elon Musk's."),
        guardar = { s.guardarGroq(it).also { _ -> groq = s.hayGroq } },
        probar = { Nube({ s.claveGroq }, { null }, s.baseGroq, ia = Nube.Ia.GROQ).probarOpenAI(); Idioma.de("La clave funciona", "The key works") })
    var grok by remember { mutableStateOf(s.hayGrok) }
    Clave("Grok", "grok", grok, Idioma.de("Opcional: el de Elon Musk (xAI). Escucha y piensa; de pago por uso.", "Optional: Elon Musk's (xAI). Listens and thinks; you pay for what you use."),
        guardar = { s.guardarGrok(it).also { _ -> grok = s.hayGrok } },
        probar = { Nube({ s.claveGrok }, { null }, s.baseGrok, ia = Nube.Ia.GROK).probarOpenAI(); Idioma.de("La clave funciona", "The key works") })
    Clave("ElevenLabs", "eleven", eleven, Idioma.de("Opcional: solo para hablar con una voz tuya.", "Optional: only to speak with a voice of yours."),
        guardar = { s.guardarEleven(it).also { _ -> eleven = s.claveEleven != null } },
        probar = {
            val (v, dice) = nube.probarEleven(s.vozEleven("kitt"), if (s.elevenCalidad) Nube.ELEVEN_CALIDAD else Nube.ELEVEN_RAPIDO)
            voces = v; dice
        })
    var inworld by remember { mutableStateOf(s.hayInworld) }
    var vocesInworld by remember { mutableStateOf<List<Nube.Voz>>(emptyList()) }
    Clave("Inworld", "inworld", inworld, Idioma.de("Opcional: copia una voz gratis y habla con ella.", "Optional: copy a voice for free and speak with it."),
        guardar = { s.guardarInworld(it).also { _ -> inworld = s.hayInworld } },
        probar = {
            vocesInworld = VozInworld({ s.claveInworld }, s.baseInworld).voces()
            Idioma.de("La clave funciona · ${vocesInworld.size} voces", "The key works · ${vocesInworld.size} voices")
        })
    var tessie by remember { mutableStateOf(s.claveTessie != null) }
    var coches by remember { mutableStateOf<List<Tessie.Coche>>(emptyList()) }
    var vin by remember { mutableStateOf(s.vin) }
    Clave("Tessie", "tessie", tessie, Idioma.de("Opcional: batería, carga, temperaturas y puertas en los paneles y al hablar. Se crea en dash.tessie.com. Leer no despierta al coche.",
        "Optional: battery, charging, temperatures and doors on the panels and when you ask. Create it at dash.tessie.com. Reading does not wake the car."),
        guardar = { s.guardarTessie(it).also { _ -> tessie = s.claveTessie != null; coches = emptyList(); vin = null; MiniPrex.enMarcha?.tessie?.olvidar() } },
        probar = {
            coches = Tessie({ s.claveTessie }, { s.vin }, { s.vin = it }, s.baseTessie).coches()
            if (coches.isEmpty()) throw NubeError(404, Idioma.de("La cuenta no tiene coches", "The account has no cars"))
            if (coches.none { it.vin == s.vin }) { s.vin = coches[0].vin; MiniPrex.enMarcha?.tessie?.olvidar() }
            vin = s.vin
            Idioma.de("La clave funciona · ", "The key works · ") + coches.first { it.vin == vin }.nombre
        })
    if (coches.size > 1) Elegir(Idioma.de("Qué coche", "Which car"), vin, coches.map { Triple(it.vin, it.nombre, true) }) { v ->
        vin = v; s.vin = v; MiniPrex.enMarcha?.tessie?.olvidar()
    }
    if (tessie) {
        Interruptor(Idioma.de("Órdenes al coche", "Orders to the car"), s.ordenes, true) { s.ordenes = it }
        Dim(Idioma.de("Clima, temperatura, carga, límite de carga y cerrar con llave. Lo claro lo hace; si duda, pregunta y espera tu «sí». No abre nada. En directo no hay órdenes.",
            "Climate, temperature, charging, charge limit and locking. It does what is clear; when in doubt it asks and waits for your «yes». It never opens anything. No orders in live mode."))
    }
    Dim(Idioma.de("Las claves se guardan cifradas en este móvil y solo se envían a su dueño. No se exportan.",
        "Keys are stored encrypted on this phone and only sent to their owner. They are never exported."))

    var pc by remember { mutableStateOf(s.hayPc) }
    EnlacePc(s, pc) { pc = it }

    Section(Idioma.de("Dónde está cada cosa", "Where each part runs"), "reparto")
    fun poner(x: Reparto) { r = x; s.elegido = x; MiniPrex.reintentarPc() }
    Interruptor(Idioma.de("En directo con OpenAI", "Live with OpenAI"), r.directo, openai) {
        poner(if (it) r.copy(directo = true, voz = SitioVoz.OPENAI) else r.copy(directo = false, voz = if (r.voz == SitioVoz.OPENAI) SitioVoz.MOVIL else r.voz))
    }
    Dim(Idioma.de("Lo más natural; se paga por minuto. Apagado, conversa por turnos y sale más barato.",
        "The most natural; billed by the minute. Off, it talks by turns and costs less."))
    val casa = Idioma.de("Mi PC", "My PC")
    if (!r.directo || !openai) {
        val va = r.posible(openai, eleven, pc, groq, grok)          // lo que se usa de verdad
        Elegir(Idioma.de("Oído", "Hearing"), va.oido, listOf(Triple(Sitio.NUBE, "OpenAI", openai), Triple(Sitio.GROQ, "Groq", groq), Triple(Sitio.GROK, "Grok", grok), Triple(Sitio.PC, casa, pc))) { poner(r.copy(oido = it)) }
        Elegir(Idioma.de("Cerebro", "Brain"), va.cerebro, listOf(Triple(Sitio.NUBE, "OpenAI", openai), Triple(Sitio.GROQ, "Groq", groq), Triple(Sitio.GROK, "Grok", grok), Triple(Sitio.PC, casa, pc))) { poner(r.copy(cerebro = it)) }
    }
    Elegir(Idioma.de("Voz", "Voice"), r.voz, listOfNotNull(Triple(SitioVoz.MOVIL, Idioma.de("Incluida", "Built-in"), true),
        Triple(SitioVoz.OPENAI, "OpenAI", openai), Triple(SitioVoz.INWORLD, "Inworld", inworld), Triple(SitioVoz.ELEVEN, "ElevenLabs", eleven), Triple(SitioVoz.PC, casa, pc))) { poner(r.copy(voz = it)) }
    if (pc) Interruptor(Idioma.de("Guardián, música y avisos desde mi PC", "Guardian, music and alerts from my PC"), r.resto, true) { poner(r.copy(resto = it)) }
    Dim(Idioma.de("El OBD, PrexPilot y Tessie los lee el móvil. Lo que sabe del coche (nunca dónde está) va a quien haga de cerebro. Si uno no puede (el PC apagado, Groq en su tope, sin saldo), sigue otro que tenga clave, y ese puede ser de pago. Sin PC, la voz es la del móvil.",
        "The phone reads the OBD, PrexPilot and Tessie. What it knows about the car (never where it is) goes to whichever is the brain. If one cannot (PC off, Groq at its cap, no credit), another one with a key carries on, and that one may be paid. Without the PC, the phone speaks."))
    if (!openai && !groq && !grok && !(pc && r.oido == Sitio.PC && r.cerebro == Sitio.PC)) Dim(Idioma.de("Sin clave de Groq, OpenAI o Grok ni PC va en demostración: te oye y contesta una frase fija.",
        "Without a Groq, OpenAI or Grok key or a PC it runs as a demo: it hears you and answers a fixed sentence."))
    if (openai && (r.directo || r.voz == SitioVoz.OPENAI)) {
        Interruptor(Idioma.de("Modelo grande de OpenAI para hablar (unas 3 veces más caro)", "Large OpenAI model to speak (about 3 times the price)"), s.directoGrande, true) { s.directoGrande = it }
        Dim(Idioma.de("Si el acento o la voz no convencen, prueba el grande. En el voicebox, ALT + altavoz cambia de voz.",
            "If the accent or the voice is not good enough, try the large one. On the voicebox, ALT + speaker changes the voice."))
    }

    if (r.voz == SitioVoz.ELEVEN) {
        Interruptor(Idioma.de("Más calidad (gasta el doble de créditos)", "Better quality (twice the credits)"), s.elevenCalidad, true) { s.elevenCalidad = it }
        VocesPorPerfil("ElevenLabs", voces, s::vozEleven, s::ponerVozEleven)
        Dim(Idioma.de("«Probar» la clave carga tus voces. En catalán habla la voz del móvil: ElevenLabs no lo tiene en estos modelos.",
            "«Test» on the key loads your voices. Catalan uses the phone voice: these ElevenLabs models do not speak it."))
    }

    if (r.voz == SitioVoz.INWORLD) {
        VocesPorPerfil("Inworld", vocesInworld, s::vozInworld, s::ponerVozInworld)
        Dim(Idioma.de("«Probar» la clave de Inworld carga las voces; las tuyas salen primero.", "«Test» on the Inworld key loads the voices; yours come first."))
    }

    Section(Idioma.de("Tu coche y su historia", "Your car and its story"), "coche")
    Escribir(Idioma.de("Cómo te llama (se envía a la IA)", "What it calls you (sent to the AI)"), s.conductor, 30) { s.conductor = it }
    Escribir(Idioma.de("Qué coche es (por ejemplo, Tesla Model 3 blanco)", "Which car it is (for example, white Tesla Model 3)"), s.coche, 80) { s.coche = it }
    Escribir(Idioma.de("Su historia (opcional)", "Its story (optional)"), s.historia, 800, lineas = 4) { s.historia = it }
    Dim(Idioma.de("Vacía, cuenta la suya: nació en la Forja y salió hacia coches de todo el mundo.", "Empty, it tells its own: born in the Forge, then sent out to cars all over the world."))

    Section(Idioma.de("Consumo", "Usage"), "consumo")
    val u = remember { s.consumo() }
    Dim(Idioma.de("Hoy: ${u.preguntasHoy} preguntas y ${u.sesionesHoy} charlas en directo · Este mes: ${u.preguntasMes} y ${u.sesionesMes}",
        "Today: ${u.preguntasHoy} questions and ${u.sesionesHoy} live chats · This month: ${u.preguntasMes} and ${u.sesionesMes}"))
    Dim(Idioma.de("ElevenLabs este mes: ${u.caracteresElevenMes} caracteres. El importe exacto lo da cada proveedor.",
        "ElevenLabs this month: ${u.caracteresElevenMes} characters. Each provider shows the exact amount."))
    var maximo by remember { mutableStateOf(s.maximoDiario.toString()) }
    OutlinedTextField(value = maximo, singleLine = true, modifier = Modifier.fillMaxWidth(),
        onValueChange = { v -> maximo = v.filter(Char::isDigit).take(4); maximo.toIntOrNull()?.let { s.maximoDiario = it } },
        label = { Text(Idioma.de("Máximo al día (preguntas; y charlas en directo)", "Daily limit (questions; and live chats)")) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    (MiniPrex.enMarcha?.aviso ?: MiniPrex.enMarcha?.tessie?.error)?.let { Text(Idioma.de("Último aviso: $it", "Last notice: $it"), color = Knight.Amber) }
}

@Composable
private fun Interruptor(texto: String, valor: Boolean, puede: Boolean, cambiar: (Boolean) -> Unit) {
    var v by remember(valor) { mutableStateOf(valor) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(texto, color = if (puede) Knight.Text else Knight.TextDim, modifier = Modifier.weight(1f))
        Switch(checked = v, enabled = puede, onCheckedChange = { v = it; cambiar(it) })
    }
}

/** Una pieza y dónde puede ir. Lo que no se puede elegir todavía (falta la clave o el PC) sale apagado. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> Elegir(que: String, valor: T, opciones: List<Triple<T, String, Boolean>>, cambiar: (T) -> Unit) {
    Column {
        Text(que, color = Knight.Text)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            opciones.forEach { (o, nombre, puede) ->
                OutlinedButton(enabled = puede, onClick = { cambiar(o) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(nombre, maxLines = 1, color = if (o == valor && puede) Knight.Red else Knight.TextDim,
                        fontWeight = if (o == valor && puede) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

/** El PC de casa, si lo hay: la dirección y la contraseña de siempre. La contraseña no se guarda. */
@Composable
private fun EnlacePc(s: MovilSettings, hay: Boolean, cambia: (Boolean) -> Unit) {
    val ambito = rememberCoroutineScope()
    var mensaje by remember { mutableStateOf<String?>(null) }
    Section(Idioma.de("Mi PC (opcional)", "My PC (optional)"), "pc")
    if (hay) {
        Dim(Idioma.de("Enlazado con ${s.origenPc}", "Linked to ${s.origenPc}"))
        TextButton(onClick = { s.olvidarPc(); cambia(false) }) { Text(Idioma.de("Desenlazar", "Unlink"), color = Knight.Amber) }
        return
    }
    var url by remember { mutableStateOf("") }
    var contrasena by remember { mutableStateOf("") }
    var ocupado by remember { mutableStateOf(false) }
    OutlinedTextField(value = url, singleLine = true, modifier = Modifier.fillMaxWidth(), onValueChange = { url = it; mensaje = null },
        label = { Text(Idioma.de("Dirección de KnightCorp OS", "KnightCorp OS address")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    if (url.isNotBlank()) {
        OutlinedTextField(value = contrasena, singleLine = true, modifier = Modifier.fillMaxWidth(), onValueChange = { contrasena = it; mensaje = null },
            label = { Text(Idioma.de("Contraseña", "Password")) }, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Button(enabled = !ocupado && contrasena.isNotEmpty(), onClick = {
            val o = PrexUrl.normalize(url)
            if (o == null) mensaje = Idioma.de("Esa dirección no vale: tiene que ser https", "That address is not valid: it must be https")
            else {
                ocupado = true
                ambito.launch {
                    val x = withContext(Dispatchers.IO) { PrexPairing.pair(o, contrasena.trim(), android.os.Build.MODEL.take(40)) }
                    ocupado = false; contrasena = ""
                    when (x) {
                        is PairingResult.Paired -> { s.guardarPc(o, x.token); MiniPrex.reintentarPc(); cambia(true) }
                        PairingResult.WrongPassword -> mensaje = Idioma.de("Contraseña incorrecta", "Wrong password")
                        PairingResult.DeviceLimit -> mensaje = Idioma.de("Tu PC ya tiene el máximo de móviles", "Your PC already has the maximum number of phones")
                        is PairingResult.TooManyAttempts -> mensaje = Idioma.de("Demasiados intentos; espera ${x.retryAfterSeconds} s", "Too many attempts; wait ${x.retryAfterSeconds} s")
                        is PairingResult.Failed -> mensaje = x.detail
                    }
                }
            }
        }) { Text(Idioma.de("Enlazar", "Link")) }
    }
    Dim(mensaje ?: Idioma.de("Si tienes KnightCorp OS en casa, puede encargarse de las piezas que elijas.", "If you run KnightCorp OS at home, it can take the parts you choose."))
}

/** Una clave: nunca se vuelve a enseñar; solo se cambia, se prueba o se borra. */
@Composable
private fun Clave(quien: String, guia: String, hay: Boolean, nota: String, guardar: (String) -> Boolean, probar: suspend () -> String) {
    val ambito = rememberCoroutineScope()
    var escrita by remember { mutableStateOf("") }
    var mensaje by remember { mutableStateOf<String?>(null) }
    var ocupado by remember { mutableIntStateOf(0) }
    Row(verticalAlignment = Alignment.CenterVertically) { OutlinedTextField(value = escrita, singleLine = true, modifier = Modifier.weight(1f),
        onValueChange = { escrita = it; mensaje = null },
        label = { Text(if (hay) Idioma.de("Clave de $quien: guardada", "$quien key: saved") else Idioma.de("Clave de $quien", "$quien key")) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)); Interrogante(guia) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (escrita.isNotBlank()) Button(onClick = {
            if (guardar(escrita)) { escrita = ""; mensaje = Idioma.de("Guardada", "Saved") }
            else mensaje = Idioma.de("Eso no parece una clave", "That does not look like a key")
        }) { Text(Idioma.de("Guardar", "Save")) }
        if (hay && escrita.isBlank()) {
            Button(enabled = ocupado == 0, onClick = {
                ocupado = 1; mensaje = Idioma.de("Probando…", "Testing…")
                ambito.launch {
                    mensaje = withContext(Dispatchers.IO) {
                        try { probar() } catch (e: NubeError) { e.message }
                        catch (_: IOException) { Idioma.de("Sin conexión con $quien", "No connection to $quien") }
                    }
                    ocupado = 0
                }
            }) { Text(Idioma.de("Probar", "Test")) }
            TextButton(onClick = { guardar(""); mensaje = Idioma.de("Borrada", "Deleted") }) { Text(Idioma.de("Borrar", "Delete"), color = Knight.Amber) }
        }
    }
    Dim(mensaje ?: nota)
}

@Composable
private fun Escribir(que: String, valor: String, maximo: Int, lineas: Int = 1, guardar: (String) -> Unit) {
    var v by remember { mutableStateOf(valor) }
    OutlinedTextField(value = v, singleLine = lineas == 1, minLines = lineas, modifier = Modifier.fillMaxWidth(),
        onValueChange = { v = it.take(maximo); guardar(v) }, label = { Text(que) })
}

/** Qué voz de [quien] pone cada personaje: escrita o elegida de las que ha cargado «Probar». */
@Composable
private fun VocesPorPerfil(quien: String, voces: List<Nube.Voz>, cual: (String) -> String, poner: (String, String) -> Unit) = listOf("prex", "kitt", "karr").forEach { perfil ->
    var id by remember(quien) { mutableStateOf(cual(perfil)) }
    val nombre = voces.firstOrNull { it.id == id }?.nombre
    OutlinedTextField(value = id, singleLine = true, modifier = Modifier.fillMaxWidth(), onValueChange = { id = it; poner(perfil, it) },
        label = { Text(Idioma.de("Voz de ${perfil.uppercase()} (voice ID)", "${perfil.uppercase()}'s voice (voice ID)") + (nombre?.let { " · $it" } ?: "")) })
    voces.filter { it.id != id }.take(12).chunked(3).forEach { fila ->
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            fila.forEach { v -> TextButton(onClick = { id = v.id; poner(perfil, v.id) }) { Text(v.nombre.take(16), color = Knight.TextDim) } }
        }
    }
}
