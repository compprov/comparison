package io.compprov.benchmark;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.Random;

/** Baseline 0: plain Java, no provenance at all. */
public final class NativePi implements PiVariant {

    @Override
    public String name() {
        return "native";
    }

    @Override
    public Result run(int n, long seed, Path outDir) {
        final long t0 = System.nanoTime();
        final var random = new Random(seed);
        final var one = BigDecimal.ONE;
        final var four = BigDecimal.valueOf(4);
        final var total = BigDecimal.valueOf(n);

        var counter = BigDecimal.ZERO;
        for (int i = 0; i < n; i++) {
            final var x = BigDecimal.valueOf(random.nextDouble());
            final var y = BigDecimal.valueOf(random.nextDouble());
            final var xSquared = x.pow(2, MC);
            final var ySquared = y.pow(2, MC);
            final var dist = xSquared.add(ySquared, MC);
            final var distRound = dist.setScale(0, RoundingMode.DOWN);
            final var inCircle = one.subtract(distRound, MC);
            counter = counter.add(inCircle, MC);
        }
        final var estimate = counter.divide(total, MC).multiply(four, MC);
        final long t = System.nanoTime() - t0;
        return new Result(estimate, t, t, 0, 0);
    }
}
