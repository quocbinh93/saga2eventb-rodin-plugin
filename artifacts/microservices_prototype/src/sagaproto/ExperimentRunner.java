package sagaproto;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Executes Experiments 2, 3, and 4 on the 4-service Java 17 HTTP Microservices prototype:
 *   - Experiment 2: Model-Derived Conformance Testing (8 T+, 8 T-, + 200 Randomized Concurrent Stress Sagas)
 *   - Experiment 3: Seeded Fault Injection / Mutation Testing (M1–M5)
 *   - Experiment 4: Performance Overhead & Consistency Anomaly Benchmark (Baseline vs. Verified)
 *
 * Exports reproducible CSV tables to experiments/results/ and a summary report to experiments/.
 */
public final class ExperimentRunner {

    private static final int INITIAL_FUNDS = 100;
    private static final int INITIAL_STOCK = 10;
    private static final int ORDER_PRICE = 30;
    private static final int ORDER_QTY = 2;
    private static final int MAX_RETRIES = 2;
    private static final int MAX_BG_TX = 2;
    private static final int MAX_DUP_MSGS = 2;

    private static final EventBOracle ORACLE = new EventBOracle(
            INITIAL_FUNDS, INITIAL_STOCK, ORDER_PRICE, ORDER_QTY,
            MAX_RETRIES, MAX_BG_TX, MAX_DUP_MSGS);

    private static final HttpClient SHARED_HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private record TestCaseOutcome(String id, String category, String description, boolean passed, String detail) {}

