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
 * Structured representation and parser/formatter for a general N-step Orchestration Saga
 * specification (k >= 1 COMPENSATABLE -> 1 PIVOT -> m >= 1 RETRIABLE, total N >= 3),
 * with optional discrete timeout bound (MAX_TIMEOUT > 0) and async idempotency modeling.
 */
public final class SagaSpec {

    public enum StepKind {
        COMPENSATABLE,
        PIVOT,
        RETRIABLE
    }

    public static final class StepSpec {
        public final int index;
        public final String serviceName;
        public final String txEvent;
        public final String compEvent;   // non-null for COMPENSATABLE
        public final String failEvent;   // non-null for COMPENSATABLE / PIVOT
        public final String retryEvent;  // non-null for RETRIABLE
        public final StepKind kind;
        public final boolean asyncPaymentLike; // enables async queue + idempotency pair

        public StepSpec(
                int index,
                String serviceName,
                String txEvent,
                String compEvent,
                String failEvent,
                String retryEvent,
                StepKind kind,
                boolean asyncPaymentLike) {
            this.index = index;
            this.serviceName = serviceName;
            this.txEvent = txEvent;
            this.compEvent = compEvent;
            this.failEvent = failEvent;
            this.retryEvent = retryEvent;
            this.kind = kind;
            this.asyncPaymentLike = asyncPaymentLike;
        }
    }

    public String prefix = "Saga";
    public String sagaTitle = "E-Commerce Order Fulfillment Saga";
    public String primaryResourceConst = "INITIAL_FUNDS";
    public String primaryCostConst = "ORDER_PRICE";
    public String secondaryResourceConst = "INITIAL_STOCK";
    public String secondaryCostConst = "ORDER_QTY";

    public int initialPrimary = 100;
    public int initialSecondary = 10;
    public int orderPrimaryCost = 30;
    public int orderSecondaryCost = 2;
    public int maxPrimaryBound = 100;
    public int maxSecondaryBound = 10;
    public int maxRetries = 2;
    public int maxBgTx = 2;
    public int maxDupMsgs = 2;
    /** Optional discrete logical timeout bound (0 = disabled, >0 = enabled with elapsed_time in 0..MAX_TIMEOUT). */
    public int maxTimeout = 0;
    /** Optional lightweight 2-branch Parallel Fork-Join barrier at Step 1 (true = enabled). */
    public boolean parallelFork = false;
    public String parallelBranchA = "branch_a";
    public String parallelBranchB = "branch_b";

    public final List<StepSpec> steps = new ArrayList<>();

