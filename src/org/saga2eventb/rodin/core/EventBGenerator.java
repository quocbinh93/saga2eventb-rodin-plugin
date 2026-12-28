package org.saga2eventb.rodin.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Generalized N-step automated translator from {@link SagaSpec} (k >= 1 Compensatable,
 * 1 Pivot, m >= 1 Retriable, total N >= 3, with optional discrete timeout MAX_TIMEOUT)
 * into a 4-level Event-B refinement chain (C0, M0 ⊑ M1 ⊑ M2 ⊑ M3), a finite ProB
 * model-checking instantiation (C_MC, M_MC), and a Conformance Test Oracle Catalog.
 */
public final class EventBGenerator {

    private EventBGenerator() {}

    public static Map<String, String> generateAll(SagaSpec spec) {
        spec.validate();
        Map<String, String> files = new LinkedHashMap<>();
        String p = spec.prefix;

        files.put(p + "_Context.ctx", generateContext(spec));
        files.put(p + "_Abstract.mch", generateAbstract(spec));
        files.put(p + "_Sequential.mch", generateSequential(spec));
        files.put(p + "_Concurrency.mch", generateConcurrency(spec));
        files.put(p + "_AsyncMessaging.mch", generateAsyncMessaging(spec));
        files.put(p + "_Context_MC.ctx", generateContextMC(spec));
        files.put(p + "_MC.mch", generateMachineMC(spec));
        files.put(p + "_TestOracles.md", generateConformanceOracleCatalog(spec));

        return files;
    }

    public static void writeAll(SagaSpec spec, Path outputDir) throws IOException {
        Files.createDirectories(outputDir);
        Map<String, String> generated = generateAll(spec);
        for (Map.Entry<String, String> entry : generated.entrySet()) {
            Files.writeString(outputDir.resolve(entry.getKey()), entry.getValue(), StandardCharsets.UTF_8);
        }
    }

    public static String generateContext(SagaSpec s) {
        String p = s.prefix;
        String r1 = s.primaryResourceConst;
        String r2 = s.secondaryResourceConst;
        String c1 = s.primaryCostConst;
        String c2 = s.secondaryCostConst;

        StringBuilder sb = new StringBuilder();
        sb.append("context ").append(p).append("_Context\n")
                .append("sets\n")
                .append("  SAGA_STATE\n")
                .append("constants\n")
                .append("  INIT\n")
                .append("  PENDING\n")
                .append("  COMMITTED\n")
                .append("  COMPENSATING\n")
                .append("  ABORTED\n")
                .append("  ").append(r1).append('\n')
                .append("  ").append(r2).append('\n')
                .append("  ").append(c1).append('\n')
                .append("  ").append(c2).append('\n')
                .append("  MAX_RETRIES\n")
                .append("  MAX_BG_TX\n")
                .append("  MAX_DUP_MSGS\n");
        if (s.hasTimeout()) {
            sb.append("  MAX_TIMEOUT\n");
        }
        sb.append("axioms\n")
                .append("  @axm1 partition(SAGA_STATE, {INIT}, {PENDING}, {COMMITTED}, {COMPENSATING}, {ABORTED})\n")
                .append("  @axm2 ").append(r1).append(" ∈ ℕ\n")
                .append("  @axm3 ").append(r2).append(" ∈ ℕ\n")
                .append("  @axm4 ").append(c1).append(" ∈ ℕ1\n")
                .append("  @axm5 ").append(c2).append(" ∈ ℕ1\n")
                .append("  @axm6 MAX_RETRIES ∈ ℕ1\n")
                .append("  @axm7 ").append(r1).append(" ≥ ").append(c1).append('\n')
                .append("  @axm8 ").append(r2).append(" ≥ ").append(c2).append('\n')
                .append("  @axm9 ").append(r1).append(" ≤ ").append(s.maxPrimaryBound).append('\n')
                .append("  @axm10 ").append(r2).append(" ≤ ").append(s.maxSecondaryBound).append('\n')
                .append("  @axm11 MAX_BG_TX ∈ ℕ1\n")
                .append("  @axm12 MAX_DUP_MSGS ∈ ℕ1\n");
        if (s.hasTimeout()) {
            sb.append("  @axm13 MAX_TIMEOUT ∈ ℕ1\n");
        }
        sb.append("end\n");
        return sb.toString();
    }

    public static String generateAbstract(SagaSpec s) {
        String p = s.prefix;
        String r1 = s.primaryResourceConst;
        String r2 = s.secondaryResourceConst;
        String c1 = s.primaryCostConst;
        String c2 = s.secondaryCostConst;

        return "machine " + p + "_Abstract\n"
                + "sees " + p + "_Context\n"
                + "variables\n"
                + "  abs_status\n"
                + "  abs_balance\n"
                + "  abs_stock\n"
                + "invariants\n"
                + "  @inv1 abs_status ∈ {INIT, PENDING, COMMITTED, ABORTED}\n"
                + "  @inv2 abs_balance ∈ ℕ\n"
                + "  @inv3 abs_stock ∈ ℕ\n"
                + "  @inv4 abs_status ∈ {INIT, PENDING} ⇒ abs_balance = " + r1 + " ∧ abs_stock = " + r2 + "\n"
                + "  @inv5 abs_status = COMMITTED ⇒ abs_balance = " + r1 + " − " + c1 + " ∧ abs_stock = " + r2 + " − " + c2 + "\n"
                + "  @inv6 abs_status = ABORTED ⇒ abs_balance = " + r1 + " ∧ abs_stock = " + r2 + "\n"
                + "events\n"
                + "  event INITIALISATION\n"
                + "  then\n"
                + "    @act1 abs_status ≔ INIT\n"
                + "    @act2 abs_balance ≔ " + r1 + "\n"
                + "    @act3 abs_stock ≔ " + r2 + "\n"
                + "  end\n\n"
                + "  event start_saga\n"
                + "  where\n"
                + "    @grd1 abs_status = INIT\n"
                + "  then\n"
                + "    @act1 abs_status ≔ PENDING\n"
                + "  end\n\n"
                + "  event commit_saga\n"
                + "  where\n"
                + "    @grd1 abs_status = PENDING\n"
                + "  then\n"
                + "    @act1 abs_status ≔ COMMITTED\n"
                + "    @act2 abs_balance ≔ " + r1 + " − " + c1 + "\n"
                + "    @act3 abs_stock ≔ " + r2 + " − " + c2 + "\n"
                + "  end\n\n"
                + "  event abort_saga\n"
                + "  where\n"
                + "    @grd1 abs_status = PENDING\n"
                + "  then\n"
                + "    @act1 abs_status ≔ ABORTED\n"
                + "    @act2 abs_balance ≔ " + r1 + "\n"
                + "    @act3 abs_stock ≔ " + r2 + "\n"
                + "  end\n"
                + "end\n";
    }

