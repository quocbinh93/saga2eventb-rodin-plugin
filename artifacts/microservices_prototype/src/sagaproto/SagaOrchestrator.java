package sagaproto;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Event-B-derived 6-Step Single-Service Saga Orchestrator coordinating the 4 HTTP microservices:
 *   T1_create_order              -> OrderService     (Compensatable, C1_cancel_order)
 *   T2_process_payment           -> PaymentService   (Compensatable, ASYNC, C2_refund_payment)
 *   T3_reserve_inventory_pivot   -> InventoryService (Pivot — single service!)
 *   T4_capture_payment           -> PaymentService   (Retriable + Idempotent)
 *   T5_ship_order                -> ShippingService  (Retriable + Idempotent)
 *   T6_finalize_inventory_commit -> InventoryService (Retriable + Idempotent)
 *
 * Supports both isolated per-saga execution (accountId = productId = sagaId) and
 * real multi-Saga shared-resource contention (shared accountId & productId protected by
 * resource-keyed Semantic Lock resourceKey = accountId + ":" + productId).
 */
public final class SagaOrchestrator {

    public static final class EventResult {
        public final boolean accepted;
        public final int httpCode;
        public final String message;
        public final SagaState before;
        public final SagaState after;

        public EventResult(boolean accepted, int httpCode, String message, SagaState before, SagaState after) {
            this.accepted = accepted;
            this.httpCode = httpCode;
            this.message = message;
            this.before = before;
            this.after = after;
        }
    }

    private final MicroserviceCluster cluster;
    private final HttpClient http;
    private final MutantConfig config;
    private final ReentrantLock orchestratorLock = new ReentrantLock();

    public final int initialFunds;
    public final int initialStock;
    public final int orderPrice;
    public final int orderQty;
    public final int maxRetries;
    public final int maxBgTx;
    public final int maxDupMsgs;
    public final int maxTimeout;
    public final boolean timeoutEnabled;
    public final boolean parallelEnabled;

    private final String sagaId;
    private final String accountId;
    private final String productId;
    private final String resourceKey;

    private SagaState.Status status = SagaState.Status.INIT;
    private int step = 0;
    private boolean isComp = false;
    private int retryCount = 0;
    private boolean semLock = false;
    private boolean bgLock = false;
    private int concurrentTxCount = 0;
    private boolean payReqInQueue = false;
    private boolean payProcessed = false;
    private boolean compReqInQueue = false;
    private boolean compProcessed = false;
    private int dupMsgIgnored = 0;
    private int elapsedTime = 0;
    private boolean parADone = false;
    private boolean parBDone = false;

    public SagaOrchestrator(
            MicroserviceCluster cluster,
            HttpClient sharedHttpClient,
            MutantConfig config,
            String sagaId,
            int initialFunds,
            int initialStock,
            int orderPrice,
            int orderQty,
            int maxRetries,
            int maxBgTx,
            int maxDupMsgs) {
        this(cluster, sharedHttpClient, config, sagaId, sagaId, sagaId, true,
                initialFunds, initialStock, orderPrice, orderQty,
                maxRetries, maxBgTx, maxDupMsgs, false, 3, false);
    }

    public SagaOrchestrator(
            MicroserviceCluster cluster,
            HttpClient sharedHttpClient,
            MutantConfig config,
            String sagaId,
            int initialFunds,
            int initialStock,
            int orderPrice,
            int orderQty,
            int maxRetries,
            int maxBgTx,
            int maxDupMsgs,
            boolean timeoutEnabled,
            int maxTimeout,
            boolean parallelEnabled) {
        this(cluster, sharedHttpClient, config, sagaId, sagaId, sagaId, true,
                initialFunds, initialStock, orderPrice, orderQty,
                maxRetries, maxBgTx, maxDupMsgs, timeoutEnabled, maxTimeout, parallelEnabled);
    }

