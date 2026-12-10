package io.compprov.benchmark;

import org.openprovenance.prov.interop.InteropFramework;
import org.openprovenance.prov.model.Entity;
import org.openprovenance.prov.model.Namespace;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.model.QualifiedName;
import org.openprovenance.prov.model.Statement;
import org.openprovenance.prov.model.interop.Formats;

import javax.xml.datatype.XMLGregorianCalendar;
import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Baseline B: W3C PROV at operation granularity, built with ProvToolbox (the reference Java implementation
 * of PROV-DM) and serialized as PROV-JSON.
 * <p>
 * Every value becomes a prov:Entity carrying prov:label and prov:value; every arithmetic operation becomes a
 * prov:Activity with start/end time, linked by prov:used (one per argument, role = argument name) and
 * prov:wasGeneratedBy. This is the most faithful encoding of a CPG in the W3C standard vocabulary.
 * The developer must emit these statements by hand (here through a small helper), and PROV-DM defines
 * no mechanism to re-execute the recorded activities.
 */
public final class ProvToolboxPi implements PiVariant {

    private static final String NS = "https://compprov.io/bench#";
    private static final String PREFIX = "ex";

    @Override
    public String name() {
        return "w3c-prov";
    }

    @Override
    public Result run(int n, long seed, Path outDir) throws Exception {
        final long t0 = System.nanoTime();
        final var random = new Random(seed);
        final var rec = new Recorder(org.openprovenance.prov.vanilla.ProvFactory.getFactory());

        final var one = BigDecimal.ONE;
        final var four = BigDecimal.valueOf(4);
        final var total = BigDecimal.valueOf(n);
        final var oneE = rec.input("constant 1", one);
        final var fourE = rec.input("constant 4", four);
        final var totalE = rec.input("Total points", total);
        final var twoE = rec.input("constant 2 integer", BigDecimal.valueOf(2));
        final var mcE = rec.input("computation precision", "DECIMAL128");
        final var rmcE = rec.input("0/1 math-context", "precision=0 roundingMode=DOWN");

        var counter = BigDecimal.ZERO;
        var counterE = rec.input("initial counter", counter);
        for (int i = 0; i < n; i++) {
            final var x = BigDecimal.valueOf(random.nextDouble());
            final var xE = rec.input("x_" + i, x);
            final var y = BigDecimal.valueOf(random.nextDouble());
            final var yE = rec.input("y_" + i, y);

            var s = rec.now();
            final var xSquared = x.pow(2, MC);
            final var xsE = rec.op("pow", s, "x_" + i + "^2", xSquared, "a", xE, "n", twoE, "mc", mcE);

            s = rec.now();
            final var ySquared = y.pow(2, MC);
            final var ysE = rec.op("pow", s, "y_" + i + "^2", ySquared, "a", yE, "n", twoE, "mc", mcE);

            s = rec.now();
            final var dist = xSquared.add(ySquared, MC);
            final var dE = rec.op("add", s, "x_" + i + "^2 + y_" + i + "^2", dist, "a", xsE, "b", ysE, "mc", mcE);

            s = rec.now();
            final var distRound = dist.setScale(0, RoundingMode.DOWN);
            final var drE = rec.op("setScale", s, "0/1 distance " + i, distRound, "a", dE, "mc", rmcE);

            s = rec.now();
            final var inCircle = one.subtract(distRound, MC);
            final var icE = rec.op("subtract", s, "inCircle " + i, inCircle, "a", oneE, "b", drE, "mc", mcE);

            s = rec.now();
            counter = counter.add(inCircle, MC);
            counterE = rec.op("add", s, "counter " + i, counter, "a", counterE, "b", icE, "mc", mcE);
        }
        var s = rec.now();
        final var ratio = counter.divide(total, MC);
        final var ratioE = rec.op("divide", s, "ratio", ratio, "a", counterE, "b", totalE, "mc", mcE);
        s = rec.now();
        final var estimate = ratio.multiply(four, MC);
        rec.op("multiply", s, "estimated Pi", estimate, "a", ratioE, "b", fourE, "mc", mcE);
        final long capture = System.nanoTime() - t0;

        final var path = outDir.resolve(name() + ".json");
        final var doc = rec.pf.newDocument();
        doc.setNamespace(rec.ns);
        doc.getStatementOrBundle().addAll(rec.statements);
        try (var os = new BufferedOutputStream(new FileOutputStream(path.toFile()), 1 << 16)) {
            new InteropFramework(rec.pf).writeDocument(os, doc, Formats.ProvFormat.JSON);
        }
        final long totalNanos = System.nanoTime() - t0;
        return new Result(estimate, capture, totalNanos, Files.size(path), rec.records);
    }

    /** Small helper a developer would write to emit PROV statements for each value and operation. */
    static final class Recorder {
        final ProvFactory pf;
        final Namespace ns = new Namespace();
        final List<Statement> statements = new ArrayList<>();
        private final QualifiedName valueType;
        private int nextVar = 0;
        private int nextOp = 0;
        long records = 0;

        Recorder(ProvFactory pf) {
            this.pf = pf;
            ns.addKnownNamespaces();
            ns.register(PREFIX, NS);
            valueType = pf.getName().XSD_STRING;
        }

        private QualifiedName qn(String local) {
            return pf.newQualifiedName(NS, local, PREFIX);
        }

        XMLGregorianCalendar now() {
            return pf.newTimeNow();
        }

        private Entity entity(String id, String label, Object value) {
            final Entity e = pf.newEntity(qn(id), label);
            e.setValue(pf.newValue(value.toString(), valueType));
            pf.addType(e, qn(id.startsWith("i_") ? "Input" : "Output"));
            statements.add(e);
            records++;
            return e;
        }

        Entity input(String label, Object value) {
            return entity("i_" + (nextVar++), label, value);
        }

        Entity op(String opName, XMLGregorianCalendar start, String resultLabel, Object result, Object... args) {
            final var end = pf.newTimeNow();
            final var activity = pf.newActivity(qn("op_" + (nextOp++)), opName);
            activity.setStartTime(start);
            activity.setEndTime(end);
            statements.add(activity);
            records++;
            for (int k = 0; k < args.length; k += 2) {
                final var used = pf.newUsed(null, activity.getId(), ((Entity) args[k + 1]).getId());
                used.getRole().add(pf.newRole(args[k], valueType));
                statements.add(used);
            }
            final Entity out = entity("o_" + (nextVar++), resultLabel, result);
            statements.add(pf.newWasGeneratedBy(null, out.getId(), activity.getId()));
            return out;
        }
    }
}
