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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full Generalization & Scalability Benchmark Suite for Saga2Event-B v1.2.0.
 * Runs all 11 crawled real-world public Saga files + 3 domain .saga specs + N-step scalability sweep (N=3..10),
 * validates 100% of generated Rodin .buc/.bum XML files, and exports reproducible CSV tables.
 */
public final class BenchmarkSuiteRunner {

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

        Map<String, Path> benchmarks = new LinkedHashMap<>();
        benchmarks.put("Apache Seata (Inventory-Balance)", crawledDir.resolve("apache_seata_reduce_inventory_balance.json"));
        benchmarks.put("AWS Step Functions (Trip ASL)", crawledDir.resolve("aws_step_functions_saga_pattern.asl.yaml"));
        benchmarks.put("Camunda BPMN 2.0 (Trip XML)", crawledDir.resolve("camunda_trip_booking.bpmn"));
        benchmarks.put("Camunda Java DSL (Trip)", crawledDir.resolve("camunda_TripBookingSaga.java"));
        benchmarks.put("Eventuate FTGO (Food Delivery)", crawledDir.resolve("ftgo_eventuate_CreateOrderSaga.java"));
        benchmarks.put("Eventuate Tram (Customers-Orders)", crawledDir.resolve("eventuate_customers_orders_CreateOrderSaga.java"));
        benchmarks.put("Netflix/Orkes Conductor (Cab)", crawledDir.resolve("orkes_conductor_cab_booking.json"));
        benchmarks.put("Temporal Java (Money Transfer)", crawledDir.resolve("temporal_money_transfer_AccountTransferWorkflowImpl.java"));
        benchmarks.put("DTM Go (HTTP Saga Barrier)", crawledDir.resolve("dtm_http_saga_barrier.go"));
        benchmarks.put("WildFly MicroProfile LRA", crawledDir.resolve("wildfly_microprofile_LRAParticipant1.java"));
        benchmarks.put("Apache KIE SonataFlow (CNCF SW)", crawledDir.resolve("sonataflow_order_saga.sw.json"));
        benchmarks.put("Domain 1: E-Commerce Order (.saga)", examplesDir.resolve("ecommerce_order_saga.saga"));
        benchmarks.put("Domain 2: Travel Booking (.saga)", examplesDir.resolve("travel_booking_saga.saga"));
        benchmarks.put("Domain 3: Healthcare Claim (.saga)", examplesDir.resolve("healthcare_claim_saga.saga"));

        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        DocumentBuilder db = dbf.newDocumentBuilder();

        StringBuilder csv = new StringBuilder();
        csv.append("Benchmark,SourceFile,DetectedFormat,Steps_N,Comp_k,Pivot_p,Retriable_m,Timeout_Max,Parallel_Fork,GenTime_ms,EventB_LoC,Invariants,Events,Rodin_XML_Files,XML_Valid\n");

        // Warmup JIT
        SagaCaseStudyImporter.importFile(examplesDir.resolve("ecommerce_order_saga.saga"));

        System.out.println("=== PART 1: 14 HETEROGENEOUS REAL-WORLD BENCHMARKS ===");
        for (Map.Entry<String, Path> entry : benchmarks.entrySet()) {
            String label = entry.getKey();
            Path file = entry.getValue();

            long t0 = System.nanoTime();
            SagaCaseStudyImporter.ImportResult res = SagaCaseStudyImporter.importFile(file);
            Map<String, String> textArtifacts = EventBGenerator.generateAll(res.spec);
            Map<String, String> rodinFiles = RodinXmlEmitter.generateRodinFiles(res.spec);
            double genMs = (System.nanoTime() - t0) / 1_000_000.0;

            int loc = 0;
            int invCount = 0;
            int evtCount = 0;
            for (Map.Entry<String, String> a : textArtifacts.entrySet()) {
                if (a.getKey().endsWith(".ctx") || a.getKey().endsWith(".mch")) {
                    String[] lines = a.getValue().split("\n");
                    loc += lines.length;
                    for (String ln : lines) {
                        String t = ln.trim();
                        if (t.startsWith("@inv") || t.startsWith("@glue")) invCount++;
                        if (t.startsWith("event ")) evtCount++;
                    }
                }
            }

            int xmlFiles = 0;
            boolean xmlValid = true;
            for (Map.Entry<String, String> rf : rodinFiles.entrySet()) {
                if (rf.getKey().endsWith(".buc") || rf.getKey().endsWith(".bum")) {
                    xmlFiles++;
                    Document doc = db.parse(new ByteArrayInputStream(rf.getValue().getBytes(StandardCharsets.UTF_8)));
                    if (doc.getDocumentElement() == null) xmlValid = false;
                }
            }

            SagaSpec s = res.spec;
            csv.append(String.format(Locale.US,
                    "\"%s\",\"%s\",\"%s\",%d,%d,%d,%d,%d,%s,%.2f,%d,%d,%d,%d,%s%n",
                    label, file.getFileName().toString(), res.detectedFormat.name(),
                    s.steps.size(), s.compensatableCount(), s.pivotIndex(), s.retriableCount(),
                    s.maxTimeout, s.hasParallelFork(), genMs, loc, invCount, evtCount, xmlFiles, xmlValid));

            System.out.printf(Locale.US,
                    "%-36s | %-24s | N=%d (k=%d,p=%d,m=%d) | to=%d par=%-5s | %6.2f ms | LoC=%4d | Inv=%2d | Evt=%2d | XML=%s%n",
                    label, res.detectedFormat.name(), s.steps.size(), s.compensatableCount(), s.pivotIndex(),
                    s.retriableCount(), s.maxTimeout, s.hasParallelFork(), genMs, loc, invCount, evtCount, xmlValid ? "OK" : "FAIL");
        }

