# Castla ProGuard Rules

# NanoHTTPD — uses reflection internally
-keep class fi.iki.elonen.** { *; }

# Shizuku — AIDL + reflection-based service
-keep class com.castla.mirror.shizuku.IPrivilegedService { *; }
-keep class com.castla.mirror.shizuku.IPrivilegedService$* { *; }
-keep class com.castla.mirror.shizuku.PrivilegedService { *; }

# ZXing QR code
-keep class com.google.zxing.** { *; }

# Shizuku SDK
-keep class rikka.shizuku.** { *; }

# Keep AIDL-generated Stub/Proxy
-keep class * extends android.os.IInterface { *; }
-keep class * extends android.os.Binder { *; }

# Strip debug logs in release
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}

# Vosk: JNA llama a la librería nativa por reflexión.
-keep class com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**

# (1.0.5): R8 dio por hecho que VoiceboxWeb.Host solo lo implementa VoiceboxActivity y metió un cast en
# webView.post { host.onSinRed(...) }; con la copia del Tesla (VoiceboxCast / PrexCastService) la app se cerraba.
-keep,allowobfuscation interface com.castla.mirror.prex.VoiceboxWeb$Host { *; }
-keep,allowobfuscation class * implements com.castla.mirror.prex.VoiceboxWeb$Host { *; }

# La librería de voz busca estas clases y sus campos por el nombre: renombradas, cierra la app.
-keep class com.k2fsa.sherpa.onnx.** { *; }
