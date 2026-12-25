package com.castla.mirror.shizuku

/** Lo que llega de fuera (la pantalla del coche) y acaba en una orden de shell con los permisos de Shizuku. */
object ShellArg {
    private val APP = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*(/[A-Za-z0-9_.$]+)?")

    /** ¿Es «paquete» o «paquete/actividad», y nada más? */
    fun esApp(valor: String): Boolean = valor.length <= 512 && APP.matches(valor)

    /** Entre comillas simples de sh: dentro no se interpreta nada. */
    fun comillas(valor: String): String = "'" + valor.replace("'", "'\\''") + "'"
}