    public static String generateSequential(SagaSpec s) {
        String p = s.prefix;
        String r1 = s.primaryResourceConst;
        String r2 = s.secondaryResourceConst;
        String c1 = s.primaryCostConst;
        String c2 = s.secondaryCostConst;
        int n = s.steps.size();
        int k = s.compensatableCount();
        int piv = s.pivotIndex();
        int a = s.asyncStepIndex();

        StringBuilder sb = new StringBuilder();
        sb.append("machine ").append(p).append("_Sequential\n")
                .append("refines ").append(p).append("_Abstract\n")
                .append("sees ").append(p).append("_Context\n")
                .append("variables\n")
                .append("  abs_status\n  abs_balance\n  abs_stock\n")
                .append("  status\n  user_balance\n  held_funds\n  paid_funds\n")
                .append("  stock_available\n  stock_reserved\n  stock_sold\n")
                .append("  step\n  is_comp\n  retry_count\n");
        if (s.hasTimeout()) {
            sb.append("  elapsed_time\n");
        }
        if (s.hasParallelFork()) {
            sb.append("  par_a_done\n  par_b_done\n");
        }

        sb.append("invariants\n")
                .append("  @inv_m1_1 status ∈ SAGA_STATE\n")
                .append("  @inv_m1_2 user_balance ∈ ℕ\n")
                .append("  @inv_m1_3 held_funds ∈ ℕ\n")
                .append("  @inv_m1_4 paid_funds ∈ ℕ\n")
                .append("  @inv_m1_5 stock_available ∈ ℕ\n")
                .append("  @inv_m1_6 stock_reserved ∈ ℕ\n")
                .append("  @inv_m1_7 stock_sold ∈ ℕ\n")
                .append("  @inv_m1_8 user_balance + held_funds + paid_funds = ").append(r1).append('\n')
                .append("  @inv_m1_9 stock_available + stock_reserved + stock_sold = ").append(r2).append('\n')
                .append("  @inv_m1_10 step ∈ 0‥").append(n).append('\n')
                .append("  @inv_m1_11 is_comp ∈ BOOL\n")
                .append("  @inv_m1_12 retry_count ∈ 0‥MAX_RETRIES\n")
                .append("  @inv_m1_13 status = COMPENSATING ⇔ is_comp = TRUE\n")
                .append("  @inv_m1_14 is_comp = TRUE ⇒ step ∈ 1‥").append(k).append('\n');

        int invIdx = 15;
        boolean separateCapture = (s.retriableCount() >= 2);
        for (int j = 0; j <= n; j++) {
            sb.append("  @inv_m1_").append(invIdx++).append(" step = ").append(j).append(" ⇒ ");
            if (j < a) {
                sb.append("user_balance = ").append(r1)
                        .append(" ∧ held_funds = 0 ∧ paid_funds = 0 ∧ stock_available = ").append(r2)
                        .append(" ∧ stock_reserved = 0 ∧ stock_sold = 0\n");
            } else if (j < piv) {
                sb.append("user_balance = ").append(r1).append(" − ").append(c1)
                        .append(" ∧ held_funds = ").append(c1)
                        .append(" ∧ paid_funds = 0 ∧ stock_available = ").append(r2)
                        .append(" ∧ stock_reserved = 0 ∧ stock_sold = 0\n");
            } else if (separateCapture && j == piv) {
                sb.append("user_balance = ").append(r1).append(" − ").append(c1)
                        .append(" ∧ held_funds = ").append(c1)
                        .append(" ∧ paid_funds = 0 ∧ stock_available = ").append(r2).append(" − ").append(c2)
                        .append(" ∧ stock_reserved = ").append(c2)
                        .append(" ∧ stock_sold = 0\n");
            } else if (j < n) {
                sb.append("user_balance = ").append(r1).append(" − ").append(c1)
                        .append(" ∧ held_funds = 0 ∧ paid_funds = ").append(c1)
                        .append(" ∧ stock_available = ").append(r2).append(" − ").append(c2)
                        .append(" ∧ stock_reserved = ").append(c2)
                        .append(" ∧ stock_sold = 0\n");
            } else {
                sb.append("user_balance = ").append(r1).append(" − ").append(c1)
                        .append(" ∧ held_funds = 0 ∧ paid_funds = ").append(c1)
                        .append(" ∧ stock_available = ").append(r2).append(" − ").append(c2)
                        .append(" ∧ stock_reserved = 0 ∧ stock_sold = ").append(c2).append('\n');
            }
        }
        sb.append("  @inv_m1_").append(invIdx++).append(" status = COMMITTED ⇔ step = ").append(n).append('\n');
        sb.append("  @inv_m1_").append(invIdx++).append(" status = ABORTED ⇒ step = 0\n");
        sb.append("  @inv_m1_").append(invIdx).append(" status = INIT ⇒ step = 0\n");
        if (s.hasTimeout()) {
            sb.append("  @inv_m1_timeout elapsed_time ∈ 0‥MAX_TIMEOUT\n");
        }
        if (s.hasParallelFork()) {
            sb.append("  @inv_m1_par1 par_a_done ∈ BOOL\n")
                    .append("  @inv_m1_par2 par_b_done ∈ BOOL\n")
                    .append("  @inv_m1_par3 (par_a_done = TRUE ∨ par_b_done = TRUE) ⇒ status ∈ {PENDING, COMPENSATING, COMMITTED}\n")
                    .append("  @inv_m1_par4 step ≥ 1 ⇒ (par_a_done = TRUE ∧ par_b_done = TRUE)\n")
                    .append("  @inv_m1_par5 status ∈ {INIT, ABORTED} ⇒ (par_a_done = FALSE ∧ par_b_done = FALSE)\n");
        }
        sb.append("  @glue1 abs_status = INIT ⇔ status = INIT\n")
                .append("  @glue2 abs_status = PENDING ⇔ status ∈ {PENDING, COMPENSATING}\n")
                .append("  @glue3 abs_status = COMMITTED ⇔ status = COMMITTED\n")
                .append("  @glue4 abs_status = ABORTED ⇔ status = ABORTED\n")
                .append("  @glue5 abs_status = COMMITTED ⇒ abs_balance = user_balance ∧ abs_stock = stock_available\n")
                .append("  @glue6 abs_status = ABORTED ⇒ abs_balance = user_balance ∧ abs_stock = stock_available\n")
                .append("  @glue7 status = COMPENSATING ⇒ abs_status = PENDING\n");

        sb.append("events\n");
        appendInitEvent(sb, s, false, false);
        appendStartSagaEvent(sb, s, false, false);
        if (s.hasParallelFork()) {
            appendParallelBranchEvents(sb, s, false);
        }

        // Forward events for steps 1..N
        for (SagaSpec.StepSpec st : s.steps) {
            appendForwardStepEvent(sb, s, st, false, false);
        }
        // Retry events for all RETRIABLE steps
        for (SagaSpec.StepSpec st : s.steps) {
            if (st.kind == SagaSpec.StepKind.RETRIABLE) {
                appendRetryEvent(sb, s, st, false, false);
            }
        }
        // Fail events for steps 1..piv (COMPENSATABLE + PIVOT)
        for (int i = 0; i < piv; i++) {
            appendFailEvent(sb, s, s.steps.get(i), false, false);
        }
        // Compensation events in reverse order: k .. 1
        for (int i = k - 1; i >= 0; i--) {
            appendCompEvent(sb, s, s.steps.get(i), false, false);
        }
        // Optional discrete timeout events
        if (s.hasTimeout()) {
            appendTimeoutEvents(sb, s, false, false);
        }

        sb.append("end\n");
        return sb.toString();
    }

