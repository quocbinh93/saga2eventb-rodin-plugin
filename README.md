# Saga2Event-B Rodin Plugin (`org.saga2eventb.rodin` v1.2.0)

End-to-end Eclipse/Rodin OSGi plugin that imports **real-world Microservices Saga workflows** across **10 industrial formats**, normalizes them into generalized single-service **$N$-step** specifications ($N = 4\dots 16$, with $k \ge 1$ compensatable, $1$ pivot, and $m \ge 2$ retriable steps) with optional **Discrete Logical Timeout (`MAX_TIMEOUT`)** and **2-branch Parallel Fork–Join barriers (`PARALLEL_FORK`)**, generates native Rodin **`.buc` / `.bum`** Event-B refinement models (`C0, M0 ⊑ M1 ⊑ M2 ⊑ M3, C_MC, M_MC`), and automatically runs Rodin's **Static Checker → Proof Obligation Generator (POG) → Auto-Prover**.

---

## Supported Input Formats (10 Industrial Standards)
1. **Apache Seata Saga Mode** (`.json` — `ServiceTask` / `CompensateState`)
2. **AWS Step Functions ASL** (`.asl.yaml` / `.asl.json` — including `Type: Parallel` & `Retry` timeouts)
3. **Netflix / Orkes Conductor** (`.json` — including `FORK_JOIN` & `timeoutSeconds`)
4. **CNCF Serverless Workflow / Apache KIE SonataFlow** (`.sw.json` / `.sw.yaml` — `compensatedBy`)
5. **Camunda BPMN 2.0 / Zeebe / Kafka** (`.bpmn` / `.xml`)
6. **DTM Distributed Transaction Manager** (`.go` — HTTP & gRPC Saga Barrier)
7. **Eclipse MicroProfile LRA** (`.java` — `@LRA` / `@Compensate`)
8. **Temporal Durable Workflows** (`.go`, `.ts`, `.java` — `ExecuteActivity`, `proxyActivities`, `StartToCloseTimeout`)
9. **Java Saga DSLs** (`.java` — Eventuate Tram FTGO, Camunda Fluent API)
10. **Native Saga2Event-B** (`.saga`)

---

## Installation in Rodin (`Help → Install New Software...`)

### Option A: Online Installation via Eclipse p2 Update Site *(Recommended)*
1. Open **Rodin Platform** (v3.8+ / v3.10 on Java 17+).
2. Go to **Help → Install New Software...**
3. Click **Add...** and enter:
   - **Name:** `Saga2Event-B`
   - **Location:** `https://quocbinh93.github.io/saga2eventb-rodin-plugin/p2/`
4. Click **Add**, wait a moment for the repository to load, then check:
   - **Saga2Event-B Verification Tools → Saga2Event-B Rodin Plugin (v1.2.0)**
5. Click **Next → Next → Accept the license agreement → Finish**.
6. When prompted with *"Trust unsigned content?"*, select **Unsigned** → **Trust Selected**.
7. Click **Restart Now** to finish installation.

