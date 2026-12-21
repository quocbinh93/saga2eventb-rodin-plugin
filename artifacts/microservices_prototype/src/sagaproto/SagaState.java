package sagaproto;

import java.util.Objects;

/**
 * Abstract state snapshot α(σ) mapping runtime Microservices + Orchestrator state
 * 1-to-1 onto the Event-B M3 (Saga_AsyncMessaging) state variables.
 */
public final class SagaState {

    public enum Status {
        INIT, PENDING, COMMITTED, COMPENSATING, ABORTED
    }

    public final Status status;
    public final int userBalance;
    public final int heldFunds;
    public final int paidFunds;
    public final int stockAvailable;
    public final int stockReserved;
    public final int stockSold;
    public final int step;
    public final boolean isComp;
    public final int retryCount;
    public final boolean semLock;
    public final boolean bgLock;
    public final int concurrentTxCount;
    public final boolean payReqInQueue;
    public final boolean payProcessed;
    public final boolean compReqInQueue;
    public final boolean compProcessed;
    public final int dupMsgIgnored;

    // v1.2.0 generalized extensions (Discrete Logical Timeout + 2-Branch Parallel Fork-Join + N-step)
    public final boolean timeoutEnabled;
    public final int elapsedTime;
    public final boolean parallelEnabled;
    public final boolean parADone;
    public final boolean parBDone;

    public SagaState(
            Status status,
            int userBalance,
            int heldFunds,
            int paidFunds,
            int stockAvailable,
            int stockReserved,
            int stockSold,
            int step,
            boolean isComp,
            int retryCount,
            boolean semLock,
            boolean bgLock,
            int concurrentTxCount,
            boolean payReqInQueue,
            boolean payProcessed,
            boolean compReqInQueue,
            boolean compProcessed,
            int dupMsgIgnored) {
        this(status, userBalance, heldFunds, paidFunds, stockAvailable, stockReserved, stockSold,
                step, isComp, retryCount, semLock, bgLock, concurrentTxCount,
                payReqInQueue, payProcessed, compReqInQueue, compProcessed, dupMsgIgnored,
                false, 0, false, false, false);
    }

    public SagaState(
            Status status,
            int userBalance,
            int heldFunds,
            int paidFunds,
            int stockAvailable,
            int stockReserved,
            int stockSold,
            int step,
            boolean isComp,
            int retryCount,
            boolean semLock,
            boolean bgLock,
            int concurrentTxCount,
            boolean payReqInQueue,
            boolean payProcessed,
            boolean compReqInQueue,
            boolean compProcessed,
            int dupMsgIgnored,
            boolean timeoutEnabled,
            int elapsedTime,
            boolean parallelEnabled,
            boolean parADone,
            boolean parBDone) {
        this.status = status;
        this.userBalance = userBalance;
        this.heldFunds = heldFunds;
        this.paidFunds = paidFunds;
        this.stockAvailable = stockAvailable;
        this.stockReserved = stockReserved;
        this.stockSold = stockSold;
        this.step = step;
        this.isComp = isComp;
        this.retryCount = retryCount;
        this.semLock = semLock;
        this.bgLock = bgLock;
        this.concurrentTxCount = concurrentTxCount;
        this.payReqInQueue = payReqInQueue;
        this.payProcessed = payProcessed;
        this.compReqInQueue = compReqInQueue;
        this.compProcessed = compProcessed;
        this.dupMsgIgnored = dupMsgIgnored;
        this.timeoutEnabled = timeoutEnabled;
        this.elapsedTime = elapsedTime;
        this.parallelEnabled = parallelEnabled;
        this.parADone = parADone;
        this.parBDone = parBDone;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SagaState other)) return false;
        return userBalance == other.userBalance
                && heldFunds == other.heldFunds
                && paidFunds == other.paidFunds
                && stockAvailable == other.stockAvailable
                && stockReserved == other.stockReserved
                && stockSold == other.stockSold
                && step == other.step
                && isComp == other.isComp
                && retryCount == other.retryCount
                && semLock == other.semLock
                && bgLock == other.bgLock
                && concurrentTxCount == other.concurrentTxCount
                && payReqInQueue == other.payReqInQueue
                && payProcessed == other.payProcessed
                && compReqInQueue == other.compReqInQueue
                && compProcessed == other.compProcessed
                && dupMsgIgnored == other.dupMsgIgnored
                && timeoutEnabled == other.timeoutEnabled
                && elapsedTime == other.elapsedTime
                && parallelEnabled == other.parallelEnabled
                && parADone == other.parADone
                && parBDone == other.parBDone
                && status == other.status;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                status, userBalance, heldFunds, paidFunds,
                stockAvailable, stockReserved, stockSold,
                step, isComp, retryCount, semLock, bgLock,
                concurrentTxCount, payReqInQueue, payProcessed,
                compReqInQueue, compProcessed, dupMsgIgnored,
                timeoutEnabled, elapsedTime, parallelEnabled, parADone, parBDone);
    }

    @Override
    public String toString() {
        return "SagaState{status=" + status
                + ", step=" + step
                + ", comp=" + isComp
                + ", funds=(" + userBalance + "/" + heldFunds + "/" + paidFunds + ")"
                + ", stock=(" + stockAvailable + "/" + stockReserved + "/" + stockSold + ")"
                + ", retry=" + retryCount
                + ", locks=(sem=" + semLock + ",bg=" + bgLock + ",bgTx=" + concurrentTxCount + ")"
                + ", msg=(payQ=" + payReqInQueue + ",payDone=" + payProcessed
                + ",compQ=" + compReqInQueue + ",compDone=" + compProcessed
                + ",dupIgn=" + dupMsgIgnored + ")}";
    }
}
