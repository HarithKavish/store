package scan;
import android.app.*; import android.content.*; import android.content.pm.PackageInstaller; import android.os.Bundle; import android.util.Log; import java.io.*;
/** Installs the file named in the intent the way Store does: a PackageInstaller session from an ordinary app. */
public class Main extends Activity {
  public void onCreate(Bundle b) { super.onCreate(b); handle(getIntent()); }
  public void onNewIntent(Intent i) { super.onNewIntent(i); handle(i); }
  void handle(Intent i) {
    try {
      if (i.hasExtra("file")) {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        p.setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE);
        int id = pi.createSession(p);
        PackageInstaller.Session s = pi.openSession(id);
        try (InputStream in = new FileInputStream(new File(getExternalFilesDir(null), i.getStringExtra("file"))); OutputStream out = s.openWrite("a", 0, -1)) {
          byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) > 0) out.write(buf, 0, n); s.fsync(out);
        }
        s.commit(PendingIntent.getActivity(this, id, new Intent(this, Main.class).setPackage(getPackageName()), PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
        s.close(); return;
      }
      if (!i.hasExtra(PackageInstaller.EXTRA_STATUS)) return;
      int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, 99);
      if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) { Log.i("SCANINST", "asking"); startActivity((Intent) i.getParcelableExtra(Intent.EXTRA_INTENT)); return; }
      Log.i("SCANINST", "done " + st + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
    } catch (Exception e) { Log.i("SCANINST", "done failed " + e); }
  }
}
