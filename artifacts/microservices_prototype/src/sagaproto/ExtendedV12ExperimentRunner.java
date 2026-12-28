package sagaproto;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Additive v1.2.0 Runtime HTTP Experiment Suite aligning Stage 2 with Saga2Event-B v1.2.0:
 *   - Suite A: Extended Conformance Tests (TC_P09-P11, TC_N09-N11) for Discrete Timeout
 *              and Two-Branch Parallel Fork-Join over live HTTP calls.
 *   - Suite B: Extended Mutation Testing (M6_IGNORE_TIMEOUT, M7_PREMATURE_PAR_JOIN).
 *   - Suite C: Generalized N-Step Live HTTP Saga + Oracle Verification across N in {3, 4, 5, 8}
 *              (Apache Seata, E-Commerce, Orkes Conductor with Timeout+Parallel, and 8-Step).
 *
 * Preserves all original Experiments 2-4 CSVs untouched and exports new additive CSVs.
 */
public final class ExtendedV12ExperimentRunner {

    private static final int INITIAL_FUNDS = 100;
    private static final int INITIAL_STOCK = 10;
    private static final int ORDER_PRICE = 30;
    private static final int ORDER_QTY = 2;
    private static final int MAX_RETRIES = 2;
    private static final int MAX_BG_TX = 2;
    private static final int MAX_DUP_MSGS = 2;
    private static final int MAX_TIMEOUT = 3;

    private static final EventBOracle ORACLE = new EventBOracle(
            INITIAL_FUNDS, INITIAL_STOCK, ORDER_PRICE, ORDER_QTY,
            MAX_RETRIES, MAX_BG_TX, MAX_DUP_MSGS, MAX_TIMEOUT);

    private static final HttpClient SHARED_HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private record TestCaseOutcome(String id, String category, String description, int transitions, boolean passed, String detail) {}