    /**
     * Shared-resource constructor for genuine multi-Saga concurrency contention experiments
     * where multiple independent Saga instances contend on the SAME (accountId, productId).
     */
    public SagaOrchestrator(
            MicroserviceCluster cluster,
            HttpClient sharedHttpClient,
            MutantConfig config,
            String sagaId,
            String accountId,
            String productId,
            boolean initIsolatedRows,
            int initialFunds,
            int initialStock,
            int orderPrice,
            int orderQty,
            int maxRetries,
            int maxBgTx,
            int maxDupMsgs,
            boolean timeoutEnabled,
            int maxTimeout,
            boolean parallelEnabled) {
        this.cluster = cluster;
        this.http = sharedHttpClient;
        this.config = config;
        this.sagaId = sagaId;
        this.accountId = accountId;
        this.productId = productId;
        // Per-entity canonical lock keys so same-account/diff-product and diff-account/same-product
        // properly serialize on the shared entity while disjoint Sagas run concurrently
        this.resourceKey = "acct:" + accountId + ",prod:" + productId;
        this.initialFunds = initialFunds;
        this.initialStock = initialStock;
        this.orderPrice = orderPrice;
        this.orderQty = orderQty;
        this.maxRetries = maxRetries;
        this.maxBgTx = maxBgTx;
        this.maxDupMsgs = maxDupMsgs;
        this.timeoutEnabled = timeoutEnabled;
        this.maxTimeout = maxTimeout;
        this.parallelEnabled = parallelEnabled;
        if (initIsolatedRows) {
            cluster.initSagaData(sagaId, initialFunds, initialStock);
        }
    }

    public SagaState observeState() {
        orchestratorLock.lock();
        try {
            return snapshotUnlocked();
        } finally {
            orchestratorLock.unlock();
        }
    }

    private SagaState snapshotUnlocked() {
        MicroserviceCluster.PaymentRow pay = cluster.paymentRow(accountId);
        MicroserviceCluster.InventoryRow inv = cluster.inventoryRow(productId);
        int ub, hf, pf, sa, sr, ss;
        synchronized (pay) {
            ub = pay.userBalance;
            hf = pay.heldFunds;
            pf = pay.paidFunds;
        }
        synchronized (inv) {
            sa = inv.stockAvailable;
            sr = inv.stockReserved;
            ss = inv.stockSold;
        }
        return new SagaState(
                status, ub, hf, pf, sa, sr, ss,
                step, isComp, retryCount,
                semLock, bgLock, concurrentTxCount,
                payReqInQueue, payProcessed,
                compReqInQueue, compProcessed, dupMsgIgnored,
                timeoutEnabled, elapsedTime,
                parallelEnabled, parADone, parBDone);
    }

    private EventResult rejectUnlocked(SagaState before, int httpCode, String reason) {
        return new EventResult(false, httpCode, reason, before, snapshotUnlocked());
    }

