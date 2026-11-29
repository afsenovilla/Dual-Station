// SPDX-License-Identifier: GPL-3.0-or-later
package com.dualstation;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Crash report -> QR text and back. Plain Java (no Android), so it is unit-tested on the host.
 *
 * Format: "DS1:" + base64(raw DEFLATE of the UTF-8 report). The report is first trimmed to its useful part
 * (header + exception lines + the first frames of each "Caused by"), then shortened further until the
 * payload fits {@link #MAX_CHARS}, which keeps the QR at a density a phone photo of a TV can still decode.
 */
public final class CrashQrPayload {
    public static final String PREFIX = "DS1:";
    public static final int MAX_CHARS = 1800; // ~ QR version 30-ish at ECC L in byte mode

    public static String encode(String report) {
        String text = trim(report, 60, 8);
        for (int frames = 8; ; frames = Math.max(1, frames - 2)) {
            String p = PREFIX + Base64.getEncoder().encodeToString(deflate(text));
            if (p.length() <= MAX_CHARS) return p;
            if (frames == 1) {
                // Still too big: cut the tail.
                int cut = text.length() * MAX_CHARS / p.length() - 40;
                text = text.substring(0, Math.max(200, cut)) + "\n…[truncated]";
                p = PREFIX + Base64.getEncoder().encodeToString(deflate(text));
                if (p.length() <= MAX_CHARS) return p;
            } else {
                text = trim(report, 60, frames);
            }
        }
    }

    /** Payload without any trimming, or null if it would not fit {@link #MAX_CHARS}. */
    public static String encodeExact(String text) {
        String p = PREFIX + Base64.getEncoder().encodeToString(deflate(text));
        return p.length() <= MAX_CHARS ? p : null;
    }

    public static String decode(String payload) throws Exception {
        if (!payload.startsWith(PREFIX)) throw new IllegalArgumentException("not a Dual-Station crash QR");
        byte[] z = Base64.getDecoder().decode(payload.substring(PREFIX.length()).trim());
        Inflater inf = new Inflater(true);
        inf.setInput(z);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!inf.finished()) {
            int n = inf.inflate(buf);
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
            out.write(buf, 0, n);
        }
        inf.end();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Keeps non-"at" lines, and at most framesPerBlock "at ..." lines after each exception/cause line. */
    static String trim(String report, int maxHeaderLines, int framesPerBlock) {
        StringBuilder b = new StringBuilder();
        int frames = 0, header = 0;
        for (String line : report.split("\n")) {
            String t = line.trim();
            if (t.startsWith("at ")) {
                if (frames++ < framesPerBlock) b.append("  ").append(t.substring(3)).append('\n');
                else if (frames == framesPerBlock + 1) b.append("  …\n");
            } else if (t.startsWith("... ") && t.endsWith(" more")) {
                // drop
            } else {
                frames = 0;
                if (t.isEmpty() || header++ > maxHeaderLines && !t.contains("Exception") && !t.contains("Error")
                        && !t.startsWith("Caused by")) continue;
                b.append(t).append('\n');
            }
        }
        return b.toString();
    }

    private static byte[] deflate(String s) {
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION, true);
        d.setInput(s.getBytes(StandardCharsets.UTF_8));
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return out.toByteArray();
    }

    private CrashQrPayload() {}
}