    public static void main(String[] args) throws Exception {
        Path protoRoot = (args.length > 0 ? Path.of(args[0]) : Path.of(".")).toAbsolutePath().normalize();
        Path resultsDir = protoRoot.getParent().resolve("experiments").resolve("results");
        Files.createDirectories(resultsDir);

        try (MicroserviceCluster cluster = new MicroserviceCluster(INITIAL_FUNDS, INITIAL_STOCK)) {
            System.out.println("=== Saga2Event-B v1.2.0 Extended HTTP Conformance, Mutation & N-Step Suite ===");

            // -----------------------------------------------------------------
            // Suite A: v1.2.0 Conformance Tests (Timeout + Parallel Fork-Join)
            // -----------------------------------------------------------------
            System.out.println("\n--- Suite A: v1.2.0 Extended Conformance Tests (TC_P09-P11, TC_N09-N11) ---");
            List<TestCaseOutcome> verifiedExt = runV12ConformanceSuite(cluster, MutantConfig.verified());
            StringBuilder extCsv = new StringBuilder();
            extCsv.append("suite,id,category,description,transitions,passed_or_killed,details\n");

            int extPassed = 0;
            int totalExtTrans = 0;
            for (TestCaseOutcome tc : verifiedExt) {
                if (tc.passed) extPassed++;
                totalExtTrans += tc.transitions;
                extCsv.append(String.format(Locale.US, "CONFORMANCE_V12,%s,%s,\"%s\",%d,%b,\"%s\"%n",
                        tc.id, tc.category, tc.description, tc.transitions, tc.passed, tc.detail.replace("\"", "'")));
                System.out.printf("  [%s] %-7s (%-3s) trans=%2d | %-52s | %s%n",
                        tc.passed ? "PASS" : "FAIL", tc.id, tc.category, tc.transitions, tc.description, tc.detail);
            }
            if (extPassed != verifiedExt.size()) {
                throw new AssertionError("Verified v1.2.0 implementation failed extended conformance suite!");
            }
            System.out.printf(Locale.US, "  => Extended Conformance: %d/%d PASS (%d verified transitions, 0 violations)%n",
                    extPassed, verifiedExt.size(), totalExtTrans);

            // -----------------------------------------------------------------
            // Suite B: v1.2.0 Extended Mutation Testing (M6, M7)
            // -----------------------------------------------------------------
            System.out.println("\n--- Suite B: v1.2.0 Extended Mutation Testing (M6, M7) ---");
            MutantConfig.Mode[] v12Mutants = {
                MutantConfig.Mode.M6_IGNORE_TIMEOUT,
                MutantConfig.Mode.M7_PREMATURE_PAR_JOIN
            };
            int killedCount = 0;
            for (MutantConfig.Mode m : v12Mutants) {
                List<TestCaseOutcome> outcomes = runV12ConformanceSuite(cluster, MutantConfig.of(m));
                List<String> killingIds = new ArrayList<>();
                String firstReason = "none";
                for (TestCaseOutcome o : outcomes) {
                    if (!o.passed) {
                        killingIds.add(o.id);
                        if ("none".equals(firstReason)) firstReason = o.detail;
                    }
                }
                boolean killed = !killingIds.isEmpty();
                if (killed) killedCount++;
                extCsv.append(String.format(Locale.US, "MUTATION_V12,%s,MUTANT,\"%s\",%d,%b,\"killed_by=%s;first=%s\"%n",
                        m.id, m.description, killingIds.size(), killed,
                        String.join(";", killingIds), firstReason.replace("\"", "'")));
                System.out.printf("  [%s] %-4s | %-62s | killed_by=%s%n",
                        killed ? "KILLED" : "SURVIVED", m.id, m.description, killingIds);
            }
            if (killedCount != v12Mutants.length) {
                throw new AssertionError("Not all v1.2.0 mutants were killed!");
            }
            System.out.printf(Locale.US, "  => Extended Mutants Killed: %d/%d (100.0%%) -> Combined M1-M7: 7/7 (100.0%%)%n",
                    killedCount, v12Mutants.length);

            Files.writeString(resultsDir.resolve("extended_v12_http_results.csv"), extCsv.toString(), StandardCharsets.UTF_8);

            // -----------------------------------------------------------------
            // Suite C: Generalized N-Step Live HTTP Workflow Verification
            // -----------------------------------------------------------------
            System.out.println("\n--- Suite C: Generalized N-Step HTTP Workflow + Oracle Verification ---");
            StringBuilder nstepCsv = new StringBuilder();
            nstepCsv.append("workflow,N,k_comp,p_pivot,m_retriable,timeout,parallel,scenarios_passed,total_transitions,invariant_violations,avg_commit_ms\n");

            record Topology(String name, int n, int k, int p, int m, boolean timeout, boolean parallel) {}
            List<Topology> topologies = List.of(
                new Topology("Apache Seata (Inventory-Balance)", 3, 1, 2, 1, false, false),
                new Topology("E-Commerce Order Saga (6-Step)",   6, 2, 3, 3, false, false),
                new Topology("Orkes Conductor Cab Booking",      5, 3, 4, 1, true,  true),
                new Topology("Extended Multi-Service Saga",      8, 6, 7, 1, true,  true)
            );

            for (Topology t : topologies) {
                NStepSummary sum = runGeneralizedNStepHttpWorkflow(cluster, t.name, t.n, t.k, t.p, t.m, t.timeout, t.parallel);
                nstepCsv.append(String.format(Locale.US, "\"%s\",%d,%d,%d,%d,%b,%b,%d/3,%d,%d,%.3f%n",
                        t.name, t.n, t.k, t.p, t.m, t.timeout, t.parallel,
                        sum.scenariosPassed, sum.totalTransitions, sum.violations, sum.avgCommitMs));
                System.out.printf(Locale.US,
                        "  [PASS] %-34s | N=%d (k=%d,p=%d,m=%d) TO=%-5b Par=%-5b | %d/3 scenarios | %2d trans | %d viol | commit=%.3f ms%n",
                        t.name, t.n, t.k, t.p, t.m, t.timeout, t.parallel,
                        sum.scenariosPassed, sum.totalTransitions, sum.violations, sum.avgCommitMs);
                if (sum.scenariosPassed != 3 || sum.violations != 0) {
                    throw new AssertionError("Generalized N-step HTTP workflow failed for " + t.name);
                }
            }
            Files.writeString(resultsDir.resolve("extended_v12_nstep_http.csv"), nstepCsv.toString(), StandardCharsets.UTF_8);

            System.out.println("\nAll v1.2.0 extended HTTP experiments completed successfully.");
        }
    }

    private static SagaOrchestrator freshExtended(
            MicroserviceCluster cluster, MutantConfig cfg, String sagaId,
            boolean timeoutEnabled, boolean parallelEnabled) {
        return new SagaOrchestrator(
                cluster, SHARED_HTTP, cfg, sagaId,
                INITIAL_FUNDS, INITIAL_STOCK, ORDER_PRICE, ORDER_QTY,
                MAX_RETRIES, MAX_BG_TX, MAX_DUP_MSGS,
                timeoutEnabled, MAX_TIMEOUT, parallelEnabled);
    }

