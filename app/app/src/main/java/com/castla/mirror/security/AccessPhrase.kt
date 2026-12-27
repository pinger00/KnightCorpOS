package com.castla.mirror.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedAccessPhrase(val encrypted: String, val words: List<String>)

/** Creates and keeps Castla's access phrase encrypted with an Android Keystore AES key. */
object AccessPhrase {
    private const val KEY_ALIAS = "castla_web_access_phrase_v1"
    private val random = SecureRandom()

    // Short, visually distinct Spanish words. Phrase entropy comes from choosing 8 distinct words.
    private val wordPool = """
        abeja abrazo abril acero actriz adulto agenda agua aguila aire alarma album aldea alegria alfombra algodon alianza alimento almeja almendra almacen amigo ancla angel animal anillo anuncio apetito apoyo arbol arena archivo aroma artista asado asunto atajo atleta aurora avion ayuda azucar baile balanza ballena banco bandera banjo barco barrera barrio baston bateria bebida belleza beso biblioteca bicicleta billete biologo bloque bolsa botella boton brazo brillo bruja burbuja caballo cabeza cable cacao cadena cafe caja calculo calendario calidad calle calma camisa camino campana campo canal canasta cangrejo canica cancion canela carga caricia carne carpeta carrera carta casa cascada casco castillo cebolla celeste centro cereza cero chapa charco chico cielo ciencia cinta circulo ciudad clavel clima cocina codigo cohete colina color cometa comida comino compra conejo consejo consola coral corona correo corte cosecha cristal cuadro cuerpo cuento cuchara cultura cumbre cuna curva damasco danza debate decada dedo deporte deseo detalle diamante dibujo dinero disco disfraz domingo distrito doctor delfin destino dia dialogo dibujo diploma direccion disco distancia doctor domingo dragon duende duda dulce edad edicion edificio efecto ejemplo elefante energia equipo error escuela espacio espada espejo esfera espuma esquina estrella estudio evento excusa fabrica familia faro fase favor fecha fiesta figura filtro firma flecha flor flota fuego fuente fuerza futuro galaxia galleta gallina gancho garaje jardin gemelo girasol globo golondrina goma gorra grano grupo guante guerra guitarra gusano habitacion hada harina hielo historia hoja hogar hombro hormiga hotel huella humo idea idioma iglesia imagen imán invierno isla jabon jardin jarra jaula jefe jirafa joya juez juguete julio jueves kilo koala laberinto ladrillo laguna lampara lana lapiz lata lectura leyenda libertad libro limon linterna lista llave lluvia lobo logro luna madera maestro maleta manzana mapa maquina mar marea marina mascara mate media melodia mensaje mercado mesa metal metro miel milagro minuto moneda montaña motor museo musica misterio naranja nave neblina negocio nervio noticia nubes numero oceano oficina oliva olvido opera orilla oro oso otoño oveja oxigeno padre pagina paisaje palmera palo pan panda papel parque parte pasillo pato pausa payaso pecho piedra piel pimienta pintura planeta playa pluma poema policia polvo puente puerta pulsera queso quieto quimica quince radio raiz rana receta recuerdo refugio regla reloj remo repollo retrato revista rincon rio riqueza robot roca rosa rueda ruido sabana sabio sabor sala sandia sangre secreto semilla sendero sonrisa sonido suerte tabla taller tambor tanque tarjeta tarea teclado techo telefono templo tenedor tesoro tigre tijera tomate torre tortuga trabajo tren trueno tunel turno universo uva vaca valiente valle vapor vaso vecino vehiculo vela verano vestido viaje vidrio viento viernes vigilante violin visita volcán vuelo yegua yogur zafiro zapato zona zorro
    """.trimIndent().split(Regex("\\s+")).filter { it.isNotBlank() }.distinct()

    fun create(): SavedAccessPhrase {
        val words = generatePhrase()
        val phrase = words.joinToString(" ")
        val bytes = phrase.toByteArray(StandardCharsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.iv + cipher.doFinal(bytes)
        return SavedAccessPhrase(Base64.getEncoder().encodeToString(encrypted), words)
    }

    fun read(encryptedPhrase: String): List<String> {
        val bytes = Base64.getDecoder().decode(encryptedPhrase)
        require(bytes.size > 12) { "Invalid encrypted Castla phrase" }
        val iv = bytes.copyOfRange(0, 12)
        val cipherText = bytes.copyOfRange(12, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        val phrase = String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)
        return phrase.split(' ').also { require(it.size == 8 && it.all(String::isNotBlank)) }
    }

    fun generatePhrase(): List<String> {
        require(wordPool.size >= 256) { "Access phrase word pool is too small" }
        val available = wordPool.toMutableList()
        return List(8) { available.removeAt(random.nextInt(available.size)) }
    }

    fun challengeWordPool(): List<String> = wordPool

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
