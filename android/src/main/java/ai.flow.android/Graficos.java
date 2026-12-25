package ai.flow.android;

import android.content.res.AssetManager;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Los gráficos, letras y sonidos van dentro del APK (android/build.gradle, «graficos»). La interfaz los lee de la carpeta del
 *  móvil, así que se copian ahí al arrancar: los que falten o hayan cambiado con la versión. */
final class Graficos {
    static final String RAIZ = "selfdrive/assets";

    private Graficos() { }

    static int copiar(AssetManager a, File flowpilot) throws IOException { return copiar(a, RAIZ, new File(flowpilot, RAIZ)); }

    private static int copiar(AssetManager a, String de, File en) throws IOException {
        String[] hijos = a.list(de);
        int n = 0;
        if (hijos != null && hijos.length > 0) {
            if (!en.isDirectory() && !en.mkdirs()) throw new IOException("no se pudo crear " + en);
            for (String h : hijos) n += copiar(a, de + "/" + h, new File(en, h));
            return n;
        }
        try (InputStream i = a.open(de)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] t = new byte[65536];
            for (int k; (k = i.read(t)) > 0; ) o.write(t, 0, k);
            if (en.length() == o.size() && java.util.Arrays.equals(java.nio.file.Files.readAllBytes(en.toPath()), o.toByteArray())) return 0;
            File nuevo = new File(en.getPath() + ".nuevo");
            try (FileOutputStream f = new FileOutputStream(nuevo)) { o.writeTo(f); f.getFD().sync(); }
            if (!nuevo.renameTo(en)) throw new IOException("no se pudo guardar " + en);
            return 1;
        }
    }
}