    public static String generateConcurrency(SagaSpec s) {
        String p = s.prefix;
        int k = s.compensatableCount();
        int piv = s.pivotIndex();

        StringBuilder sb = new StringBuilder();
        sb.append("machine ").append(p).append("_Concurrency\n")
                .append("refines ").append(p).append("_Sequential\n")
                .append("sees ").append(p).append("_Context\n")
                .append("variables\n")
                .append("  abs_status\n  abs_balance\n  abs_stock\n")
                .append("  status\n  user_balance\n  held_funds\n  paid_funds\n")
                .append("  stock_available\n  stock_reserved\n  stock_sold\n")
                .append("  step\n  is_comp\n  retry_count\n");
        if (s.hasTimeout()) {
            sb.append("  elapsed_time\n");
        }
        if (s.hasParallelFork()) {
            sb.append("  par_a_done\n  par_b_done\n");
        }
        sb.append("  sem_lock\n  bg_lock\n  concurrent_tx_count\n")
                .append("invariants\n")
                .append("  @inv_m2_1 sem_lock ∈ BOOL\n")
                .append("  @inv_m2_2 bg_lock ∈ BOOL\n")
                .append("  @inv_m2_3 concurrent_tx_count ∈ 0‥MAX_BG_TX\n")
                .append("  @inv_m2_4 sem_lock = TRUE ⇔ status ∈ {PENDING, COMPENSATING}\n")
                .append("  @inv_m2_5 ¬(sem_lock = TRUE ∧ bg_lock = TRUE)\n")
                .append("  @inv_m2_6 bg_lock = TRUE ⇒ status ∈ {INIT, COMMITTED, ABORTED}\n")
                .append("events\n");

        appendInitEvent(sb, s, true, false);
        appendStartSagaEvent(sb, s, true, false);
        if (s.hasParallelFork()) {
            appendParallelBranchEvents(sb, s, true);
        }

        for (SagaSpec.StepSpec st : s.steps) {
            appendForwardStepEvent(sb, s, st, true, false);
        }
        for (SagaSpec.StepSpec st : s.steps) {
            if (st.kind == SagaSpec.StepKind.RETRIABLE) {
                appendRetryEvent(sb, s, st, true, false);
            }
        }
        for (int i = 0; i < piv; i++) {
            appendFailEvent(sb, s, s.steps.get(i), true, false);
        }
        for (int i = k - 1; i >= 0; i--) {
            appendCompEvent(sb, s, s.steps.get(i), true, false);
        }
        if (s.hasTimeout()) {
            appendTimeoutEvents(sb, s, true, false);
        }
        appendBackgroundLockEvents(sb, false);

        sb.append("end\n");
        return sb.toString();
    }

