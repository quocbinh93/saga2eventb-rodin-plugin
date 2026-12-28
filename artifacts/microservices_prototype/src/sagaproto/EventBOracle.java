package sagaproto;

import java.util.ArrayList;
import java.util.List;

/**
 * Model-Derived Runtime Test Oracle O_e(s, x, s') = A_e(s, x, s') ∧ I(s')
 * directly translated from the verified 6-step Event-B invariants (M0–M3).
 */
public final class EventBOracle {

    public final int initialFunds;
    public final int initialStock;
    public final int orderPrice;
    public final int orderQty;
    public final int maxRetries;
    public final int maxBgTx;
    public final int maxDupMsgs;
    public final int maxTimeout;

    public EventBOracle(
            int initialFunds,
            int initialStock,
            int orderPrice,
            int orderQty,
            int maxRetries,
            int maxBgTx,
            int maxDupMsgs) {
        this(initialFunds, initialStock, orderPrice, orderQty, maxRetries, maxBgTx, maxDupMsgs, 3);
    }

    public EventBOracle(
            int initialFunds,
            int initialStock,
            int orderPrice,
            int orderQty,
            int maxRetries,
            int maxBgTx,
            int maxDupMsgs,
            int maxTimeout) {
        this.initialFunds = initialFunds;
        this.initialStock = initialStock;
        this.orderPrice = orderPrice;
        this.orderQty = orderQty;
        this.maxRetries = maxRetries;
        this.maxBgTx = maxBgTx;
        this.maxDupMsgs = maxDupMsgs;
        this.maxTimeout = maxTimeout;
    }

