plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
}

// Sin estas piezas la app compilaba igual, pero coja y sin decirlo. Las trae herramientas/piezas.sh.
// Quien la quiera así a propósito: -PsinPiezas
gradle.taskGraph.whenReady {
    if (project.hasProperty("sinPiezas") || allTasks.none { it.path in setOf(":app:packageRelease", ":app:packageDebug", ":app:packageReleaseBundle") }) return@whenReady
    val faltan = listOf(
        "app/src/main/assets/vosk-es/uuid" to "voz sin conexión",
        "app/src/main/jniLibs/arm64-v8a/libcloudflared.so" to "túnel",
        "../server/app/templates/index.html" to "pantallas del voicebox (rama knightos-server, en ../server)",
    ).filterNot { rootProject.file(it.first).isFile }
    if (faltan.isNotEmpty()) throw GradleException("Faltan piezas de la app: ${faltan.joinToString { it.second }}. Ejecuta herramientas/piezas.sh")
}