        Path genCsvPath = resultsDir.resolve("generalization_benchmark_v1.2.csv");
        Files.writeString(genCsvPath, csv.toString(), StandardCharsets.UTF_8);

        // PART 2: N-step Scalability Sweep (N = 3, 4, 5, 6, 8, 10) with Timeout & Parallel
        StringBuilder scaleCsv = new StringBuilder();
        scaleCsv.append("Steps_N,Comp_k,Retriable_m,Timeout_Enabled,Parallel_Enabled,GenTime_ms,EventB_LoC,Invariants,Events,Rodin_XML_Valid\n");

        System.out.println("\n=== PART 2: N-STEP SCALABILITY SWEEP (N=3..10, Timeout + Parallel) ===");
        int[] nValues = { 4, 5, 6, 8, 10, 12 };
        for (int n : nValues) {
            SagaSpec s = buildSyntheticNStep(n, true, true);
            long t0 = System.nanoTime();
            Map<String, String> textArtifacts = EventBGenerator.generateAll(s);
            Map<String, String> rodinFiles = RodinXmlEmitter.generateRodinFiles(s);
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
            for (Map.Entry<String, String> rf : rodinFiles.entrySet()) {
                if (rf.getKey().endsWith(".buc") || rf.getKey().endsWith(".bum")) {
                    db.parse(new ByteArrayInputStream(rf.getValue().getBytes(StandardCharsets.UTF_8)));
                }
            }
            scaleCsv.append(String.format(Locale.US, "%d,%d,%d,true,true,%.2f,%d,%d,%d,true%n",
                    n, s.compensatableCount(), s.retriableCount(), genMs, loc, invCount, evtCount));
            System.out.printf(Locale.US, "N=%2d (k=%d,p=%d,m=%d) + Timeout + Parallel | %6.2f ms | LoC=%4d | Inv=%2d | Evt=%3d | XML=OK%n",
                    n, s.compensatableCount(), s.pivotIndex(), s.retriableCount(), genMs, loc, invCount, evtCount);
        }

        Path scaleCsvPath = resultsDir.resolve("scalability_n_step_v1.2.csv");
        Files.writeString(scaleCsvPath, scaleCsv.toString(), StandardCharsets.UTF_8);

        System.out.println("\nSaved CSVs:");
        System.out.println("  - " + genCsvPath.toAbsolutePath());
        System.out.println("  - " + scaleCsvPath.toAbsolutePath());
    }

    private static SagaSpec buildSyntheticNStep(int n, boolean timeout, boolean parallel) {
        SagaSpec s = new SagaSpec();
        s.prefix = "Scale" + n + "Saga";
        s.sagaTitle = "Scalability Benchmark " + n + "-Step Saga";
        s.maxTimeout = timeout ? 5 : 0;
        s.parallelFork = parallel;
        s.parallelBranchA = "branch_a";
        s.parallelBranchB = "branch_b";

        int k = Math.max(1, n - 3); // k compensatable, 1 pivot at k+1, m=2 retriable (strictly single-service)
        int piv = k + 1;
        for (int i = 1; i <= n; i++) {
            if (i < piv) {
                s.steps.add(new SagaSpec.StepSpec(i, "Service" + i, "T" + i + "_act" + i, "C" + i + "_comp" + i,
                        "fail_s" + i, null, SagaSpec.StepKind.COMPENSATABLE, i == Math.min(2, k)));
            } else if (i == piv) {
                s.steps.add(new SagaSpec.StepSpec(i, "PivotService", "T" + i + "_pivot", null,
                        "fail_pivot", null, SagaSpec.StepKind.PIVOT, false));
            } else {
                s.steps.add(new SagaSpec.StepSpec(i, "CommitService" + i, "T" + i + "_commit", null,
                        null, "retry_s" + i, SagaSpec.StepKind.RETRIABLE, false));
            }
        }
        s.validate();
        return s;
    }
}