    public EventResult startSaga() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (status != SagaState.Status.INIT) {
                return rejectUnlocked(before, 409, "Guard failed: status != INIT");
            }
            if (config.semanticLockEnabled() && bgLock) {
                return rejectUnlocked(before, 423, "Guard failed: bg_lock == TRUE");
            }
            if (config.semanticLockEnabled()) {
                HttpResponse<String> lockResp = post(cluster.orderBaseUrl()
                        + "/lock/acquire?sagaId=" + sagaId
                        + "&keys=" + resourceKey
                        + "&owner=" + sagaId);
                if (lockResp.statusCode() != 200) {
                    return rejectUnlocked(before, lockResp.statusCode(), "Resource Semantic Lock busy: " + lockResp.body());
                }
            }
            status = SagaState.Status.PENDING;
            step = 0;
            isComp = false;
            semLock = config.semanticLockEnabled();
            payReqInQueue = false;
            payProcessed = false;
            compReqInQueue = false;
            compProcessed = false;
            return new EventResult(true, 200, "STARTED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    /** Step 1 (OrderService ONLY): Create order. */
    public EventResult t1CreateOrder() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 0 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for T1_create_order");
            }
            if (parallelEnabled && !config.bypassParallelJoinBarrier() && !(parADone && parBDone)) {
                return rejectUnlocked(before, 409, "Guard failed: parallel join barrier requires par_a_done && par_b_done");
            }
            HttpResponse<String> resp = post(cluster.orderBaseUrl() + "/order/create?sagaId=" + sagaId);
            if (resp.statusCode() != 200) {
                return rejectUnlocked(before, resp.statusCode(), "OrderService failed");
            }
            step = 1;
            payReqInQueue = true;
            return new EventResult(true, 200, "T1_OK", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    /** Step 2 (PaymentService ONLY): Hold funds (ASYNC + Idempotent). */
    public EventResult t2ProcessPayment() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 1 && !isComp
                    && (!config.semanticLockEnabled() || semLock)
                    && payReqInQueue
                    && (!config.idempotencyEnabled() || !payProcessed))) {
                return rejectUnlocked(before, 409, "Guard failed for T2_process_payment");
            }
            HttpResponse<String> resp = post(cluster.paymentBaseUrl()
                    + "/payment/charge?sagaId=" + sagaId
                    + "&accountId=" + accountId
                    + "&idemKey=pay-" + sagaId
                    + "&amount=" + orderPrice
                    + "&idempotent=" + config.idempotencyEnabled());
            if (resp.statusCode() != 200) {
                return rejectUnlocked(before, resp.statusCode(), "PaymentService failed");
            }
            step = 2;
            payReqInQueue = false;
            payProcessed = true;
            return new EventResult(true, 200, "T2_OK", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult duplicatePaymentDelivery() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 2 && !isComp
                    && (!config.semanticLockEnabled() || semLock)
                    && payProcessed
                    && dupMsgIgnored < maxDupMsgs)) {
                return rejectUnlocked(before, 409, "Guard failed for duplicate_payment_delivery");
            }
            HttpResponse<String> resp = post(cluster.paymentBaseUrl()
                    + "/payment/charge?sagaId=" + sagaId
                    + "&accountId=" + accountId
                    + "&idemKey=pay-" + sagaId
                    + "&amount=" + orderPrice
                    + "&idempotent=" + config.idempotencyEnabled());
            dupMsgIgnored++;
            return new EventResult(true, 200, resp.body(), before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    /** Step 3 — PIVOT (InventoryService ONLY): Reserve stock (Idempotent against lost responses). */
    public EventResult t3ReserveInventoryPivot() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 2 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for T3_reserve_inventory_pivot");
            }
            HttpResponse<String> invResp = post(cluster.inventoryBaseUrl()
                    + "/inventory/reserve?sagaId=" + sagaId
                    + "&productId=" + productId
                    + "&idemKey=reserve-" + sagaId
                    + "&qty=" + orderQty
                    + "&idempotent=" + config.idempotencyEnabled());
            if (invResp.statusCode() != 200) {
                return rejectUnlocked(before, invResp.statusCode(), "InventoryService pivot failed: " + invResp.body());
            }
            step = 3;
            return new EventResult(true, 200, "T3_PIVOT_OK", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    /** Step 4 — RETRIABLE (PaymentService ONLY): Capture held funds (Idempotent). */
    public EventResult retryCapture() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 3 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for retry_capture");
            }
            if (retryCount >= maxRetries) {
                return rejectUnlocked(before, 429, "Guard failed: retry_count >= MAX_RETRIES");
            }
            HttpResponse<String> payResp = post(cluster.paymentBaseUrl()
                    + "/payment/capture?sagaId=" + sagaId
                    + "&accountId=" + accountId
                    + "&idemKey=capture-" + sagaId
                    + "&amount=" + orderPrice
                    + "&idempotent=" + config.idempotencyEnabled());
            if (payResp.statusCode() == 200) {
                // Service succeeded on retry: transition to Event-B T4_capture_payment post-state
                step = 4;
                return new EventResult(true, 200, "T4_CAPTURED_ON_RETRY", before, snapshotUnlocked());
            }
            retryCount++;
            return new EventResult(true, payResp.statusCode(), "CAPTURE_RETRIED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult t4CapturePayment() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 3 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for T4_capture_payment");
            }
            HttpResponse<String> payResp = post(cluster.paymentBaseUrl()
                    + "/payment/capture?sagaId=" + sagaId
                    + "&accountId=" + accountId
                    + "&idemKey=capture-" + sagaId
                    + "&amount=" + orderPrice
                    + "&idempotent=" + config.idempotencyEnabled());
            if (payResp.statusCode() != 200) {
                return rejectUnlocked(before, payResp.statusCode(), "PaymentService capture transient failure");
            }
            step = 4;
            return new EventResult(true, 200, "T4_CAPTURED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    /** Step 5 — RETRIABLE (ShippingService ONLY): Dispatch shipment (Idempotent). */
    public EventResult retryShipping() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 4 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for retry_shipping");
            }
            if (retryCount >= maxRetries) {
                return rejectUnlocked(before, 429, "Guard failed: retry_count >= MAX_RETRIES");
            }
            HttpResponse<String> shipResp = post(cluster.shippingBaseUrl()
                    + "/shipping/ship?sagaId=" + sagaId
                    + "&idemKey=ship-" + sagaId
                    + "&idempotent=" + config.idempotencyEnabled());
            if (shipResp.statusCode() == 200) {
                // Service succeeded on retry: transition to Event-B T5_ship_order post-state
                step = 5;
                return new EventResult(true, 200, "T5_SHIPPED_ON_RETRY", before, snapshotUnlocked());
            }
            retryCount++;
            return new EventResult(true, shipResp.statusCode(), "SHIP_RETRIED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult t5ShipOrder() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 4 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for T5_ship_order");
            }
            HttpResponse<String> shipResp = post(cluster.shippingBaseUrl()
                    + "/shipping/ship?sagaId=" + sagaId
                    + "&idemKey=ship-" + sagaId
                    + "&idempotent=" + config.idempotencyEnabled());
            if (shipResp.statusCode() != 200) {
                return rejectUnlocked(before, shipResp.statusCode(), "ShippingService transient failure");
            }
            step = 5;
            return new EventResult(true, 200, "T5_SHIPPED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    /** Step 6 — RETRIABLE COMMIT (InventoryService ONLY): Finalize stock sold (Idempotent). */
    public EventResult retryFinalizeInventory() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 5 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for retry_finalize_inventory");
            }
            if (retryCount >= maxRetries) {
                return rejectUnlocked(before, 429, "Guard failed: retry_count >= MAX_RETRIES");
            }
            HttpResponse<String> invResp = post(cluster.inventoryBaseUrl()
                    + "/inventory/commit?sagaId=" + sagaId
                    + "&productId=" + productId
                    + "&idemKey=invcommit-" + sagaId
                    + "&qty=" + orderQty
                    + "&idempotent=" + config.idempotencyEnabled());
            if (invResp.statusCode() == 200) {
                // Service succeeded on retry: release lock and transition to Event-B T6_finalize_inventory_commit post-state
                if (config.semanticLockEnabled()) {
                    post(cluster.orderBaseUrl()
                            + "/lock/release?sagaId=" + sagaId
                            + "&keys=" + resourceKey
                            + "&owner=" + sagaId);
                }
                status = SagaState.Status.COMMITTED;
                step = 6;
                semLock = false;
                return new EventResult(true, 200, "T6_COMMITTED_ON_RETRY", before, snapshotUnlocked());
            }
            retryCount++;
            return new EventResult(true, invResp.statusCode(), "INV_COMMIT_RETRIED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult t6FinalizeInventoryCommit() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 5 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for T6_finalize_inventory_commit");
            }
            HttpResponse<String> invResp = post(cluster.inventoryBaseUrl()
                    + "/inventory/commit?sagaId=" + sagaId
                    + "&productId=" + productId
                    + "&idemKey=invcommit-" + sagaId
                    + "&qty=" + orderQty
                    + "&idempotent=" + config.idempotencyEnabled());
            if (invResp.statusCode() != 200) {
                return rejectUnlocked(before, invResp.statusCode(), "InventoryService commit transient failure");
            }
            if (config.semanticLockEnabled()) {
                post(cluster.orderBaseUrl()
                        + "/lock/release?sagaId=" + sagaId
                        + "&keys=" + resourceKey
                        + "&owner=" + sagaId);
            }
            status = SagaState.Status.COMMITTED;
            step = 6;
            semLock = false;
            return new EventResult(true, 200, "T6_COMMITTED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult failAtOrder() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 0 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for fail_at_order");
            }
            if (config.semanticLockEnabled()) {
                post(cluster.orderBaseUrl()
                        + "/lock/release?sagaId=" + sagaId
                        + "&keys=" + resourceKey
                        + "&owner=" + sagaId);
            }
            status = SagaState.Status.ABORTED;
            semLock = false;
            parADone = false;
            parBDone = false;
            return new EventResult(true, 200, "ABORTED_AT_ORDER", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult failAtPayment() {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.PENDING && step == 1 && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for fail_at_payment");
            }
            status = SagaState.Status.COMPENSATING;
            isComp = true;
            payReqInQueue = false;
            return new EventResult(true, 200, "FAIL_AT_PAYMENT", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult failAtInventory() {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            boolean validStep = (step == 2) || (config.allowRollbackAfterPivot() && step == 3);
            if (!(status == SagaState.Status.PENDING && validStep && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for fail_at_inventory");
            }
            status = SagaState.Status.COMPENSATING;
            isComp = true;
            compReqInQueue = true;
            if (config.skipPaymentRefundOnInventoryFail()) {
                // Mutant M1: erroneously skips C2_refund_payment (jumps step 2 -> 1 without refunding)
                step = 1;
                compReqInQueue = false;
            }
            return new EventResult(true, 200, "FAIL_AT_INVENTORY", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult c2RefundPayment() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            boolean validStep = (step == 2) || (config.allowRollbackAfterPivot() && step == 3);
            if (!(status == SagaState.Status.COMPENSATING && validStep && isComp
                    && (!config.semanticLockEnabled() || semLock)
                    && (compReqInQueue || config.allowRollbackAfterPivot())
                    && (!config.idempotencyEnabled() || !compProcessed))) {
                return rejectUnlocked(before, 409, "Guard failed for C2_refund_payment");
            }
            HttpResponse<String> resp = post(cluster.paymentBaseUrl()
                    + "/payment/refund?sagaId=" + sagaId
                    + "&accountId=" + accountId
                    + "&idemKey=refund-" + sagaId
                    + "&amount=" + orderPrice
                    + "&idempotent=" + config.idempotencyEnabled());
            if (resp.statusCode() != 200) {
                return rejectUnlocked(before, resp.statusCode(), "PaymentService refund failed");
            }
            step = 1;
            compReqInQueue = false;
            compProcessed = true;
            return new EventResult(true, 200, "C2_REFUNDED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult duplicateCompensationDelivery() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!(status == SagaState.Status.COMPENSATING && step == 1 && isComp
                    && (!config.semanticLockEnabled() || semLock)
                    && compProcessed
                    && dupMsgIgnored < maxDupMsgs)) {
                return rejectUnlocked(before, 409, "Guard failed for duplicate_compensation_delivery");
            }
            post(cluster.paymentBaseUrl()
                    + "/payment/refund?sagaId=" + sagaId
                    + "&accountId=" + accountId
                    + "&idemKey=refund-" + sagaId
                    + "&amount=" + orderPrice
                    + "&idempotent=" + config.idempotencyEnabled());
            dupMsgIgnored++;
            return new EventResult(true, 200, "DUP_COMP_HANDLED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult c1CancelOrder() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            boolean stepOk = (step == 1) || (config.allowOutOfOrderCompensation() && step == 2);
            if (!(status == SagaState.Status.COMPENSATING && stepOk && isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for C1_cancel_order");
            }
            HttpResponse<String> resp = post(cluster.orderBaseUrl() + "/order/cancel?sagaId=" + sagaId);
            if (resp.statusCode() != 200) {
                return rejectUnlocked(before, resp.statusCode(), "OrderService cancel failed");
            }
            if (config.semanticLockEnabled()) {
                post(cluster.orderBaseUrl()
                        + "/lock/release?sagaId=" + sagaId
                        + "&keys=" + resourceKey
                        + "&owner=" + sagaId);
            }
            status = SagaState.Status.ABORTED;
            step = 0;
            isComp = false;
            semLock = false;
            parADone = false;
            parBDone = false;
            return new EventResult(true, 200, "C1_ABORTED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult bgSagaAcquireLock(boolean simulateStockInterference) throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (config.semanticLockEnabled() && semLock) {
                return rejectUnlocked(before, 423, "Guard failed: sem_lock == TRUE (Semantic Lock held)");
            }
            if (bgLock) {
                return rejectUnlocked(before, 423, "Guard failed: bg_lock == TRUE");
            }
            if (concurrentTxCount >= maxBgTx) {
                return rejectUnlocked(before, 429, "Guard failed: concurrent_tx_count >= MAX_BG_TX");
            }
            bgLock = true;
            concurrentTxCount++;
            if (simulateStockInterference && (status == SagaState.Status.PENDING || status == SagaState.Status.COMPENSATING)) {
                post(cluster.inventoryBaseUrl()
                        + "/inventory/bg-update?sagaId=" + sagaId
                        + "&productId=" + productId
                        + "&delta=-1");
            }
            return new EventResult(true, 200, "BG_LOCK_ACQUIRED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult bgSagaReleaseLock() {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!bgLock) {
                return rejectUnlocked(before, 409, "Guard failed: bg_lock == FALSE");
            }
            bgLock = false;
            return new EventResult(true, 200, "BG_LOCK_RELEASED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    // -------------------------------------------------------------------------
    // v1.2.0 Generalized Extension Events: Parallel Fork-Join & Discrete Timeout
    // -------------------------------------------------------------------------

    public EventResult parBranchA() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!parallelEnabled || !(status == SagaState.Status.PENDING && step == 0 && !isComp
                    && !parADone && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for par_branch_a");
            }
            HttpResponse<String> resp = post(cluster.orderBaseUrl() + "/order/par-branch?sagaId=" + sagaId + "&branch=A");
            if (resp.statusCode() != 200) {
                return rejectUnlocked(before, resp.statusCode(), "Parallel branch A failed");
            }
            parADone = true;
            return new EventResult(true, 200, "PAR_A_DONE", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult parBranchB() throws IOException, InterruptedException {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!parallelEnabled || !(status == SagaState.Status.PENDING && step == 0 && !isComp
                    && !parBDone && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for par_branch_b");
            }
            HttpResponse<String> resp = post(cluster.orderBaseUrl() + "/order/par-branch?sagaId=" + sagaId + "&branch=B");
            if (resp.statusCode() != 200) {
                return rejectUnlocked(before, resp.statusCode(), "Parallel branch B failed");
            }
            parBDone = true;
            return new EventResult(true, 200, "PAR_B_DONE", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult tickClock() {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!timeoutEnabled || !(status == SagaState.Status.PENDING && !isComp
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for tick_clock");
            }
            if (elapsedTime >= maxTimeout) {
                return rejectUnlocked(before, 429, "Guard failed: elapsed_time >= MAX_TIMEOUT");
            }
            elapsedTime++;
            return new EventResult(true, 200, "CLOCK_TICKED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    public EventResult timeoutTriggerCompAtAsync() {
        orchestratorLock.lock();
        try {
            SagaState before = snapshotUnlocked();
            if (!timeoutEnabled || !(status == SagaState.Status.PENDING && step == 2 && !isComp
                    && elapsedTime == maxTimeout
                    && (!config.semanticLockEnabled() || semLock))) {
                return rejectUnlocked(before, 409, "Guard failed for timeout_trigger_comp_at_async");
            }
            if (config.ignoreTimeoutTrigger()) {
                return rejectUnlocked(before, 504, "Mutant M6 suppressed timeout compensation");
            }
            status = SagaState.Status.COMPENSATING;
            isComp = true;
            compReqInQueue = true;
            return new EventResult(true, 200, "TIMEOUT_COMP_TRIGGERED", before, snapshotUnlocked());
        } finally {
            orchestratorLock.unlock();
        }
    }

    /** Helper HTTP GET for shared-resource availability checks in multi-Saga contention experiments. */
    public int queryAccountBalance() throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(cluster.paymentBaseUrl() + "/payment/balance?accountId=" + accountId))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return Integer.parseInt(http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body().trim());
    }

    public int queryProductStock() throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(cluster.inventoryBaseUrl() + "/inventory/stock?productId=" + productId))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return Integer.parseInt(http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body().trim());
    }

    private HttpResponse<String> post(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
