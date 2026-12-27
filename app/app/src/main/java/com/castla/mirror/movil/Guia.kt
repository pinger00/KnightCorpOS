package com.castla.mirror.movil

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.castla.mirror.prex.Dim
import com.castla.mirror.prex.Idioma
import com.castla.mirror.prex.Knight

/** Un paso: qué hay que hacer y, si se hace en otro sitio, el botón que lleva justo allí. */
class Paso(val texto: String, val boton: String? = null, val ir: String? = null)

/** La guía de una sección de los ajustes, para quien no ha hecho esto nunca: un paso, una cosa, y su enlace al lado. */
class Guia(val titulo: String, val nota: String, val pasos: List<Paso>) {
    companion object {
        private fun t(es: String, en: String) = Idioma.de(es, en)
        private fun p(es: String, en: String) = Paso(t(es, en))
        private fun p(es: String, en: String, botonEs: String, botonEn: String, ir: String) = Paso(t(es, en), t(botonEs, botonEn), ir)

        // Pantallas del propio Android
        const val BLUETOOTH = "android.settings.BLUETOOTH_SETTINGS"
        const val COMPARTIR = "android.settings.TETHER_SETTINGS"
        private const val TAILSCALE = "https://play.google.com/store/apps/details?id=com.tailscale.ipn"

        private val QUE_ES get() = t("Una clave es como una contraseña larga. No se la des a nadie.", "A key is like a long password. Never share it.")
        private fun pegar(cual: String) = p("Vuelve a esta app y cierra esta guía. Deja el dedo sobre el recuadro «Clave de $cual», toca «Pegar» y luego «Guardar».",
            "Come back to this app and close this guide. Hold your finger on the «$cual key» box, tap «Paste» and then «Save».")
        private val PROBAR get() = p("Toca «Probar». Si dice «La clave funciona», ya está.", "Tap «Test». If it says «The key works», you are done.")

        fun todas(): Map<String, Guia> = mapOf(
            "inicio" to Guia(t("Por dónde empezar", "Where to start"), t("Solo necesitas una cosa: una clave de Groq, que es gratis. Todo lo demás es opcional.", "You only need one thing: a Groq key, which is free. Everything else is optional."), listOf(
                p("Busca más abajo «Clave de Groq», toca su «?» y sigue los pasos. Son unos minutos.", "Find «Groq key» below, tap its «?» and follow the steps. It takes a few minutes."),
                p("Vuelve atrás a la pantalla de las luces y toca el botón del altavoz. Ya puedes hablarle.", "Go back to the screen with the lights and tap the speaker button. Now you can talk to it."),
                p("Para cambiar de voz: toca ALT y, antes de 3 segundos, el altavoz.", "To change the voice: tap ALT and, within 3 seconds, the speaker."),
                p("Para cambiar de personaje (PREX, KITT o KARR): toca ALT y luego OIL PRESS.", "To change the character (PREX, KITT or KARR): tap ALT and then OIL PRESS."))),
            "groq" to Guia(t("Clave de Groq", "Groq key"), t("Gratis, para mayores de 18. Es lo que te entiende y te contesta. ", "Free, 18 or older. It understands you and answers. ") + QUE_ES, listOf(
                p("Crea tu cuenta, o entra si ya la tienes.", "Create your account, or sign in if you have one.", "Abrir Groq", "Open Groq", "https://console.groq.com/login"),
                p("Abre la página de claves y toca «Create API Key». Ponle un nombre, por ejemplo Coche.", "Open the keys page and tap «Create API Key». Give it a name, for example Car.", "Abrir mis claves", "Open my keys", "https://console.groq.com/keys"),
                p("Copia la clave que aparece. Hazlo ahora: después ya no se ve entera.", "Copy the key that appears. Do it now: later it is not shown in full."),
                pegar("Groq"), PROBAR,
                p("Tiene un tope de uso al día. Si se acaba, vuelve a funcionar más tarde. Aquí ves el tuyo.", "It has a daily usage cap. If it runs out, it works again later. See yours here.", "Ver mi tope", "See my cap", "https://console.groq.com/settings/limits"))),
            "openai" to Guia(t("Clave de OpenAI", "OpenAI key"), t("De pago por uso. Añade hablar en directo y una voz más natural. ", "Pay for what you use. It adds live talk and a more natural voice. ") + QUE_ES, listOf(
                p("Crea tu cuenta, o entra si ya la tienes. Te pedirá un número de móvil.", "Create your account, or sign in if you have one. It asks for a mobile number.", "Abrir OpenAI", "Open OpenAI", "https://platform.openai.com/signup"),
                p("Pon dinero: el mínimo son 5 $. Antes de aceptar, apaga «auto-reload» (recarga automática), que viene encendida. Así no te cobra más por su cuenta.",
                    "Add money: the minimum is $5. Before you accept, turn off «auto-reload», which is on by default. That way it will not charge you again on its own.", "Abrir pagos", "Open billing", "https://platform.openai.com/account/billing"),
                p("Abre la página de claves, crea una y cópiala. Hazlo ahora: solo se enseña una vez.", "Open the keys page, create one and copy it. Do it now: it is shown only once.", "Abrir mis claves", "Open my keys", "https://platform.openai.com/api-keys"),
                pegar("OpenAI"), PROBAR,
                p("Pagar ChatGPT no sirve para esto: va aparte.", "Paying for ChatGPT does not cover this: it is separate."))),
            "grok" to Guia(t("Clave de Grok", "Grok key"), t("El de Elon Musk (xAI), de pago por uso. No es el mismo que Groq, que es gratis. ", "Elon Musk's (xAI), pay for what you use. Not the same as Groq, which is free. ") + QUE_ES, listOf(
                p("Crea tu cuenta de xAI.", "Create your xAI account.", "Abrir xAI", "Open xAI", "https://console.x.ai/login?mode=sign-up"),
                p("Pon saldo. Si ves la recarga automática («auto top-up»), déjala apagada.", "Add credit. If you see «auto top-up», leave it off.", "Abrir pagos", "Open billing", "https://console.x.ai/team/default/billing"),
                p("Abre la página de claves, crea una y cópiala.", "Open the keys page, create one and copy it.", "Abrir mis claves", "Open my keys", "https://console.x.ai/team/default/api-keys"),
                pegar("Grok"), PROBAR,
                p("Más abajo, en «Oído» y en «Cerebro», toca «Grok».", "Further down, in «Hearing» and in «Brain», tap «Grok»."))),
            "eleven" to Guia(t("Clave de ElevenLabs", "ElevenLabs key"), t("Opcional: para que hable con una voz tuya. Copiar una voz necesita un plan de pago. ", "Optional: to speak with a voice of yours. Copying a voice needs a paid plan. ") + QUE_ES, listOf(
                p("Crea tu cuenta.", "Create your account.", "Abrir ElevenLabs", "Open ElevenLabs", "https://elevenlabs.io/app/sign-up"),
                p("Toca +, elige «Instant Voice Clone» y sube 1 o 2 minutos de voz limpia, sin música. Tienes que tener permiso de esa persona.",
                    "Tap +, choose «Instant Voice Clone» and upload 1 or 2 minutes of clean voice, without music. You need that person's permission.", "Abrir mis voces", "Open my voices", "https://elevenlabs.io/app/voice-lab"),
                p("Crea una clave con permiso para texto a voz y para ver las voces, y cópiala.", "Create a key allowed to use text to speech and view voices, and copy it.", "Abrir mis claves", "Open my keys", "https://elevenlabs.io/app/settings/api-keys"),
                pegar("ElevenLabs"),
                p("Más abajo, en «Voz», toca «ElevenLabs». Luego toca «Probar» en la clave y elige tu voz en la lista.", "Further down, in «Voice», tap «ElevenLabs». Then tap «Test» on the key and pick your voice from the list."))),
            "inworld" to Guia(t("Clave de Inworld", "Inworld key"), t("Opcional: copia una voz y que hable con ella. Gratis hasta 5 voces y unos 70 minutos, para mayores de 18. ", "Optional: copy a voice and have it speak with it. Free for up to 5 voices and about 70 minutes, 18 or older. ") + QUE_ES, listOf(
                p("Crea tu cuenta, o entra. No hace falta poner tarjeta: así no te pueden cobrar.", "Create your account, or sign in. No card is needed: that way you cannot be charged.", "Abrir Inworld", "Open Inworld", "https://platform.inworld.ai"),
                p("Toca «Create Voice», «Clone» y «Upload or record audio». Sube o graba hasta 30 segundos de voz limpia, sin música, y elige español. Inworld solo admite voces que tengas derecho a usar: la tuya o la de alguien que te dé permiso. Si no, puede cerrarte la cuenta.", "Tap «Create Voice», «Clone» and «Upload or record audio». Upload or record up to 30 seconds of clean voice, without music, and choose its language. Inworld only allows voices you have the right to use: yours, or someone's who gives you permission. Otherwise it may close your account."),
                p("Toca «Create Inworld API key» y copia la clave. Solo se enseña una vez.", "Tap «Create Inworld API key» and copy the key. It is shown only once.", "Abrir mis claves", "Open my keys", "https://platform.inworld.ai/api-keys"),
                pegar("Inworld"),
                p("Más abajo, en «Voz», toca «Inworld». Luego toca «Probar» en la clave y elige tu voz para PREX, KITT o KARR.", "Further down, in «Voice», tap «Inworld». Then tap «Test» on the key and pick your voice for PREX, KITT or KARR."))),
            "coche" to Guia(t("Tu coche y su historia", "Your car and its story"), t("Para que PREX, KITT y KARR hablen de tu coche y no de otro.", "So PREX, KITT and KARR talk about your car and not another one."), listOf(
                p("Escribe cómo quieres que te llame.", "Type what you want it to call you."),
                p("Escribe qué coche es: marca, modelo y, si quieres, color y año.", "Type which car it is: make, model and, if you like, colour and year."),
                p("Si quieres, inventa su historia: de dónde viene y cómo llegó a tu coche. Si lo dejas vacío, cuenta la de la Forja.", "If you like, make up its story: where it comes from and how it got to your car. Leave it empty and it tells the Forge's."),
                p("No pongas datos privados: lo que escribas se envía a la IA que hayas elegido.", "Do not enter private details: what you type is sent to the AI you chose."))),
            "tessie" to Guia(t("Clave de Tessie", "Tessie key"), t("Opcional: para que sepa la batería, la carga, las temperaturas y las puertas de tu Tesla. ", "Optional: so it knows your Tesla's battery, charging, temperatures and doors. ") + QUE_ES, listOf(
                p("Crea tu cuenta de Tessie y añade tu coche.", "Create your Tessie account and add your car.", "Abrir Tessie", "Open Tessie", "https://dash.tessie.com"),
                p("Toca «Generate Access Token» y copia lo que sale.", "Tap «Generate Access Token» and copy the result.", "Abrir mi clave", "Open my key", "https://dash.tessie.com/settings/api"),
                pegar("Tessie"),
                p("Toca «Probar». Tiene que salir el nombre de tu coche.", "Tap «Test». Your car's name should appear."),
                p("¿Quieres pedirle que ponga el clima, cargue o cierre el coche? Enciende «Órdenes al coche». Nunca abre las puertas.", "Want to ask it to turn on the climate, charge or lock the car? Turn on «Orders to the car». It never opens the doors."))),
            "pc" to Guia(t("Mi PC", "My PC"), t("Opcional. Solo si tienes KnightCorp OS instalado en un ordenador. Si no, sáltatelo.", "Optional. Only if you have KnightCorp OS installed on a computer. Otherwise, skip it."), listOf(
                p("¿Lo quieres instalar? Aquí se explica.", "Want to install it? It is explained here.", "Ver cómo se instala", "See how to install it", "https://www.knightcorp.fyi"),
                p("Escribe la dirección de tu KnightCorp OS (empieza por https://) y tu contraseña, y toca «Enlazar».", "Type the address of your KnightCorp OS (it starts with https://) and your password, and tap «Link»."),
                p("Más abajo, en «Dónde está cada cosa», toca «Mi PC» en lo que quieras que haga.", "Further down, in «Where each part runs», tap «My PC» for whatever you want it to do."),
                p("El ordenador tiene que estar encendido. Si no contesta, sigue el móvil.", "The computer must be on. If it does not answer, the phone carries on."))),
            "reparto" to Guia(t("Dónde está cada cosa", "Where each part runs"), t("Quién te oye, quién piensa y quién habla. Si un botón está apagado, le falta su clave.", "Who hears you, who thinks and who speaks. If a button is greyed out, its key is missing."), listOf(
                p("Gratis: «Groq» en «Oído» y en «Cerebro», y «Incluida» en «Voz».", "Free: «Groq» in «Hearing» and «Brain», and «Built-in» in «Voice»."),
                p("Con una voz copiada: «Inworld» en «Voz», gratis hasta su tope. Con «OpenAI» cuesta dinero cada vez que habla.", "With a copied voice: «Inworld» in «Voice», free up to its cap. With «OpenAI» it costs money each time it speaks."),
                p("Como una conversación de verdad: «En directo con OpenAI». Es lo más caro.", "Like a real conversation: «Live with OpenAI». It is the most expensive."))),
            "consumo" to Guia(t("Consumo", "Usage"), t("Cuánto has usado, contado por el móvil. El dinero exacto está en la web de cada servicio.", "How much you have used, counted by the phone. The exact cost is on each service's site."), listOf(
                p("«Máximo al día» es tu freno: al llegar a ese número deja de preguntar hasta mañana.", "«Daily limit» is your brake: at that number it stops asking until tomorrow."),
                p("Lo gastado en OpenAI.", "Spent on OpenAI.", "Ver mi gasto en OpenAI", "See my OpenAI usage", "https://platform.openai.com/usage"))),
            "tesla" to Guia(t("Verlo en la pantalla del Tesla", "See it on the Tesla screen"), t("Opcional. Hazlo con el coche aparcado.", "Optional. Do it with the car parked."), listOf(
                p("Instala la app Tailscale en este móvil. Ábrela, toca «Get Started», entra con tu cuenta de Google y déjala encendida. Sirve para que el coche encuentre al móvil.",
                    "Install the Tailscale app on this phone. Open it, tap «Get Started», sign in with your Google account and leave it on. It lets the car find the phone.", "Instalar Tailscale", "Install Tailscale", TAILSCALE),
                p("Cierra esta guía y toca «Generar frase». Son las palabras que te pedirá el coche.", "Close this guide and generate the phrase. The car will ask you for those words."),
                p("Enciende «Punto de acceso wifi»: el móvil dará internet al coche.", "Turn on «Wi-Fi hotspot»: the phone will give internet to the car.", "Abrir compartir internet", "Open hotspot settings", COMPARTIR),
                p("En el coche, toca el icono de wifi y elige la de tu móvil.", "In the car, tap the Wi-Fi icon and choose your phone's."),
                p("En la pantalla de las luces, toca «Enviar al Tesla». Aparece una dirección.", "On the screen with the lights, tap «Send to the Tesla». An address appears."),
                p("En el coche, abre el navegador, escribe esa dirección y toca las palabras de tu frase.", "In the car, open the browser, type that address and tap the words of your phrase."))),
            "tunel" to Guia(t("Túnel de Cloudflare", "Cloudflare tunnel"), t("Difícil. Solo si tu Tesla no abre la dirección normal. Hace falta una web propia (un dominio) en Cloudflare; si no sabes qué es, pide ayuda a alguien.", "Hard. Only if your Tesla does not open the normal address. You need your own domain on Cloudflare; if you do not know what that is, ask someone for help."), listOf(
                p("Toca «Create a tunnel» y ponle un nombre. De la orden que enseña, copia solo lo que va detrás de --token.", "Tap «Create a tunnel» and name it. From the command shown, copy only what comes after --token.", "Abrir Cloudflare", "Open Cloudflare", "https://dash.cloudflare.com/?to=/:account/tunnels"),
                p("En el túnel, abre «Routes», «Add route», «Published application». Elige tu dominio y, en «Service URL», pon la dirección http://localhost:… que sale al final de esta sección.", "In the tunnel, open «Routes», «Add route», «Published application». Choose your domain and, in «Service URL», enter the http://localhost:… address at the end of this section."),
                p("Vuelve aquí, pega el token, guárdalo y enciende el túnel.", "Come back here, paste the token, save it and turn the tunnel on."),
                p("Escribe tu dirección (https://…) en «URL pública del Tesla», en la sección de arriba. Es la que abrirás en el coche.", "Type your address (https://…) in the Tesla public URL, in the section above. That is the one to open in the car."),
                p("Los pasos de Cloudflare, con más detalle (en inglés).", "Cloudflare's steps in more detail.", "Ver la guía de Cloudflare", "See Cloudflare's guide", "https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/get-started/create-remote-tunnel/"))),
            "aspecto" to Guia(t("Apariencia", "Appearance"), t("Los colores de la pantalla de las luces.", "The colours of the screen with the lights."), listOf(
                p("«Coche» es azul y «KITT» es rojo. El personaje no cambia: para eso, ALT y luego OIL PRESS.", "«Coche» is blue and «KITT» is red. The character stays the same: to change it, ALT and then OIL PRESS."))),
            "fuel" to Guia(t("Sonido de FUEL", "FUEL sound"), t("Lo que suena al tocar FUEL.", "What you hear when you tap FUEL."), listOf(
                p("Elige turbina o V8. También con ALT y luego FUEL.", "Choose turbine or V8. Also with ALT and then FUEL."))),
            "video" to Guia(t("Vídeo", "Video"), t("Cómo se ve en el Tesla. De serie va bien.", "How it looks on the Tesla. The defaults are fine."), listOf(
                p("Si va a saltos o gasta muchos datos, baja primero los fotogramas y luego la resolución.", "If it stutters or uses too much data, lower the frame rate first and then the resolution."),
                p("Para que se note, para el envío y toca otra vez «Enviar al Tesla».", "To apply it, stop sending and tap «Send to the Tesla» again."))),
            "obd" to Guia(t("Datos del coche", "Car data"), t("Opcional: velocidad, motor y batería al instante. Hace falta un adaptador OBD Bluetooth, un aparatito que se enchufa al coche.", "Optional: instant speed, motor and battery. You need a Bluetooth OBD adapter, a small device that plugs into the car."), listOf(
                p("Enchufa el adaptador al coche y emparéjalo con el móvil.", "Plug the adapter into the car and pair it with the phone.", "Abrir Bluetooth", "Open Bluetooth", BLUETOOTH),
                p("Vuelve aquí y enciende los paneles y «Leer el adaptador OBD».", "Come back here and turn on the panels and the OBD adapter."),
                p("Escribe el nombre del adaptador tal como sale en Bluetooth.", "Type the adapter's name exactly as it appears in Bluetooth."),
                p("Si usas Scan My Tesla, ciérrala: no pueden usar el adaptador las dos a la vez.", "If you use Scan My Tesla, close it: both apps cannot use the adapter at once."))),
            "avanzado" to Guia(t("Avanzado", "Advanced"), t("Para pasar los ajustes a otro móvil.", "To move the settings to another phone."), listOf(
                p("Toca «Exportar» y manda el fichero al otro móvil. Allí, toca «Importar». Las claves no van dentro: hay que ponerlas otra vez.", "Tap «Export» and send the file to the other phone. There, tap «Import». The keys are not included: enter them again."))),
        )
    }
}