    public static String generateAsyncMessaging(SagaSpec s) {
        String p = s.prefix;
        int k = s.compensatableCount();
        int piv = s.pivotIndex();
        int a = s.asyncStepIndex();

        StringBuilder sb = new StringBuilder();
        sb.append("machine ").append(p).append("_AsyncMessaging\n")
                .append("refines ").append(p).append("_Concurrency\n")
                .append("sees ").append(p).append("_Context\n")
                .append("variables\n")
                .append("  abs_status\n  abs_balance\n  abs_stock\n")
                .append("  status\n  user_balance\n  held_funds\n  paid_funds\n")
                .append("  stock_available\n  stock_reserved\n  stock_sold\n")
                .append("  step\n  is_comp\n  retry_count\n");
        if (s.hasTimeout()) {
            sb.append("  elapsed_time\n");
        }
        if (s.hasParallelFork()) {
            sb.append("  par_a_done\n  par_b_done\n");
        }
        sb.append("  sem_lock\n  bg_lock\n  concurrent_tx_count\n")
                .append("  pay_req_in_queue\n  pay_processed\n  comp_req_in_queue\n  comp_processed\n  dup_msg_ignored\n")
                .append("invariants\n")
                .append("  @inv_m3_1 pay_req_in_queue ∈ BOOL\n")
                .append("  @inv_m3_2 pay_processed ∈ BOOL\n")
                .append("  @inv_m3_3 comp_req_in_queue ∈ BOOL\n")
                .append("  @inv_m3_4 comp_processed ∈ BOOL\n")
                .append("  @inv_m3_5 dup_msg_ignored ∈ 0‥MAX_DUP_MSGS\n")
                .append("  @inv_m3_6 pay_req_in_queue = TRUE ⇒ status = PENDING ∧ step = ").append(a - 1).append(" ∧ pay_processed = FALSE\n")
                .append("  @inv_m3_7 (status = PENDING ∧ is_comp = FALSE ∧ pay_processed = TRUE) ⇒ step ≥ ").append(a).append('\n')
                .append("  @inv_m3_8 comp_req_in_queue = TRUE ⇒ status = COMPENSATING ∧ step = ").append(a).append(" ∧ comp_processed = FALSE\n")
                .append("  @inv_m3_9 comp_processed = TRUE ⇒ status ∈ {COMPENSATING, ABORTED} ∧ step ≤ ").append(a - 1).append('\n')
                .append("events\n");

        appendInitEvent(sb, s, true, true);
        appendStartSagaEvent(sb, s, true, true);
        if (s.hasParallelFork()) {
            appendParallelBranchEvents(sb, s, true);
        }

        for (SagaSpec.StepSpec st : s.steps) {
            appendForwardStepEvent(sb, s, st, true, true);
            if (st.index == a) {
                sb.append("  event duplicate_payment_delivery\n")
                        .append("  where\n")
                        .append("    @grd1 status = PENDING\n")
                        .append("    @grd2 step = ").append(a).append('\n')
                        .append("    @grd3 is_comp = FALSE\n")
                        .append("    @grd_lock sem_lock = TRUE\n")
                        .append("    @grd_idem pay_processed = TRUE\n")
                        .append("    @grd_bound dup_msg_ignored < MAX_DUP_MSGS\n")
                        .append("  then\n")
                        .append("    @act1 dup_msg_ignored ≔ dup_msg_ignored + 1\n")
                        .append("  end\n\n");
            }
        }
        for (SagaSpec.StepSpec st : s.steps) {
            if (st.kind == SagaSpec.StepKind.RETRIABLE) {
                appendRetryEvent(sb, s, st, true, true);
            }
        }
        for (int i = 0; i < piv; i++) {
            appendFailEvent(sb, s, s.steps.get(i), true, true);
        }
        for (int i = k - 1; i >= 0; i--) {
            SagaSpec.StepSpec st = s.steps.get(i);
            appendCompEvent(sb, s, st, true, true);
            if (st.index == a) {
                sb.append("  event duplicate_compensation_delivery\n")
                        .append("  where\n");
                if (a >= 2) {
                    sb.append("    @grd1 status = COMPENSATING\n")
                            .append("    @grd2 step = ").append(a - 1).append('\n')
                            .append("    @grd3 is_comp = TRUE\n")
                            .append("    @grd_lock sem_lock = TRUE\n")
                            .append("    @grd_idem comp_processed = TRUE\n")
                            .append("    @grd_bound dup_msg_ignored < MAX_DUP_MSGS\n");
                } else {
                    sb.append("    @grd1 status = ABORTED\n")
                            .append("    @grd2 step = 0\n")
                            .append("    @grd3 is_comp = FALSE\n")
                            .append("    @grd_idem comp_processed = TRUE\n")
                            .append("    @grd_bound dup_msg_ignored < MAX_DUP_MSGS\n");
                }
                sb.append("  then\n")
                        .append("    @act1 dup_msg_ignored ≔ dup_msg_ignored + 1\n")
                        .append("  end\n\n");
            }
        }
        if (s.hasTimeout()) {
            appendTimeoutEvents(sb, s, true, true);
        }
        appendBackgroundLockEvents(sb, true);

        sb.append("end\n");
        return sb.toString();
    }

    public static String generateContextMC(SagaSpec s) {
        String p = s.prefix;
        StringBuilder sb = new StringBuilder();
        sb.append("context ").append(p).append("_Context_MC\n")
                .append("extends ").append(p).append("_Context\n")
                .append("axioms\n")
                .append("  @mc1 ").append(s.primaryResourceConst).append(" = ").append(s.initialPrimary).append('\n')
                .append("  @mc2 ").append(s.secondaryResourceConst).append(" = ").append(s.initialSecondary).append('\n')
                .append("  @mc3 ").append(s.primaryCostConst).append(" = ").append(s.orderPrimaryCost).append('\n')
                .append("  @mc4 ").append(s.secondaryCostConst).append(" = ").append(s.orderSecondaryCost).append('\n')
                .append("  @mc5 MAX_RETRIES = ").append(s.maxRetries).append('\n')
                .append("  @mc6 MAX_BG_TX = ").append(s.maxBgTx).append('\n')
                .append("  @mc7 MAX_DUP_MSGS = ").append(s.maxDupMsgs).append('\n');
        if (s.hasTimeout()) {
            sb.append("  @mc8 MAX_TIMEOUT = ").append(s.maxTimeout).append('\n');
        }
        sb.append("end\n");
        return sb.toString();
    }