    public static void main(String[] args) throws Exception {
        Path protoRoot = (args.length > 0 ? Path.of(args[0]) : Path.of(".")).toAbsolutePath().normalize();
        Path resultsDir = protoRoot.getParent().resolve("experiments").resolve("results");
        Files.createDirectories(resultsDir);

        try (MicroserviceCluster cluster = new MicroserviceCluster(INITIAL_FUNDS, INITIAL_STOCK)) {
            System.out.println("=== 4 HTTP Microservices Started ===");
            System.out.println("  OrderService     : " + cluster.orderBaseUrl());
            System.out.println("  PaymentService   : " + cluster.paymentBaseUrl());
            System.out.println("  InventoryService : " + cluster.inventoryBaseUrl());
            System.out.println("  ShippingService  : " + cluster.shippingBaseUrl());
            System.out.println();

            // -----------------------------------------------------------------
            // Experiment 2: Conformance & Concurrent Stress Testing
            // -----------------------------------------------------------------
            System.out.println("=== Experiment 2: Model-Derived Conformance & Concurrent Stress Testing ===");
            List<TestCaseOutcome> verifiedSuite = runConformanceSuite(cluster, MutantConfig.verified());
            int confPassed = 0;
            StringBuilder confCsv = new StringBuilder();
            confCsv.append("test_id,category,description,passed,details\n");
            for (TestCaseOutcome tc : verifiedSuite) {
                if (tc.passed) confPassed++;
                confCsv.append(String.format(Locale.US, "%s,%s,\"%s\",%b,\"%s\"%n",
                        tc.id, tc.category, tc.description, tc.passed, tc.detail.replace("\"", "'")));
                System.out.printf("  [%s] %-7s (%-3s) %-45s | %s%n",
                        tc.passed ? "PASS" : "FAIL", tc.id, tc.category, tc.description, tc.detail);
            }

            // Randomized Concurrent Stress / Fuzzing (200 Sagas)
            StressSummary stress = runRandomizedStressSuite(cluster, 200);
            confCsv.append(String.format(Locale.US,
                    "TC_STRESS,STRESS,\"200 randomized concurrent Saga lifecycles (commit/abort/retry/dup/bg)\",%b,\"runs=%d;transitions=%d;violations=%d;time_ms=%.2f\"%n",
                    stress.invariantViolations == 0, stress.runs, stress.totalTransitions,
                    stress.invariantViolations, stress.elapsedMs));
            System.out.printf(Locale.US,
                    "  [%s] TC_STRESS (STRESS) %d runs, %d transitions, %d invariant violations in %.2f ms%n%n",
                    stress.invariantViolations == 0 ? "PASS" : "FAIL",
                    stress.runs, stress.totalTransitions, stress.invariantViolations, stress.elapsedMs);

            Files.writeString(resultsDir.resolve("conformance_test_results.csv"), confCsv.toString(), StandardCharsets.UTF_8);
            if (confPassed != verifiedSuite.size() || stress.invariantViolations != 0) {
                throw new AssertionError("Verified implementation failed conformance or stress suite!");
            }

            // -----------------------------------------------------------------
            // Experiment 3: Seeded Fault Injection / Mutation Testing (M1–M5)
            // -----------------------------------------------------------------
            System.out.println("=== Experiment 3: Fault Injection / Mutation Testing (M1–M5) ===");
            MutantConfig.Mode[] mutants = {
                MutantConfig.Mode.M1_SKIP_COMPENSATION,
                MutantConfig.Mode.M2_OUT_OF_ORDER_COMP,
                MutantConfig.Mode.M3_NO_IDEMPOTENCY,
                MutantConfig.Mode.M4_NO_SEMANTIC_LOCK,
                MutantConfig.Mode.M5_PIVOT_VIOLATION
            };
            StringBuilder mutCsv = new StringBuilder();
            mutCsv.append("mutant_id,fault_description,killed,tests_failed,killing_tests,first_oracle_violation\n");
            int killedCount = 0;
            for (MutantConfig.Mode m : mutants) {
                List<TestCaseOutcome> outcomes = runConformanceSuite(cluster, MutantConfig.of(m));
                List<String> killingIds = new ArrayList<>();
                String firstReason = "none";
                for (TestCaseOutcome o : outcomes) {
                    if (!o.passed) {
                        killingIds.add(o.id);
                        if ("none".equals(firstReason)) {
                            firstReason = o.detail;
                        }
                    }
                }
                boolean killed = !killingIds.isEmpty();
                if (killed) killedCount++;
                mutCsv.append(String.format(Locale.US, "%s,\"%s\",%b,%d,\"%s\",\"%s\"%n",
                        m.id, m.description, killed, killingIds.size(),
                        String.join(";", killingIds), firstReason.replace("\"", "'")));
                System.out.printf("  [%s] %-4s | %-58s | killed_by=%s%n",
                        killed ? "KILLED" : "SURVIVED", m.id, m.description, killingIds);
            }
            double killRate = (killedCount * 100.0) / mutants.length;
            System.out.printf(Locale.US, "  => Mutation Kill Rate: %d / %d (%.1f%%)%n%n",
                    killedCount, mutants.length, killRate);
            Files.writeString(resultsDir.resolve("mutation_testing_results.csv"), mutCsv.toString(), StandardCharsets.UTF_8);

            // -----------------------------------------------------------------
            // Experiment 4: Performance Overhead & Consistency Anomaly Benchmark
            // -----------------------------------------------------------------
            System.out.println("=== Experiment 4: Performance Overhead & Anomaly Benchmark (Baseline vs. Verified) ===");
            int[] concurrencyLevels = {1, 4, 8, 16};
            int txPerTrial = 200;
            int trials = 5;
            int warmupTx = 300;

            // Warmup JIT & HTTP keep-alive pools thoroughly before timing
            runBenchmarkWorkload(cluster, MutantConfig.Mode.BASELINE_UNPROTECTED, 4, warmupTx);
            runBenchmarkWorkload(cluster, MutantConfig.Mode.VERIFIED, 4, warmupTx);
            runBenchmarkWorkload(cluster, MutantConfig.Mode.BASELINE_UNPROTECTED, 1, warmupTx);
            runBenchmarkWorkload(cluster, MutantConfig.Mode.VERIFIED, 1, warmupTx);

            StringBuilder perfCsv = new StringBuilder();
            perfCsv.append("concurrency,mode,transactions,mean_ms,p50_ms,p95_ms,p99_ms,throughput_tx_per_s,overhead_pct,consistency_anomalies,anomaly_rate_pct\n");

            for (int c : concurrencyLevels) {
                BenchResult base = runMultiTrialBenchmark(cluster, MutantConfig.Mode.BASELINE_UNPROTECTED, c, txPerTrial, trials);
                BenchResult ver = runMultiTrialBenchmark(cluster, MutantConfig.Mode.VERIFIED, c, txPerTrial, trials);
                double overheadPct = ((ver.meanMs - base.meanMs) / base.meanMs) * 100.0;
                int totalTx = txPerTrial * trials;

                perfCsv.append(String.format(Locale.US,
                        "%d,Baseline,%d,%.3f,%.3f,%.3f,%.3f,%.2f,0.00,%d,%.2f%n",
                        c, totalTx, base.meanMs, base.p50Ms, base.p95Ms, base.p99Ms,
                        base.throughputTxPerSec, base.anomalies, (base.anomalies * 100.0) / totalTx));
                perfCsv.append(String.format(Locale.US,
                        "%d,Verified,%d,%.3f,%.3f,%.3f,%.3f,%.2f,%.2f,%d,%.2f%n",
                        c, totalTx, ver.meanMs, ver.p50Ms, ver.p95Ms, ver.p99Ms,
                        ver.throughputTxPerSec, overheadPct, ver.anomalies, (ver.anomalies * 100.0) / totalTx));

                System.out.printf(Locale.US,
                        "  C=%2d | Baseline: mean=%6.3f ms (p50=%6.3f p95=%6.3f) %7.1f tx/s anomalies=%3d/%d | Verified: mean=%6.3f ms (p50=%6.3f p95=%6.3f) %7.1f tx/s overhead=%+6.2f%% anomalies=%d/%d%n",
                        c, base.meanMs, base.p50Ms, base.p95Ms, base.throughputTxPerSec, base.anomalies, totalTx,
                        ver.meanMs, ver.p50Ms, ver.p95Ms, ver.throughputTxPerSec, overheadPct, ver.anomalies, totalTx);
            }
            Files.writeString(resultsDir.resolve("performance_overhead.csv"), perfCsv.toString(), StandardCharsets.UTF_8);

            System.out.println("\nAll runtime experiments (Experiments 2, 3, 4) completed successfully.");
            System.out.println("CSV outputs saved under: " + resultsDir.toAbsolutePath());
        }
    }