    /**
     * Checks all verified 6-step Event-B M1, M2, M3 invariants I(s') on observed abstract state s'.
     * Returns empty list iff every invariant holds.
     */
    public List<String> checkInvariants(SagaState s) {
        List<String> violations = new ArrayList<>();

        // M1 typing & conservation invariants
        if (s.userBalance < 0 || s.heldFunds < 0 || s.paidFunds < 0) {
            violations.add("inv_m1_2..4: negative funds " + s);
        }
        if (s.stockAvailable < 0 || s.stockReserved < 0 || s.stockSold < 0) {
            violations.add("inv_m1_5..7: negative stock " + s);
        }
        if (s.userBalance + s.heldFunds + s.paidFunds != initialFunds) {
            violations.add("inv_m1_8: fund conservation violated ("
                    + s.userBalance + "+" + s.heldFunds + "+" + s.paidFunds + " != " + initialFunds + ")");
        }
        if (s.stockAvailable + s.stockReserved + s.stockSold != initialStock) {
            violations.add("inv_m1_9: stock conservation violated ("
                    + s.stockAvailable + "+" + s.stockReserved + "+" + s.stockSold + " != " + initialStock + ")");
        }
        if (s.step < 0 || s.step > 6) {
            violations.add("inv_m1_10: step out of 0..6 (" + s.step + ")");
        }
        if (s.retryCount < 0 || s.retryCount > maxRetries) {
            violations.add("inv_m1_12: retry_count out of 0..MAX_RETRIES (" + s.retryCount + ")");
        }
        if ((s.status == SagaState.Status.COMPENSATING) != s.isComp) {
            violations.add("inv_m1_13: status=COMPENSATING <=> is_comp=TRUE violated");
        }
        if (s.isComp && !(s.step == 1 || s.step == 2)) {
            violations.add("inv_m1_14: is_comp=TRUE => step in {1,2} violated (step=" + s.step + ")");
        }

        // M1 step-indexed resource invariants (inv_m1_15 .. inv_m1_21) for 6-step single-service Saga
        switch (s.step) {
            case 0 -> {
                if (!(s.userBalance == initialFunds && s.heldFunds == 0 && s.paidFunds == 0
                        && s.stockAvailable == initialStock && s.stockReserved == 0 && s.stockSold == 0)) {
                    violations.add("inv_m1_15: step=0 resource state violated (" + s + ")");
                }
            }
            case 1 -> {
                if (!(s.userBalance == initialFunds && s.heldFunds == 0 && s.paidFunds == 0
                        && s.stockAvailable == initialStock && s.stockReserved == 0 && s.stockSold == 0)) {
                    violations.add("inv_m1_16: step=1 resource state violated (" + s + ")");
                }
            }
            case 2 -> {
                if (!(s.userBalance == initialFunds - orderPrice && s.heldFunds == orderPrice && s.paidFunds == 0
                        && s.stockAvailable == initialStock && s.stockReserved == 0 && s.stockSold == 0)) {
                    violations.add("inv_m1_17: step=2 resource state violated (" + s + ")");
                }
            }
            case 3 -> {
                // After T3_reserve_inventory_pivot (InventoryService ONLY): funds still held, stock reserved
                if (!(s.userBalance == initialFunds - orderPrice && s.heldFunds == orderPrice && s.paidFunds == 0
                        && s.stockAvailable == initialStock - orderQty && s.stockReserved == orderQty && s.stockSold == 0)) {
                    violations.add("inv_m1_18: step=3 resource state violated (" + s + ")");
                }
            }
            case 4 -> {
                // After T4_capture_payment (PaymentService ONLY): funds captured, stock still reserved
                if (!(s.userBalance == initialFunds - orderPrice && s.heldFunds == 0 && s.paidFunds == orderPrice
                        && s.stockAvailable == initialStock - orderQty && s.stockReserved == orderQty && s.stockSold == 0)) {
                    violations.add("inv_m1_19: step=4 resource state violated (" + s + ")");
                }
            }
            case 5 -> {
                // After T5_ship_order (ShippingService ONLY): shipment dispatched, stock still reserved
                if (!(s.userBalance == initialFunds - orderPrice && s.heldFunds == 0 && s.paidFunds == orderPrice
                        && s.stockAvailable == initialStock - orderQty && s.stockReserved == orderQty && s.stockSold == 0)) {
                    violations.add("inv_m1_20: step=5 resource state violated (" + s + ")");
                }
            }
            case 6 -> {
                // After T6_finalize_inventory_commit (InventoryService ONLY): stock sold, COMMITTED
                if (!(s.userBalance == initialFunds - orderPrice && s.heldFunds == 0 && s.paidFunds == orderPrice
                        && s.stockAvailable == initialStock - orderQty && s.stockReserved == 0 && s.stockSold == orderQty)) {
                    violations.add("inv_m1_21: step=6 resource state violated (" + s + ")");
                }
            }
            default -> {
                // already caught by inv_m1_10
            }
        }

        if ((s.status == SagaState.Status.COMMITTED) != (s.step == 6)) {
            violations.add("inv_m1_22: COMMITTED <=> step=6 violated");
        }
        if (s.status == SagaState.Status.ABORTED && s.step != 0) {
            violations.add("inv_m1_23: ABORTED => step=0 violated");
        }
        if (s.status == SagaState.Status.INIT && s.step != 0) {
            violations.add("inv_m1_24: INIT => step=0 violated");
        }

        // M2 Semantic Lock & Mutual Exclusion invariants
        if (s.concurrentTxCount < 0 || s.concurrentTxCount > maxBgTx) {
            violations.add("inv_m2_3: concurrent_tx_count out of 0..MAX_BG_TX");
        }
        boolean active = (s.status == SagaState.Status.PENDING || s.status == SagaState.Status.COMPENSATING);
        if (s.semLock != active) {
            violations.add("inv_m2_4: sem_lock=TRUE <=> status in {PENDING, COMPENSATING} violated");
        }
        if (s.semLock && s.bgLock) {
            violations.add("inv_m2_5: mutual exclusion ¬(sem_lock ∧ bg_lock) violated");
        }
        if (s.bgLock && active) {
            violations.add("inv_m2_6: bg_lock=TRUE => status in {INIT, COMMITTED, ABORTED} violated");
        }

        // M3 Async Messaging & Idempotency invariants
        if (s.dupMsgIgnored < 0 || s.dupMsgIgnored > maxDupMsgs) {
            violations.add("inv_m3_5: dup_msg_ignored out of 0..MAX_DUP_MSGS");
        }
        if (s.payReqInQueue && !(s.status == SagaState.Status.PENDING && s.step == 1 && !s.payProcessed)) {
            violations.add("inv_m3_6: pay_req_in_queue invariant violated");
        }
        if (s.status == SagaState.Status.PENDING && !s.isComp && s.payProcessed && s.step < 2) {
            violations.add("inv_m3_7: forward pay_processed => step >= 2 violated");
        }
        if (s.compReqInQueue && !(s.status == SagaState.Status.COMPENSATING && s.step == 2 && !s.compProcessed)) {
            violations.add("inv_m3_8: comp_req_in_queue invariant violated");
        }
        if (s.compProcessed && !((s.status == SagaState.Status.COMPENSATING || s.status == SagaState.Status.ABORTED) && s.step <= 1)) {
            violations.add("inv_m3_9: comp_processed invariant violated");
        }

        // v1.2.0 Discrete Logical Timeout invariants (inv_m1_timeout)
        if (s.timeoutEnabled) {
            if (s.elapsedTime < 0 || s.elapsedTime > maxTimeout) {
                violations.add("inv_m1_timeout: elapsed_time out of 0..MAX_TIMEOUT (" + s.elapsedTime + ")");
            }
        }

        // v1.2.0 Two-Branch Parallel Fork-Join invariants (inv_m1_par3..par5)
        if (s.parallelEnabled) {
            boolean activeOrCommit = (s.status == SagaState.Status.PENDING
                    || s.status == SagaState.Status.COMPENSATING
                    || s.status == SagaState.Status.COMMITTED);
            if ((s.parADone || s.parBDone) && !activeOrCommit) {
                violations.add("inv_m1_par3: (par_a_done || par_b_done) => status in {PENDING, COMPENSATING, COMMITTED} violated");
            }
            if (s.step >= 1 && !(s.parADone && s.parBDone)) {
                violations.add("inv_m1_par4: step >= 1 => (par_a_done && par_b_done) violated (parA=" + s.parADone + ", parB=" + s.parBDone + ")");
            }
            if ((s.status == SagaState.Status.INIT || s.status == SagaState.Status.ABORTED) && (s.parADone || s.parBDone)) {
                violations.add("inv_m1_par5: status in {INIT, ABORTED} => (!par_a_done && !par_b_done) violated");
            }
        }

        return violations;
    }

    /**
     * Checks post-state oracle O_e(s, x, s') for either a positive (expectedAccepted=true)
     * or negative guard-violation (expectedAccepted=false) transition.
     */
    public List<String> verifyTransition(String eventName, SagaOrchestrator.EventResult res, boolean expectedAccepted) {
        List<String> failures = new ArrayList<>();
        if (res.accepted != expectedAccepted) {
            failures.add("Oracle A_e mismatch on " + eventName + ": expected accepted="
                    + expectedAccepted + " but got accepted=" + res.accepted + " (" + res.message + ")");
        }
        if (!expectedAccepted && !res.before.equals(res.after)) {
            failures.add("Negative test state-immutability violated on " + eventName
                    + ": α(σ') != α(σ)");
        }
        failures.addAll(checkInvariants(res.after));
        return failures;
    }
}
