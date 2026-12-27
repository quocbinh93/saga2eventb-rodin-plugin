# Crawled Public Saga Benchmarks

Raw workflow definitions crawled from public GitHub repositories of major organizations/frameworks and mapped to `.saga` specifications in `../` for testing **Saga2Event-B**.

| # | Organization / Framework | Raw Crawled File | Mapped `.saga` Example | Source Repository |
|---|---|---|---|---|
| 1 | Eventuate / Chris Richardson (FTGO) | `ftgo_eventuate_CreateOrderSaga.java` | `../ftgo_food_delivery_saga.saga` | `microservices-patterns/ftgo-application` |
| 2 | Netflix / Orkes Conductor | `orkes_conductor_cab_booking.json` | `../orkes_cab_booking_saga.saga` | `conductor-sdk/conductor-examples-saga-pattern` |
| 3 | Apache Seata (Alibaba) | `apache_seata_reduce_inventory_balance.json` | `../apache_seata_inventory_balance_saga.saga` | `apache/incubator-seata-samples` |
| 4 | AWS Step Functions (SAM/ASL) | `aws_step_functions_saga_pattern.asl.yaml` | `../aws_step_functions_trip_saga.saga` | `aws-samples/aws-step-functions-saga-pattern-with-sam` |
| 5 | Temporal Technologies | `temporal_money_transfer_AccountTransferWorkflowImpl.java` | `../temporal_money_transfer_saga.saga` | `temporalio/samples-java` |
| 6 | Camunda (Bernd Ruecker) | `camunda_TripBookingSaga.java`, `camunda_trip_booking.bpmn` | `../camunda_trip_booking_saga.saga` | `berndruecker/trip-booking-saga-java` |
