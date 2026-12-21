package sagaproto;

/**
 * Fault-injection / mutation configurations corresponding to Experiment 3 (M1–M5)
 * and Experiment 4 (Baseline Unprotected vs. Verified).
 */
public final class MutantConfig {

    public enum Mode {
        VERIFIED("Verified", "Full Event-B M3 compliant (Semantic Lock + Idempotency + Guards)"),
        M1_SKIP_COMPENSATION("M1", "Skip intermediate C2_refund_payment when inventory fails"),
        M2_OUT_OF_ORDER_COMP("M2", "Allow C1_cancel_order before C2_refund_payment at step 2"),
        M3_NO_IDEMPOTENCY("M3", "Disable idempotency guard allowing double payment / double refund"),
        M4_NO_SEMANTIC_LOCK("M4", "Remove Semantic Lock mutual exclusion allowing concurrent interference (Lost Update)"),
        M5_PIVOT_VIOLATION("M5", "Allow backward compensation/abort after Pivot T3_reserve_inventory_pivot (step 3)"),
        M6_IGNORE_TIMEOUT("M6", "Suppress compensation trigger when discrete clock reaches MAX_TIMEOUT (livelock/hang)"),
        M7_PREMATURE_PAR_JOIN("M7", "Bypass two-branch parallel fork-join barrier before both branches complete"),
        BASELINE_UNPROTECTED("Baseline", "Unprotected baseline (no Semantic Lock, no Idempotency check)");

        public final String id;
        public final String description;

        Mode(String id, String description) {
            this.id = id;
            this.description = description;
        }
    }

    public final Mode mode;

    public MutantConfig(Mode mode) {
        this.mode = mode;
    }

    public static MutantConfig verified() {
        return new MutantConfig(Mode.VERIFIED);
    }

    public static MutantConfig of(Mode mode) {
        return new MutantConfig(mode);
    }

    public boolean skipPaymentRefundOnInventoryFail() {
        return mode == Mode.M1_SKIP_COMPENSATION;
    }

    public boolean allowOutOfOrderCompensation() {
        return mode == Mode.M2_OUT_OF_ORDER_COMP;
    }

    public boolean idempotencyEnabled() {
        return mode != Mode.M3_NO_IDEMPOTENCY && mode != Mode.BASELINE_UNPROTECTED;
    }

    public boolean semanticLockEnabled() {
        return mode != Mode.M4_NO_SEMANTIC_LOCK && mode != Mode.BASELINE_UNPROTECTED;
    }

    public boolean allowRollbackAfterPivot() {
        return mode == Mode.M5_PIVOT_VIOLATION;
    }

    public boolean ignoreTimeoutTrigger() {
        return mode == Mode.M6_IGNORE_TIMEOUT;
    }

    public boolean bypassParallelJoinBarrier() {
        return mode == Mode.M7_PREMATURE_PAR_JOIN;
    }
}
