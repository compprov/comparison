package io.compprov.benchmark;

import io.compprov.core.ComputationEnvironment;
import io.compprov.core.DataContext;
import io.compprov.core.DefaultComputationContext;
import io.compprov.core.DefaultComputationEnvironment;
import io.compprov.core.Subgraph;
import io.compprov.core.wrappers.WrappedBigDecimal;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

import static io.compprov.core.meta.Descriptor.descriptor;
import static java.math.RoundingMode.DOWN;

/**
 * CompProv, unfolded (every operation recorded) or folded (loop body recorded once as a Subgraph template).
 * Mirrors {@code PiCalculationStress} from compprov-core v1.2.0, but with a seeded Random.
 */
public final class CompProvPi implements PiVariant {

    public static final ComputationEnvironment ENVIRONMENT = DefaultComputationEnvironment.create();

    /** How the snapshot is persisted (CompProv 1.2.0 serialization options). */
    public enum Format {
        /** {@code toJson(snapshot, os)}: pretty-printed JSON, the default. */
        PRETTY("", ".json"),
        /** {@code toJson(snapshot, os, true)}: compact single-line JSON. */
        MINIFIED("-min", ".json"),
        /** {@code toGzip(snapshot)}: minified JSON compressed with GZIP. */
        GZIP("-gzip", ".json.gz");

        final String suffix;
        final String extension;

        Format(String suffix, String extension) {
            this.suffix = suffix;
            this.extension = extension;
        }
    }

    private final boolean folded;
    private final Format format;

    public CompProvPi(boolean folded, Format format) {
        this.folded = folded;
        this.format = format;
    }

    @Override
    public String name() {
        return (folded ? "compprov-folded" : "compprov") + format.suffix;
    }

    public Format format() {
        return format;
    }

    public Path artifactPath(Path outDir) {
        return outDir.resolve(name() + format.extension);
    }

    @Override
    public Result run(int n, long seed, Path outDir) throws Exception {
        final long t0 = System.nanoTime();
        final var random = new Random(seed);
        final var ctx = folded ? folded(n, random) : unfolded(n, random);
        final long capture = System.nanoTime() - t0;

        final var snapshot = ctx.snapshot();
        final var path = artifactPath(outDir);
        switch (format) {
            case PRETTY -> {
                try (var os = new BufferedOutputStream(new FileOutputStream(path.toFile()), 1 << 16)) {
                    ENVIRONMENT.toJson(snapshot, os);
                }
            }
            case MINIFIED -> {
                try (var os = new BufferedOutputStream(new FileOutputStream(path.toFile()), 1 << 16)) {
                    ENVIRONMENT.toJson(snapshot, os, true);
                }
            }
            case GZIP -> Files.write(path, ENVIRONMENT.toGzip(snapshot));
        }
        final long total = System.nanoTime() - t0;

        final var estimate = (BigDecimal) ctx.findSingleVariable("estimated Pi").getValue();
        final long records = snapshot.variables().size() + snapshot.operations().size();
        return new Result(estimate, capture, total, Files.size(path), records);
    }

