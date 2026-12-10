package io.compprov.benchmark;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

/**
 * Size breakdown of the artifacts left by the last benchmark run (largest n, last repetition):
 * raw size, size with insignificant JSON whitespace removed (CompProv pretty-prints its JSON by default,
 * the baselines write compact JSON), and gzip size of the raw file.
 * <p>
 * Usage: {@code ArtifactSizes <artifactsDir> <n>}
 */
public final class ArtifactSizes {

    public static void main(String[] args) throws IOException {
        final Path dir = Path.of(args.length > 0 ? args[0] : "results-1.2.0/artifacts");
        final double n = args.length > 1 ? Double.parseDouble(args[1]) : 250_000;
        System.out.println("| Artifact | Raw MB | Compact-JSON MB | gzip MB | Raw KB / 1k it. | Compact KB / 1k it. | gzip KB / 1k it. |");
        System.out.println("|---|---|---|---|---|---|---|");
        try (var files = Files.list(dir)) {
            for (Path p : files.sorted().toList()) {
                final long raw = Files.size(p);
                final long compact = compactSize(p);
                final long gz = gzipSize(p);
                System.out.printf("| %s | %.1f | %.1f | %.1f | %.0f | %.0f | %.0f |%n", p.getFileName(),
                        raw / 1048576.0, compact / 1048576.0, gz / 1048576.0,
                        raw / 1024.0 / (n / 1000), compact / 1024.0 / (n / 1000), gz / 1024.0 / (n / 1000));
            }
        }
    }

    /** Counts bytes after dropping whitespace that is outside JSON strings. */
    static long compactSize(Path p) throws IOException {
        long count = 0;
        boolean inString = false;
        boolean escaped = false;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(p), 1 << 20)) {
            int c;
            while ((c = in.read()) != -1) {
                if (inString) {
                    count++;
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        inString = false;
                    }
                } else if (c == '"') {
                    inString = true;
                    count++;
                } else if (c == '\n' && p.toString().endsWith(".jsonl")) {
                    count++; // record separator in JSON Lines is significant
                } else if (c != ' ' && c != '\n' && c != '\r' && c != '\t') {
                    count++;
                }
            }
        }
        return count;
    }

    static long gzipSize(Path p) throws IOException {
        final long[] count = {0};
        final OutputStream counter = new OutputStream() {
            @Override
            public void write(int b) {
                count[0]++;
            }

            @Override
            public void write(byte[] b, int off, int len) {
                count[0] += len;
            }
        };
        try (var gz = new GZIPOutputStream(counter, 1 << 16); InputStream in = Files.newInputStream(p)) {
            in.transferTo(gz);
        }
        return count[0];
    }
}
