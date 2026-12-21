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
 * 4 independent localhost HTTP Microservices (Database-per-Service pattern):
 *   1. OrderService     — T1_create_order / C1_cancel_order (Compensatable)
 *   2. PaymentService   — T2_process_payment / C2_refund_payment (Compensatable + Idempotency store)
 *   3. InventoryService — T3_reserve_inventory_pivot / commit (Pivot)
 *   4. ShippingService  — T4_ship_order_commit / retry_shipping (Retriable)
 *
 * Supports concurrent multi-saga execution keyed by sagaId on the same 4 running HTTP servers.
 */
public final class MicroserviceCluster implements AutoCloseable {

    public static final class PaymentRow {
        public int userBalance;
        public int heldFunds;
        public int paidFunds;
        public final Set<String> processedPayKeys = ConcurrentHashMap.newKeySet();
        public final Set<String> processedRefundKeys = ConcurrentHashMap.newKeySet();
        public int dupIgnored;

        public PaymentRow(int initialFunds) {
            this.userBalance = initialFunds;
        }
    }

    public static final class InventoryRow {
        public int stockAvailable;
        public int stockReserved;
        public int stockSold;

        public InventoryRow(int initialStock) {
            this.stockAvailable = initialStock;
        }
    }

    private final HttpServer orderServer;
    private final HttpServer paymentServer;
    private final HttpServer inventoryServer;
    private final HttpServer shippingServer;
    private final ExecutorService executor;

    // Database-per-service isolated local stores keyed by sagaId
    private final Map<String, String> orderDb = new ConcurrentHashMap<>();
    private final Map<String, PaymentRow> paymentDb = new ConcurrentHashMap<>();
    private final Map<String, InventoryRow> inventoryDb = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> shipFailuresBySaga = new ConcurrentHashMap<>();
    private final Map<String, Boolean> semanticLockDb = new ConcurrentHashMap<>();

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
        shipFailuresBySaga.put(sagaId, new AtomicInteger(0));
        semanticLockDb.put(sagaId, Boolean.FALSE);
    }

    public void setTransientShipFailures(String sagaId, int count) {
        shipFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0)).set(count);
    }

    public PaymentRow paymentRow(String sagaId) {
        return paymentDb.computeIfAbsent(sagaId, k -> new PaymentRow(defaultInitialFunds));
    }

    public InventoryRow inventoryRow(String sagaId) {
        return inventoryDb.computeIfAbsent(sagaId, k -> new InventoryRow(defaultInitialStock));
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
        // Semantic Lock endpoint hosted by Coordinator/Order service for realistic HTTP lock overhead
        orderServer.createContext("/lock/acquire", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            semanticLockDb.put(sagaId, Boolean.TRUE);
            send(ex, 200, "LOCK_ACQUIRED");
        });
        orderServer.createContext("/lock/release", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            semanticLockDb.put(sagaId, Boolean.FALSE);
            send(ex, 200, "LOCK_RELEASED");
        });
        // v1.2.0 Parallel Fork-Join branch & generalized N-step activity endpoint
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
        paymentServer.createContext("/payment/charge", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String key = q.getOrDefault("idemKey", "pay-" + sagaId);
            int amount = Integer.parseInt(q.getOrDefault("amount", "30"));
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            PaymentRow row = paymentRow(sagaId);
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
            int amount = Integer.parseInt(q.getOrDefault("amount", "30"));
            PaymentRow row = paymentRow(sagaId);
            synchronized (row) {
                row.heldFunds -= amount;
                row.paidFunds += amount;
                send(ex, 200, "PAYMENT_CAPTURED");
            }
        });

        paymentServer.createContext("/payment/refund", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            String key = q.getOrDefault("idemKey", "refund-" + sagaId);
            int amount = Integer.parseInt(q.getOrDefault("amount", "30"));
            boolean checkIdem = Boolean.parseBoolean(q.getOrDefault("idempotent", "true"));

            PaymentRow row = paymentRow(sagaId);
            synchronized (row) {
                if (checkIdem && row.processedRefundKeys.contains(key)) {
                    row.dupIgnored++;
                    send(ex, 200, "DUPLICATE_IGNORED");
                    return;
                }
                int refundAmt = checkIdem ? row.heldFunds : amount;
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
        inventoryServer.createContext("/inventory/reserve", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            int qty = Integer.parseInt(q.getOrDefault("qty", "2"));
            InventoryRow row = inventoryRow(sagaId);
            synchronized (row) {
                row.stockAvailable -= qty;
                row.stockReserved += qty;
                send(ex, 200, "STOCK_RESERVED");
            }
        });

        inventoryServer.createContext("/inventory/commit", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            int qty = Integer.parseInt(q.getOrDefault("qty", "2"));
            InventoryRow row = inventoryRow(sagaId);
            synchronized (row) {
                row.stockReserved -= qty;
                row.stockSold += qty;
                send(ex, 200, "STOCK_SOLD");
            }
        });

        inventoryServer.createContext("/inventory/bg-update", ex -> {
            Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
            String sagaId = q.getOrDefault("sagaId", "default");
            int delta = Integer.parseInt(q.getOrDefault("delta", "0"));
            InventoryRow row = inventoryRow(sagaId);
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
            AtomicInteger rem = shipFailuresBySaga.computeIfAbsent(sagaId, k -> new AtomicInteger(0));
            if (rem.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) {
                send(ex, 503, "SHIPPING_TRANSIENT_FAILURE");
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
