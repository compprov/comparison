package io.compprov.benchmark;

import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs every {@link PiVariant} on the same (n, seed) grid and reports per-1k-iteration capture time,
 * capture+persist time, artifact size and overhead relative to native execution.
 * <p>
 * Usage: {@code java -jar compprov-comparison.jar [nList] [repetitions] [outDir]}
 * e.g. {@code 10000,50000,100000,150000,200000,250000 5 results}
 */
public final class ComparativeBenchmark {

    private static final String USAGE = """
            Usage: java -Xms8g -Xmx14g -jar compprov-comparison.jar [nList] [repetitions] [outDir]

              nList        comma-separated problem sizes   (default: 10000,50000,100000,150000,200000,250000)
              repetitions  runs per size and variant       (default: 5)
              outDir       output folder                   (default: results)

            Without arguments it runs the manuscript's configuration (about an hour, ~6 GB of artifacts).
            Writes raw.tsv (every run) and summary.md (median table) to outDir; progress goes to stderr.
            """;

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && (args[0].equals("-h") || args[0].equals("--help"))) {
            System.out.print(USAGE);
            return;
        }
        final int[] ns = Arrays.stream((args.length > 0 ? args[0] : "10000,50000,100000,150000,200000,250000")
                .split(",")).mapToInt(Integer::parseInt).toArray();
        final int reps = args.length > 1 ? Integer.parseInt(args[1]) : 5;
        final Path outDir = Path.of(args.length > 2 ? args[2] : "results");
        Files.createDirectories(outDir);
        final Path artifacts = Files.createDirectories(outDir.resolve("artifacts"));

        final List<PiVariant> variants = List.of(
                new NativePi(),
                new CompProvPi(false, CompProvPi.Format.PRETTY),
                new CompProvPi(false, CompProvPi.Format.MINIFIED),
                new CompProvPi(false, CompProvPi.Format.GZIP),
                new CompProvPi(true, CompProvPi.Format.PRETTY),
                new CompProvPi(true, CompProvPi.Format.MINIFIED),
                new CompProvPi(true, CompProvPi.Format.GZIP),
                new ManualLogPi(),
                new ProvToolboxPi(),
                new OpenTelemetryPi());

        // 1. replay check: only CompProv can re-derive the result from its artifact alone
        replayCheck(artifacts);

        // 2. warm-up (JIT, class loading)
        System.err.println("warm-up...");
        for (int w = 0; w < 3; w++) {
            for (var v : variants) {
                v.run(20_000, 42, artifacts);
            }
        }

        // 3. measurement; variant order rotates each repetition to spread any drift evenly
        final var raw = new ArrayList<Row>();
        try (var tsv = new PrintStream(Files.newOutputStream(outDir.resolve("raw.tsv")), true, StandardCharsets.UTF_8)) {
            tsv.println("variant\tn\trep\tcapture_ms\ttotal_ms\tartifact_bytes\trecords\testimate");
            for (int n : ns) {
                for (int rep = 0; rep < reps; rep++) {
                    final long seed = 1_000L * n + rep;
                    BigDecimal reference = null;
                    for (int k = 0; k < variants.size(); k++) {
                        final var v = variants.get((k + rep) % variants.size());
                        quiesce();
                        final var r = v.run(n, seed, artifacts);
                        if (reference == null) {
                            reference = r.estimate();
                        } else if (reference.compareTo(r.estimate()) != 0) {
                            throw new IllegalStateException("%s computed %s, expected %s (n=%d)"
                                    .formatted(v.name(), r.estimate(), reference, n));
                        }
                        final var row = new Row(v.name(), n, rep, r);
                        raw.add(row);
                        tsv.printf("%s\t%d\t%d\t%.3f\t%.3f\t%d\t%d\t%s%n", v.name(), n, rep,
                                r.captureNanos() / 1e6, r.totalNanos() / 1e6, r.artifactBytes(), r.records(), r.estimate());
                        System.err.printf("n=%-7d rep=%d %-16s capture=%9.1f ms total=%9.1f ms size=%,d B%n",
                                n, rep, v.name(), r.captureNanos() / 1e6, r.totalNanos() / 1e6, r.artifactBytes());
                    }
                }
            }
        }

        // 4. summary
        final String summary = summarize(variants, raw);
        System.out.println(summary);
        Files.writeString(outDir.resolve("summary.md"), summary, StandardCharsets.UTF_8);
    }

    private static void replayCheck(Path artifacts) throws Exception {
        for (boolean folded : new boolean[]{false, true}) {
          for (var format : CompProvPi.Format.values()) {
            final var v = new CompProvPi(folded, format);
            final var r = v.run(10_000, 7, artifacts);
            final var env = CompProvPi.ENVIRONMENT;
            final byte[] bytes = Files.readAllBytes(v.artifactPath(artifacts));
            final var snapshot = format == CompProvPi.Format.GZIP ? env.fromGzip(bytes) : env.fromJson(bytes);
            final long t0 = System.nanoTime();
            final var replayed = (BigDecimal) env.compute(snapshot).findSingleVariable("estimated Pi").getValue();
            final long t = System.nanoTime() - t0;
            if (replayed.compareTo(r.estimate()) != 0) {
                throw new IllegalStateException("replay mismatch for " + v.name());
            }
            System.err.printf("replay OK  %-22s n=10000 estimate=%s replay=%.1f ms%n", v.name(), replayed, t / 1e6);
          }
        }
    }

    private static void quiesce() throws InterruptedException {
        System.gc();
        Thread.sleep(300);
    }

    record Row(String variant, int n, int rep, PiVariant.Result r) {
        double captureMsPer1k() {
            return r.captureNanos() / 1e6 / (n / 1000.0);
        }

        double totalMsPer1k() {
            return r.totalNanos() / 1e6 / (n / 1000.0);
        }

        double kbPer1k() {
            return r.artifactBytes() / 1024.0 / (n / 1000.0);
        }
    }

    private static double median(List<Double> xs) {
        final double[] a = xs.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return a.length % 2 == 1 ? a[a.length / 2] : (a[a.length / 2 - 1] + a[a.length / 2]) / 2;
    }

    private static String summarize(List<PiVariant> variants, List<Row> raw) {
        // overhead is computed per (n, rep) pair against the native run with the same seed
        final Map<String, Double> nativeTime = new LinkedHashMap<>();
        raw.stream().filter(r -> r.variant().equals("native"))
                .forEach(r -> nativeTime.put(r.n() + "/" + r.rep(), r.totalMsPer1k()));

        final var sb = new StringBuilder();
        sb.append("| Variant | Capture ms / 1k it. (median) | Capture + persist ms / 1k it. (median) | ")
                .append("Overhead vs native (median, min-max) | Artifact KB / 1k it. | Records / it. |\n");
        sb.append("|---|---|---|---|---|---|\n");
        for (var v : variants) {
            final var rows = raw.stream().filter(r -> r.variant().equals(v.name())).toList();
            final var capture = median(rows.stream().map(Row::captureMsPer1k).toList());
            final var total = median(rows.stream().map(Row::totalMsPer1k).toList());
            final var ratios = rows.stream().map(r -> r.totalMsPer1k() / nativeTime.get(r.n() + "/" + r.rep())).toList();
            final var kb = median(rows.stream().map(Row::kbPer1k).toList());
            final var recs = median(rows.stream().map(r -> (double) r.r().records() / r.n()).toList());
            sb.append("| ").append(v.name())
                    .append(" | ").append("%.2f".formatted(capture))
                    .append(" | ").append("%.2f".formatted(total))
                    .append(" | ").append(v.name().equals("native") ? "1.00x" : "%.2fx (%.2f-%.2f)".formatted(
                            median(ratios),
                            ratios.stream().mapToDouble(Double::doubleValue).min().orElse(0),
                            ratios.stream().mapToDouble(Double::doubleValue).max().orElse(0)))
                    .append(" | ").append(v.name().equals("native") ? "-" : "%.0f".formatted(kb))
                    .append(" | ").append(v.name().equals("native") ? "-" : "%.1f".formatted(recs))
                    .append(" |\n");
        }
        return sb.toString();
    }
}
