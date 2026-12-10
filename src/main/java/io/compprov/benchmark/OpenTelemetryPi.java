package io.compprov.benchmark;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;

import java.io.BufferedWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;

/**
 * Baseline C: execution tracing with the OpenTelemetry Java SDK.
 * <p>
 * One root span for the computation and one child span per arithmetic operation, carrying the argument
 * names/values and the result value as span attributes; input values are recorded as span events on the
 * root span. Every span is sampled and exported to an in-memory collector, then written as JSON Lines.
 * This represents the "execution tracing" family: operation-level timing and attributes, but values are
 * linked only by name/value equality rather than by explicit data-dependency edges, and there is no
 * replay mechanism.
 */
public final class OpenTelemetryPi implements PiVariant {

    private static final AttributeKey<String> RESULT = AttributeKey.stringKey("result.value");
    private static final AttributeKey<String> RESULT_NAME = AttributeKey.stringKey("result.name");

    @Override
    public String name() {
        return "opentelemetry";
    }

    @Override
    public Result run(int n, long seed, Path outDir) throws Exception {
        final var exporter = new CollectingExporter();
        final var provider = SdkTracerProvider.builder()
                .setSampler(Sampler.alwaysOn())
                // default limit is 128 events per span, which would silently drop input records
                .setSpanLimits(io.opentelemetry.sdk.trace.SpanLimits.builder()
                        .setMaxNumberOfEvents(Integer.MAX_VALUE).build())
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build();
        final Tracer tracer = provider.get("compprov-benchmark");

        final long t0 = System.nanoTime();
        final var random = new Random(seed);
        final Span root = tracer.spanBuilder("Pi calculation with %s points".formatted(n)).startSpan();
        final Context rootCtx = Context.current().with(root);

        final var one = BigDecimal.ONE;
        final var four = BigDecimal.valueOf(4);
        final var total = BigDecimal.valueOf(n);
        input(root, "constant 1", one);
        input(root, "constant 4", four);
        input(root, "Total points", total);
        input(root, "constant 2 integer", 2);
        input(root, "computation precision", "DECIMAL128");
        input(root, "0/1 math-context", "precision=0 roundingMode=DOWN");

        var counter = BigDecimal.ZERO;
        input(root, "initial counter", counter);
        for (int i = 0; i < n; i++) {
            final var x = BigDecimal.valueOf(random.nextDouble());
            input(root, "x_" + i, x);
            final var y = BigDecimal.valueOf(random.nextDouble());
            input(root, "y_" + i, y);

            var span = tracer.spanBuilder("pow").setParent(rootCtx).startSpan();
            final var xSquared = x.pow(2, MC);
            end(span, "x_" + i + "^2", xSquared, "a", x, "n", 2, "mc", "DECIMAL128");

            span = tracer.spanBuilder("pow").setParent(rootCtx).startSpan();
            final var ySquared = y.pow(2, MC);
            end(span, "y_" + i + "^2", ySquared, "a", y, "n", 2, "mc", "DECIMAL128");

            span = tracer.spanBuilder("add").setParent(rootCtx).startSpan();
            final var dist = xSquared.add(ySquared, MC);
            end(span, "x_" + i + "^2 + y_" + i + "^2", dist, "a", xSquared, "b", ySquared, "mc", "DECIMAL128");

            span = tracer.spanBuilder("setScale").setParent(rootCtx).startSpan();
            final var distRound = dist.setScale(0, RoundingMode.DOWN);
            end(span, "0/1 distance " + i, distRound, "a", dist, "mc", "precision=0 roundingMode=DOWN");

            span = tracer.spanBuilder("subtract").setParent(rootCtx).startSpan();
            final var inCircle = one.subtract(distRound, MC);
            end(span, "inCircle " + i, inCircle, "a", one, "b", distRound, "mc", "DECIMAL128");

            span = tracer.spanBuilder("add").setParent(rootCtx).startSpan();
            final var previous = counter;
            counter = counter.add(inCircle, MC);
            end(span, "counter " + i, counter, "a", previous, "b", inCircle, "mc", "DECIMAL128");
        }
        var span = tracer.spanBuilder("divide").setParent(rootCtx).startSpan();
        final var ratio = counter.divide(total, MC);
        end(span, "ratio", ratio, "a", counter, "b", total, "mc", "DECIMAL128");
        span = tracer.spanBuilder("multiply").setParent(rootCtx).startSpan();
        final var estimate = ratio.multiply(four, MC);
        end(span, "estimated Pi", estimate, "a", ratio, "b", four, "mc", "DECIMAL128");
        root.end();
        final long capture = System.nanoTime() - t0;

        final var path = outDir.resolve(name() + ".jsonl");
        try (Writer w = new BufferedWriter(Files.newBufferedWriter(path, StandardCharsets.UTF_8), 1 << 16)) {
            for (SpanData d : exporter.spans) {
                writeSpan(w, d);
            }
        }
        final long totalNanos = System.nanoTime() - t0;
        final long records = exporter.spans.size() + exporter.spans.stream().mapToLong(SpanData::getTotalRecordedEvents).sum();
        provider.close();
        return new Result(estimate, capture, totalNanos, Files.size(path), records);
    }

    private static void input(Span root, String name, Object value) {
        root.addEvent("input", io.opentelemetry.api.common.Attributes.of(
                AttributeKey.stringKey("name"), name, AttributeKey.stringKey("value"), value.toString()));
    }

    private static void end(Span span, String resultName, Object result, Object... args) {
        for (int k = 0; k < args.length; k += 2) {
            span.setAttribute("arg." + args[k], args[k + 1].toString());
        }
        span.setAttribute(RESULT_NAME, resultName);
        span.setAttribute(RESULT, result.toString());
        span.end();
    }

    private static void writeSpan(Writer w, SpanData d) throws java.io.IOException {
        final var sb = new StringBuilder(256);
        sb.append("{\"traceId\":\"").append(d.getTraceId())
                .append("\",\"spanId\":\"").append(d.getSpanId())
                .append("\",\"parentSpanId\":\"").append(d.getParentSpanId())
                .append("\",\"name\":\"").append(d.getName())
                .append("\",\"startTimeUnixNano\":").append(d.getStartEpochNanos())
                .append(",\"endTimeUnixNano\":").append(d.getEndEpochNanos())
                .append(",\"attributes\":{");
        final boolean[] first = {true};
        d.getAttributes().forEach((k, v) -> {
            if (!first[0]) {
                sb.append(',');
            }
            first[0] = false;
            sb.append('"').append(k.getKey()).append("\":\"").append(v).append('"');
        });
        sb.append("},\"events\":[");
        boolean firstEvent = true;
        for (var e : d.getEvents()) {
            if (!firstEvent) {
                sb.append(',');
            }
            firstEvent = false;
            sb.append("{\"name\":\"").append(e.getName()).append("\",\"timeUnixNano\":").append(e.getEpochNanos())
                    .append(",\"attributes\":{");
            final boolean[] f = {true};
            e.getAttributes().forEach((k, v) -> {
                if (!f[0]) {
                    sb.append(',');
                }
                f[0] = false;
                sb.append('"').append(k.getKey()).append("\":\"").append(v).append('"');
            });
            sb.append("}}");
        }
        sb.append("]}\n");
        w.write(sb.toString());
    }

    /** Keeps every finished span in memory (equivalent to an in-memory OTLP collector). */
    static final class CollectingExporter implements SpanExporter {
        final List<SpanData> spans = new ArrayList<>();

        @Override
        public CompletableResultCode export(Collection<SpanData> batch) {
            spans.addAll(batch);
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }
}