    public static String generateMachineMC(SagaSpec s) {
        String p = s.prefix;
        int k = s.compensatableCount();
        int piv = s.pivotIndex();
        int a = s.asyncStepIndex();

        List<String> eventNames = new ArrayList<>();
        eventNames.add("INITIALISATION");
        eventNames.add("start_saga");
        if (s.hasParallelFork()) {
            eventNames.add("par_" + s.parallelBranchA);
            eventNames.add("par_" + s.parallelBranchB);
        }
        for (SagaSpec.StepSpec st : s.steps) {
            eventNames.add(st.txEvent);
            if (st.index == a) {
                eventNames.add("duplicate_payment_delivery");
            }
        }
        for (SagaSpec.StepSpec st : s.steps) {
            if (st.kind == SagaSpec.StepKind.RETRIABLE) {
                eventNames.add(st.retryEvent);
            }
        }
        for (int i = 0; i < piv; i++) {
            eventNames.add(s.steps.get(i).failEvent);
        }
        for (int i = k - 1; i >= 0; i--) {
            SagaSpec.StepSpec st = s.steps.get(i);
            eventNames.add(st.compEvent);
            if (st.index == a) {
                eventNames.add("duplicate_compensation_delivery");
            }
        }
        if (s.hasTimeout()) {
            eventNames.add("tick_clock");
            eventNames.add("timeout_abort_at_start");
            eventNames.add("timeout_trigger_comp_at_async");
            if (k > 1) {
                eventNames.add("timeout_trigger_comp_other");
            }
        }
        eventNames.add("bg_saga_acquire_lock");
        eventNames.add("bg_saga_release_lock");

        StringBuilder sb = new StringBuilder();
        sb.append("machine ").append(p).append("_MC\n")
                .append("refines ").append(p).append("_AsyncMessaging\n")
                .append("sees ").append(p).append("_Context_MC\n")
                .append("variables\n")
                .append("  abs_status\n  abs_balance\n  abs_stock\n")
                .append("  status\n  user_balance\n  held_funds\n  paid_funds\n")
                .append("  stock_available\n  stock_reserved\n  stock_sold\n")
                .append("  step\n  is_comp\n  retry_count\n");
        if (s.hasTimeout()) {
            sb.append("  elapsed_time\n");
        }
        if (s.hasParallelFork()) {
            sb.append("  par_a_done\n  par_b_done\n");
        }
        sb.append("  sem_lock\n  bg_lock\n  concurrent_tx_count\n")
                .append("  pay_req_in_queue\n  pay_processed\n  comp_req_in_queue\n  comp_processed\n  dup_msg_ignored\n")
                .append("events\n");

        for (String ev : eventNames) {
            sb.append("  event ").append(ev).append('\n')
                    .append("  extends ").append(ev).append('\n')
                    .append("  end\n\n");
        }
        sb.append("end\n");
        return sb.toString();
    }

    // ---- Helper event emitters ----

    private static void appendInitEvent(StringBuilder sb, SagaSpec s, boolean m2, boolean m3) {
        sb.append("  event INITIALISATION\n  then\n")
                .append("    @act_abs1 abs_status ≔ INIT\n")
                .append("    @act_abs2 abs_balance ≔ ").append(s.primaryResourceConst).append('\n')
                .append("    @act_abs3 abs_stock ≔ ").append(s.secondaryResourceConst).append('\n')
                .append("    @act1 status ≔ INIT\n")
                .append("    @act2 user_balance ≔ ").append(s.primaryResourceConst).append('\n')
                .append("    @act3 held_funds ≔ 0\n")
                .append("    @act4 paid_funds ≔ 0\n")
                .append("    @act5 stock_available ≔ ").append(s.secondaryResourceConst).append('\n')
                .append("    @act6 stock_reserved ≔ 0\n")
                .append("    @act7 stock_sold ≔ 0\n")
                .append("    @act8 step ≔ 0\n")
                .append("    @act9 is_comp ≔ FALSE\n")
                .append("    @act10 retry_count ≔ 0\n");
        if (s.hasTimeout()) {
            sb.append("    @act_timeout elapsed_time ≔ 0\n");
        }
        if (s.hasParallelFork()) {
            sb.append("    @act_par_a par_a_done ≔ FALSE\n")
                    .append("    @act_par_b par_b_done ≔ FALSE\n");
        }
        if (m2) {
            sb.append("    @act11 sem_lock ≔ FALSE\n")
                    .append("    @act12 bg_lock ≔ FALSE\n")
                    .append("    @act13 concurrent_tx_count ≔ 0\n");
        }
        if (m3) {
            sb.append("    @act14 pay_req_in_queue ≔ FALSE\n")
                    .append("    @act15 pay_processed ≔ FALSE\n")
                    .append("    @act16 comp_req_in_queue ≔ FALSE\n")
                    .append("    @act17 comp_processed ≔ FALSE\n")
                    .append("    @act18 dup_msg_ignored ≔ 0\n");
        }
        sb.append("  end\n\n");
    }

    private static void appendStartSagaEvent(StringBuilder sb, SagaSpec s, boolean m2, boolean m3) {
        int a = s.asyncStepIndex();
        sb.append("  event start_saga\n")
                .append("  refines start_saga\n")
                .append("  where\n")
                .append("    @grd1 status = INIT\n");
        if (m2) {
            sb.append("    @grd_lock bg_lock = FALSE\n");
        }
        sb.append("  then\n")
                .append("    @act_abs1 abs_status ≔ PENDING\n")
                .append("    @act1 status ≔ PENDING\n")
                .append("    @act2 step ≔ 0\n")
                .append("    @act3 is_comp ≔ FALSE\n");
        if (m2) {
            sb.append("    @act4 sem_lock ≔ TRUE\n");
        }
        if (m3) {
            sb.append("    @act5 pay_req_in_queue ≔ ").append(a == 1 ? "TRUE" : "FALSE").append('\n')
                    .append("    @act6 pay_processed ≔ FALSE\n")
                    .append("    @act7 comp_req_in_queue ≔ FALSE\n")
                    .append("    @act8 comp_processed ≔ FALSE\n");
        }
        sb.append("  end\n\n");
    }

