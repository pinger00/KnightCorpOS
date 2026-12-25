package ai.flow.modeld;

import java.io.File;
import java.io.FileReader;

/** Opt-in limit for OpenCV only, read before preparation threads start. Zero preserves library defaults. */
final class OpenCvThreadConfig {
    static int parse(String text) {
        if (text == null) return 0;
        try { int n=Integer.parseInt(text.trim()); return n>=1 && n<=8 ? n : 0; }
        catch (NumberFormatException e) { return 0; }
    }
    static int read(File file) {
        if (!file.isFile()) return 0;
        try (FileReader reader=new FileReader(file)) {
            char[] buffer=new char[32]; int n=reader.read(buffer);
            if (n<1 || reader.read()!=-1) return 0;
            return parse(new String(buffer,0,n));
        } catch (Exception e) { return 0; }
    }
}
