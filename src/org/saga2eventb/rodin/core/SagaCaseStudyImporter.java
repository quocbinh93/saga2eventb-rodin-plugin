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
 * General Multi-Format Saga Case Study Importer & Normalizer (v1.1 — N-step + Timeout).
 *
 * Automatically detects and parses crawled real-world Saga definitions from:
 *  - Native Saga2Event-B (.saga)
 *  - Apache Seata Saga State Language (.json)
 *  - Netflix / Orkes Conductor Workflow (.json)
 *  - AWS Step Functions ASL (.asl.yaml / .yaml / .json)
 *  - CNCF Serverless Workflow / SonataFlow (.sw.json / .sw.yaml with compensatedBy)
 *  - Camunda BPMN 2.0 XML (.bpmn / .xml)
 *  - DTM Distributed Transaction Manager (.go / .java / .py / .json with AddBranch / saga.Add)
 *  - Eclipse MicroProfile LRA (@LRA / @Compensate Java services)
 *  - Java Saga DSL (Eventuate Tram FTGO, Temporal, Camunda Fluent API)
 *
 * Preserves all extracted workflow activities (N = 3..12 steps) without lossy compression
 * and automatically enables discrete timeout (MAX_TIMEOUT) when timeout directives are detected.
 */
public final class SagaCaseStudyImporter {

    public enum SourceFormat {
        NATIVE_SAGA("Saga2Event-B (.saga)"),
        APACHE_SEATA_JSON("Apache Seata Saga JSON"),
        ORKES_CONDUCTOR_JSON("Netflix / Orkes Conductor JSON"),
        AWS_STEP_FUNCTIONS_ASL("AWS Step Functions ASL (YAML/JSON)"),
        CNCF_SERVERLESS_WORKFLOW("CNCF Serverless Workflow (JSON/YAML)"),
        CAMUNDA_BPMN_XML("Camunda BPMN 2.0 XML"),
        DTM_SAGA("DTM Distributed Transaction Saga"),
        MICROPROFILE_LRA("Eclipse MicroProfile LRA (@LRA)"),
        TEMPORAL_SDK("Temporal Durable Workflow (Go / TypeScript / Java)"),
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
            return new ImportResult(fmt, spec, steps, "Loaded native .saga specification (" + spec.steps.size() + " steps).");
        }

        List<RawActivity> rawActivities = switch (fmt) {
            case APACHE_SEATA_JSON -> extractSeataActivities(content);
            case ORKES_CONDUCTOR_JSON -> extractConductorActivities(content);
            case AWS_STEP_FUNCTIONS_ASL -> extractAwsAslActivities(content);
            case CNCF_SERVERLESS_WORKFLOW -> extractServerlessWorkflowActivities(content);
            case CAMUNDA_BPMN_XML -> extractBpmnActivities(content);
            case DTM_SAGA -> extractDtmActivities(content);
            case MICROPROFILE_LRA -> extractMicroProfileLraActivities(content);
            case TEMPORAL_SDK -> extractTemporalSdkActivities(content);
            case JAVA_SAGA_DSL -> extractJavaDslActivities(content);
            default -> extractGenericActivities(content);
        };

        boolean hasTimeoutHint = detectTimeoutHint(content);
        boolean hasParallelHint = detectParallelHint(content);
        String baseName = deriveBaseName(fileName, content, fmt);
        String prefix = toValidIdentifier(baseName, "ImportedSaga");
        if (!prefix.endsWith("Saga")) {
            prefix = prefix + "Saga";
        }

        SagaSpec spec = normalizeToGeneralNStepSpec(
                prefix,
                baseName + " (" + fmt.displayName + ")",
                rawActivities,
                hasTimeoutHint,
                hasParallelHint);

