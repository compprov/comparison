package io.compprov.benchmark;

import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Path;

/**
 * One way of executing the Monte Carlo pi workload (Algorithm 3 of the manuscript).
 * <p>
 * Every variant performs exactly the same five BigDecimal operations per iteration as
 * {@code PiCalculationStress} in compprov-core (pow, pow, add, setScale, subtract) plus the
 * counter accumulation, and draws x and y from a {@link java.util.Random} seeded identically,
 * so all variants must return the same estimate for the same (n, seed).
 */
public interface PiVariant {

    MathContext MC = MathContext.DECIMAL128;

    String name();

    /**
     * @param n      number of Monte Carlo points
     * @param seed   seed for x/y generation (identical across variants)
     * @param outDir directory for the persisted provenance artifact (if any)
     */
    Result run(int n, long seed, Path outDir) throws Exception;

    /**
     * @param estimate      estimated pi (used to cross-check that all variants compute the same thing)
     * @param captureNanos  time to execute the workload while capturing provenance in memory / streaming
     * @param totalNanos    capture time plus time to persist the artifact to disk
     * @param artifactBytes size of the persisted artifact (0 if none)
     * @param records       number of provenance records produced (variables + operations, or equivalent)
     */
    record Result(BigDecimal estimate, long captureNanos, long totalNanos, long artifactBytes, long records) {
    }
}