    private static void appendForwardStepEvent(StringBuilder sb, SagaSpec s, SagaSpec.StepSpec st, boolean m2, boolean m3) {
        int j = st.index;
        int n = s.steps.size();
        int piv = s.pivotIndex();
        int a = s.asyncStepIndex();
        String r1 = s.primaryResourceConst;
        String r2 = s.secondaryResourceConst;
        String c1 = s.primaryCostConst;
        String c2 = s.secondaryCostConst;

        sb.append("  event ").append(st.txEvent).append('\n');
        if (j == n) {
            sb.append("  refines ").append(m2 ? st.txEvent : "commit_saga").append('\n');
        } else if (m2) {
            sb.append("  refines ").append(st.txEvent).append('\n');
        }
        sb.append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 step = ").append(j - 1).append('\n')
                .append("    @grd3 is_comp = FALSE\n");
        if (m2) {
            sb.append("    @grd_lock sem_lock = TRUE\n");
        }
        if (s.hasParallelFork() && j == 1) {
            sb.append("    @grd_par_a par_a_done = TRUE\n")
                    .append("    @grd_par_b par_b_done = TRUE\n");
        }
        if (m3 && j == a) {
            sb.append("    @grd_msg pay_req_in_queue = TRUE\n")
                    .append("    @grd_idem pay_processed = FALSE\n");
        }
        boolean separateCapture = (s.retriableCount() >= 2);
        sb.append("  then\n");
        if (j == a) {
            sb.append("    @act1 user_balance ≔ user_balance − ").append(c1).append('\n')
                    .append("    @act2 held_funds ≔ ").append(c1).append('\n')
                    .append("    @act3 step ≔ ").append(j).append('\n');
            if (m3) {
                sb.append("    @act4 pay_req_in_queue ≔ FALSE\n")
                        .append("    @act5 pay_processed ≔ TRUE\n");
            }
        } else if (j == piv) {
            if (separateCapture) {
                sb.append("    @act1 stock_available ≔ stock_available − ").append(c2).append('\n')
                        .append("    @act2 stock_reserved ≔ ").append(c2).append('\n')
                        .append("    @act3 step ≔ ").append(j).append('\n');
            } else {
                sb.append("    @act1 held_funds ≔ 0\n")
                        .append("    @act2 paid_funds ≔ ").append(c1).append('\n')
                        .append("    @act3 stock_available ≔ stock_available − ").append(c2).append('\n')
                        .append("    @act4 stock_reserved ≔ ").append(c2).append('\n')
                        .append("    @act5 step ≔ ").append(j).append('\n');
            }
        } else if (separateCapture && j == piv + 1) {
            sb.append("    @act1 held_funds ≔ 0\n")
                    .append("    @act2 paid_funds ≔ ").append(c1).append('\n')
                    .append("    @act3 step ≔ ").append(j).append('\n');
        } else if (j == n) {
            sb.append("    @act_abs1 abs_status ≔ COMMITTED\n")
                    .append("    @act_abs2 abs_balance ≔ ").append(r1).append(" − ").append(c1).append('\n')
                    .append("    @act_abs3 abs_stock ≔ ").append(r2).append(" − ").append(c2).append('\n')
                    .append("    @act1 status ≔ COMMITTED\n")
                    .append("    @act2 stock_reserved ≔ 0\n")
                    .append("    @act3 stock_sold ≔ ").append(c2).append('\n')
                    .append("    @act4 step ≔ ").append(n).append('\n');
            if (m2) {
                sb.append("    @act5 sem_lock ≔ FALSE\n");
            }
        } else {
            sb.append("    @act1 step ≔ ").append(j).append('\n');
            if (m3 && j == a - 1) {
                sb.append("    @act2 pay_req_in_queue ≔ TRUE\n");
            }
        }
        sb.append("  end\n\n");
    }

    private static void appendRetryEvent(StringBuilder sb, SagaSpec s, SagaSpec.StepSpec st, boolean m2, boolean m3) {
        sb.append("  event ").append(st.retryEvent).append('\n');
        if (m2) {
            sb.append("  refines ").append(st.retryEvent).append('\n');
        }
        sb.append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 step = ").append(st.index - 1).append('\n')
                .append("    @grd3 is_comp = FALSE\n")
                .append("    @grd4 retry_count < MAX_RETRIES\n");
        if (m2) {
            sb.append("    @grd_lock sem_lock = TRUE\n");
        }
        sb.append("  then\n")
                .append("    @act1 retry_count ≔ retry_count + 1\n")
                .append("  end\n\n");
    }

    private static void appendFailEvent(StringBuilder sb, SagaSpec s, SagaSpec.StepSpec st, boolean m2, boolean m3) {
        int j = st.index;
        int a = s.asyncStepIndex();
        sb.append("  event ").append(st.failEvent).append('\n');
        if (j == 1) {
            sb.append("  refines ").append(m2 ? st.failEvent : "abort_saga").append('\n');
        } else if (m2) {
            sb.append("  refines ").append(st.failEvent).append('\n');
        }
        sb.append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 step = ").append(j - 1).append('\n')
                .append("    @grd3 is_comp = FALSE\n");
        if (m2) {
            sb.append("    @grd_lock sem_lock = TRUE\n");
        }
        sb.append("  then\n");
        if (j == 1) {
            sb.append("    @act_abs1 abs_status ≔ ABORTED\n")
                    .append("    @act_abs2 abs_balance ≔ ").append(s.primaryResourceConst).append('\n')
                    .append("    @act_abs3 abs_stock ≔ ").append(s.secondaryResourceConst).append('\n')
                    .append("    @act1 status ≔ ABORTED\n");
            if (m2) {
                sb.append("    @act2 sem_lock ≔ FALSE\n");
            }
            if (m3 && a == 1) {
                sb.append("    @act3 pay_req_in_queue ≔ FALSE\n");
            }
            if (s.hasParallelFork()) {
                sb.append("    @act_par_a par_a_done ≔ FALSE\n")
                        .append("    @act_par_b par_b_done ≔ FALSE\n");
            }
        } else {
            sb.append("    @act1 status ≔ COMPENSATING\n")
                    .append("    @act2 is_comp ≔ TRUE\n");
            if (m3 && j == a) {
                sb.append("    @act3 pay_req_in_queue ≔ FALSE\n");
            }
            if (m3 && j == a + 1) {
                sb.append("    @act3 comp_req_in_queue ≔ TRUE\n");
            }
        }
        sb.append("  end\n\n");
    }

