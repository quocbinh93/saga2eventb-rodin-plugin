package org.saga2eventb.rodin.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-format Saga Case Study Importer & Normalizer.
 *
 * Automatically detects and parses crawled real-world Saga definitions from:
 *  - Native Saga2Event-B (.saga)
 *  - Apache Seata Saga State Language (.json with ServiceTask / CompensateState)
 *  - Netflix / Orkes Conductor Workflow (.json with tasks / taskReferenceName)
 *  - AWS Step Functions ASL (.asl.yaml / .yaml / .yml / .json with StartAt / States)
 *  - Camunda BPMN 2.0 XML (.bpmn / .xml with serviceTask / compensateEventDefinition)
 *  - Eventuate Tram / Temporal / Camunda Java Saga DSL (.java)
 *
 * Normalizes extracted activities and compensations into a valid 4-step
 * Compensatable-Compensatable-Pivot-Retriable {@link SagaSpec} ready for Event-B
 * refinement generation and Rodin verification.
 */
public final class SagaCaseStudyImporter {

    public enum SourceFormat {
        NATIVE_SAGA("Saga2Event-B (.saga)"),
        APACHE_SEATA_JSON("Apache Seata Saga JSON"),
        ORKES_CONDUCTOR_JSON("Netflix / Orkes Conductor JSON"),
        AWS_STEP_FUNCTIONS_ASL("AWS Step Functions ASL (YAML/JSON)"),
        CAMUNDA_BPMN_XML("Camunda BPMN 2.0 XML"),
        JAVA_SAGA_DSL("Java Saga DSL (Eventuate / Temporal / Camunda)"),
        GENERIC_WORKFLOW("Generic Workflow (Heuristic)");

        public final String displayName;

        SourceFormat(String displayName) {
            this.displayName = displayName;
        }
    }

    public static final class ImportResult {
        public final SourceFormat detectedFormat;
        public final SagaSpec spec;
        public final List<String> extractedSteps;
        public final String notes;

        public ImportResult(SourceFormat detectedFormat, SagaSpec spec, List<String> extractedSteps, String notes) {
            this.detectedFormat = detectedFormat;
            this.spec = spec;
            this.extractedSteps = extractedSteps;
            this.notes = notes;
        }
    }

    private static final class RawActivity {
        final String name;
        final String service;
        final String compensation;

        RawActivity(String name, String service, String compensation) {
            this.name = name;
            this.service = service;
            this.compensation = compensation;
        }
    }

    private SagaCaseStudyImporter() {}

    public static ImportResult importFile(Path path) throws IOException {
        String content = Files.readString(path, StandardCharsets.UTF_8);
        String fileName = path.getFileName().toString();
        return importContent(fileName, content);
    }

    public static ImportResult importContent(String fileName, String content) {
        SourceFormat fmt = detectFormat(fileName, content);
        if (fmt == SourceFormat.NATIVE_SAGA) {
            SagaSpec spec = SagaSpec.parse(content);
            List<String> steps = new ArrayList<>();
            for (SagaSpec.StepSpec s : spec.steps) {
                steps.add(s.serviceName + ":" + s.txEvent + " (" + s.kind + ")");
            }
            return new ImportResult(fmt, spec, steps, "Loaded native .saga specification directly.");
        }

        List<RawActivity> rawActivities = switch (fmt) {
            case APACHE_SEATA_JSON -> extractSeataActivities(content);
            case ORKES_CONDUCTOR_JSON -> extractConductorActivities(content);
            case AWS_STEP_FUNCTIONS_ASL -> extractAwsAslActivities(content);
            case CAMUNDA_BPMN_XML -> extractBpmnActivities(content);
            case JAVA_SAGA_DSL -> extractJavaDslActivities(content);
            default -> extractGenericActivities(content);
        };

        String baseName = deriveBaseName(fileName, content, fmt);
        String prefix = toValidIdentifier(baseName, "ImportedSaga");
        if (!prefix.endsWith("Saga")) {
            prefix = prefix + "Saga";
        }

        SagaSpec spec = normalizeToFourStepSpec(prefix, baseName + " (" + fmt.displayName + ")", rawActivities);
        List<String> summary = new ArrayList<>();
        for (RawActivity a : rawActivities) {
            summary.add(a.service + " :: " + a.name + (a.compensation != null ? " [comp: " + a.compensation + "]" : ""));
        }
        String notes = "Auto-detected " + fmt.displayName + ". Extracted " + rawActivities.size()
                + " raw workflow activities and normalized to 4-step Compensatable-Pivot-Retriable template.";
        return new ImportResult(fmt, spec, summary, notes);
    }