    DefaultComputationContext unfolded(int n, Random random) {
        final var ctx = new DefaultComputationContext(ENVIRONMENT,
                new DataContext(descriptor("Pi calculation with %s points".formatted(n))));
        final var mc = ctx.wrapMathContext(MC, descriptor("computation precision"));
        final var roundingMc = ctx.wrapMathContext(new MathContext(0, DOWN), descriptor("0/1 math-context"));
        final var totalPoints = ctx.wrapBigDecimal(BigDecimal.valueOf(n), descriptor("Total points"));
        final var four = ctx.wrapBigDecimal(BigDecimal.valueOf(4), descriptor("constant 4"));
        final var two = ctx.wrapInteger(2, descriptor("constant 2 integer"));
        final var one = ctx.wrapBigDecimal(BigDecimal.ONE, descriptor("constant 1"));

        var counter = ctx.wrapBigDecimal(BigDecimal.ZERO, descriptor("initial counter"));
        for (int i = 0; i < n; i++) {
            final var x = ctx.wrapBigDecimal(BigDecimal.valueOf(random.nextDouble()), descriptor("x_" + i));
            final var y = ctx.wrapBigDecimal(BigDecimal.valueOf(random.nextDouble()), descriptor("y_" + i));
            final var xSquared = x.pow(two, mc, descriptor("x_%s^2".formatted(i)));
            final var ySquared = y.pow(two, mc, descriptor("y_%s^2".formatted(i)));
            final var dist = xSquared.add(ySquared, mc, descriptor("x_%s^2 + y_%s^2".formatted(i, i)));
            final var distRound = dist.setScale(roundingMc, descriptor("0/1 distance " + i));
            final var inCircle = one.subtract(distRound, mc, descriptor("inCircle " + i));
            counter = counter.add(inCircle, mc, descriptor("counter " + i));
        }
        final var ratio = counter.divide(totalPoints, mc, descriptor("ratio"));
        ratio.multiply(four, mc, descriptor("estimated Pi"));
        return ctx;
    }

    DefaultComputationContext folded(int n, Random random) {
        // Template pass. Uses its own Random so the main x/y sequence stays identical to the other variants.
        final var templateRandom = new Random(-1);
        final var subctx = new DefaultComputationContext(ENVIRONMENT,
                new DataContext(descriptor("Pi calculation step with x,y points")));
        {
            final var x = subctx.wrapBigDecimal(BigDecimal.valueOf(templateRandom.nextDouble()), descriptor("x"));
            final var y = subctx.wrapBigDecimal(BigDecimal.valueOf(templateRandom.nextDouble()), descriptor("y"));
            final var mc = subctx.wrapMathContext(MC, descriptor("computation precision"));
            final var roundingMc = subctx.wrapMathContext(new MathContext(0, DOWN), descriptor("0/1 math-context"));
            final var one = subctx.wrapBigDecimal(BigDecimal.ONE, descriptor("constant 1"));
            final var two = subctx.wrapInteger(2, descriptor("constant 2 integer"));
            final var xSquared = x.pow(two, mc, descriptor("x^2"));
            final var ySquared = y.pow(two, mc, descriptor("y^2"));
            final var dist = xSquared.add(ySquared, mc, descriptor("x^2 + y^2"));
            final var distRound = dist.setScale(roundingMc, descriptor("0/1 distance"));
            one.subtract(distRound, mc, descriptor("inCircle"));
        }

        final var ctx = new DefaultComputationContext(ENVIRONMENT,
                new DataContext(descriptor("Pi calculation with %s points".formatted(n))));
        final var mc = ctx.wrapMathContext(MC, descriptor("computation precision"));
        final var totalPoints = ctx.wrapBigDecimal(BigDecimal.valueOf(n), descriptor("Total points"));
        final var four = ctx.wrapBigDecimal(BigDecimal.valueOf(4), descriptor("constant 4"));
        var counter = ctx.wrapBigDecimal(BigDecimal.ZERO, descriptor("initial counter"));
        final var step = ctx.wrapSubgraph(
                new Subgraph(subctx,
                        List.of(subctx.findSingleVariable("x").getVariableTrack().getId(),
                                subctx.findSingleVariable("y").getVariableTrack().getId()),
                        subctx.findSingleVariable("inCircle").getVariableTrack().getId()),
                subctx.descriptor());
        for (int i = 0; i < n; i++) {
            final var x = ctx.wrapBigDecimal(BigDecimal.valueOf(random.nextDouble()), descriptor("x_" + i));
            final var y = ctx.wrapBigDecimal(BigDecimal.valueOf(random.nextDouble()), descriptor("y_" + i));
            final var inCircle = (WrappedBigDecimal) step.execute(List.of(x, y), descriptor("inCircle " + i));
            counter = counter.add(inCircle, mc, descriptor("counter " + i));
        }
        final var ratio = counter.divide(totalPoints, mc, descriptor("ratio"));
        ratio.multiply(four, mc, descriptor("estimated Pi"));
        return ctx;
    }
}
