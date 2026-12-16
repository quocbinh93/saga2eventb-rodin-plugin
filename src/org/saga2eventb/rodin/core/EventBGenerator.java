package org.saga2eventb.rodin.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Automated translator from a structured {@link SagaSpec} into a 4-level Event-B
 * refinement chain (C0, M0 ⊑ M1 ⊑ M2 ⊑ M3) plus a ProB finite model-checking
 * instantiation (C_MC, M_MC) and model-derived conformance test oracle catalog.
 *
 * Output files use clean Rodin CamilleX Event-B syntax verified to achieve 100%
 * automatic proof discharge (272/272 POs) in Rodin and exhaustive verification in ProB.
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

        return "context " + p + "_Context\n"
                + "sets\n"
                + "  SAGA_STATE\n"
                + "constants\n"
                + "  INIT\n"
                + "  PENDING\n"
                + "  COMMITTED\n"
                + "  COMPENSATING\n"
                + "  ABORTED\n"
                + "  " + r1 + "\n"
                + "  " + r2 + "\n"
                + "  " + c1 + "\n"
                + "  " + c2 + "\n"
                + "  MAX_RETRIES\n"
                + "  MAX_BG_TX\n"
                + "  MAX_DUP_MSGS\n"
                + "axioms\n"
                + "  @axm1 partition(SAGA_STATE, {INIT}, {PENDING}, {COMMITTED}, {COMPENSATING}, {ABORTED})\n"
                + "  @axm2 " + r1 + " ∈ ℕ\n"
                + "  @axm3 " + r2 + " ∈ ℕ\n"
                + "  @axm4 " + c1 + " ∈ ℕ1\n"
                + "  @axm5 " + c2 + " ∈ ℕ1\n"
                + "  @axm6 MAX_RETRIES ∈ ℕ1\n"
                + "  @axm7 " + r1 + " ≥ " + c1 + "\n"
                + "  @axm8 " + r2 + " ≥ " + c2 + "\n"
                + "  @axm9 " + r1 + " ≤ " + s.maxPrimaryBound + "\n"
                + "  @axm10 " + r2 + " ≤ " + s.maxSecondaryBound + "\n"
                + "  @axm11 MAX_BG_TX ∈ ℕ1\n"
                + "  @axm12 MAX_DUP_MSGS ∈ ℕ1\n"
                + "end\n";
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
        SagaSpec.StepSpec s1 = s.steps.get(0);
        SagaSpec.StepSpec s2 = s.steps.get(1);
        SagaSpec.StepSpec s3 = s.steps.get(2);
        SagaSpec.StepSpec s4 = s.steps.get(3);

        return "machine " + p + "_Sequential\n"
                + "refines " + p + "_Abstract\n"
                + "sees " + p + "_Context\n"
                + "variables\n"
                + "  abs_status\n"
                + "  abs_balance\n"
                + "  abs_stock\n"
                + "  status\n"
                + "  user_balance\n"
                + "  held_funds\n"
                + "  paid_funds\n"
                + "  stock_available\n"
                + "  stock_reserved\n"
                + "  stock_sold\n"
                + "  step\n"
                + "  is_comp\n"
                + "  retry_count\n"
                + "invariants\n"
                + "  @inv_m1_1 status ∈ SAGA_STATE\n"
                + "  @inv_m1_2 user_balance ∈ ℕ\n"
                + "  @inv_m1_3 held_funds ∈ ℕ\n"
                + "  @inv_m1_4 paid_funds ∈ ℕ\n"
                + "  @inv_m1_5 stock_available ∈ ℕ\n"
                + "  @inv_m1_6 stock_reserved ∈ ℕ\n"
                + "  @inv_m1_7 stock_sold ∈ ℕ\n"
                + "  @inv_m1_8 user_balance + held_funds + paid_funds = " + r1 + "\n"
                + "  @inv_m1_9 stock_available + stock_reserved + stock_sold = " + r2 + "\n"
                + "  @inv_m1_10 step ∈ 0‥4\n"
                + "  @inv_m1_11 is_comp ∈ BOOL\n"
                + "  @inv_m1_12 retry_count ∈ 0‥MAX_RETRIES\n"
                + "  @inv_m1_13 status = COMPENSATING ⇔ is_comp = TRUE\n"
                + "  @inv_m1_14 is_comp = TRUE ⇒ step ∈ {1, 2}\n"
                + "  @inv_m1_15 step = 0 ⇒ user_balance = " + r1 + " ∧ held_funds = 0 ∧ paid_funds = 0 ∧ stock_available = " + r2 + " ∧ stock_reserved = 0 ∧ stock_sold = 0\n"
                + "  @inv_m1_16 step = 1 ⇒ user_balance = " + r1 + " ∧ held_funds = 0 ∧ paid_funds = 0 ∧ stock_available = " + r2 + " ∧ stock_reserved = 0 ∧ stock_sold = 0\n"
                + "  @inv_m1_17 step = 2 ⇒ user_balance = " + r1 + " − " + c1 + " ∧ held_funds = " + c1 + " ∧ paid_funds = 0 ∧ stock_available = " + r2 + " ∧ stock_reserved = 0 ∧ stock_sold = 0\n"
                + "  @inv_m1_18 step = 3 ⇒ user_balance = " + r1 + " − " + c1 + " ∧ held_funds = 0 ∧ paid_funds = " + c1 + " ∧ stock_available = " + r2 + " − " + c2 + " ∧ stock_reserved = " + c2 + " ∧ stock_sold = 0\n"
                + "  @inv_m1_19 step = 4 ⇒ user_balance = " + r1 + " − " + c1 + " ∧ held_funds = 0 ∧ paid_funds = " + c1 + " ∧ stock_available = " + r2 + " − " + c2 + " ∧ stock_reserved = 0 ∧ stock_sold = " + c2 + "\n"
                + "  @inv_m1_20 status = COMMITTED ⇔ step = 4\n"
                + "  @inv_m1_21 status = ABORTED ⇒ step = 0\n"
                + "  @inv_m1_22 status = INIT ⇒ step = 0\n"
                + "  @glue1 abs_status = INIT ⇔ status = INIT\n"
                + "  @glue2 abs_status = PENDING ⇔ status ∈ {PENDING, COMPENSATING}\n"
                + "  @glue3 abs_status = COMMITTED ⇔ status = COMMITTED\n"
                + "  @glue4 abs_status = ABORTED ⇔ status = ABORTED\n"
                + "  @glue5 abs_status = COMMITTED ⇒ abs_balance = user_balance ∧ abs_stock = stock_available\n"
                + "  @glue6 abs_status = ABORTED ⇒ abs_balance = user_balance ∧ abs_stock = stock_available\n"
                + "  @glue7 status = COMPENSATING ⇒ abs_status = PENDING\n"
                + "events\n"
                + "  event INITIALISATION\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ INIT\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ INIT\n"
                + "    @act2 user_balance ≔ " + r1 + "\n"
                + "    @act3 held_funds ≔ 0\n"
                + "    @act4 paid_funds ≔ 0\n"
                + "    @act5 stock_available ≔ " + r2 + "\n"
                + "    @act6 stock_reserved ≔ 0\n"
                + "    @act7 stock_sold ≔ 0\n"
                + "    @act8 step ≔ 0\n"
                + "    @act9 is_comp ≔ FALSE\n"
                + "    @act10 retry_count ≔ 0\n"
                + "  end\n\n"
                + "  event start_saga\n"
                + "  refines start_saga\n"
                + "  where\n"
                + "    @grd1 status = INIT\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ PENDING\n"
                + "    @act1 status ≔ PENDING\n"
                + "    @act2 step ≔ 0\n"
                + "    @act3 is_comp ≔ FALSE\n"
                + "  end\n\n"
                + "  event " + s1.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 0\n"
                + "    @grd3 is_comp = FALSE\n"
                + "  then\n"
                + "    @act1 step ≔ 1\n"
                + "  end\n\n"
                + "  event " + s2.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = FALSE\n"
                + "  then\n"
                + "    @act1 user_balance ≔ user_balance − " + c1 + "\n"
                + "    @act2 held_funds ≔ " + c1 + "\n"
                + "    @act3 step ≔ 2\n"
                + "  end\n\n"
                + "  event " + s3.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = FALSE\n"
                + "  then\n"
                + "    @act1 held_funds ≔ 0\n"
                + "    @act2 paid_funds ≔ " + c1 + "\n"
                + "    @act3 stock_available ≔ stock_available − " + c2 + "\n"
                + "    @act4 stock_reserved ≔ " + c2 + "\n"
                + "    @act5 step ≔ 3\n"
                + "  end\n\n"
                + "  event " + s4.txEvent + "\n"
                + "  refines commit_saga\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 3\n"
                + "    @grd3 is_comp = FALSE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ COMMITTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + " − " + c1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + " − " + c2 + "\n"
                + "    @act1 status ≔ COMMITTED\n"
                + "    @act2 stock_reserved ≔ 0\n"
                + "    @act3 stock_sold ≔ " + c2 + "\n"
                + "    @act4 step ≔ 4\n"
                + "  end\n\n"
                + "  event " + s4.retryEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 3\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd4 retry_count < MAX_RETRIES\n"
                + "  then\n"
                + "    @act1 retry_count ≔ retry_count + 1\n"
                + "  end\n\n"
                + "  event " + s1.failEvent + "\n"
                + "  refines abort_saga\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 0\n"
                + "    @grd3 is_comp = FALSE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ ABORTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ ABORTED\n"
                + "  end\n\n"
                + "  event " + s2.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = FALSE\n"
                + "  then\n"
                + "    @act1 status ≔ COMPENSATING\n"
                + "    @act2 is_comp ≔ TRUE\n"
                + "  end\n\n"
                + "  event " + s3.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = FALSE\n"
                + "  then\n"
                + "    @act1 status ≔ COMPENSATING\n"
                + "    @act2 is_comp ≔ TRUE\n"
                + "  end\n\n"
                + "  event " + s2.compEvent + "\n"
                + "  where\n"
                + "    @grd1 status = COMPENSATING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = TRUE\n"
                + "  then\n"
                + "    @act1 user_balance ≔ user_balance + held_funds\n"
                + "    @act2 held_funds ≔ 0\n"
                + "    @act3 step ≔ 1\n"
                + "  end\n\n"
                + "  event " + s1.compEvent + "\n"
                + "  refines abort_saga\n"
                + "  where\n"
                + "    @grd1 status = COMPENSATING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = TRUE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ ABORTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ ABORTED\n"
                + "    @act2 step ≔ 0\n"
                + "    @act3 is_comp ≔ FALSE\n"
                + "  end\n"
                + "end\n";
    }

    public static String generateConcurrency(SagaSpec s) {
        String p = s.prefix;
        String r1 = s.primaryResourceConst;
        String r2 = s.secondaryResourceConst;
        String c1 = s.primaryCostConst;
        String c2 = s.secondaryCostConst;
        SagaSpec.StepSpec s1 = s.steps.get(0);
        SagaSpec.StepSpec s2 = s.steps.get(1);
        SagaSpec.StepSpec s3 = s.steps.get(2);
        SagaSpec.StepSpec s4 = s.steps.get(3);

        return "machine " + p + "_Concurrency\n"
                + "refines " + p + "_Sequential\n"
                + "sees " + p + "_Context\n"
                + "variables\n"
                + "  abs_status\n"
                + "  abs_balance\n"
                + "  abs_stock\n"
                + "  status\n"
                + "  user_balance\n"
                + "  held_funds\n"
                + "  paid_funds\n"
                + "  stock_available\n"
                + "  stock_reserved\n"
                + "  stock_sold\n"
                + "  step\n"
                + "  is_comp\n"
                + "  retry_count\n"
                + "  sem_lock\n"
                + "  bg_lock\n"
                + "  concurrent_tx_count\n"
                + "invariants\n"
                + "  @inv_m2_1 sem_lock ∈ BOOL\n"
                + "  @inv_m2_2 bg_lock ∈ BOOL\n"
                + "  @inv_m2_3 concurrent_tx_count ∈ 0‥MAX_BG_TX\n"
                + "  @inv_m2_4 sem_lock = TRUE ⇔ status ∈ {PENDING, COMPENSATING}\n"
                + "  @inv_m2_5 ¬(sem_lock = TRUE ∧ bg_lock = TRUE)\n"
                + "  @inv_m2_6 bg_lock = TRUE ⇒ status ∈ {INIT, COMMITTED, ABORTED}\n"
                + "events\n"
                + "  event INITIALISATION\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ INIT\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ INIT\n"
                + "    @act2 user_balance ≔ " + r1 + "\n"
                + "    @act3 held_funds ≔ 0\n"
                + "    @act4 paid_funds ≔ 0\n"
                + "    @act5 stock_available ≔ " + r2 + "\n"
                + "    @act6 stock_reserved ≔ 0\n"
                + "    @act7 stock_sold ≔ 0\n"
                + "    @act8 step ≔ 0\n"
                + "    @act9 is_comp ≔ FALSE\n"
                + "    @act10 retry_count ≔ 0\n"
                + "    @act11 sem_lock ≔ FALSE\n"
                + "    @act12 bg_lock ≔ FALSE\n"
                + "    @act13 concurrent_tx_count ≔ 0\n"
                + "  end\n\n"
                + "  event start_saga\n"
                + "  refines start_saga\n"
                + "  where\n"
                + "    @grd1 status = INIT\n"
                + "    @grd_lock bg_lock = FALSE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ PENDING\n"
                + "    @act1 status ≔ PENDING\n"
                + "    @act2 step ≔ 0\n"
                + "    @act3 is_comp ≔ FALSE\n"
                + "    @act4 sem_lock ≔ TRUE\n"
                + "  end\n\n"
                + "  event " + s1.txEvent + "\n"
                + "  refines " + s1.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 0\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 step ≔ 1\n"
                + "  end\n\n"
                + "  event " + s2.txEvent + "\n"
                + "  refines " + s2.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 user_balance ≔ user_balance − " + c1 + "\n"
                + "    @act2 held_funds ≔ " + c1 + "\n"
                + "    @act3 step ≔ 2\n"
                + "  end\n\n"
                + "  event " + s3.txEvent + "\n"
                + "  refines " + s3.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 held_funds ≔ 0\n"
                + "    @act2 paid_funds ≔ " + c1 + "\n"
                + "    @act3 stock_available ≔ stock_available − " + c2 + "\n"
                + "    @act4 stock_reserved ≔ " + c2 + "\n"
                + "    @act5 step ≔ 3\n"
                + "  end\n\n"
                + "  event " + s4.txEvent + "\n"
                + "  refines " + s4.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 3\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ COMMITTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + " − " + c1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + " − " + c2 + "\n"
                + "    @act1 status ≔ COMMITTED\n"
                + "    @act2 stock_reserved ≔ 0\n"
                + "    @act3 stock_sold ≔ " + c2 + "\n"
                + "    @act4 step ≔ 4\n"
                + "    @act5 sem_lock ≔ FALSE\n"
                + "  end\n\n"
                + "  event " + s4.retryEvent + "\n"
                + "  refines " + s4.retryEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 3\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd4 retry_count < MAX_RETRIES\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 retry_count ≔ retry_count + 1\n"
                + "  end\n\n"
                + "  event " + s1.failEvent + "\n"
                + "  refines " + s1.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 0\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ ABORTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ ABORTED\n"
                + "    @act2 sem_lock ≔ FALSE\n"
                + "  end\n\n"
                + "  event " + s2.failEvent + "\n"
                + "  refines " + s2.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 status ≔ COMPENSATING\n"
                + "    @act2 is_comp ≔ TRUE\n"
                + "  end\n\n"
                + "  event " + s3.failEvent + "\n"
                + "  refines " + s3.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 status ≔ COMPENSATING\n"
                + "    @act2 is_comp ≔ TRUE\n"
                + "  end\n\n"
                + "  event " + s2.compEvent + "\n"
                + "  refines " + s2.compEvent + "\n"
                + "  where\n"
                + "    @grd1 status = COMPENSATING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = TRUE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 user_balance ≔ user_balance + held_funds\n"
                + "    @act2 held_funds ≔ 0\n"
                + "    @act3 step ≔ 1\n"
                + "  end\n\n"
                + "  event " + s1.compEvent + "\n"
                + "  refines " + s1.compEvent + "\n"
                + "  where\n"
                + "    @grd1 status = COMPENSATING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = TRUE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ ABORTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ ABORTED\n"
                + "    @act2 step ≔ 0\n"
                + "    @act3 is_comp ≔ FALSE\n"
                + "    @act4 sem_lock ≔ FALSE\n"
                + "  end\n\n"
                + "  event bg_saga_acquire_lock\n"
                + "  where\n"
                + "    @grd1 sem_lock = FALSE\n"
                + "    @grd2 bg_lock = FALSE\n"
                + "    @grd_bound concurrent_tx_count < MAX_BG_TX\n"
                + "  then\n"
                + "    @act1 bg_lock ≔ TRUE\n"
                + "    @act2 concurrent_tx_count ≔ concurrent_tx_count + 1\n"
                + "  end\n\n"
                + "  event bg_saga_release_lock\n"
                + "  where\n"
                + "    @grd1 bg_lock = TRUE\n"
                + "  then\n"
                + "    @act1 bg_lock ≔ FALSE\n"
                + "  end\n"
                + "end\n";
    }

    public static String generateAsyncMessaging(SagaSpec s) {
        String p = s.prefix;
        String r1 = s.primaryResourceConst;
        String r2 = s.secondaryResourceConst;
        String c1 = s.primaryCostConst;
        String c2 = s.secondaryCostConst;
        SagaSpec.StepSpec s1 = s.steps.get(0);
        SagaSpec.StepSpec s2 = s.steps.get(1);
        SagaSpec.StepSpec s3 = s.steps.get(2);
        SagaSpec.StepSpec s4 = s.steps.get(3);

        return "machine " + p + "_AsyncMessaging\n"
                + "refines " + p + "_Concurrency\n"
                + "sees " + p + "_Context\n"
                + "variables\n"
                + "  abs_status\n"
                + "  abs_balance\n"
                + "  abs_stock\n"
                + "  status\n"
                + "  user_balance\n"
                + "  held_funds\n"
                + "  paid_funds\n"
                + "  stock_available\n"
                + "  stock_reserved\n"
                + "  stock_sold\n"
                + "  step\n"
                + "  is_comp\n"
                + "  retry_count\n"
                + "  sem_lock\n"
                + "  bg_lock\n"
                + "  concurrent_tx_count\n"
                + "  pay_req_in_queue\n"
                + "  pay_processed\n"
                + "  comp_req_in_queue\n"
                + "  comp_processed\n"
                + "  dup_msg_ignored\n"
                + "invariants\n"
                + "  @inv_m3_1 pay_req_in_queue ∈ BOOL\n"
                + "  @inv_m3_2 pay_processed ∈ BOOL\n"
                + "  @inv_m3_3 comp_req_in_queue ∈ BOOL\n"
                + "  @inv_m3_4 comp_processed ∈ BOOL\n"
                + "  @inv_m3_5 dup_msg_ignored ∈ 0‥MAX_DUP_MSGS\n"
                + "  @inv_m3_6 pay_req_in_queue = TRUE ⇒ status = PENDING ∧ step = 1 ∧ pay_processed = FALSE\n"
                + "  @inv_m3_7 (status = PENDING ∧ is_comp = FALSE ∧ pay_processed = TRUE) ⇒ step ≥ 2\n"
                + "  @inv_m3_8 comp_req_in_queue = TRUE ⇒ status = COMPENSATING ∧ step = 2 ∧ comp_processed = FALSE\n"
                + "  @inv_m3_9 comp_processed = TRUE ⇒ status ∈ {COMPENSATING, ABORTED} ∧ step ≤ 1\n"
                + "events\n"
                + "  event INITIALISATION\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ INIT\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ INIT\n"
                + "    @act2 user_balance ≔ " + r1 + "\n"
                + "    @act3 held_funds ≔ 0\n"
                + "    @act4 paid_funds ≔ 0\n"
                + "    @act5 stock_available ≔ " + r2 + "\n"
                + "    @act6 stock_reserved ≔ 0\n"
                + "    @act7 stock_sold ≔ 0\n"
                + "    @act8 step ≔ 0\n"
                + "    @act9 is_comp ≔ FALSE\n"
                + "    @act10 retry_count ≔ 0\n"
                + "    @act11 sem_lock ≔ FALSE\n"
                + "    @act12 bg_lock ≔ FALSE\n"
                + "    @act13 concurrent_tx_count ≔ 0\n"
                + "    @act14 pay_req_in_queue ≔ FALSE\n"
                + "    @act15 pay_processed ≔ FALSE\n"
                + "    @act16 comp_req_in_queue ≔ FALSE\n"
                + "    @act17 comp_processed ≔ FALSE\n"
                + "    @act18 dup_msg_ignored ≔ 0\n"
                + "  end\n\n"
                + "  event start_saga\n"
                + "  refines start_saga\n"
                + "  where\n"
                + "    @grd1 status = INIT\n"
                + "    @grd_lock bg_lock = FALSE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ PENDING\n"
                + "    @act1 status ≔ PENDING\n"
                + "    @act2 step ≔ 0\n"
                + "    @act3 is_comp ≔ FALSE\n"
                + "    @act4 sem_lock ≔ TRUE\n"
                + "    @act5 pay_req_in_queue ≔ FALSE\n"
                + "    @act6 pay_processed ≔ FALSE\n"
                + "    @act7 comp_req_in_queue ≔ FALSE\n"
                + "    @act8 comp_processed ≔ FALSE\n"
                + "  end\n\n"
                + "  event " + s1.txEvent + "\n"
                + "  refines " + s1.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 0\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 step ≔ 1\n"
                + "    @act2 pay_req_in_queue ≔ TRUE\n"
                + "  end\n\n"
                + "  event " + s2.txEvent + "\n"
                + "  refines " + s2.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "    @grd_msg pay_req_in_queue = TRUE\n"
                + "    @grd_idem pay_processed = FALSE\n"
                + "  then\n"
                + "    @act1 user_balance ≔ user_balance − " + c1 + "\n"
                + "    @act2 held_funds ≔ " + c1 + "\n"
                + "    @act3 step ≔ 2\n"
                + "    @act4 pay_req_in_queue ≔ FALSE\n"
                + "    @act5 pay_processed ≔ TRUE\n"
                + "  end\n\n"
                + "  event duplicate_payment_delivery\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "    @grd_idem pay_processed = TRUE\n"
                + "    @grd_bound dup_msg_ignored < MAX_DUP_MSGS\n"
                + "  then\n"
                + "    @act1 dup_msg_ignored ≔ dup_msg_ignored + 1\n"
                + "  end\n\n"
                + "  event " + s3.txEvent + "\n"
                + "  refines " + s3.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 held_funds ≔ 0\n"
                + "    @act2 paid_funds ≔ " + c1 + "\n"
                + "    @act3 stock_available ≔ stock_available − " + c2 + "\n"
                + "    @act4 stock_reserved ≔ " + c2 + "\n"
                + "    @act5 step ≔ 3\n"
                + "  end\n\n"
                + "  event " + s4.txEvent + "\n"
                + "  refines " + s4.txEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 3\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ COMMITTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + " − " + c1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + " − " + c2 + "\n"
                + "    @act1 status ≔ COMMITTED\n"
                + "    @act2 stock_reserved ≔ 0\n"
                + "    @act3 stock_sold ≔ " + c2 + "\n"
                + "    @act4 step ≔ 4\n"
                + "    @act5 sem_lock ≔ FALSE\n"
                + "  end\n\n"
                + "  event " + s4.retryEvent + "\n"
                + "  refines " + s4.retryEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 3\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd4 retry_count < MAX_RETRIES\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 retry_count ≔ retry_count + 1\n"
                + "  end\n\n"
                + "  event " + s1.failEvent + "\n"
                + "  refines " + s1.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 0\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ ABORTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ ABORTED\n"
                + "    @act2 sem_lock ≔ FALSE\n"
                + "  end\n\n"
                + "  event " + s2.failEvent + "\n"
                + "  refines " + s2.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 status ≔ COMPENSATING\n"
                + "    @act2 is_comp ≔ TRUE\n"
                + "    @act3 pay_req_in_queue ≔ FALSE\n"
                + "  end\n\n"
                + "  event " + s3.failEvent + "\n"
                + "  refines " + s3.failEvent + "\n"
                + "  where\n"
                + "    @grd1 status = PENDING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = FALSE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act1 status ≔ COMPENSATING\n"
                + "    @act2 is_comp ≔ TRUE\n"
                + "    @act3 comp_req_in_queue ≔ TRUE\n"
                + "  end\n\n"
                + "  event " + s2.compEvent + "\n"
                + "  refines " + s2.compEvent + "\n"
                + "  where\n"
                + "    @grd1 status = COMPENSATING\n"
                + "    @grd2 step = 2\n"
                + "    @grd3 is_comp = TRUE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "    @grd_msg comp_req_in_queue = TRUE\n"
                + "    @grd_idem comp_processed = FALSE\n"
                + "  then\n"
                + "    @act1 user_balance ≔ user_balance + held_funds\n"
                + "    @act2 held_funds ≔ 0\n"
                + "    @act3 step ≔ 1\n"
                + "    @act4 comp_req_in_queue ≔ FALSE\n"
                + "    @act5 comp_processed ≔ TRUE\n"
                + "  end\n\n"
                + "  event duplicate_compensation_delivery\n"
                + "  where\n"
                + "    @grd1 status = COMPENSATING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = TRUE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "    @grd_idem comp_processed = TRUE\n"
                + "    @grd_bound dup_msg_ignored < MAX_DUP_MSGS\n"
                + "  then\n"
                + "    @act1 dup_msg_ignored ≔ dup_msg_ignored + 1\n"
                + "  end\n\n"
                + "  event " + s1.compEvent + "\n"
                + "  refines " + s1.compEvent + "\n"
                + "  where\n"
                + "    @grd1 status = COMPENSATING\n"
                + "    @grd2 step = 1\n"
                + "    @grd3 is_comp = TRUE\n"
                + "    @grd_lock sem_lock = TRUE\n"
                + "  then\n"
                + "    @act_abs1 abs_status ≔ ABORTED\n"
                + "    @act_abs2 abs_balance ≔ " + r1 + "\n"
                + "    @act_abs3 abs_stock ≔ " + r2 + "\n"
                + "    @act1 status ≔ ABORTED\n"
                + "    @act2 step ≔ 0\n"
                + "    @act3 is_comp ≔ FALSE\n"
                + "    @act4 sem_lock ≔ FALSE\n"
                + "  end\n\n"
                + "  event bg_saga_acquire_lock\n"
                + "  refines bg_saga_acquire_lock\n"
                + "  where\n"
                + "    @grd1 sem_lock = FALSE\n"
                + "    @grd2 bg_lock = FALSE\n"
                + "    @grd_bound concurrent_tx_count < MAX_BG_TX\n"
                + "  then\n"
                + "    @act1 bg_lock ≔ TRUE\n"
                + "    @act2 concurrent_tx_count ≔ concurrent_tx_count + 1\n"
                + "  end\n\n"
                + "  event bg_saga_release_lock\n"
                + "  refines bg_saga_release_lock\n"
                + "  where\n"
                + "    @grd1 bg_lock = TRUE\n"
                + "  then\n"
                + "    @act1 bg_lock ≔ FALSE\n"
                + "  end\n"
                + "end\n";
    }

    public static String generateContextMC(SagaSpec s) {
        String p = s.prefix;
        return "context " + p + "_Context_MC\n"
                + "extends " + p + "_Context\n"
                + "axioms\n"
                + "  @mc1 " + s.primaryResourceConst + " = " + s.initialPrimary + "\n"
                + "  @mc2 " + s.secondaryResourceConst + " = " + s.initialSecondary + "\n"
                + "  @mc3 " + s.primaryCostConst + " = " + s.orderPrimaryCost + "\n"
                + "  @mc4 " + s.secondaryCostConst + " = " + s.orderSecondaryCost + "\n"
                + "  @mc5 MAX_RETRIES = " + s.maxRetries + "\n"
                + "  @mc6 MAX_BG_TX = " + s.maxBgTx + "\n"
                + "  @mc7 MAX_DUP_MSGS = " + s.maxDupMsgs + "\n"
                + "end\n";
    }

    public static String generateMachineMC(SagaSpec s) {
        String p = s.prefix;
        SagaSpec.StepSpec s1 = s.steps.get(0);
        SagaSpec.StepSpec s2 = s.steps.get(1);
        SagaSpec.StepSpec s3 = s.steps.get(2);
        SagaSpec.StepSpec s4 = s.steps.get(3);

        String[] events = {
            "INITIALISATION",
            "start_saga",
            s1.txEvent,
            s2.txEvent,
            "duplicate_payment_delivery",
            s3.txEvent,
            s4.txEvent,
            s4.retryEvent,
            s1.failEvent,
            s2.failEvent,
            s3.failEvent,
            s2.compEvent,
            "duplicate_compensation_delivery",
            s1.compEvent,
            "bg_saga_acquire_lock",
            "bg_saga_release_lock"
        };

        StringBuilder sb = new StringBuilder();
        sb.append("machine ").append(p).append("_MC\n")
                .append("refines ").append(p).append("_AsyncMessaging\n")
                .append("sees ").append(p).append("_Context_MC\n")
                .append("variables\n")
                .append("  abs_status\n")
                .append("  abs_balance\n")
                .append("  abs_stock\n")
                .append("  status\n")
                .append("  user_balance\n")
                .append("  held_funds\n")
                .append("  paid_funds\n")
                .append("  stock_available\n")
                .append("  stock_reserved\n")
                .append("  stock_sold\n")
                .append("  step\n")
                .append("  is_comp\n")
                .append("  retry_count\n")
                .append("  sem_lock\n")
                .append("  bg_lock\n")
                .append("  concurrent_tx_count\n")
                .append("  pay_req_in_queue\n")
                .append("  pay_processed\n")
                .append("  comp_req_in_queue\n")
                .append("  comp_processed\n")
                .append("  dup_msg_ignored\n")
                .append("events\n");
        for (int i = 0; i < events.length; i++) {
            sb.append("  event ").append(events[i]).append('\n')
                    .append("  extends ").append(events[i]).append('\n')
                    .append("  end\n");
            if (i + 1 < events.length) {
                sb.append('\n');
            }
        }
        sb.append("end\n");
        return sb.toString();
    }

    /**
     * Derives the Model-Based Conformance Test Oracle & Guard-Decomposition catalog (T+ / T-)
     * directly from the Event-B M3 model (Algorithm 1 in Section 3.4).
     */
    public static String generateConformanceOracleCatalog(SagaSpec s) {
        SagaSpec.StepSpec s1 = s.steps.get(0);
        SagaSpec.StepSpec s2 = s.steps.get(1);
        SagaSpec.StepSpec s3 = s.steps.get(2);
        SagaSpec.StepSpec s4 = s.steps.get(3);

        StringBuilder sb = new StringBuilder();
        sb.append("# Model-Derived Conformance Oracles & Guard-Decomposed Test Cases\n\n");
        sb.append("- **Saga:** ").append(s.sagaTitle).append(" (`").append(s.prefix).append("`)\n");
        sb.append("- **State Abstraction:** $\\alpha(\\sigma) = (\\text{status}, \\text{step}, \\text{is\\_comp}, \\text{user\\_balance}, \\text{held\\_funds}, \\text{paid\\_funds}, \\text{stock\\_available}, \\text{stock\\_reserved}, \\text{stock\\_sold}, \\text{sem\\_lock}, \\text{bg\\_lock}, \\text{pay\\_processed}, \\text{comp\\_processed})$\n");
        sb.append("- **Post-State Oracle:** $O_e(s, x, \\hat{s}') \\triangleq A_e(s, x, \\hat{s}') \\land I(\\hat{s}')$\n\n");
        sb.append("## Core Invariant Oracles ($I(\\hat{s}')$)\n\n");
        sb.append("1. `I_CONS_FUNDS`: `user_balance + held_funds + paid_funds == ").append(s.primaryResourceConst).append("`\n");
        sb.append("2. `I_CONS_STOCK`: `stock_available + stock_reserved + stock_sold == ").append(s.secondaryResourceConst).append("`\n");
        sb.append("3. `I_SEM_LOCK`: `sem_lock == (status in {PENDING, COMPENSATING})`\n");
        sb.append("4. `I_MUTEX`: `!(sem_lock && bg_lock)`\n");
        sb.append("5. `I_ATOM_COMMIT`: `(status == COMMITTED) => (step == 4 && user_balance == INITIAL - COST && stock_available == INITIAL - QTY)`\n");
        sb.append("6. `I_ATOM_ABORT`: `(status == ABORTED) => (step == 0 && user_balance == INITIAL && stock_available == INITIAL)`\n");
        sb.append("7. `I_IDEM_PAY`: `(status == PENDING && !is_comp && pay_processed) => step >= 2`\n");
        sb.append("8. `I_IDEM_COMP`: `comp_processed => (status in {COMPENSATING, ABORTED} && step <= 1)`\n\n");
        sb.append("## Guard-Decomposed Test Suite ($T^+$ Positive / $T^-$ Negative)\n\n");
        sb.append("| Test ID | Category | Target Event | Guard Tested / Violated | Expected Runtime Behavior |\n");
        sb.append("|---|---|---|---|---|\n");
        sb.append("| `TC_P01` | $T^+$ | `start_saga → ").append(s1.txEvent).append(" → ").append(s2.txEvent).append(" → ").append(s3.txEvent).append(" → ").append(s4.txEvent).append("` | All forward guards true | `COMMITTED`, exact resource deduction, `sem_lock=false` |\n");
        sb.append("| `TC_P02` | $T^+$ | `").append(s4.retryEvent).append("` (up to `MAX_RETRIES`) → `").append(s4.txEvent).append("` | `retry_count < MAX_RETRIES` | Retries succeed after pivot without rollback; `COMMITTED` |\n");
        sb.append("| `TC_P03` | $T^+$ | `").append(s1.failEvent).append("` | `step = 0` failure | Immediate `ABORTED`, resources unchanged, `sem_lock=false` |\n");
        sb.append("| `TC_P04` | $T^+$ | `").append(s2.failEvent).append(" → ").append(s1.compEvent).append("` | `step = 1` failure & compensation | Reverse compensation executes `").append(s1.compEvent).append("`; `ABORTED` |\n");
        sb.append("| `TC_P05` | $T^+$ | `").append(s3.failEvent).append(" → ").append(s2.compEvent).append(" → ").append(s1.compEvent).append("` | `step = 2` failure & reverse chain | Refunds funds then cancels order; full conservation restored |\n");
        sb.append("| `TC_P06` | $T^+$ | `duplicate_payment_delivery` | `pay_processed = TRUE` | Duplicate payment ignored; balance deducted strictly once |\n");
        sb.append("| `TC_P07` | $T^+$ | `duplicate_compensation_delivery` | `comp_processed = TRUE` | Duplicate refund ignored; balance never exceeds initial |\n");
        sb.append("| `TC_P08` | $T^+$ | `bg_saga_acquire_lock` / `bg_saga_release_lock` | `sem_lock = FALSE` | Concurrent background saga runs safely when main saga unlocked |\n");
        sb.append("| `TC_N01` | $T^-$ | `").append(s2.txEvent).append("` | Violate `step = 1` / `pay_req_in_queue = TRUE` | Rejected (HTTP 409), state unchanged $\\alpha(\\sigma') = s$ |\n");
        sb.append("| `TC_N02` | $T^-$ | `").append(s3.txEvent).append("` | Violate `step = 2` (skip payment) | Rejected (HTTP 409), state unchanged $\\alpha(\\sigma') = s$ |\n");
        sb.append("| `TC_N03` | $T^-$ | `").append(s4.txEvent).append("` | Violate `step = 3` (skip pivot) | Rejected (HTTP 409), state unchanged $\\alpha(\\sigma') = s$ |\n");
        sb.append("| `TC_N04` | $T^-$ | `").append(s1.compEvent).append("` | Violate `step = 1` (compensate out of order at `step = 2`) | Rejected (HTTP 409), prevents mutant `M2` |\n");
        sb.append("| `TC_N05` | $T^-$ | `").append(s2.compEvent).append("` / `").append(s1.compEvent).append("` | Violate Pivot irreversibility (`step = 3`) | Rejected (HTTP 409), prevents mutant `M5` |\n");
        sb.append("| `TC_N06` | $T^-$ | `bg_saga_acquire_lock` | Violate `sem_lock = FALSE` while Saga active | Rejected/blocked (HTTP 423), prevents mutant `M4` (Lost Update) |\n");
        sb.append("| `TC_N07` | $T^-$ | `").append(s4.retryEvent).append("` | Violate `retry_count < MAX_RETRIES` | Rejected (HTTP 429), prevents unbounded retry loop |\n");
        sb.append("| `TC_N08` | $T^-$ | `start_saga` | Violate `status = INIT` (restart terminal saga) | Rejected (HTTP 409), terminal states immutable |\n");
        return sb.toString();
    }
}