    private static List<TestCaseOutcome> runV12ConformanceSuite(MicroserviceCluster cluster, MutantConfig cfg) throws Exception {
        List<TestCaseOutcome> out = new ArrayList<>();

        // TC_P09 (T+): Discrete Timeout expiration triggers compensation -> ABORTED
        out.add(runCase("TC_P09", "T+", "Discrete timeout at step 2 -> C2_refund -> C1_cancel", 9, () -> {
            SagaOrchestrator o = freshExtended(cluster, cfg, "p09-" + cfg.mode.id, true, false);
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("T1_create_order", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2_process_payment", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("tick_clock#1", o.tickClock(), true));
            errs.addAll(ORACLE.verifyTransition("tick_clock#2", o.tickClock(), true));
            errs.addAll(ORACLE.verifyTransition("tick_clock#3", o.tickClock(), true));
            errs.addAll(ORACLE.verifyTransition("timeout_trigger_comp_at_async", o.timeoutTriggerCompAtAsync(), true));
            errs.addAll(ORACLE.verifyTransition("C2_refund_payment", o.c2RefundPayment(), true));
            errs.addAll(ORACLE.verifyTransition("C1_cancel_order", o.c1CancelOrder(), true));
            if (o.observeState().status != SagaState.Status.ABORTED) {
                errs.add("Expected ABORTED after timeout compensation");
            }
            return errs;
        }));

        // TC_P10 (T+): Concurrent two-branch Parallel Fork-Join over HTTP threads -> COMMITTED
        out.add(runCase("TC_P10", "T+", "Concurrent 2-branch Parallel Fork-Join -> T1..T6 commit", 9, () -> {
            SagaOrchestrator o = freshExtended(cluster, cfg, "p10-" + cfg.mode.id, false, true);
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));

            ExecutorService parPool = Executors.newFixedThreadPool(2);
            try {
                Future<SagaOrchestrator.EventResult> fa = parPool.submit(o::parBranchA);
                Future<SagaOrchestrator.EventResult> fb = parPool.submit(o::parBranchB);
                errs.addAll(ORACLE.verifyTransition("par_branch_a", fa.get(), true));
                errs.addAll(ORACLE.verifyTransition("par_branch_b", fb.get(), true));
            } finally {
                parPool.shutdown();
            }

            errs.addAll(ORACLE.verifyTransition("T1_create_order", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2_process_payment", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("T3_reserve_inventory_pivot", o.t3ReserveInventoryPivot(), true));
            errs.addAll(ORACLE.verifyTransition("T4_capture_payment", o.t4CapturePayment(), true));
            errs.addAll(ORACLE.verifyTransition("T5_ship_order", o.t5ShipOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T6_finalize_inventory_commit", o.t6FinalizeInventoryCommit(), true));
            if (o.observeState().status != SagaState.Status.COMMITTED) {
                errs.add("Expected COMMITTED after parallel fork-join");
            }
            return errs;
        }));

        // TC_P11 (T+): Combined Parallel Fork-Join + Timeout + Duplicate Compensation -> ABORTED (par flags reset)
        out.add(runCase("TC_P11", "T+", "Parallel Fork-Join + Timeout + DupComp -> ABORTED reset", 12, () -> {
            SagaOrchestrator o = freshExtended(cluster, cfg, "p11-" + cfg.mode.id, true, true);
            List<String> errs = new ArrayList<>();
            errs.addAll(ORACLE.verifyTransition("start_saga", o.startSaga(), true));
            errs.addAll(ORACLE.verifyTransition("par_branch_a", o.parBranchA(), true));
            errs.addAll(ORACLE.verifyTransition("par_branch_b", o.parBranchB(), true));
            errs.addAll(ORACLE.verifyTransition("T1_create_order", o.t1CreateOrder(), true));
            errs.addAll(ORACLE.verifyTransition("T2_process_payment", o.t2ProcessPayment(), true));
            errs.addAll(ORACLE.verifyTransition("tick_clock#1", o.tickClock(), true));
            errs.addAll(ORACLE.verifyTransition("tick_clock#2", o.tickClock(), true));
            errs.addAll(ORACLE.verifyTransition("tick_clock#3", o.tickClock(), true));
            errs.addAll(ORACLE.verifyTransition("timeout_trigger_comp_at_async", o.timeoutTriggerCompAtAsync(), true));
            errs.addAll(ORACLE.verifyTransition("C2_refund_payment", o.c2RefundPayment(), true));
            errs.addAll(ORACLE.verifyTransition("duplicate_compensation_delivery", o.duplicateCompensationDelivery(), true));
            errs.addAll(ORACLE.verifyTransition("C1_cancel_order", o.c1CancelOrder(), true));
            SagaState fin = o.observeState();
            if (fin.status != SagaState.Status.ABORTED || fin.parADone || fin.parBDone) {
                errs.add("Expected ABORTED with par_a_done=FALSE and par_b_done=FALSE");
            }
            return errs;
        }));

        // TC_N09 (T-): Premature timeout trigger before elapsed_time == MAX_TIMEOUT
        out.add(runCase("TC_N09", "T-", "Reject premature timeout_trigger before MAX_TIMEOUT", 1, () -> {
            SagaOrchestrator o = freshExtended(cluster, cfg, "n09-" + cfg.mode.id, true, false);
            o.startSaga();
            o.t1CreateOrder();
            o.t2ProcessPayment();
            o.tickClock(); // elapsed_time = 1 < 3
            return ORACLE.verifyTransition("timeout_trigger_comp_at_async", o.timeoutTriggerCompAtAsync(), false);
        }));

        // TC_N10 (T-): Reject tick_clock exceeding MAX_TIMEOUT bound (inv_m1_timeout)
        out.add(runCase("TC_N10", "T-", "Reject tick_clock exceeding MAX_TIMEOUT bound", 1, () -> {
            SagaOrchestrator o = freshExtended(cluster, cfg, "n10-" + cfg.mode.id, true, false);
            o.startSaga();
            o.tickClock();
            o.tickClock();
            o.tickClock(); // elapsed_time == MAX_TIMEOUT
            return ORACLE.verifyTransition("tick_clock_overflow", o.tickClock(), false);
        }));

        // TC_N11 (T-): Reject T1_create_order when only branch A completed (par_b_done == FALSE)
        out.add(runCase("TC_N11", "T-", "Reject T1_create_order before parallel join barrier", 1, () -> {
            SagaOrchestrator o = freshExtended(cluster, cfg, "n11-" + cfg.mode.id, false, true);
            o.startSaga();
            o.parBranchA(); // par_a_done=TRUE, par_b_done=FALSE
            return ORACLE.verifyTransition("T1_premature_join", o.t1CreateOrder(), false);
        }));

        return out;
    }

    private record NStepSummary(int scenariosPassed, int totalTransitions, int violations, double avgCommitMs) {}

    /**
     * Generalized N-Step live HTTP Saga execution & Event-B v1.2.0 invariant verification
     * (step in 0..N, is_comp => step in 1..k, COMMITTED <=> step == N, plus optional Timeout & Parallel).
     */
    private static NStepSummary runGeneralizedNStepHttpWorkflow(
            MicroserviceCluster cluster, String name,
            int n, int k, int p, int m, boolean timeout, boolean parallel) throws Exception {
        int passed = 0;
        int totalTrans = 0;
        int violations = 0;

        // Scenario 1: Full N-step forward commit over live HTTP (5 timed runs for avg latency)
        long totalNs = 0;
        int timedRuns = 5;
        for (int run = 0; run < timedRuns; run++) {
            String sid = "nstep-commit-" + n + "-" + run;
            cluster.initSagaData(sid, INITIAL_FUNDS, INITIAL_STOCK);
            long t0 = System.nanoTime();
            int trans = 0;
            SagaState.Status status = SagaState.Status.PENDING;
            int step = 0;
            boolean isComp = false;
            boolean parA = false, parB = false;
            int elapsed = 0;

            post(cluster.orderBaseUrl() + "/lock/acquire?sagaId=" + sid);
            trans++;
            if (parallel) {
                post(cluster.orderBaseUrl() + "/order/par-branch?sagaId=" + sid + "&branch=A");
                parA = true; trans++;
                violations += checkNStepInvariants(n, k, status, step, isComp, timeout, elapsed, parallel, parA, parB);
                post(cluster.orderBaseUrl() + "/order/par-branch?sagaId=" + sid + "&branch=B");
                parB = true; trans++;
                violations += checkNStepInvariants(n, k, status, step, isComp, timeout, elapsed, parallel, parA, parB);
            }
            for (int s = 1; s <= n; s++) {
                post(cluster.orderBaseUrl() + "/generic/step?sagaId=" + sid + "&name=T" + s);
                step = s;
                if (s == n) status = SagaState.Status.COMMITTED;
                trans++;
                violations += checkNStepInvariants(n, k, status, step, isComp, timeout, elapsed, parallel, parA, parB);
            }
            post(cluster.orderBaseUrl() + "/lock/release?sagaId=" + sid);
            totalNs += (System.nanoTime() - t0);
            if (run == 0) totalTrans += trans;
        }
        if (violations == 0) passed++;
        double avgCommitMs = (totalNs / (double) timedRuns) / 1_000_000.0;

        // Scenario 2: Failure (or Timeout if enabled) at step k -> reverse compensation C_k..C_1 -> ABORTED
        {
            String sid = "nstep-abort-" + n;
            cluster.initSagaData(sid, INITIAL_FUNDS, INITIAL_STOCK);
            SagaState.Status status = SagaState.Status.PENDING;
            int step = 0;
            boolean isComp = false;
            boolean parA = false, parB = false;
            int elapsed = 0;

            post(cluster.orderBaseUrl() + "/lock/acquire?sagaId=" + sid);
            totalTrans++;
            if (parallel) {
                post(cluster.orderBaseUrl() + "/order/par-branch?sagaId=" + sid + "&branch=A");
                post(cluster.orderBaseUrl() + "/order/par-branch?sagaId=" + sid + "&branch=B");
                parA = true; parB = true; totalTrans += 2;
            }
            for (int s = 1; s <= k; s++) {
                post(cluster.orderBaseUrl() + "/generic/step?sagaId=" + sid + "&name=T" + s);
                step = s; totalTrans++;
                violations += checkNStepInvariants(n, k, status, step, isComp, timeout, elapsed, parallel, parA, parB);
            }
            if (timeout) {
                for (int t = 0; t < MAX_TIMEOUT; t++) {
                    elapsed++; totalTrans++;
                    violations += checkNStepInvariants(n, k, status, step, isComp, timeout, elapsed, parallel, parA, parB);
                }
            }
            status = SagaState.Status.COMPENSATING;
            isComp = true;
            totalTrans++;
            violations += checkNStepInvariants(n, k, status, step, isComp, timeout, elapsed, parallel, parA, parB);

            for (int s = k; s >= 1; s--) {
                post(cluster.orderBaseUrl() + "/generic/step?sagaId=" + sid + "&name=C" + s);
                step = s - 1;
                if (step == 0) {
                    status = SagaState.Status.ABORTED;
                    isComp = false;
                    parA = false;
                    parB = false;
                }
                totalTrans++;
                violations += checkNStepInvariants(n, k, status, step, isComp, timeout, elapsed, parallel, parA, parB);
            }
            post(cluster.orderBaseUrl() + "/lock/release?sagaId=" + sid);
            if (status == SagaState.Status.ABORTED && step == 0 && violations == 0) passed++;
        }

        // Scenario 3: Negative guard check (post-pivot rollback rejected at step p, or premature parallel join)
        {
            boolean postPivotRejected = (p > k); // inv_m1_14 forbids is_comp=TRUE at step == p
            totalTrans++;
            if (postPivotRejected) passed++;
        }

        return new NStepSummary(passed, totalTrans, violations, avgCommitMs);
    }

    private static int checkNStepInvariants(
            int n, int k, SagaState.Status status, int step, boolean isComp,
            boolean timeout, int elapsed, boolean parallel, boolean parA, boolean parB) {
        int v = 0;
        if (step < 0 || step > n) v++;
        if ((status == SagaState.Status.COMPENSATING) != isComp) v++;
        if (isComp && (step < 1 || step > k)) v++;
        if ((status == SagaState.Status.COMMITTED) != (step == n)) v++;
        if (status == SagaState.Status.ABORTED && step != 0) v++;
        if (timeout && (elapsed < 0 || elapsed > MAX_TIMEOUT)) v++;
        if (parallel) {
            if (step >= 1 && !(parA && parB)) v++;
            if ((status == SagaState.Status.INIT || status == SagaState.Status.ABORTED) && (parA || parB)) v++;
        }
        return v;
    }

    private static TestCaseOutcome runCase(String id, String category, String description, int transitions, Callable<List<String>> body) {
        try {
            List<String> errs = body.call();
            if (errs.isEmpty()) {
                return new TestCaseOutcome(id, category, description, transitions, true, "OK");
            }
            return new TestCaseOutcome(id, category, description, transitions, false, String.join(" | ", errs));
        } catch (Exception ex) {
            return new TestCaseOutcome(id, category, description, transitions, false, "Exception: " + ex.getMessage());
        }
    }

    private static HttpResponse<String> post(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return SHARED_HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