    private static SagaOrchestrator freshOrchestrator(MicroserviceCluster cluster, MutantConfig cfg, String sagaId) {
        return new SagaOrchestrator(
                cluster, SHARED_HTTP, cfg, sagaId,
                INITIAL_FUNDS, INITIAL_STOCK, ORDER_PRICE, ORDER_QTY,
                MAX_RETRIES, MAX_BG_TX, MAX_DUP_MSGS);
    }

    private static List<TestCaseOutcome> runConformanceSuite(MicroserviceCluster cluster, MutantConfig cfg) throws Exception {
        List<TestCaseOutcome> out = new ArrayList<>();

        // --- Positive Tests (T+) ---
        out.add(runCase("TC_P01", "T+", "Full forward commit workflow (T1->T2->T3->T4)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p01");
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("T1_create_order", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2_process_payment", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("T3_reserve_inventory_pivot", o.t3ReserveInventoryPivot(), true));
            errs.addAll(ORACLE.verifyTransition("T4_ship_order_commit", o.t4ShipOrderCommit(), true));
            if (o.observeState().status != SagaState.Status.COMMITTED) {
                errs.add("Expected COMMITTED");
            }
            return errs;
        }));

        out.add(runCase("TC_P02", "T+", "Retriable shipping succeeds after 2 retries", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p02");
            cluster.setTransientShipFailures("p02", 2);
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("T1", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("T3", o.t3ReserveInventoryPivot(), true));
            errs.addAll(ORACLE.verifyTransition("retry_shipping#1", o.retryShipping(), true));
            errs.addAll(ORACLE.verifyTransition("retry_shipping#2", o.retryShipping(), true));
            errs.addAll(ORACLE.verifyTransition("T4_commit", o.t4ShipOrderCommit(), true));
            if (o.observeState().retryCount != 2 || o.observeState().status != SagaState.Status.COMMITTED) {
                errs.add("Expected retryCount=2 and COMMITTED");
            }
            return errs;
        }));

        out.add(runCase("TC_P03", "T+", "Early abort on fail_at_order (step 0)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p03");
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("fail_at_order", o.failAtOrder(), true));
            if (o.observeState().status != SagaState.Status.ABORTED) errs.add("Expected ABORTED");
            return errs;
        }));

        out.add(runCase("TC_P04", "T+", "Fail at payment -> compensate C1_cancel_order", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p04");
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("T1", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("fail_at_payment", o.failAtPayment(), true));
            errs.addAll(ORACLE.verifyTransition("C1_cancel_order", o.c1CancelOrder(), true));
            if (o.observeState().status != SagaState.Status.ABORTED) errs.add("Expected ABORTED");
            return errs;
        }));

        out.add(runCase("TC_P05", "T+", "Fail at inventory -> reverse C2_refund -> C1_cancel", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p05");
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("T1", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("fail_at_inventory", o.failAtInventory(), true));
            errs.addAll(ORACLE.verifyTransition("C2_refund_payment", o.c2RefundPayment(), true));
            errs.addAll(ORACLE.verifyTransition("C1_cancel_order", o.c1CancelOrder(), true));
            if (o.observeState().status != SagaState.Status.ABORTED) errs.add("Expected ABORTED");
            return errs;
        }));

        out.add(runCase("TC_P06", "T+", "Idempotent duplicate payment delivery ignored", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p06");
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("T1", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("dup_pay#1", o.duplicatePaymentDelivery(), true));
            errs.addAll(ORACLE.verifyTransition("dup_pay#2", o.duplicatePaymentDelivery(), true));
            errs.addAll(ORACLE.verifyTransition("T3", o.t3ReserveInventoryPivot(), true));
            errs.addAll(ORACLE.verifyTransition("T4", o.t4ShipOrderCommit(), true));
            return errs;
        }));

        out.add(runCase("TC_P07", "T+", "Idempotent duplicate compensation refund ignored", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p07");
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("T1", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("fail_at_inventory", o.failAtInventory(), true));
            errs.addAll(ORACLE.verifyTransition("C2_refund", o.c2RefundPayment(), true));
            errs.addAll(ORACLE.verifyTransition("dup_comp#1", o.duplicateCompensationDelivery(), true));
            errs.addAll(ORACLE.verifyTransition("C1_cancel", o.c1CancelOrder(), true));
            return errs;
        }));

        out.add(runCase("TC_P08", "T+", "Concurrent background saga lock when unlocked", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "p08");
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("bg_acquire#1", o.bgSagaAcquireLock(false), true));
            errs.addAll(ORACLE.verifyTransition("bg_release#1", o.bgSagaReleaseLock(), true));
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("fail_at_order", o.failAtOrder(), true));
            errs.addAll(ORACLE.verifyTransition("bg_acquire#2", o.bgSagaAcquireLock(false), true));
            errs.addAll(ORACLE.verifyTransition("bg_release#2", o.bgSagaReleaseLock(), true));
            return errs;
        }));

        // --- Negative Guard-Violation Tests (T-) ---
        out.add(runCase("TC_N01", "T-", "Reject T2_process_payment before T1 (step=0)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n01");
            o.startSaga();
            return ORACLE.verifyTransition("T2_invalid_step0", o.t2ProcessPayment(), false);
        }));

        out.add(runCase("TC_N02", "T-", "Reject T3_pivot before payment (step=1)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n02");
            o.startSaga();
            o.t1CreateOrder();
            return ORACLE.verifyTransition("T3_invalid_step1", o.t3ReserveInventoryPivot(), false);
        }));

        out.add(runCase("TC_N03", "T-", "Reject T4_commit before pivot (step=2)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n03");
            o.startSaga();
            o.t1CreateOrder();
            o.t2ProcessPayment();
            return ORACLE.verifyTransition("T4_invalid_step2", o.t4ShipOrderCommit(), false);
        }));

        out.add(runCase("TC_N04", "T-", "Reject out-of-order C1_cancel before C2_refund (M2)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n04");
            o.startSaga();
            o.t1CreateOrder();
            o.t2ProcessPayment();
            o.failAtInventory();
            return ORACLE.verifyTransition("C1_out_of_order_step2", o.c1CancelOrder(), false);
        }));

        out.add(runCase("TC_N05", "T-", "Reject rollback/compensation after Pivot T3 (M5)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n05");
            o.startSaga();
            o.t1CreateOrder();
            o.t2ProcessPayment();
            o.t3ReserveInventoryPivot();
            return ORACLE.verifyTransition("fail_after_pivot_step3", o.failAtInventory(), false);
        }));

        out.add(runCase("TC_N06", "T-", "Reject concurrent bg_lock while sem_lock active (M4)", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n06");
            o.startSaga();
            o.t1CreateOrder();
            o.t2ProcessPayment();
            return ORACLE.verifyTransition("bg_acquire_while_locked", o.bgSagaAcquireLock(true), false);
        }));

        out.add(runCase("TC_N07", "T-", "Reject retry_shipping exceeding MAX_RETRIES", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n07");
            cluster.setTransientShipFailures("n07", 3);
            o.startSaga();
            o.t1CreateOrder();
            o.t2ProcessPayment();
            o.t3ReserveInventoryPivot();
            o.retryShipping();
            o.retryShipping();
            return ORACLE.verifyTransition("retry_exceeds_max", o.retryShipping(), false);
        }));

        out.add(runCase("TC_N08", "T-", "Reject start_saga on terminal COMMITTED state", () -> {
            SagaOrchestrator o = freshOrchestrator(cluster, cfg, "n08");
            o.startSaga();
            o.t1CreateOrder();
            o.t2ProcessPayment();
            o.t3ReserveInventoryPivot();
            o.t4ShipOrderCommit();
            return ORACLE.verifyTransition("restart_committed", o.startSaga(), false);
        }));

        return out;
    }

    private static TestCaseOutcome runCase(String id, String cat, String desc, Callable<List<String>> fn) {
        try {
            List<String> violations = fn.call();
            if (violations.isEmpty()) {
                return new TestCaseOutcome(id, cat, desc, true, "OK (0 oracle violations)");
            }
            return new TestCaseOutcome(id, cat, desc, false, violations.get(0));
        } catch (Exception ex) {
            return new TestCaseOutcome(id, cat, desc, false, "Exception: " + ex.getMessage());
        }
    }

    private record StressSummary(int runs, int totalTransitions, int invariantViolations, double elapsedMs) {}

    private static StressSummary runRandomizedStressSuite(MicroserviceCluster cluster, int runs) throws Exception {
        Random rnd = new Random(20261127L);
        int transitions = 0;
        int violations = 0;
        long t0 = System.nanoTime();

        ExecutorService bgPool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < runs; i++) {
                SagaOrchestrator o = freshOrchestrator(cluster, MutantConfig.verified(), "stress-" + i);

                // Concurrent thread continuously attempts background lock acquisition during Saga execution
                CountDownLatch done = new CountDownLatch(1);
                Future<Integer> bgViolationsFuture = bgPool.submit(() -> {
                    int localViol = 0;
                    for (int k = 0; k < 3; k++) {
                        try {
                            SagaOrchestrator.EventResult r = o.bgSagaAcquireLock(true);
                            localViol += ORACLE.checkInvariants(r.after).size();
                            if (r.accepted) {
                                SagaOrchestrator.EventResult rel = o.bgSagaReleaseLock();
                                localViol += ORACLE.checkInvariants(rel.after).size();
                            }
                        } catch (Exception ignored) {
                            localViol++;
                        }
                    }
                    done.countDown();
                    return localViol;
                });

                // Wait until bg thread is not holding lock if it grabbed before start
                while (true) {
                    SagaOrchestrator.EventResult r = o.startSaga();
                    transitions++;
                    violations += ORACLE.checkInvariants(r.after).size();
                    if (r.accepted) break;
                    Thread.yield();
                }

                int path = rnd.nextInt(4);
                if (path == 0) {
                    // Fail at order
                    violations += ORACLE.verifyTransition("fail0", o.failAtOrder(), true).size();
                    transitions++;
                } else if (path == 1) {
                    // Fail at payment -> C1
                    violations += ORACLE.verifyTransition("T1", o.t1CreateOrder(), true).size();
                    violations += ORACLE.verifyTransition("fail1", o.failAtPayment(), true).size();
                    violations += ORACLE.verifyTransition("C1", o.c1CancelOrder(), true).size();
                    transitions += 3;
                } else if (path == 2) {
                    // Fail at inventory -> C2 (+ optional dup) -> C1
                    violations += ORACLE.verifyTransition("T1", o.t1CreateOrder(), true).size();
                    violations += ORACLE.verifyTransition("T2", o.t2ProcessPayment(), true).size();
                    if (rnd.nextBoolean()) {
                        violations += ORACLE.verifyTransition("dupP", o.duplicatePaymentDelivery(), true).size();
                        transitions++;
                    }
                    violations += ORACLE.verifyTransition("fail2", o.failAtInventory(), true).size();
                    violations += ORACLE.verifyTransition("C2", o.c2RefundPayment(), true).size();
                    if (rnd.nextBoolean()) {
                        violations += ORACLE.verifyTransition("dupC", o.duplicateCompensationDelivery(), true).size();
                        transitions++;
                    }
                    violations += ORACLE.verifyTransition("C1", o.c1CancelOrder(), true).size();
                    transitions += 5;
                } else {
                    // Full commit with optional duplicate payment + optional retries
                    violations += ORACLE.verifyTransition("T1", o.t1CreateOrder(), true).size();
                    violations += ORACLE.verifyTransition("T2", o.t2ProcessPayment(), true).size();
                    if (rnd.nextBoolean()) {
                        violations += ORACLE.verifyTransition("dupP", o.duplicatePaymentDelivery(), true).size();
                        transitions++;
                    }
                    violations += ORACLE.verifyTransition("T3", o.t3ReserveInventoryPivot(), true).size();
                    int retries = rnd.nextInt(MAX_RETRIES + 1);
                    cluster.setTransientShipFailures("stress-" + i, retries);
                    for (int r = 0; r < retries; r++) {
                        violations += ORACLE.verifyTransition("retry", o.retryShipping(), true).size();
                        transitions++;
                    }
                    violations += ORACLE.verifyTransition("T4", o.t4ShipOrderCommit(), true).size();
                    transitions += 4;
                }

                done.await();
                violations += bgViolationsFuture.get();
            }
        } finally {
            bgPool.shutdownNow();
        }
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        return new StressSummary(runs, transitions, violations, elapsedMs);
    }

    private record BenchResult(
            double meanMs, double p50Ms, double p95Ms, double p99Ms,
            double throughputTxPerSec, int anomalies) {}

    private static BenchResult runMultiTrialBenchmark(
            MicroserviceCluster cluster,
            MutantConfig.Mode mode,
            int concurrency,
            int txPerTrial,
            int trials) throws Exception {
        double[] means = new double[trials];
        double[] p50s = new double[trials];
        double[] p95s = new double[trials];
        double[] p99s = new double[trials];
        double[] tps = new double[trials];
        int totalAnomalies = 0;
        for (int t = 0; t < trials; t++) {
            BenchResult r = runBenchmarkWorkload(cluster, mode, concurrency, txPerTrial);
            means[t] = r.meanMs;
            p50s[t] = r.p50Ms;
            p95s[t] = r.p95Ms;
            p99s[t] = r.p99Ms;
            tps[t] = r.throughputTxPerSec;
            totalAnomalies += r.anomalies;
        }
        Arrays.sort(means);
        Arrays.sort(p50s);
        Arrays.sort(p95s);
        Arrays.sort(p99s);
        Arrays.sort(tps);
        int mid = trials / 2;
        return new BenchResult(means[mid], p50s[mid], p95s[mid], p99s[mid], tps[mid], totalAnomalies);
    }

    /**
     * Benchmarks N full 4-service HTTP Saga executions under concurrency C,
     * with 10% duplicate payment deliveries and concurrent background contention.
     */
    private static BenchResult runBenchmarkWorkload(
            MicroserviceCluster cluster,
            MutantConfig.Mode mode,
            int concurrency,
            int totalTx) throws Exception {

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        double[] latenciesMs = new double[totalTx];
        AtomicInteger anomalies = new AtomicInteger(0);
        MutantConfig cfg = MutantConfig.of(mode);

        long wallStart = System.nanoTime();
        List<Future<?>> futures = new ArrayList<>(totalTx);

        for (int i = 0; i < totalTx; i++) {
            final int txIdx = i;
            futures.add(pool.submit(() -> {
                long t0 = System.nanoTime();
                try {
                    String sid = "bench-" + mode.id + "-c" + concurrency + "-" + txIdx;
                    SagaOrchestrator o = new SagaOrchestrator(
                            cluster, SHARED_HTTP, cfg, sid,
                            INITIAL_FUNDS, INITIAL_STOCK, ORDER_PRICE, ORDER_QTY,
                            MAX_RETRIES, MAX_BG_TX, MAX_DUP_MSGS);
                    o.startSaga();
                    o.t1CreateOrder();
                    o.t2ProcessPayment();
                    // Inject 10% duplicate async payment delivery
                    if (txIdx % 10 == 0) {
                        o.duplicatePaymentDelivery();
                    }
                    // Inject 10% concurrent background stock access attempt during active Saga
                    if (txIdx % 10 == 5) {
                        o.bgSagaAcquireLock(true);
                        o.bgSagaReleaseLock();
                    }
                    o.t3ReserveInventoryPivot();
                    o.t4ShipOrderCommit();

                    SagaState fin = o.observeState();
                    boolean fundsOk = (fin.userBalance == INITIAL_FUNDS - ORDER_PRICE)
                            && (fin.userBalance + fin.heldFunds + fin.paidFunds == INITIAL_FUNDS);
                    boolean stockOk = (fin.stockAvailable == INITIAL_STOCK - ORDER_QTY)
                            && (fin.stockAvailable + fin.stockReserved + fin.stockSold == INITIAL_STOCK);
                    if (!fundsOk || !stockOk) {
                        anomalies.incrementAndGet();
                    }
                } catch (Exception ex) {
                    anomalies.incrementAndGet();
                } finally {
                    latenciesMs[txIdx] = (System.nanoTime() - t0) / 1_000_000.0;
                }
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
        double wallSec = (System.nanoTime() - wallStart) / 1_000_000_000.0;
        pool.shutdownNow();

        Arrays.sort(latenciesMs);
        double sum = 0.0;
        for (double v : latenciesMs) sum += v;
        double mean = sum / latenciesMs.length;
        double p50 = percentile(latenciesMs, 0.50);
        double p95 = percentile(latenciesMs, 0.95);
        double p99 = percentile(latenciesMs, 0.99);
        double throughput = totalTx / wallSec;

        return new BenchResult(mean, p50, p95, p99, throughput, anomalies.get());
    }

    private static double percentile(double[] sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(idx, sorted.length - 1))];
    }
}
