package sagaproto;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 4 independent localhost HTTP Microservices (Database-per-Service pattern)
 * implementing the 6-step single-service E-Commerce Saga:
 *   1. OrderService     — T1_create_order / C1_cancel_order + Resource-Keyed Semantic Lock
 *   2. PaymentService   — T2_process_payment (hold) / C2_refund_payment / T4_capture_payment (idempotent)
 *   3. InventoryService — T3_reserve_inventory_pivot / T6_finalize_inventory_commit (idempotent)
 *   4. ShippingService  — T5_ship_order / retry_shipping (idempotent)
 *
 * Supports BOTH:
 *   - Isolated per-saga rows (keyed by sagaId, default when accountId/productId omitted)
 *   - Shared multi-saga resource rows (keyed by shared accountId & productId) with
 *     real atomic resource-keyed Semantic Locks (/lock/acquire?resourceKey=...&owner=...).
 */
public final class MicroserviceCluster implements AutoCloseable {

    public static final class PaymentRow {
        public int userBalance;
        public int heldFunds;
        public int paidFunds;
        public final Set<String> processedPayKeys = ConcurrentHashMap.newKeySet();
        public final Set<String> processedRefundKeys = ConcurrentHashMap.newKeySet();
        public final Set<String> processedCaptureKeys = ConcurrentHashMap.newKeySet();
        public int dupIgnored;

        public PaymentRow(int initialFunds) {
            this.userBalance = initialFunds;
        }
    }

    public static final class InventoryRow {
        public int stockAvailable;
        public int stockReserved;
        public int stockSold;
        public final Set<String> processedReserveKeys = ConcurrentHashMap.newKeySet();
        public final Set<String> processedCommitKeys = ConcurrentHashMap.newKeySet();

        public InventoryRow(int initialStock) {
            this.stockAvailable = initialStock;
        }
    }

    private final HttpServer orderServer;
    private final HttpServer paymentServer;
    private final HttpServer inventoryServer;
    private final HttpServer shippingServer;
    private final ExecutorService executor;

    // Database-per-service local stores (keyed by accountId / productId / sagaId)
    private final Map<String, String> orderDb = new ConcurrentHashMap<>();
    private final Map<String, PaymentRow> paymentDb = new ConcurrentHashMap<>();
    private final Map<String, InventoryRow> inventoryDb = new ConcurrentHashMap<>();
    private final Set<String> processedShipKeys = ConcurrentHashMap.newKeySet();

    // Fault-injection transient failure counters per sagaId
    private final Map<String, AtomicInteger> reserveFailuresBySaga = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> captureFailuresBySaga = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> shipFailuresBySaga = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> invCommitFailuresBySaga = new ConcurrentHashMap<>();

    // Real atomic resource-keyed Semantic Lock table: resourceKey -> owner sagaId
    private final ConcurrentHashMap<String, String> resourceLocks = new ConcurrentHashMap<>();

    private volatile int defaultInitialFunds;
    private volatile int defaultInitialStock;

    public MicroserviceCluster(int initialFunds, int initialStock) throws IOException {
        this.defaultInitialFunds = initialFunds;
        this.defaultInitialStock = initialStock;
        this.executor = Executors.newCachedThreadPool();

        this.orderServer = startServer();
        this.paymentServer = startServer();
        this.inventoryServer = startServer();
        this.shippingServer = startServer();

        registerOrderEndpoints();
        registerPaymentEndpoints();
        registerInventoryEndpoints();
        registerShippingEndpoints();

        orderServer.start();
        paymentServer.start();
        inventoryServer.start();
        shippingServer.start();
    }