/** El «?» de una sección: abre su guía encima de los ajustes. */
@Composable
internal fun Interrogante(cual: String) {
    val g = remember(cual) { Guia.todas()[cual] } ?: return
    var ver by remember { mutableStateOf(false) }
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = g.titulo) { ver = true }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(28.dp).border(1.5.dp, AZUL, CircleShape), contentAlignment = Alignment.Center) {
            Text("?", color = AZUL, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
    if (!ver) return
    val c = LocalContext.current
    Dialog(onDismissRequest = { ver = false }) {
        Column(Modifier.background(Knight.Panel).border(1.dp, AZUL).padding(18.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(g.titulo, color = Knight.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Dim(g.nota)
            g.pasos.forEachIndexed { i, p ->
                Text(if (g.pasos.size > 1) "${i + 1}. ${p.texto}" else p.texto, color = Knight.Text, fontSize = 16.sp)
                if (p.ir != null) OutlinedButton(onClick = { abrir(c, p.ir) }) { Text("${p.boton} ↗", color = AZUL, fontWeight = FontWeight.Bold) }
            }
            TextButton(onClick = { ver = false }) { Text(Idioma.de("Cerrar", "Close"), color = Knight.TextDim) }
        }
    }
}

/** Una web en el navegador o una pantalla de Android; si ese móvil no la tiene, sus ajustes de red. */
private fun abrir(c: android.content.Context, ir: String) {
    val intentos = if (ir.startsWith("https://")) listOf(Intent(Intent.ACTION_VIEW, Uri.parse(ir)))
        else listOf(Intent(ir), Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS), Intent(android.provider.Settings.ACTION_SETTINGS))
    for (i in intentos) try { c.startActivity(i); return } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}
    Toast.makeText(c, ir, Toast.LENGTH_LONG).show()
}

private val AZUL = androidx.compose.ui.graphics.Color(0xFF6EC8F5)
