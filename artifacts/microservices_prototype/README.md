# E-Commerce Saga Microservices Prototype & Conformance/Mutation Suite (Pure Java 17)

4-service HTTP Microservices prototype (`OrderService`, `PaymentService`, `InventoryService`, `ShippingService`) + Event-B-derived `SagaOrchestrator`, `EventBOracle`, Conformance Testing (`T+`, `T-`, Randomized Concurrent Stress), Mutation Testing (`M1–M5`), and Performance Overhead Benchmark.

Built with **pure JDK 17 standard library** (`jdk.httpserver`, `java.net.http`, zero external dependencies).

## Build & Run All Experiments (Experiments 2, 3, and 4)

```powershell
cd D:\Paper\saga_verification_paper\microservices_prototype
javac -encoding UTF-8 -d out src\sagaproto\*.java
java -cp out sagaproto.ExperimentRunner .
```

## Generated Experimental Artifacts (`../experiments/results/`)

- `conformance_test_results.csv` — 8 positive ($T^+$), 8 negative ($T^-$), and 200 randomized concurrent stress runs
- `mutation_testing_results.csv` — Fault injection / mutation kill rate across `M1–M5`
- `performance_overhead.csv` — Latency (mean, p50, p95, p99), throughput, overhead %, and consistency anomaly rate across concurrency `C ∈ {1, 4, 8, 16}`