    public static SagaSpec parse(String text) {
        SagaSpec spec = new SagaSpec();
        String[] lines = text.replace("\r\n", "\n").split("\n");
        int lineNo = 0;
        for (String raw : lines) {
            lineNo++;
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
                continue;
            }
            if (line.startsWith("STEP ")) {
                spec.steps.add(parseStepLine(line.substring(5).trim(), lineNo));
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("Invalid syntax at line " + lineNo + ": " + line);
            }
            String key = line.substring(0, eq).trim();
            String val = line.substring(eq + 1).trim();
            switch (key) {
                case "PREFIX" -> spec.prefix = val;
                case "TITLE" -> spec.sagaTitle = val;
                case "PRIMARY_RESOURCE" -> spec.primaryResourceConst = val;
                case "PRIMARY_COST" -> spec.primaryCostConst = val;
                case "SECONDARY_RESOURCE" -> spec.secondaryResourceConst = val;
                case "SECONDARY_COST" -> spec.secondaryCostConst = val;
                case "INITIAL_PRIMARY" -> spec.initialPrimary = Integer.parseInt(val);
                case "INITIAL_SECONDARY" -> spec.initialSecondary = Integer.parseInt(val);
                case "ORDER_PRIMARY_COST" -> spec.orderPrimaryCost = Integer.parseInt(val);
                case "ORDER_SECONDARY_COST" -> spec.orderSecondaryCost = Integer.parseInt(val);
                case "MAX_PRIMARY_BOUND" -> spec.maxPrimaryBound = Integer.parseInt(val);
                case "MAX_SECONDARY_BOUND" -> spec.maxSecondaryBound = Integer.parseInt(val);
                case "MAX_RETRIES" -> spec.maxRetries = Integer.parseInt(val);
                case "MAX_BG_TX" -> spec.maxBgTx = Integer.parseInt(val);
                case "MAX_DUP_MSGS" -> spec.maxDupMsgs = Integer.parseInt(val);
                case "MAX_TIMEOUT" -> spec.maxTimeout = Integer.parseInt(val);
                case "PARALLEL_FORK" -> spec.parallelFork = Boolean.parseBoolean(val);
                case "PARALLEL_BRANCH_A" -> spec.parallelBranchA = val;
                case "PARALLEL_BRANCH_B" -> spec.parallelBranchB = val;
                default -> throw new IllegalArgumentException("Unknown key '" + key + "' at line " + lineNo);
            }
        }
        spec.validate();
        return spec;
    }

    private static StepSpec parseStepLine(String body, int lineNo) {
        String[] parts = body.split("\\|");
        if (parts.length < 6) {
            throw new IllegalArgumentException(
                    "STEP requires 6 pipe-separated fields at line " + lineNo
                            + " (index|service|kind|tx|comp|fail_or_retry[|async]): " + body);
        }
        int idx = Integer.parseInt(parts[0].trim());
        String service = parts[1].trim();
        StepKind kind = StepKind.valueOf(parts[2].trim().toUpperCase());
        String tx = parts[3].trim();
        String comp = normalizeNone(parts[4].trim());
        String failOrRetry = normalizeNone(parts[5].trim());
        boolean asyncFlag = parts.length >= 7 && "ASYNC".equalsIgnoreCase(parts[6].trim());

        String failEvent = (kind == StepKind.RETRIABLE) ? null : failOrRetry;
        String retryEvent = (kind == StepKind.RETRIABLE) ? failOrRetry : null;
        return new StepSpec(idx, service, tx, comp, failEvent, retryEvent, kind, asyncFlag);
    }

    private static String normalizeNone(String s) {
        return (s.isEmpty() || "-".equals(s) || "NONE".equalsIgnoreCase(s)) ? null : s;
    }

    public static SagaSpec load(Path path) throws IOException {
        return parse(Files.readString(path, StandardCharsets.UTF_8));
    }

    /** 1-based index of the PIVOT step (= compensatableCount + 1). */
    public int pivotIndex() {
        for (StepSpec s : steps) {
            if (s.kind == StepKind.PIVOT) return s.index;
        }
        throw new IllegalStateException("No PIVOT step found.");
    }

    /** Number of COMPENSATABLE steps before the pivot (k >= 1). */
    public int compensatableCount() {
        return pivotIndex() - 1;
    }

    /** Number of RETRIABLE steps after the pivot (m >= 1). */
    public int retriableCount() {
        return steps.size() - pivotIndex();
    }

    /**
     * 1-based index of the primary-resource / async-idempotency compensatable step (in 1..k).
     * Uses the first COMPENSATABLE step marked ASYNC, or falls back to step k.
     */
    public int asyncStepIndex() {
        int k = compensatableCount();
        for (int i = 0; i < k; i++) {
            if (steps.get(i).asyncPaymentLike) {
                return steps.get(i).index;
            }
        }
        return k;
    }

    public boolean hasTimeout() {
        return maxTimeout > 0;
    }

    public boolean hasParallelFork() {
        return parallelFork;
    }

    public void validate() {
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("PREFIX must be non-empty.");
        }
        if (initialPrimary < orderPrimaryCost || orderPrimaryCost <= 0) {
            throw new IllegalArgumentException("Require INITIAL_PRIMARY >= ORDER_PRIMARY_COST > 0.");
        }
        if (initialSecondary < orderSecondaryCost || orderSecondaryCost <= 0) {
            throw new IllegalArgumentException("Require INITIAL_SECONDARY >= ORDER_SECONDARY_COST > 0.");
        }
        if (maxRetries <= 0 || maxBgTx <= 0 || maxDupMsgs <= 0) {
            throw new IllegalArgumentException("MAX_RETRIES, MAX_BG_TX, MAX_DUP_MSGS must be >= 1.");
        }
        if (maxTimeout < 0) {
            throw new IllegalArgumentException("MAX_TIMEOUT must be >= 0 (0 disables timeout).");
        }
        if (steps.size() < 4 || steps.size() > 16) {
            throw new IllegalArgumentException(
                    "Single-service N-step Saga requires between 4 and 16 ordered steps (found " + steps.size() + ").");
        }
        int compCount = 0;
        int pivotCount = 0;
        int retriableCount = 0;
        boolean seenPivot = false;
        for (int i = 0; i < steps.size(); i++) {
            StepSpec st = steps.get(i);
            if (st.index != i + 1) {
                throw new IllegalArgumentException("Steps must be numbered 1.." + steps.size() + " sequentially.");
            }
            if (st.kind == StepKind.COMPENSATABLE) {
                if (seenPivot) {
                    throw new IllegalArgumentException("Compensatable step cannot appear after Pivot.");
                }
                if (st.compEvent == null) {
                    throw new IllegalArgumentException("Compensatable step " + st.txEvent + " requires compEvent.");
                }
                if (st.failEvent == null) {
                    throw new IllegalArgumentException("Compensatable step " + st.txEvent + " requires failEvent.");
                }
                compCount++;
            } else if (st.kind == StepKind.PIVOT) {
                if (st.failEvent == null) {
                    throw new IllegalArgumentException("Pivot step " + st.txEvent + " requires failEvent.");
                }
                pivotCount++;
                seenPivot = true;
            } else if (st.kind == StepKind.RETRIABLE) {
                if (!seenPivot) {
                    throw new IllegalArgumentException("Retriable step must appear after Pivot.");
                }
                if (st.retryEvent == null) {
                    throw new IllegalArgumentException("Retriable step " + st.txEvent + " requires retryEvent.");
                }
                retriableCount++;
            }
        }
        if (compCount < 1 || pivotCount != 1 || retriableCount < 2) {
            throw new IllegalArgumentException(
                    "Single-service Saga must have >= 1 COMPENSATABLE, exactly 1 PIVOT, and >= 2 RETRIABLE steps (found comp="
                            + compCount + ", pivot=" + pivotCount + ", retriable=" + retriableCount + ").");
        }
    }

    public String toCanonicalText() {
        StringBuilder sb = new StringBuilder();
        sb.append("# Saga Specification for Saga2Event-B (General N-step)\n");
        sb.append("PREFIX = ").append(prefix).append('\n');
        sb.append("TITLE = ").append(sagaTitle).append('\n');
        sb.append("PRIMARY_RESOURCE = ").append(primaryResourceConst).append('\n');
        sb.append("PRIMARY_COST = ").append(primaryCostConst).append('\n');
        sb.append("SECONDARY_RESOURCE = ").append(secondaryResourceConst).append('\n');
        sb.append("SECONDARY_COST = ").append(secondaryCostConst).append('\n');
        sb.append("INITIAL_PRIMARY = ").append(initialPrimary).append('\n');
        sb.append("INITIAL_SECONDARY = ").append(initialSecondary).append('\n');
        sb.append("ORDER_PRIMARY_COST = ").append(orderPrimaryCost).append('\n');
        sb.append("ORDER_SECONDARY_COST = ").append(orderSecondaryCost).append('\n');
        sb.append("MAX_PRIMARY_BOUND = ").append(maxPrimaryBound).append('\n');
        sb.append("MAX_SECONDARY_BOUND = ").append(maxSecondaryBound).append('\n');
        sb.append("MAX_RETRIES = ").append(maxRetries).append('\n');
        sb.append("MAX_BG_TX = ").append(maxBgTx).append('\n');
        sb.append("MAX_DUP_MSGS = ").append(maxDupMsgs).append('\n');
        if (maxTimeout > 0) {
            sb.append("MAX_TIMEOUT = ").append(maxTimeout).append('\n');
        }
        if (parallelFork) {
            sb.append("PARALLEL_FORK = true\n");
            sb.append("PARALLEL_BRANCH_A = ").append(parallelBranchA).append('\n');
            sb.append("PARALLEL_BRANCH_B = ").append(parallelBranchB).append('\n');
        }
        sb.append("# STEP index | service | kind | txEvent | compEvent | failOrRetryEvent | asyncFlag\n");
        for (StepSpec s : steps) {
            sb.append("STEP ")
                    .append(s.index).append(" | ")
                    .append(s.serviceName).append(" | ")
                    .append(s.kind.name()).append(" | ")
                    .append(s.txEvent).append(" | ")
                    .append(s.compEvent == null ? "-" : s.compEvent).append(" | ")
                    .append(s.kind == StepKind.RETRIABLE ? s.retryEvent : s.failEvent).append(" | ")
                    .append(s.asyncPaymentLike ? "ASYNC" : "SYNC")
                    .append('\n');
        }
        return sb.toString();
    }

    public Map<String, String> summaryMetadata() {
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("prefix", prefix);
        meta.put("title", sagaTitle);
        meta.put("steps", String.valueOf(steps.size()));
        meta.put("compensatable", String.valueOf(compensatableCount()));
        meta.put("pivot", "1");
        meta.put("retriable", String.valueOf(retriableCount()));
        meta.put("timeout", maxTimeout > 0 ? String.valueOf(maxTimeout) : "disabled");
        return meta;
    }
}