    private static void appendCompEvent(StringBuilder sb, SagaSpec s, SagaSpec.StepSpec st, boolean m2, boolean m3) {
        int j = st.index;
        int a = s.asyncStepIndex();
        sb.append("  event ").append(st.compEvent).append('\n');
        if (j == 1) {
            sb.append("  refines ").append(m2 ? st.compEvent : "abort_saga").append('\n');
        } else if (m2) {
            sb.append("  refines ").append(st.compEvent).append('\n');
        }
        sb.append("  where\n")
                .append("    @grd1 status = COMPENSATING\n")
                .append("    @grd2 step = ").append(j).append('\n')
                .append("    @grd3 is_comp = TRUE\n");
        if (m2) {
            sb.append("    @grd_lock sem_lock = TRUE\n");
        }
        if (s.hasParallelFork() && j == 1) {
            sb.append("    @grd_par_a par_a_done = TRUE\n")
                    .append("    @grd_par_b par_b_done = TRUE\n");
        }
        if (m3 && j == a) {
            sb.append("    @grd_msg comp_req_in_queue = TRUE\n")
                    .append("    @grd_idem comp_processed = FALSE\n");
        }
        sb.append("  then\n");
        if (j == 1) {
            sb.append("    @act_abs1 abs_status ≔ ABORTED\n")
                    .append("    @act_abs2 abs_balance ≔ ").append(s.primaryResourceConst).append('\n')
                    .append("    @act_abs3 abs_stock ≔ ").append(s.secondaryResourceConst).append('\n')
                    .append("    @act1 status ≔ ABORTED\n")
                    .append("    @act2 step ≔ 0\n")
                    .append("    @act3 is_comp ≔ FALSE\n");
            if (j == a) {
                sb.append("    @act_bal user_balance ≔ user_balance + held_funds\n")
                        .append("    @act_held held_funds ≔ 0\n");
            }
            if (m2) {
                sb.append("    @act4 sem_lock ≔ FALSE\n");
            }
            if (m3 && j == a) {
                sb.append("    @act5 comp_req_in_queue ≔ FALSE\n")
                        .append("    @act6 comp_processed ≔ TRUE\n");
            }
            if (s.hasParallelFork()) {
                sb.append("    @act_par_a par_a_done ≔ FALSE\n")
                        .append("    @act_par_b par_b_done ≔ FALSE\n");
            }
        } else if (j == a) {
            sb.append("    @act1 user_balance ≔ user_balance + held_funds\n")
                    .append("    @act2 held_funds ≔ 0\n")
                    .append("    @act3 step ≔ ").append(j - 1).append('\n');
            if (m3) {
                sb.append("    @act4 comp_req_in_queue ≔ FALSE\n")
                        .append("    @act5 comp_processed ≔ TRUE\n");
            }
        } else {
            sb.append("    @act1 step ≔ ").append(j - 1).append('\n');
            if (m3 && j == a + 1) {
                sb.append("    @act2 comp_req_in_queue ≔ TRUE\n");
            }
        }
        sb.append("  end\n\n");
    }

    private static void appendTimeoutEvents(StringBuilder sb, SagaSpec s, boolean m2, boolean m3) {
        int k = s.compensatableCount();
        int a = s.asyncStepIndex();

        // 1. tick_clock
        sb.append("  event tick_clock\n");
        if (m2) sb.append("  refines tick_clock\n");
        sb.append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 is_comp = FALSE\n")
                .append("    @grd3 elapsed_time < MAX_TIMEOUT\n");
        if (m2) sb.append("    @grd_lock sem_lock = TRUE\n");
        sb.append("  then\n")
                .append("    @act1 elapsed_time ≔ elapsed_time + 1\n")
                .append("  end\n\n");

        // 2. timeout_abort_at_start (step = 0)
        sb.append("  event timeout_abort_at_start\n")
                .append("  refines ").append(m2 ? "timeout_abort_at_start" : "abort_saga").append('\n')
                .append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 step = 0\n")
                .append("    @grd3 is_comp = FALSE\n")
                .append("    @grd4 elapsed_time = MAX_TIMEOUT\n");
        if (m2) sb.append("    @grd_lock sem_lock = TRUE\n");
        sb.append("  then\n")
                .append("    @act_abs1 abs_status ≔ ABORTED\n")
                .append("    @act_abs2 abs_balance ≔ ").append(s.primaryResourceConst).append('\n')
                .append("    @act_abs3 abs_stock ≔ ").append(s.secondaryResourceConst).append('\n')
                .append("    @act1 status ≔ ABORTED\n");
        if (m2) sb.append("    @act2 sem_lock ≔ FALSE\n");
        if (m3) sb.append("    @act3 pay_req_in_queue ≔ FALSE\n");
        if (s.hasParallelFork()) {
            sb.append("    @act_par_a par_a_done ≔ FALSE\n")
                    .append("    @act_par_b par_b_done ≔ FALSE\n");
        }
        sb.append("  end\n\n");

        // 3. timeout_trigger_comp_at_async (step = a)
        sb.append("  event timeout_trigger_comp_at_async\n");
        if (m2) sb.append("  refines timeout_trigger_comp_at_async\n");
        sb.append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 step = ").append(a).append('\n')
                .append("    @grd3 is_comp = FALSE\n")
                .append("    @grd4 elapsed_time = MAX_TIMEOUT\n");
        if (m2) sb.append("    @grd_lock sem_lock = TRUE\n");
        sb.append("  then\n")
                .append("    @act1 status ≔ COMPENSATING\n")
                .append("    @act2 is_comp ≔ TRUE\n");
        if (m3) sb.append("    @act3 comp_req_in_queue ≔ TRUE\n");
        sb.append("  end\n\n");

        // 4. timeout_trigger_comp_other (step in (1..k) \ {a})
        if (k > 1) {
            sb.append("  event timeout_trigger_comp_other\n");
            if (m2) sb.append("  refines timeout_trigger_comp_other\n");
            sb.append("  where\n")
                    .append("    @grd1 status = PENDING\n")
                    .append("    @grd2 step ∈ (1‥").append(k).append(") ∖ {").append(a).append("}\n")
                    .append("    @grd3 is_comp = FALSE\n")
                    .append("    @grd4 elapsed_time = MAX_TIMEOUT\n");
            if (m2) sb.append("    @grd_lock sem_lock = TRUE\n");
            sb.append("  then\n")
                    .append("    @act1 status ≔ COMPENSATING\n")
                    .append("    @act2 is_comp ≔ TRUE\n");
            if (m3) sb.append("    @act3 pay_req_in_queue ≔ FALSE\n");
            sb.append("  end\n\n");
        }
    }

