package org.saga2eventb.rodin.test;

import org.saga2eventb.rodin.core.EventBGenerator;
import org.saga2eventb.rodin.core.RodinXmlEmitter;
import org.saga2eventb.rodin.core.SagaCaseStudyImporter;
import org.saga2eventb.rodin.core.SagaSpec;
import org.w3c.dom.Document;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Runs Saga2Event-B v1.2.0 across ALL crawled public Saga files + domain .saga specs
 * and audits format detection accuracy, raw activity extraction count, N-step topology,
 * timeout/parallel detection, generation latency, and Rodin XML DOM validity.
 */
public final class Full25BenchmarkRunner {

    public static void main(String[] args) throws Exception {
        Path repoBench = Path.of("artifacts", "benchmarks");
        Path examplesDir = args.length > 0
                ? Path.of(args[0])
                : (Files.isDirectory(repoBench) ? repoBench : Path.of("..", "tool_saga2eventb", "examples"));
        Path crawledDir = examplesDir.resolve("crawled_sources");
        Path repoResults = Path.of("artifacts", "results");
        Path resultsDir = args.length > 1
                ? Path.of(args[1])
                : (Files.isDirectory(repoBench) ? repoResults : Path.of("..", "experiments", "results"));
        Files.createDirectories(resultsDir);

        List<Path> files = new ArrayList<>();
        try (var stream = Files.list(crawledDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> !p.getFileName().toString().equalsIgnoreCase("README.md"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(files::add);
        }
        files.add(examplesDir.resolve("ecommerce_order_saga.saga"));
        files.add(examplesDir.resolve("travel_booking_saga.saga"));
        files.add(examplesDir.resolve("healthcare_claim_saga.saga"));

        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        DocumentBuilder db = dbf.newDocumentBuilder();

        // Warmup
        SagaCaseStudyImporter.importFile(examplesDir.resolve("ecommerce_order_saga.saga"));

        StringBuilder csv = new StringBuilder();
        csv.append("Index,FileName,DetectedFormat,RawExtracted,Steps_N,Comp_k,Pivot_p,Retriable_m,Timeout_Max,Parallel_Fork,GenTime_ms,EventB_LoC,Invariants,Events,XML_Valid\n");

        int idx = 0;
        int genericFallbacks = 0;
        int zeroExtractions = 0;
        int xmlFailures = 0;

        for (Path f : files) {
            idx++;
            String fname = f.getFileName().toString();
            long t0 = System.nanoTime();
            SagaCaseStudyImporter.ImportResult res = SagaCaseStudyImporter.importFile(f);
            Map<String, String> textArtifacts = EventBGenerator.generateAll(res.spec);
            Map<String, String> rodinFiles = RodinXmlEmitter.generateRodinFiles(res.spec);
            double genMs = (System.nanoTime() - t0) / 1_000_000.0;

            int loc = 0, invCount = 0, evtCount = 0;
            for (Map.Entry<String, String> a : textArtifacts.entrySet()) {
                if (a.getKey().endsWith(".ctx") || a.getKey().endsWith(".mch")) {
                    for (String ln : a.getValue().split("\n")) {
                        loc++;
                        String t = ln.trim();
                        if (t.startsWith("@inv") || t.startsWith("@glue")) invCount++;
                        if (t.startsWith("event ")) evtCount++;
                    }
                }
            }

            boolean xmlValid = true;
            for (Map.Entry<String, String> rf : rodinFiles.entrySet()) {
                if (rf.getKey().endsWith(".buc") || rf.getKey().endsWith(".bum")) {
                    try {
                        Document doc = db.parse(new ByteArrayInputStream(rf.getValue().getBytes(StandardCharsets.UTF_8)));
                        if (doc.getDocumentElement() == null) xmlValid = false;
                    } catch (Exception e) {
                        xmlValid = false;
                    }
                }
            }

            int rawCount = res.extractedSteps.size();
            if (res.detectedFormat == SagaCaseStudyImporter.SourceFormat.GENERIC_WORKFLOW) genericFallbacks++;
            if (rawCount == 0) zeroExtractions++;
            if (!xmlValid) xmlFailures++;

            SagaSpec s = res.spec;
            csv.append(String.format(Locale.US,
                    "%d,\"%s\",\"%s\",%d,%d,%d,%d,%d,%d,%s,%.2f,%d,%d,%d,%s\n",
                    idx, fname, res.detectedFormat.name(), rawCount,
                    s.steps.size(), s.compensatableCount(), s.pivotIndex(), s.retriableCount(),
                    s.maxTimeout, s.hasParallelFork(), genMs, loc, invCount, evtCount, xmlValid));

            System.out.printf(Locale.US,
                    "%2d. %-48s | %-24s | raw=%2d | N=%2d(%d,%d,%d) | to=%d par=%-5s | %5.2fms | LoC=%4d | XML=%s%n",
                    idx, fname, res.detectedFormat.name(), rawCount,
                    s.steps.size(), s.compensatableCount(), s.pivotIndex(), s.retriableCount(),
                    s.maxTimeout, s.hasParallelFork(), genMs, loc, xmlValid ? "OK" : "FAIL");
        }

        Path outCsv = resultsDir.resolve("benchmark_25_v1.2.csv");
        Files.writeString(outCsv, csv.toString(), StandardCharsets.UTF_8);
        System.out.println("=========================================================================");
        System.out.printf("TOTAL=%d | GenericFallbacks=%d | ZeroRawExtractions=%d | XmlFailures=%d%n",
                idx, genericFallbacks, zeroExtractions, xmlFailures);
        System.out.println("CSV: " + outCsv.toAbsolutePath());
    }
}
