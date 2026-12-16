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
 * Structured representation and parser/formatter for an Orchestration Saga specification.
 * Supports Compensatable, Pivot, and Retriable step classifications along with
 * resource bounds and model-checking parameters.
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
        public final String compEvent;   // null for PIVOT / RETRIABLE
        public final String failEvent;   // null for RETRIABLE (uses retry instead)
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
        if (steps.size() != 4) {
            throw new IllegalArgumentException(
                    "Current 4-step Compensatable-Pivot-Retriable template requires 4 ordered steps, found "
                            + steps.size());
        }
        int pivotCount = 0;
        int retriableCount = 0;
        boolean seenPivot = false;
        for (int i = 0; i < steps.size(); i++) {
            StepSpec st = steps.get(i);
            if (st.index != i + 1) {
                throw new IllegalArgumentException("Steps must be numbered 1..4 sequentially.");
            }
            if (st.kind == StepKind.COMPENSATABLE) {
                if (seenPivot) {
                    throw new IllegalArgumentException("Compensatable step cannot appear after Pivot.");
                }
                if (st.compEvent == null) {
                    throw new IllegalArgumentException("Compensatable step " + st.txEvent + " requires compEvent.");
                }
            } else if (st.kind == StepKind.PIVOT) {
                pivotCount++;
                seenPivot = true;
            } else if (st.kind == StepKind.RETRIABLE) {
                if (!seenPivot) {
                    throw new IllegalArgumentException("Retriable step must appear after Pivot.");
                }
                retriableCount++;
                if (st.retryEvent == null) {
                    throw new IllegalArgumentException("Retriable step " + st.txEvent + " requires retryEvent.");
                }
            }
        }
        if (pivotCount != 1 || retriableCount != 1) {
            throw new IllegalArgumentException(
                    "Saga must have exactly 1 PIVOT step and 1 RETRIABLE step (found pivot="
                            + pivotCount + ", retriable=" + retriableCount + ").");
        }
    }

    public String toCanonicalText() {
        StringBuilder sb = new StringBuilder();
        sb.append("# Saga Specification for Saga2Event-B\n");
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
        meta.put("compensatable", "2");
        meta.put("pivot", "1");
        meta.put("retriable", "1");
        return meta;
    }
}