    private static void appendParallelBranchEvents(StringBuilder sb, SagaSpec s, boolean m2) {
        String evA = "par_" + s.parallelBranchA;
        String evB = "par_" + s.parallelBranchB;

        sb.append("  event ").append(evA).append('\n');
        if (m2) sb.append("  refines ").append(evA).append('\n');
        sb.append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 step = 0\n")
                .append("    @grd3 is_comp = FALSE\n")
                .append("    @grd4 par_a_done = FALSE\n");
        if (m2) sb.append("    @grd_lock sem_lock = TRUE\n");
        sb.append("  then\n")
                .append("    @act1 par_a_done ≔ TRUE\n")
                .append("  end\n\n");

        sb.append("  event ").append(evB).append('\n');
        if (m2) sb.append("  refines ").append(evB).append('\n');
        sb.append("  where\n")
                .append("    @grd1 status = PENDING\n")
                .append("    @grd2 step = 0\n")
                .append("    @grd3 is_comp = FALSE\n")
                .append("    @grd4 par_b_done = FALSE\n");
        if (m2) sb.append("    @grd_lock sem_lock = TRUE\n");
        sb.append("  then\n")
                .append("    @act1 par_b_done ≔ TRUE\n")
                .append("  end\n\n");
    }

    private static void appendBackgroundLockEvents(StringBuilder sb, boolean refines) {
        sb.append("  event bg_saga_acquire_lock\n");
        if (refines) sb.append("  refines bg_saga_acquire_lock\n");
        sb.append("  where\n")
                .append("    @grd1 sem_lock = FALSE\n")
                .append("    @grd2 bg_lock = FALSE\n")
                .append("    @grd_bound concurrent_tx_count < MAX_BG_TX\n")
                .append("  then\n")
                .append("    @act1 bg_lock ≔ TRUE\n")
                .append("    @act2 concurrent_tx_count ≔ concurrent_tx_count + 1\n")
                .append("  end\n\n")
                .append("  event bg_saga_release_lock\n");
        if (refines) sb.append("  refines bg_saga_release_lock\n");
        sb.append("  where\n")
                .append("    @grd1 bg_lock = TRUE\n")
                .append("  then\n")
                .append("    @act1 bg_lock ≔ FALSE\n")
                .append("  end\n");
    }

    public static String generateConformanceOracleCatalog(SagaSpec s) {
        int n = s.steps.size();
        int k = s.compensatableCount();
        int piv = s.pivotIndex();
        int a = s.asyncStepIndex();

        StringBuilder md = new StringBuilder();
        md.append("# Model-Derived Conformance Test Oracles — ").append(s.sagaTitle).append("\n\n");
        md.append("- **Prefix:** `").append(s.prefix).append("`\n");
        md.append("- **Topology:** ").append(n).append(" steps (").append(k).append(" Compensatable → 1 Pivot @ Step ")
                .append(piv).append(" → ").append(s.retriableCount()).append(" Retriable)\n");
        md.append("- **Async Idempotent Step:** Step ").append(a).append(" (`").append(s.steps.get(a - 1).txEvent).append("`)\n");
        md.append("- **Discrete Timeout:** ").append(s.hasTimeout() ? "Enabled (`MAX_TIMEOUT = " + s.maxTimeout + "`)" : "Disabled").append("\n");
        md.append("- **Parallel Fork-Join:** ").append(s.hasParallelFork() ? "Enabled (`par_" + s.parallelBranchA + " || par_" + s.parallelBranchB + "` → Join @ Step 1)" : "Disabled").append("\n\n");

        md.append("## 1. Global Safety Oracles (From M0–M3 Invariants)\n\n");
        md.append("| Oracle ID | Event-B Invariant | Runtime Check |\n");
        md.append("|---|---|---|\n");
        md.append("| `O_FIN` | `inv_m1_8` | `user_balance + held_funds + paid_funds == ").append(s.initialPrimary).append("` |\n");
        md.append("| `O_INV` | `inv_m1_9` | `stock_available + stock_reserved + stock_sold == ").append(s.initialSecondary).append("` |\n");
        md.append("| `O_COMP` | `inv_m1_14` | `is_comp == true ==> 1 <= step <= ").append(k).append("` |\n");
        md.append("| `O_LOCK` | `inv_m2_5` | `!(sem_lock && bg_lock)` (Mutual Exclusion / ACD Isolation) |\n");
        md.append("| `O_IDEM` | `inv_m3_6..9` | Duplicate delivery at Step ").append(a).append(" must not double-charge or double-refund |\n");
        if (s.hasTimeout()) {
            md.append("| `O_TIME` | `inv_m1_timeout` | `0 <= elapsed_time <= ").append(s.maxTimeout)
                    .append("` and timeout before Pivot triggers safe abort/compensation |\n");
        }
        if (s.hasParallelFork()) {
            md.append("| `O_PAR` | `inv_m1_par4..5` | Join at Step 1 requires both `par_").append(s.parallelBranchA)
                    .append("` and `par_").append(s.parallelBranchB).append("`; abort resets both branches |\n");
        }

        md.append("\n## 2. Step-by-Step Transition Catalog\n\n");
        md.append("| Step | Service | Kind | Forward Event | Compensation | Fail / Retry |\n");
        md.append("|---|---|---|---|---|---|\n");
        for (SagaSpec.StepSpec st : s.steps) {
            md.append("| ").append(st.index)
                    .append(" | `").append(st.serviceName)
                    .append("` | `").append(st.kind)
                    .append("` | `").append(st.txEvent)
                    .append("` | `").append(st.compEvent == null ? "-" : st.compEvent)
                    .append("` | `").append(st.kind == SagaSpec.StepKind.RETRIABLE ? st.retryEvent : st.failEvent)
                    .append("` |\n");
        }
        return md.toString();
    }
}
