# Benchmark Input Workflows — Provenance, Commits, and Licenses (25 Files)

This directory (`artifacts/benchmarks/crawled_sources/`) contains the **22 public industrial Saga workflow files** evaluated in `artifacts/results/benchmark_25_v1.2.csv`, accompanied by **3 author-constructed native `.saga` specifications** in the parent directory (`artifacts/benchmarks/`).

> **LGPL-2.1 Notice:** The two Eclipse MicroProfile LRA files (`wildfly_microprofile_LRAParticipant1.java` and `wildfly_microprofile_LRAParticipant2.java`) originate from Red Hat / WildFly under the **GNU Lesser General Public License v2.1 or later (`LGPL-2.1-or-later`)**. The complete license text is provided in [`../LICENSE-LGPL-2.1.txt`](../LICENSE-LGPL-2.1.txt).

---

## 1. Crawled Public Industrial Workflows (22 Files)

| # | File in `crawled_sources/` | Framework / Ecosystem | Upstream Repository URL | Upstream Commit / Ref | License |
|---:|---|---|---|---|---|
| 1 | `apache_seata_reduce_inventory_balance.json` | Apache Seata (Alibaba) | https://github.com/apache/incubator-seata-samples | `a52631175680` (`master`) | Apache-2.0 |
| 2 | `aws_cdk_saga_statemachine.asl.json` | AWS Step Functions (CDK) | https://github.com/cdk-patterns/serverless | `08e31630e738` (`main`) | Apache-2.0 |
| 3 | `aws_step_functions_saga_pattern.asl.yaml` | AWS Step Functions (SAM) | https://github.com/aws-samples/aws-step-functions-saga-pattern-with-sam | `40b56c89aad3` (`main`) | MIT-0 |
| 4 | `camunda_kafka_order_fulfillment.bpmn` | Camunda / Flowing Retail (Kafka) | https://github.com/berndruecker/flowing-retail | `24465429195e` (`master`) | Apache-2.0 |
| 5 | `camunda_trip_booking.bpmn` | Camunda BPMN 2.0 | https://github.com/berndruecker/trip-booking-saga-java | `f61526348193` (`master`) | Apache-2.0 |
| 6 | `camunda_TripBookingSaga.java` | Camunda Java Fluent DSL | https://github.com/berndruecker/trip-booking-saga-java | `f61526348193` (`master`) | Apache-2.0 |
| 7 | `camunda_zeebe_order_fulfillment.bpmn` | Camunda / Flowing Retail (Zeebe) | https://github.com/berndruecker/flowing-retail | `24465429195e` (`master`) | Apache-2.0 |
| 8 | `dtm_grpc_saga_barrier.go` | DTM (gRPC Saga Barrier) | https://github.com/dtm-labs/dtm-examples | `e505d90655e9` (`main`) | BSD-style / MIT (repo `LICENSE`) |
| 9 | `dtm_http_saga_barrier.go` | DTM (HTTP Saga Barrier) | https://github.com/dtm-labs/dtm-examples | `e505d90655e9` (`main`) | BSD-style / MIT (repo `LICENSE`) |
| 10 | `eventuate_customers_orders_CreateOrderSaga.java` | Eventuate Tram Sagas | https://github.com/eventuate-tram/eventuate-tram-sagas-examples-customers-and-orders | `894f2dbbe9ab` (`master`) | Apache-2.0 (repo `LICENSE`) |
| 11 | `ftgo_CancelOrderSaga.java` | Eventuate FTGO | https://github.com/microservices-patterns/ftgo-application | `558dfc53b11d` (`master`) | Apache-2.0 (repo `LICENSE`) |
| 12 | `ftgo_eventuate_CreateOrderSaga.java` | Eventuate FTGO | https://github.com/microservices-patterns/ftgo-application | `558dfc53b11d` (`master`) | Apache-2.0 (repo `LICENSE`) |
| 13 | `ftgo_ReviseOrderSaga.java` | Eventuate FTGO | https://github.com/microservices-patterns/ftgo-application | `558dfc53b11d` (`master`) | Apache-2.0 (repo `LICENSE`) |
| 14 | `orkes_conductor_cab_booking.json` | Netflix / Orkes Conductor | https://github.com/conductor-sdk/conductor-examples-saga-pattern | `3184159d4f79` (`main`) | Apache-2.0 (Orkes examples) |
| 15 | `orkes_conductor_cab_cancellation.json` | Netflix / Orkes Conductor | https://github.com/conductor-sdk/conductor-examples-saga-pattern | `3184159d4f79` (`main`) | Apache-2.0 (Orkes examples) |
| 16 | `sonataflow_order_saga.sw.json` | Apache KIE SonataFlow (CNCF SW) | https://github.com/apache/incubator-kie-examples | `061b387de56e` (`main`) | Apache-2.0 |
| 17 | `temporal_go_transfer_saga_workflow.go` | Temporal Go SDK | https://github.com/temporalio/samples-go | `dac9d7d5dd82` (`main`) | MIT (Temporal samples) |
| 18 | `temporal_java_TripBookingWorkflowImpl.java` | Temporal Java SDK | https://github.com/temporalio/samples-java | `016353cc6031` (`main`) | MIT (Temporal samples) |
| 19 | `temporal_money_transfer_AccountTransferWorkflowImpl.java` | Temporal Java SDK | https://github.com/temporalio/samples-java | `016353cc6031` (`main`) | MIT (Temporal samples) |
| 20 | `temporal_ts_saga_workflows.ts` | Temporal TypeScript SDK | https://github.com/temporalio/samples-typescript | `aa9957ad2be8` (`main`) | MIT (Temporal samples) |
| 21 | `wildfly_microprofile_LRAParticipant1.java` | Red Hat WildFly (MicroProfile LRA) | https://github.com/wildfly/wildfly | `6c01604440f3` (`main`) | **LGPL-2.1-or-later** ([`../LICENSE-LGPL-2.1.txt`](../LICENSE-LGPL-2.1.txt)) |
| 22 | `wildfly_microprofile_LRAParticipant2.java` | Red Hat WildFly (MicroProfile LRA) | https://github.com/wildfly/wildfly | `6c01604440f3` (`main`) | **LGPL-2.1-or-later** ([`../LICENSE-LGPL-2.1.txt`](../LICENSE-LGPL-2.1.txt)) |

---

## 2. Author-Constructed Native `.saga` Specifications (3 Files)

| # | Relative Path | Domain | Author / Source | License |
|---:|---|---|---|---|
| 23 | [`../ecommerce_order_saga.saga`](../ecommerce_order_saga.saga) | E-Commerce Order Fulfillment ($N=4$) | Authors (`Saga2Event-B`) | MIT ([`../../../LICENSE`](../../../LICENSE)) |
| 24 | [`../travel_booking_saga.saga`](../travel_booking_saga.saga) | Travel Booking ($N=4$) | Authors (`Saga2Event-B`) | MIT ([`../../../LICENSE`](../../../LICENSE)) |
| 25 | [`../healthcare_claim_saga.saga`](../healthcare_claim_saga.saga) | Healthcare Claim Processing ($N=4$) | Authors (`Saga2Event-B`) | MIT ([`../../../LICENSE`](../../../LICENSE)) |

---

## 3. Running the 25-Benchmark Suite (Relative Paths)

From the repository root:

```bash
java -cp dist/org.saga2eventb.rodin_1.2.0.jar org.saga2eventb.rodin.test.Full25BenchmarkRunner artifacts/benchmarks artifacts/results
```
