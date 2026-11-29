// Host test: crash report -> QR payload -> report. Run from CI (see build.yml).
import com.dualstation.CrashQrPayload;

public class CrashQrPayloadTest {
    public static void main(String[] a) throws Exception {
        StringBuilder r = new StringBuilder("Dual-Station crash\nApp: test\nThread: main\n\njava.lang.IllegalStateException: boom\n");
        for (int i = 0; i < 500; i++) r.append("\tat com.example.Frame").append(i).append(".run(Frame.java:").append(i).append(")\n");
        r.append("Caused by: java.lang.NullPointerException: inner\n\tat com.example.Inner.go(Inner.java:1)\n\t... 499 more\n");
        String p = CrashQrPayload.encode(r.toString());
        if (p.length() > CrashQrPayload.MAX_CHARS) throw new AssertionError("payload too long: " + p.length());
        String back = CrashQrPayload.decode(p);
        for (String must : new String[]{"IllegalStateException: boom", "Caused by: java.lang.NullPointerException: inner", "com.example.Frame0.run"})
            if (!back.contains(must)) throw new AssertionError("missing: " + must + "\n" + back);
        System.out.println("ok, " + p.length() + " chars");
    }
}
