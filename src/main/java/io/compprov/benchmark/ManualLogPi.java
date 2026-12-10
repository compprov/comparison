package io.compprov.benchmark;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Random;

/**
 * Baseline A: developer-managed structured logging.
 * <p>
 * The developer hand-writes one log call per value and per operation, recording the same information a
 * CompProv CPG holds (id, name, kind, value, creation time; operation name, start/end time, argument ids,
 * result id) as JSON Lines streamed through a buffered writer. This is a deliberately efficient
 * hand-rolled logger (no logging framework, no reflection), so it represents a lower bound on what
 * manual logging of equivalent information costs. Nothing enforces completeness: a forgotten log call
 * silently drops a node, and there is no replay mechanism.
 */
public final class ManualLogPi implements PiVariant {

    @Override
    public String name() {
        return "manual-log";
    }

    @Override
    public Result run(int n, long seed, Path outDir) throws IOException {
        final var path = outDir.resolve(name() + ".jsonl");
        final long t0 = System.nanoTime();
        final var random = new Random(seed);
        final BigDecimal estimate;
        final ProvLog log;
        try (Writer w = new BufferedWriter(Files.newBufferedWriter(path, StandardCharsets.UTF_8), 1 << 16)) {
            log = new ProvLog(w);
            final var one = BigDecimal.ONE;
            final var four = BigDecimal.valueOf(4);
            final var total = BigDecimal.valueOf(n);
            final String oneId = log.input("constant 1", one);
            final String fourId = log.input("constant 4", four);
            final String totalId = log.input("Total points", total);
            final String twoId = log.input("constant 2 integer", BigDecimal.valueOf(2));
            final String mcId = log.input("computation precision", "DECIMAL128");
            final String rmcId = log.input("0/1 math-context", "precision=0 roundingMode=DOWN");

            var counter = BigDecimal.ZERO;
            String counterId = log.input("initial counter", counter);
            for (int i = 0; i < n; i++) {
                final var x = BigDecimal.valueOf(random.nextDouble());
                final String xId = log.input("x_" + i, x);
                final var y = BigDecimal.valueOf(random.nextDouble());
                final String yId = log.input("y_" + i, y);

                long s = System.nanoTime();
                final var xSquared = x.pow(2, MC);
                final String xsId = log.op("pow", s, "x_" + i + "^2", xSquared, "a", xId, "n", twoId, "mc", mcId);

                s = System.nanoTime();
                final var ySquared = y.pow(2, MC);
                final String ysId = log.op("pow", s, "y_" + i + "^2", ySquared, "a", yId, "n", twoId, "mc", mcId);

                s = System.nanoTime();
                final var dist = xSquared.add(ySquared, MC);
                final String dId = log.op("add", s, "x_" + i + "^2 + y_" + i + "^2", dist, "a", xsId, "b", ysId, "mc", mcId);

                s = System.nanoTime();
                final var distRound = dist.setScale(0, RoundingMode.DOWN);
                final String drId = log.op("setScale", s, "0/1 distance " + i, distRound, "a", dId, "mc", rmcId);

                s = System.nanoTime();
                final var inCircle = one.subtract(distRound, MC);
                final String icId = log.op("subtract", s, "inCircle " + i, inCircle, "a", oneId, "b", drId, "mc", mcId);

                s = System.nanoTime();
                counter = counter.add(inCircle, MC);
                counterId = log.op("add", s, "counter " + i, counter, "a", counterId, "b", icId, "mc", mcId);
            }
            long s = System.nanoTime();
            final var ratio = counter.divide(total, MC);
            final String ratioId = log.op("divide", s, "ratio", ratio, "a", counterId, "b", totalId, "mc", mcId);
            s = System.nanoTime();
            estimate = ratio.multiply(four, MC);
            log.op("multiply", s, "estimated Pi", estimate, "a", ratioId, "b", fourId, "mc", mcId);
        }
        // Logging streams to disk as it goes, so capture and persist are not separable.
        final long t = System.nanoTime() - t0;
        return new Result(estimate, t, t, Files.size(path), log.records);
    }

    /** Minimal hand-written JSON Lines provenance logger. */
    static final class ProvLog {
        private final Writer w;
        private final long epochNanos = System.currentTimeMillis() * 1_000_000L - System.nanoTime();
        private int nextVar = 0;
        private int nextOp = 0;
        long records = 0;

        ProvLog(Writer w) {
            this.w = w;
        }

        private String ts(long nano) {
            final long epoch = epochNanos + nano;
            return Instant.ofEpochSecond(epoch / 1_000_000_000L, epoch % 1_000_000_000L).toString();
        }

        String input(String name, Object value) throws IOException {
            final String id = "i_" + (nextVar++);
            writeVar(id, "INPUT", name, value, System.nanoTime());
            return id;
        }

        private void writeVar(String id, String kind, String name, Object value, long nano) throws IOException {
            w.write("{\"var\":\"");
            w.write(id);
            w.write("\",\"kind\":\"");
            w.write(kind);
            w.write("\",\"name\":\"");
            w.write(name);
            w.write("\",\"value\":\"");
            w.write(value.toString());
            w.write("\",\"createdAt\":\"");
            w.write(ts(nano));
            w.write("\"}\n");
            records++;
        }

        /** Records an operation and its OUTPUT variable; returns the output variable id. */
        String op(String op, long startNano, String resultName, Object result, String... args) throws IOException {
            final long end = System.nanoTime();
            final String resultId = "o_" + (nextVar++);
            writeVar(resultId, "OUTPUT", resultName, result, end);
            w.write("{\"op\":\"op_");
            w.write(Integer.toString(nextOp++));
            w.write("\",\"name\":\"");
            w.write(op);
            w.write("\",\"startedAt\":\"");
            w.write(ts(startNano));
            w.write("\",\"finishedAt\":\"");
            w.write(ts(end));
            w.write("\",\"args\":{");
            for (int k = 0; k < args.length; k += 2) {
                if (k > 0) {
                    w.write(',');
                }
                w.write('"');
                w.write(args[k]);
                w.write("\":\"");
                w.write(args[k + 1]);
                w.write('"');
            }
            w.write("},\"result\":\"");
            w.write(resultId);
            w.write("\"}\n");
            records++;
            return resultId;
        }
    }
}