    public static SourceFormat detectFormat(String fileName, String content) {
        String lowerName = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        String trimmed = content == null ? "" : content.trim();

        if (lowerName.endsWith(".saga") || (trimmed.contains("PREFIX =") && trimmed.contains("STEP 1"))) {
            return SourceFormat.NATIVE_SAGA;
        }
        if (trimmed.contains("\"ServiceTask\"") && (trimmed.contains("\"CompensateState\"") || trimmed.contains("\"StartState\""))) {
            return SourceFormat.APACHE_SEATA_JSON;
        }
        if (trimmed.contains("\"taskReferenceName\"") && trimmed.contains("\"tasks\"")) {
            return SourceFormat.ORKES_CONDUCTOR_JSON;
        }
        if (lowerName.endsWith(".asl.yaml") || lowerName.endsWith(".asl.yml")
                || (trimmed.contains("StartAt:") && trimmed.contains("States:"))
                || (trimmed.contains("\"StartAt\"") && trimmed.contains("\"States\""))) {
            return SourceFormat.AWS_STEP_FUNCTIONS_ASL;
        }
        if (lowerName.endsWith(".bpmn") || trimmed.contains("bpmn:serviceTask") || trimmed.contains("serviceTask")) {
            if (trimmed.startsWith("<")) {
                return SourceFormat.CAMUNDA_BPMN_XML;
            }
        }
        if (lowerName.endsWith(".java") || trimmed.contains("class ") && (trimmed.contains("invokeParticipant")
                || trimmed.contains("withCompensation") || trimmed.contains("serviceTask(")
                || trimmed.contains("Workflow") || trimmed.contains("SagaDefinition"))) {
            return SourceFormat.JAVA_SAGA_DSL;
        }
        return SourceFormat.GENERIC_WORKFLOW;
    }