    private HttpServer startServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 256);
        server.setExecutor(executor);
        return server;
    }

    public String orderBaseUrl() { return "http://127.0.0.1:" + orderServer.getAddress().getPort(); }
    public String paymentBaseUrl() { return "http://127.0.0.1:" + paymentServer.getAddress().getPort(); }
    public String inventoryBaseUrl() { return "http://127.0.0.1:" + inventoryServer.getAddress().getPort(); }
    public String shippingBaseUrl() { return "http://127.0.0.1:" + shippingServer.getAddress().getPort(); }

    public void initSagaData(String sagaId, int funds, int stock) {
        orderDb.remove(sagaId);
        paymentDb.put(sagaId, new PaymentRow(funds));
        inventoryDb.put(sagaId, new InventoryRow(stock));
        reserveFailuresBySaga.put(sagaId, new AtomicInteger(0));
        captureFailuresBySaga.put(sagaId, new AtomicInteger(0));
        shipFailuresBySaga.put(sagaId, new AtomicInteger(0));
        invCommitFailuresBySaga.put(sagaId, new AtomicInteger(0));
        synchronized (resourceLocks) {
            resourceLocks.remove(sagaId);
            resourceLocks.remove("acct:" + sagaId);
            resourceLocks.remove("prod:" + sagaId);
        }
    }

    public void initSharedResources(String accountId, int funds, String productId, int stock) {
        paymentDb.put(accountId, new PaymentRow(funds));
        inventoryDb.put(productId, new InventoryRow(stock));
        synchronized (resourceLocks) {
            resourceLocks.remove(accountId + ":" + productId);
            resourceLocks.remove("acct:" + accountId);
            resourceLocks.remove("prod:" + productId);
        }
    }

    public void initAccount(String accountId, int funds) {
        paymentDb.put(accountId, new PaymentRow(funds));
        synchronized (resourceLocks) {
            resourceLocks.remove("acct:" + accountId);
        }
    }

    public void initProduct(String productId, int stock) {
        inventoryDb.put(productId, new InventoryRow(stock));
        synchronized (resourceLocks) {
            resourceLocks.remove("prod:" + productId);
        }
    }

    public void setTransientReserveFailures(String sagaId, int count) {
        reserveFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0)).set(count);
    }

    public void setTransientCaptureFailures(String sagaId, int count) {
        captureFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0)).set(count);
    }

    public void setTransientShipFailures(String sagaId, int count) {
        shipFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0)).set(count);
    }

    public void setTransientInvCommitFailures(String sagaId, int count) {
        invCommitFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0)).set(count);
    }

    public PaymentRow paymentRow(String accountOrSagaId) {
        return paymentDb.computeIfAbsent(accountOrSagaId, k -> new PaymentRow(defaultInitialFunds));
    }

    public InventoryRow inventoryRow(String productOrSagaId) {
        return inventoryDb.computeIfAbsent(productOrSagaId, k -> new InventoryRow(defaultInitialStock));
    }

    private void registerOrderEndpoints() {
        orderServer.createContext("/order/create", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            orderDb.put(sagaId, "CREATED");
            send(ex, 200, "ORDER_CREATED");
        });
        orderServer.createContext("/order/cancel", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            orderDb.put(sagaId, "CANCELLED");
            send(ex, 200, "ORDER_CANCELLED");
        });
        // Atomic per-entity canonical-order Semantic Lock endpoint (deadlock-free all-or-nothing)
        orderServer.createContext("/lock/acquire", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String owner = q.getOrDefault("owner", sagaId);
            String keysParam = q.getOrDefault("keys", q.getOrDefault("resourceKey", sagaId));
            String[] keys = keysParam.split(",");
            java.util.Arrays.sort(keys);
            synchronized (resourceLocks) {
                for (String k : keys) {
                    String trimmed = k.trim();
                    if (trimmed.isEmpty()) continue;
                    String existing = resourceLocks.get(trimmed);
                    if (existing != null && !existing.equals(owner)) {
                        send(ex, 423, "LOCK_HELD_ON_" + trimmed + "_BY_" + existing);
                        return;
                    }
                }
                for (String k : keys) {
                    String trimmed = k.trim();
                    if (!trimmed.isEmpty()) {
                        resourceLocks.put(trimmed, owner);
                    }
                }
            }
            send(ex, 200, "LOCK_ACQUIRED");
        });
        orderServer.createContext("/lock/release", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String owner = q.getOrDefault("owner", sagaId);
            String keysParam = q.getOrDefault("keys", q.getOrDefault("resourceKey", sagaId));
            String[] keys = keysParam.split(",");
            synchronized (resourceLocks) {
                for (String k : keys) {
                    String trimmed = k.trim();
                    if (!trimmed.isEmpty()) {
                        resourceLocks.remove(trimmed, owner);
                    }
                }
            }
            send(ex, 200, "LOCK_RELEASED");
        });
        orderServer.createContext("/order/par-branch", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String branch = q.getOrDefault("branch", "A");
            orderDb.put(sagaId + ":par:" + branch, "DONE");
            send(ex, 200, "PAR_BRANCH_" + branch + "_OK");
        });
        orderServer.createContext("/generic/step", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String stepName = q.getOrDefault("name", "step");
            orderDb.put(sagaId + ":" + stepName, "OK");
            send(ex, 200, "STEP_" + stepName + "_OK");
        });
    }

    private void registerPaymentEndpoints() {
        paymentServer.createContext("/payment/balance", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String accountId = q.getOrDefault("accountId", q.getOrDefault("sagaId", "default"));
            PaymentRow row = paymentRow(accountId);
            synchronized (row) {
                send(ex, 200, String.valueOf(row.userBalance));
            }
        });

        paymentServer.createContext("/payment/charge", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String accountId = q.getOrDefault("accountId", sagaId);
            String key = q.getOrDefault("idemKey", "pay-" + sagaId);
            int amount = Integer.parseInt(q.getOrDefault("amount", "30"));
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            PaymentRow row = paymentRow(accountId);
            synchronized (row) {
                if (checkIdem && row.processedPayKeys.contains(key)) {
                    row.dupIgnored++;
                    send(ex, 200, "DUPLICATE_IGNORED");
                    return;
                }
                row.userBalance -= amount;
                row.heldFunds += amount;
                if (checkIdem) {
                    row.processedPayKeys.add(key);
                }
                send(ex, 200, "PAYMENT_HELD");
            }
        });

        paymentServer.createContext("/payment/capture", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String accountId = q.getOrDefault("accountId", sagaId);
            String key = q.getOrDefault("idemKey", "capture-" + sagaId);
            int amount = Integer.parseInt(q.getOrDefault("amount", "30"));
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            AtomicInteger rem = captureFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0));
            if (rem.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) {
                send(ex, 503, "CAPTURE_TRANSIENT_FAILURE");
                return;
            }
            PaymentRow row = paymentRow(accountId);
            synchronized (row) {
                if (checkIdem && row.processedCaptureKeys.contains(key)) {
                    send(ex, 200, "CAPTURE_DUPLICATE_IGNORED");
                    return;
                }
                row.heldFunds -= amount;
                row.paidFunds += amount;
                if (checkIdem) {
                    row.processedCaptureKeys.add(key);
                }
                send(ex, 200, "PAYMENT_CAPTURED");
            }
        });

        paymentServer.createContext("/payment/refund", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String accountId = q.getOrDefault("accountId", sagaId);
            String key = q.getOrDefault("idemKey", "refund-" + sagaId);
            int amount = Integer.parseInt(q.getOrDefault("amount", "30"));
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            PaymentRow row = paymentRow(accountId);
            synchronized (row) {
                if (checkIdem && row.processedRefundKeys.contains(key)) {
                    row.dupIgnored++;
                    send(ex, 200, "DUPLICATE_IGNORED");
                    return;
                }
                int refundAmt = checkIdem ? Math.min(amount, row.heldFunds) : amount;
                row.userBalance += refundAmt;
                row.heldFunds = Math.max(0, row.heldFunds - refundAmt);
                if (checkIdem) {
                    row.processedRefundKeys.add(key);
                }
                send(ex, 200, "PAYMENT_REFUNDED");
            }
        });
    }

    private void registerInventoryEndpoints() {
        inventoryServer.createContext("/inventory/stock", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String productId = q.getOrDefault("productId", q.getOrDefault("sagaId", "default"));
            InventoryRow row = inventoryRow(productId);
            synchronized (row) {
                send(ex, 200, String.valueOf(row.stockAvailable));
            }
        });

        inventoryServer.createContext("/inventory/reserve", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String productId = q.getOrDefault("productId", sagaId);
            String key = q.getOrDefault("idemKey", "reserve-" + sagaId);
            int qty = Integer.parseInt(q.getOrDefault("qty", "2"));
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            AtomicInteger rem = reserveFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0));
            if (rem.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) {
                send(ex, 503, "INVENTORY_RESERVE_UNAVAILABLE");
                return;
            }
            InventoryRow row = inventoryRow(productId);
            synchronized (row) {
                if (checkIdem && row.processedReserveKeys.contains(key)) {
                    send(ex, 200, "RESERVE_DUPLICATE_IGNORED");
                    return;
                }
                row.stockAvailable -= qty;
                row.stockReserved += qty;
                if (checkIdem) {
                    row.processedReserveKeys.add(key);
                }
                send(ex, 200, "STOCK_RESERVED");
            }
        });

        inventoryServer.createContext("/inventory/commit", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String productId = q.getOrDefault("productId", sagaId);
            String key = q.getOrDefault("idemKey", "invcommit-" + sagaId);
            int qty = Integer.parseInt(q.getOrDefault("qty", "2"));
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            AtomicInteger rem = invCommitFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0));
            if (rem.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) {
                send(ex, 503, "INVENTORY_COMMIT_TRANSIENT_FAILURE");
                return;
            }
            InventoryRow row = inventoryRow(productId);
            synchronized (row) {
                if (checkIdem && row.processedCommitKeys.contains(key)) {
                    send(ex, 200, "COMMIT_DUPLICATE_IGNORED");
                    return;
                }
                row.stockReserved -= qty;
                row.stockSold += qty;
                if (checkIdem) {
                    row.processedCommitKeys.add(key);
                }
                send(ex, 200, "STOCK_SOLD");
            }
        });

        inventoryServer.createContext("/inventory/bg-update", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String productId = q.getOrDefault("productId", q.getOrDefault("sagaId", "default"));
            int delta = Integer.parseInt(q.getOrDefault("delta", "0"));
            InventoryRow row = inventoryRow(productId);
            synchronized (row) {
                row.stockAvailable += delta;
                send(ex, 200, "BG_UPDATED");
            }
        });
    }

    private void registerShippingEndpoints() {
        shippingServer.createContext("/shipping/ship", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String key = q.getOrDefault("idemKey", "ship-" + sagaId);
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            AtomicInteger rem = shipFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0));
            if (rem.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) {
                send(ex, 503, "SHIPPING_TRANSIENT_FAILURE");
                return;
            }
            if (checkIdem && !processedShipKeys.add(key)) {
                send(ex, 200, "SHIP_DUPLICATE_IGNORED");
                return;
            }
            send(ex, 200, "SHIPPED");
        });
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return map;
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return map;
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Override
    public void close() {
        orderServer.stop(0);
        paymentServer.stop(0);
        inventoryServer.stop(0);
        shippingServer.stop(0);
        executor.shutdownNow();
    }
}