### Option B: Offline Installation via Archive ZIP (No Internet Required)
1. Download `Saga2EventB-Rodin-UpdateSite-1.2.0.zip` from [GitHub Releases (v1.2.0)](https://github.com/quocbinh93/saga2eventb-rodin-plugin/releases/tag/v1.2.0).
2. In Rodin, go to **Help → Install New Software... → Add... → Archive...**
3. Select the downloaded `Saga2EventB-Rodin-UpdateSite-1.2.0.zip`, set **Name** to `Saga2Event-B Offline`, and click **Add**.
4. Check **Saga2Event-B Verification Tools → Saga2Event-B Rodin Plugin** → **Next → Finish → Trust Selected → Restart Now**.

### Option C: Quick Local Dropin Installation (Developers)
1. Copy `dist/org.saga2eventb.rodin_1.2.0.jar` into `<RODIN_HOME>/dropins/`.
2. Launch Rodin once with `-clean`:
   ```powershell
   C:\rodin\rodin.exe -clean
   ```

---

## Using the Plugin Inside Rodin
1. Click **Saga2Event-B → Import Saga Workflow and Verify in Rodin...** on Rodin's top menu bar (or **File → New → Other... → Saga2Event-B → Saga Workflow to Event-B Project**).
2. **Step 1:** Click **Browse...** and choose any Saga workflow file (`.json`, `.yaml`, `.bpmn`, `.java`, `.go`, `.ts`, `.saga`) or paste workflow text directly. The plugin auto-detects the format and normalizes it.
3. **Step 2:** Review/customize the `.saga` specification and target Rodin Project name, keep **Run Rodin Full Build** checked, and click **Finish**.
4. Rodin creates the native Event-B project (`.buc`/`.bum`), runs Static Checker + POG + Auto-Prover, and shows a Proof Obligation summary popup.
5. Right-click the generated `*_MC` machine in **Event-B Explorer** → **Start Animation / Model Checking** (ProB) to verify state-space coverage and LTL properties.

---

## Reproducing the Benchmarks & HTTP Experiments (Relative Paths)

All 25 benchmark input workflows (22 public industrial workflows in `artifacts/benchmarks/crawled_sources/` with upstream provenance in `artifacts/benchmarks/crawled_sources/README.md`, plus 3 author-constructed `.saga` specifications in `artifacts/benchmarks/`), the verified Rodin proof workspace (`models/RodinProject/SagaVerification/`), the ProB LTL formulas and exhaustive verification log (`artifacts/prob/saga_mc_ltl_properties.ltl`, `artifacts/prob/prob_verification_log.txt`), and the Java 17 HTTP microservice prototype (`artifacts/microservices_prototype/`) are bundled directly in this repository.

Run all commands below from the **repository root** using relative paths (JDK 17+ required):

```bash
# 1. Self-test (10 formats, 70 native Rodin XML files)
java -cp dist/org.saga2eventb.rodin_1.2.0.jar org.saga2eventb.rodin.test.PluginCoreSelfTest artifacts/benchmarks/crawled_sources

# 2. Full 25-workflow generalization benchmark -> artifacts/results/benchmark_25_v1.2.csv
java -cp dist/org.saga2eventb.rodin_1.2.0.jar org.saga2eventb.rodin.test.Full25BenchmarkRunner artifacts/benchmarks artifacts/results

# 3. 14-workflow generalization & N-step scalability sweep (N in {4, 5, 6, 8, 10, 12}, Timeout + Parallel)
#    -> artifacts/results/generalization_benchmark_v1.2.csv & artifacts/results/scalability_n_step_v1.2.csv
java -cp dist/org.saga2eventb.rodin_1.2.0.jar org.saga2eventb.rodin.test.BenchmarkSuiteRunner artifacts/benchmarks artifacts/results

# 4. HTTP Microservices conformance (21 core + 6 ext + 200 stress), mutation (M1-M7), N-step HTTP,
#    isolated performance, and 3-pattern shared-resource contention experiments
javac -d artifacts/microservices_prototype/out artifacts/microservices_prototype/src/sagaproto/*.java
java -cp artifacts/microservices_prototype/out sagaproto.ExperimentRunner artifacts/microservices_prototype
java -cp artifacts/microservices_prototype/out sagaproto.ExtendedV12ExperimentRunner artifacts/microservices_prototype
```

---

## Reproducibility & SHA-256 Integrity Verification
All release artifacts and raw experimental CSV datasets (`artifacts/results/*.csv`) are covered by cryptographic checksums in [`SHA256SUMS.txt`](SHA256SUMS.txt). Reviewers can verify bit-for-bit integrity via:

```bash
# Linux / macOS
sha256sum -c SHA256SUMS.txt
```

```powershell
# Windows PowerShell
Get-Content SHA256SUMS.txt | ForEach-Object {
    $expected, $path = $_ -split '\s+', 2
    $actual = (Get-FileHash $path -Algorithm SHA256).Hash.ToLower()
    if ($actual -eq $expected) { "OK   $path" } else { "FAIL $path" }
}
```

---

## Build from Source (Windows / JDK 17+)
```powershell
powershell -ExecutionPolicy Bypass -File .\build_and_install.ps1
powershell -ExecutionPolicy Bypass -File .\build_p2_site.ps1
```