    private static List<RawActivity> extractSeataActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Pattern block = Pattern.compile(
                "\"([A-Za-z0-9_]+)\"\\s*:\\s*\\{[^{}]*?\"Type\"\\s*:\\s*\"ServiceTask\"[^{}]*?\"ServiceName\"\\s*:\\s*\"([^\"]+)\"[^{}]*?\"ServiceMethod\"\\s*:\\s*\"([^\"]+)\"([^{}]*?)\"CompensateState\"\\s*:\\s*\"([^\"]+)\"",
                Pattern.DOTALL);
        Matcher m = block.matcher(content);
        while (m.find()) {
            String stateName = m.group(1);
            String svc = toPascalCase(m.group(2)) + "Service";
            String method = toSnakeCase(stateName);
            String comp = toSnakeCase(m.group(5));
            list.add(new RawActivity(method, svc, comp));
        }
        if (list.isEmpty()) {
            Pattern fallback = Pattern.compile("\"ServiceName\"\\s*:\\s*\"([^\"]+)\"");
            Matcher fm = fallback.matcher(content);
            Set<String> seen = new LinkedHashSet<>();
            while (fm.find()) {
                String svc = fm.group(1);
                if (seen.add(svc)) {
                    list.add(new RawActivity("exec_" + toSnakeCase(svc), toPascalCase(svc) + "Service", "comp_" + toSnakeCase(svc)));
                }
            }
        }
        return list;
    }

    private static List<RawActivity> extractConductorActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Pattern taskPat = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"taskReferenceName\"\\s*:\\s*\"([^\"]+)\"\\s*,.*?\"type\"\\s*:\\s*\"(SIMPLE|HTTP|SUB_WORKFLOW)\"", Pattern.DOTALL);
        Matcher m = taskPat.matcher(content);
        Set<String> seen = new LinkedHashSet<>();
        while (m.find()) {
            String taskName = m.group(1);
            if (taskName.startsWith("fork_") || taskName.startsWith("join_")) {
                continue;
            }
            String norm = toSnakeCase(taskName);
            if (seen.add(norm)) {
                String svc = toPascalCase(norm) + "Service";
                list.add(new RawActivity(norm, svc, "cancel_" + norm));
            }
        }
        return list;
    }

    private static List<RawActivity> extractAwsAslActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        List<String> cancels = new ArrayList<>();
        Pattern startAtPat = Pattern.compile("StartAt:\\s*\"?([A-Za-z0-9_ -]+)\"?");
        Matcher m = startAtPat.matcher(content);
        Set<String> seen = new LinkedHashSet<>();
        while (m.find()) {
            String state = m.group(1).trim();
            if ("BookTrip".equalsIgnoreCase(state) || "CancelTrip".equalsIgnoreCase(state)) {
                continue;
            }
            if (state.toLowerCase(Locale.ROOT).startsWith("cancel") || state.toLowerCase(Locale.ROOT).startsWith("refund")) {
                cancels.add(toSnakeCase(state));
            } else if (seen.add(state)) {
                String norm = toSnakeCase(state);
                String svc = toPascalCase(state) + "LambdaService";
                list.add(new RawActivity(norm, svc, "cancel_" + norm.replaceFirst("^(book|reserve|create)_", "")));
            }
        }
        // Also support JSON ASL Task states
        if (list.isEmpty()) {
            Pattern jsonTask = Pattern.compile("\"([A-Za-z0-9_]+)\"\\s*:\\s*\\{[^{}]*?\"Type\"\\s*:\\s*\"Task\"", Pattern.DOTALL);
            Matcher jm = jsonTask.matcher(content);
            while (jm.find()) {
                String state = jm.group(1);
                String lower = state.toLowerCase(Locale.ROOT);
                if (!lower.startsWith("cancel") && !lower.startsWith("refund") && !lower.startsWith("compensate") && seen.add(state)) {
                    String norm = toSnakeCase(state);
                    list.add(new RawActivity(norm, toPascalCase(state) + "Service", "cancel_" + norm));
                }
            }
        }
        // Match explicit cancel names if found
        for (int i = 0; i < list.size() && i < cancels.size(); i++) {
            RawActivity a = list.get(i);
            list.set(i, new RawActivity(a.name, a.service, cancels.get(i)));
        }
        return list;
    }

    private static List<RawActivity> extractBpmnActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Pattern taskPat = Pattern.compile("<(?:bpmn2?:)?serviceTask[^>]*name=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
        Matcher m = taskPat.matcher(content);
        Set<String> seen = new LinkedHashSet<>();
        while (m.find()) {
            String name = m.group(1).trim();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("cancel") || lower.startsWith("refund") || lower.startsWith("compensate")) {
                continue;
            }
            String norm = toSnakeCase(name);
            if (seen.add(norm)) {
                list.add(new RawActivity(norm, toPascalCase(name) + "Service", "cancel_" + norm.replaceFirst("^(book|reserve|create)_", "")));
            }
        }
        return list;
    }

    private static List<RawActivity> extractJavaDslActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        // 1) Eventuate Tram: invokeParticipant(service.method, ...)
        Pattern eventuate = Pattern.compile("invokeParticipant\\s*\\(\\s*([A-Za-z0-9_]+)\\.([A-Za-z0-9_]+)");
        Matcher em = eventuate.matcher(content);
        while (em.find()) {
            String svc = toPascalCase(em.group(1));
            if (!svc.endsWith("Service")) {
                svc += "Service";
            }
            String method = toSnakeCase(em.group(2));
            if (seen.add(svc + ":" + method)) {
                list.add(new RawActivity(method, svc, "compensate_" + method));
            }
        }

        // 2) Camunda fluent API: .serviceTask("id").name("Reserve car")
        if (list.isEmpty()) {
            Pattern camunda = Pattern.compile("\\.serviceTask\\(\"([^\"]+)\"\\)\\.name\\(\"([^\"]+)\"\\)");
            Matcher cm = camunda.matcher(content);
            while (cm.find()) {
                String name = cm.group(2);
                String norm = toSnakeCase(name);
                if (seen.add(norm)) {
                    list.add(new RawActivity(norm, toPascalCase(cm.group(1)) + "AdapterService", "cancel_" + toSnakeCase(cm.group(1))));
                }
            }
        }

        // 3) Temporal / generic Java method calls on activity stubs (e.g., account.withdraw(...); account.deposit(...);)
        if (list.isEmpty()) {
            Pattern calls = Pattern.compile("\\b([a-z][A-Za-z0-9_]*)\\.([a-z][A-Za-z0-9_]*)\\s*\\(");
            Matcher jm = calls.matcher(content);
            Set<String> ignoreObjs = Set.of("System", "Workflow", "ActivityOptions", "Duration", "LoggerFactory", "Bpmn", "Variables", "Collections", "Objects");
            while (jm.find()) {
                String obj = jm.group(1);
                String method = jm.group(2);
                if (ignoreObjs.contains(obj) || method.startsWith("get") || method.startsWith("set") || method.equals("build") || method.equals("toString")) {
                    continue;
                }
                String norm = toSnakeCase(method);
                if (seen.add(norm)) {
                    list.add(new RawActivity(norm, toPascalCase(obj) + "Service", "compensate_" + norm));
                }
            }
        }
        return list;
    }

    private static List<RawActivity> extractGenericActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Pattern p = Pattern.compile("\"(?:name|step|task|action|service)\"\\s*:\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(content);
        Set<String> seen = new LinkedHashSet<>();
        while (m.find()) {
            String norm = toSnakeCase(m.group(1));
            if (!norm.isEmpty() && seen.add(norm)) {
                list.add(new RawActivity(norm, toPascalCase(norm) + "Service", "cancel_" + norm));
            }
        }
        return list;
    }

    private static SagaSpec normalizeToFourStepSpec(String prefix, String title, List<RawActivity> raw) {
        List<RawActivity> padded = new ArrayList<>();
        if (raw.size() >= 4) {
            // Take first 2 as compensatable, 3rd as pivot, last as retriable commit
            padded.add(raw.get(0));
            padded.add(raw.get(1));
            padded.add(raw.get(2));
            padded.add(raw.get(raw.size() - 1));
        } else if (raw.size() == 3) {
            padded.add(raw.get(0));
            padded.add(raw.get(1));
            padded.add(raw.get(2));
            padded.add(new RawActivity("confirm_saga", "ConfirmationService", null));
        } else if (raw.size() == 2) {
            padded.add(new RawActivity("init_request", "CoordinatorService", "cancel_request"));
            padded.add(raw.get(0));
            padded.add(raw.get(1));
            padded.add(new RawActivity("finalize_commit", "SettlementService", null));
        } else if (raw.size() == 1) {
            padded.add(new RawActivity("init_request", "CoordinatorService", "cancel_request"));
            padded.add(raw.get(0));
            padded.add(new RawActivity("commit_resource", "ResourceService", null));
            padded.add(new RawActivity("finalize_commit", "SettlementService", null));
        } else {
            padded.add(new RawActivity("create_request", "RequestService", "cancel_request"));
            padded.add(new RawActivity("process_payment", "PaymentService", "refund_payment"));
            padded.add(new RawActivity("reserve_resource", "ResourceService", null));
            padded.add(new RawActivity("finalize_commit", "FulfillmentService", null));
        }

        SagaSpec spec = new SagaSpec();
        spec.prefix = prefix;
        spec.sagaTitle = title;
        spec.primaryResourceConst = "INITIAL_FUNDS";
        spec.primaryCostConst = "TX_AMOUNT";
        spec.secondaryResourceConst = "INITIAL_CAPACITY";
        spec.secondaryCostConst = "TX_UNITS";
        spec.initialPrimary = 200;
        spec.initialSecondary = 10;
        spec.orderPrimaryCost = 40;
        spec.orderSecondaryCost = 1;
        spec.maxPrimaryBound = 200;
        spec.maxSecondaryBound = 10;
        spec.maxRetries = 2;
        spec.maxBgTx = 2;
        spec.maxDupMsgs = 2;

        RawActivity a1 = padded.get(0);
        RawActivity a2 = padded.get(1);
        RawActivity a3 = padded.get(2);
        RawActivity a4 = padded.get(3);

        String t1 = "T1_" + safeEventToken(a1.name, "step1");
        String c1 = "C1_" + safeEventToken(a1.compensation != null ? a1.compensation : "cancel_" + a1.name, "comp1");
        String f1 = "fail_at_" + safeEventToken(a1.name, "step1");

        String t2 = "T2_" + safeEventToken(a2.name, "step2");
        String c2 = "C2_" + safeEventToken(a2.compensation != null ? a2.compensation : "refund_" + a2.name, "comp2");
        String f2 = "fail_at_" + safeEventToken(a2.name, "step2");

        String t3 = "T3_" + safeEventToken(a3.name, "step3") + "_pivot";
        String f3 = "fail_at_" + safeEventToken(a3.name, "step3");

        String t4 = "T4_" + safeEventToken(a4.name, "step4") + "_commit";
        String r4 = "retry_" + safeEventToken(a4.name, "step4");

        // Ensure unique fail event names even if two raw steps share similar names
        if (f2.equals(f1)) f2 = f2 + "_2";
        if (f3.equals(f1) || f3.equals(f2)) f3 = f3 + "_3";

        spec.steps.add(new SagaSpec.StepSpec(1, a1.service, t1, c1, f1, null, SagaSpec.StepKind.COMPENSATABLE, false));
        spec.steps.add(new SagaSpec.StepSpec(2, a2.service, t2, c2, f2, null, SagaSpec.StepKind.COMPENSATABLE, true));
        spec.steps.add(new SagaSpec.StepSpec(3, a3.service, t3, null, f3, null, SagaSpec.StepKind.PIVOT, false));
        spec.steps.add(new SagaSpec.StepSpec(4, a4.service, t4, null, null, r4, SagaSpec.StepKind.RETRIABLE, false));
        spec.validate();
        return spec;
    }

    private static String deriveBaseName(String fileName, String content, SourceFormat fmt) {
        if (fmt == SourceFormat.APACHE_SEATA_JSON || fmt == SourceFormat.ORKES_CONDUCTOR_JSON) {
            Matcher m = Pattern.compile("\"[Nn]ame\"\\s*:\\s*\"([^\"]+)\"").matcher(content);
            if (m.find()) {
                return toPascalCase(m.group(1));
            }
        }
        if (fileName != null && !fileName.isBlank()) {
            String stripped = fileName.replaceAll("\\.(asl\\.yaml|asl\\.yml|saga|json|yaml|yml|bpmn|xml|java)$", "");
            return toPascalCase(stripped);
        }
        return "Imported";
    }

    private static String safeEventToken(String raw, String fallback) {
        String s = toSnakeCase(raw);
        if (s.isEmpty() || !Character.isLetter(s.charAt(0))) {
            return fallback;
        }
        return s.length() > 28 ? s.substring(0, 28) : s;
    }

    private static String toValidIdentifier(String raw, String fallback) {
        String s = toPascalCase(raw).replaceAll("[^A-Za-z0-9]", "");
        if (s.isEmpty() || !Character.isLetter(s.charAt(0))) {
            return fallback;
        }
        return s.length() > 24 ? s.substring(0, 24) : s;
    }

    private static String toSnakeCase(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .replaceAll("[^A-Za-z0-9]+", "_")
                .replaceAll("^_+|_+$", "")
                .toLowerCase(Locale.ROOT);
        return s;
    }

    private static String toPascalCase(String raw) {
        if (raw == null) return "";
        String[] parts = raw.replaceAll("([a-z0-9])([A-Z])", "$1_$2").split("[^A-Za-z0-9]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!p.isEmpty()) {
                sb.append(Character.toUpperCase(p.charAt(0)));
                if (p.length() > 1) {
                    sb.append(p.substring(1).toLowerCase(Locale.ROOT));
                }
            }
        }
        return sb.toString();
    }
}