        List<String> summary = new ArrayList<>();
        for (RawActivity a : rawActivities) {
            summary.add(a.service + " :: " + a.name + (a.compensation != null ? " [comp: " + a.compensation + "]" : ""));
        }
        String notes = "Auto-detected " + fmt.displayName + ". Extracted " + rawActivities.size()
                + " raw activities -> generated " + spec.steps.size() + "-step Saga ("
                + spec.compensatableCount() + " Compensatable, 1 Pivot @ Step " + spec.pivotIndex()
                + ", " + spec.retriableCount() + " Retriable"
                + (spec.hasTimeout() ? ", MAX_TIMEOUT=" + spec.maxTimeout : "")
                + (spec.hasParallelFork() ? ", PARALLEL_FORK(" + spec.parallelBranchA + "||" + spec.parallelBranchB + ")" : "")
                + ").";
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
        if (trimmed.contains("compensatedBy") && (trimmed.contains("states") || trimmed.contains("specVersion"))) {
            return SourceFormat.CNCF_SERVERLESS_WORKFLOW;
        }
        if (lowerName.endsWith(".asl.yaml") || lowerName.endsWith(".asl.yml")
                || (trimmed.contains("StartAt:") && trimmed.contains("States:"))
                || (trimmed.contains("\"StartAt\"") && trimmed.contains("\"States\""))) {
            return SourceFormat.AWS_STEP_FUNCTIONS_ASL;
        }
        if (lowerName.endsWith(".bpmn") || (trimmed.startsWith("<") && trimmed.contains("serviceTask"))) {
            return SourceFormat.CAMUNDA_BPMN_XML;
        }
        if (trimmed.contains("dtmcli.NewSaga") || trimmed.contains("dtmgrpc.NewSagaGrpc")
                || trimmed.contains("NewSaga(") || trimmed.contains("NewSagaGrpc(")) {
            return SourceFormat.DTM_SAGA;
        }
        if (trimmed.contains("go.temporal.io/sdk/workflow") || trimmed.contains("@temporalio/workflow")
                || trimmed.contains("workflow.ExecuteActivity") || trimmed.contains("proxyActivities")) {
            return SourceFormat.TEMPORAL_SDK;
        }
        if (trimmed.contains("@LRA") || trimmed.contains("@Compensate")) {
            return SourceFormat.MICROPROFILE_LRA;
        }
        if (lowerName.endsWith(".java") || trimmed.contains("class ") && (trimmed.contains("invokeParticipant")
                || trimmed.contains("withCompensation") || trimmed.contains("serviceTask(")
                || trimmed.contains("Workflow") || trimmed.contains("SagaDefinition"))) {
            return SourceFormat.JAVA_SAGA_DSL;
        }
        return SourceFormat.GENERIC_WORKFLOW;
    }

    private static boolean detectTimeoutHint(String content) {
        if (content == null) return false;
        return content.contains("StartToCloseTimeout")
                || content.contains("startToCloseTimeout")
                || content.contains("IntervalSeconds")
                || content.contains("timeoutSeconds")
                || content.contains("timeout:")
                || content.contains("\"timeout\"")
                || content.contains("timeLimit");
    }

    private static boolean detectParallelHint(String content) {
        if (content == null) return false;
        return content.contains("Type: Parallel")
                || content.contains("\"Type\": \"Parallel\"")
                || content.contains("\"FORK_JOIN\"")
                || content.contains("parallelGateway");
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
        for (int i = 0; i < list.size() && i < cancels.size(); i++) {
            RawActivity a = list.get(i);
            list.set(i, new RawActivity(a.name, a.service, cancels.get(i)));
        }
        return list;
    }

    private static List<RawActivity> extractServerlessWorkflowActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        // 1) Match SonataFlow/Kogito service operations: "operation": "service:...StockService::reserveStock"
        Pattern opPat = Pattern.compile("\"operation\"\\s*:\\s*\"service:[^\"]*\\.([A-Za-z0-9_]+)::([A-Za-z0-9_]+)\"");
        Matcher om = opPat.matcher(content);
        while (om.find()) {
            String svc = om.group(1);
            String op = om.group(2);
            String lower = op.toLowerCase(Locale.ROOT);
            if (lower.startsWith("cancel") || lower.startsWith("fail") || lower.startsWith("compensate")) {
                continue;
            }
            String norm = toSnakeCase(op);
            if (seen.add(norm)) {
                list.add(new RawActivity(norm, svc, "cancel_" + norm));
            }
        }
        // 2) Fallback: states with compensatedBy across nested blocks
        if (list.isEmpty()) {
            Pattern p = Pattern.compile("\"?name\"?\\s*:\\s*\"?([A-Za-z0-9_ -]+)\"?[\\s\\S]{0,600}?\"?compensatedBy\"?\\s*:\\s*\"?([A-Za-z0-9_ -]+)\"?");
            Matcher m = p.matcher(content);
            while (m.find()) {
                String name = toSnakeCase(m.group(1).trim());
                String comp = toSnakeCase(m.group(2).trim());
                if (!name.isEmpty() && seen.add(name)) {
                    list.add(new RawActivity(name, toPascalCase(name) + "Service", comp));
                }
            }
        }
        return list;
    }

    private static List<RawActivity> extractDtmActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Pattern p = Pattern.compile("\\.\\s*Add\\s*\\(\\s*[^,\"]*\"([^\"]+)\"\\s*,\\s*[^,\"]*\"([^\"]+)\"");
        Matcher m = p.matcher(content);
        int idx = 1;
        while (m.find()) {
            String actionPath = m.group(1);
            String compPath = m.group(2);
            String act = toSnakeCase(actionPath.substring(actionPath.lastIndexOf('/') + 1));
            String comp = toSnakeCase(compPath.substring(compPath.lastIndexOf('/') + 1));
            if (act.isEmpty()) act = "branch_" + idx;
            if (comp.isEmpty()) comp = "comp_" + act;
            if (seen.add(act)) {
                list.add(new RawActivity(act, toPascalCase(act) + "Service", comp));
            }
            idx++;
        }
        return list;
    }

    private static List<RawActivity> extractTemporalSdkActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        // 1) Temporal Go: workflow.ExecuteActivity(ctx, Withdraw, ...)
        Pattern goPat = Pattern.compile("workflow\\.ExecuteActivity\\s*\\(\\s*[^,]+,\\s*([A-Za-z0-9_\\.]+)");
        Matcher gm = goPat.matcher(content);
        while (gm.find()) {
            String act = gm.group(1);
            if (act.contains(".")) act = act.substring(act.lastIndexOf('.') + 1);
            String lower = act.toLowerCase(Locale.ROOT);
            if (lower.contains("comp") || lower.contains("revert") || lower.contains("cancel")) {
                continue;
            }
            String norm = toSnakeCase(act);
            if (seen.add(norm)) {
                list.add(new RawActivity(norm, toPascalCase(act) + "ActivityService", "compensate_" + norm));
            }
        }
        // 2) Temporal TypeScript: await createAccount(...), await addAddress(...)
        if (list.isEmpty()) {
            Pattern tsPat = Pattern.compile("await\\s+([a-zA-Z][A-Za-z0-9_]*)\\s*\\(");
            Matcher tm = tsPat.matcher(content);
            while (tm.find()) {
                String act = tm.group(1);
                String lower = act.toLowerCase(Locale.ROOT);
                if (lower.startsWith("clear") || lower.startsWith("remove") || lower.startsWith("disconnect")
                        || lower.startsWith("cancel") || lower.startsWith("compensate") || lower.equals("fn")) {
                    continue;
                }
                String norm = toSnakeCase(act);
                if (seen.add(norm)) {
                    list.add(new RawActivity(norm, toPascalCase(act) + "ActivityService", "compensate_" + norm));
                }
            }
        }
        return list;
    }

    private static List<RawActivity> extractMicroProfileLraActivities(String content) {
        List<RawActivity> list = new ArrayList<>();
        Pattern p = Pattern.compile("@LRA[\\s\\S]{0,160}?(?:public|private|protected)\\s+[A-Za-z0-9_<>]+\\s+([a-zA-Z0-9_]+)\\s*\\(");
        Matcher m = p.matcher(content);
        Set<String> seen = new LinkedHashSet<>();
        while (m.find()) {
            String method = toSnakeCase(m.group(1));
            if (seen.add(method)) {
                list.add(new RawActivity(method, toPascalCase(method) + "LraService", "compensate_" + method));
            }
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

        Pattern eventuate = Pattern.compile("invokeParticipant\\s*\\(\\s*([A-Za-z0-9_]+)\\.([A-Za-z0-9_]+)");
        Matcher em = eventuate.matcher(content);
        while (em.find()) {
            String svc = toPascalCase(em.group(1));
            if (!svc.endsWith("Service")) svc += "Service";
            String method = toSnakeCase(em.group(2));
            if (seen.add(svc + ":" + method)) {
                list.add(new RawActivity(method, svc, "compensate_" + method));
            }
        }

        // Eventuate method-reference style: invokeParticipant(this::beginCancel)
        if (list.isEmpty()) {
            Pattern evRef = Pattern.compile("invokeParticipant\\s*\\(\\s*this::([A-Za-z0-9_]+)");
            Matcher erm = evRef.matcher(content);
            while (erm.find()) {
                String method = toSnakeCase(erm.group(1));
                if (seen.add(method)) {
                    list.add(new RawActivity(method, toPascalCase(erm.group(1)) + "Service", "undo_" + method));
                }
            }
        }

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

    /**
     * Preserves all extracted steps (up to 12) into a valid general N-step SagaSpec:
     *  - k >= 1 COMPENSATABLE steps
     *  - 1 PIVOT step
     *  - m >= 1 RETRIABLE steps
     */
    private static SagaSpec normalizeToGeneralNStepSpec(
            String prefix,
            String title,
            List<RawActivity> raw,
            boolean hasTimeoutHint,
            boolean hasParallelHint) {

        List<RawActivity> activities = new ArrayList<>();
        if (raw.isEmpty()) {
            activities.add(new RawActivity("create_request", "RequestService", "cancel_request"));
            activities.add(new RawActivity("process_payment", "PaymentService", "refund_payment"));
            activities.add(new RawActivity("reserve_resource", "ResourceService", null));
            activities.add(new RawActivity("capture_payment", "PaymentService", null));
            activities.add(new RawActivity("finalize_commit", "FulfillmentService", null));
        } else if (raw.size() == 1) {
            activities.add(raw.get(0));
            activities.add(new RawActivity("reserve_resource", "ResourceService", null));
            activities.add(new RawActivity("capture_settlement", "SettlementService", null));
            activities.add(new RawActivity("finalize_commit", "FulfillmentService", null));
        } else if (raw.size() == 2) {
            activities.add(raw.get(0));
            activities.add(raw.get(1));
            activities.add(new RawActivity("capture_settlement", "SettlementService", null));
            activities.add(new RawActivity("finalize_commit", "FulfillmentService", null));
        } else if (raw.size() == 3) {
            activities.add(raw.get(0));
            activities.add(raw.get(1));
            activities.add(raw.get(2));
            activities.add(new RawActivity("finalize_commit", "FulfillmentService", null));
        } else {
            int limit = Math.min(raw.size(), 12);
            for (int i = 0; i < limit; i++) {
                activities.add(raw.get(i));
            }
        }

        int n = activities.size();
        // Guarantee m >= 2 retriable steps after pivot so pivot NEVER merges capture + reserve
        int pivotPos = n - 2; // default: k = n-3 >= 1, p = n-2, m = 2
        // Heuristic: if an activity in [2..N-2] looks like authorize/deposit/reserve/assign, use it
        for (int i = 1; i < n - 2; i++) {
            String nm = activities.get(i).name.toLowerCase(Locale.ROOT);
            if (nm.contains("authorize") || nm.contains("deposit") || nm.contains("reserve") || nm.contains("assign")) {
                pivotPos = i + 1; // 1-based, guarantees n - pivotPos >= 2
                break;
            }
        }
        int k = pivotPos - 1; // number of compensatable steps (>= 1)

        // Pick which compensatable step is the ASYNC payment-like step
        int asyncPos = k;
        for (int i = 0; i < k; i++) {
            String nm = activities.get(i).name.toLowerCase(Locale.ROOT);
            if (nm.contains("pay") || nm.contains("balance") || nm.contains("withdraw") || nm.contains("flight") || nm.contains("hotel")) {
                asyncPos = i + 1;
                break;
            }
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
        spec.maxTimeout = hasTimeoutHint ? 4 : 0;
        spec.parallelFork = hasParallelHint;
        if (hasParallelHint && activities.size() >= 2) {
            spec.parallelBranchA = safeEventToken(activities.get(0).name, "branch_a");
            String bTok = safeEventToken(activities.get(1).name, "branch_b");
            spec.parallelBranchB = bTok.equals(spec.parallelBranchA) ? bTok + "_b" : bTok;
        }

        Set<String> usedEvents = new LinkedHashSet<>();
        for (int i = 0; i < n; i++) {
            int stepIdx = i + 1;
            RawActivity a = activities.get(i);
            String tok = safeEventToken(a.name, "step" + stepIdx);

            if (stepIdx < pivotPos) {
                String tx = uniqueEvent("T" + stepIdx + "_" + tok, usedEvents);
                String compTok = safeEventToken(a.compensation != null ? a.compensation : "cancel_" + tok, "comp" + stepIdx);
                String comp = uniqueEvent("C" + stepIdx + "_" + compTok, usedEvents);
                String fail = uniqueEvent("fail_at_" + tok, usedEvents);
                spec.steps.add(new SagaSpec.StepSpec(
                        stepIdx, a.service, tx, comp, fail, null,
                        SagaSpec.StepKind.COMPENSATABLE, stepIdx == asyncPos));
            } else if (stepIdx == pivotPos) {
                String tx = uniqueEvent("T" + stepIdx + "_" + tok + "_pivot", usedEvents);
                String fail = uniqueEvent("fail_at_" + tok, usedEvents);
                spec.steps.add(new SagaSpec.StepSpec(
                        stepIdx, a.service, tx, null, fail, null,
                        SagaSpec.StepKind.PIVOT, false));
            } else {
                String suffix = (stepIdx == n) ? "_commit" : "";
                String tx = uniqueEvent("T" + stepIdx + "_" + tok + suffix, usedEvents);
                String retry = uniqueEvent("retry_" + tok, usedEvents);
                spec.steps.add(new SagaSpec.StepSpec(
                        stepIdx, a.service, tx, null, null, retry,
                        SagaSpec.StepKind.RETRIABLE, false));
            }
        }

        spec.validate();
        return spec;
    }

    private static String uniqueEvent(String base, Set<String> used) {
        String candidate = base;
        int suffix = 2;
        while (!used.add(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    private static String deriveBaseName(String fileName, String content, SourceFormat fmt) {
        if (fmt == SourceFormat.APACHE_SEATA_JSON || fmt == SourceFormat.ORKES_CONDUCTOR_JSON) {
            Matcher m = Pattern.compile("\"[Nn]ame\"\\s*:\\s*\"([^\"]+)\"").matcher(content);
            if (m.find()) {
                return toPascalCase(m.group(1));
            }
        }
        if (fileName != null && !fileName.isBlank()) {
            String stripped = fileName.replaceAll("\\.(asl\\.yaml|asl\\.yml|sw\\.json|sw\\.yaml|saga|json|yaml|yml|bpmn|xml|java|go)$", "");
            return toPascalCase(stripped);
        }
        return "Imported";
    }

    private static String safeEventToken(String raw, String fallback) {
        String s = toSnakeCase(raw);
        if (s.isEmpty() || !Character.isLetter(s.charAt(0))) {
            return fallback;
        }
        return s.length() > 26 ? s.substring(0, 26) : s;
    }

    private static String toValidIdentifier(String raw, String fallback) {
        String s = toPascalCase(raw).replaceAll("[^A-Za-z0-9]", "");
        if (s.isEmpty() || !Character.isLetter(s.charAt(0))) {
            return fallback;
        }
        return s.length() > 22 ? s.substring(0, 22) : s;
    }

    private static String toSnakeCase(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .replaceAll("[^A-Za-z0-9]+", "_")
                .replaceAll("^_+|_+$", "")
                .toLowerCase(Locale.ROOT);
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
