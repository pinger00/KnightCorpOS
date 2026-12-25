package ai.flow.common;
import java.io.File;
import java.io.IOException;
/** Keep generated diagnostic images out of media galleries. Never deletes image data. */
public final class DiagnosticMediaDirectory {
 private DiagnosticMediaDirectory() {}
 public static void ensure(File root) throws IOException {
  if(!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot create diagnostics directory");
  File marker=new File(root,".nomedia");
  if(!marker.isFile() && !marker.createNewFile()) throw new IOException("Cannot create diagnostics media marker");
  if(!marker.isFile()) throw new IOException("Invalid diagnostics media marker");
 }
}
