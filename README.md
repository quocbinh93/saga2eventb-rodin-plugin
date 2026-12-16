# Saga2Event-B Rodin Plugin (`org.saga2eventb.rodin`)

End-to-end Eclipse/Rodin OSGi plugin that lets you import **any crawled real-world Saga case study**, automatically normalize it to the standardized `.saga` specification, edit/verify it in a native Rodin Wizard GUI, generate native Rodin **`.buc` / `.bum`** Event-B refinement models (`C0, M0 ⊑ M1 ⊑ M2 ⊑ M3, C_MC, M_MC`), and trigger Rodin's **Static Checker + POG + Auto-Prover** automatically.

## Supported Crawled Input Formats
1. **Apache Seata Saga Mode** (`.json` with `ServiceTask` / `CompensateState`)
2. **Netflix / Orkes Conductor** (`.json` with `tasks` / `taskReferenceName`)
3. **AWS Step Functions ASL** (`.asl.yaml` / `.yaml` / `.json`)
4. **Camunda BPMN 2.0** (`.bpmn` / `.xml`)
5. **Java Saga DSL** (`.java` — Eventuate Tram FTGO, Temporal, Camunda Fluent API)
6. **Native Saga2Event-B** (`.saga`)

## Build & Install into Rodin (`C:\rodin\dropins`)

```powershell
powershell -ExecutionPolicy Bypass -File .\build_and_install.ps1
```

Then start Rodin once with `-clean` so OSGi registers the dropin bundle:

```powershell
C:\rodin\rodin.exe -clean
```

## Using the Plugin inside Rodin
1. In Rodin's top menu bar, click **Saga2Event-B → Import Crawled Saga & Verify in Rodin...** (or **File → New → Other... → Saga2Event-B → Saga Case Study to Event-B Project**).
2. **Step 1:** Click **Browse...** and pick any crawled workflow file (e.g., from `tool_saga2eventb/examples/crawled_sources/`). The plugin auto-detects the format and normalizes it.
3. **Step 2:** Review/customize the `.saga` specification and target Rodin Project name, keep **Run Rodin Full Build** checked, and click **Finish**.
4. Rodin creates the native Event-B project, runs Static Checker + POG + Auto-Prover, and displays the Proof Obligation discharge report.
5. Right-click `*_MC.bum` → **Start Animation / Model Checking (ProB)** to run exhaustive model checking.
