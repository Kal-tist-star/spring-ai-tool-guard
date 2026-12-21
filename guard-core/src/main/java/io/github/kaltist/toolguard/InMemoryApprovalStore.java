package io.github.kaltist.toolguard;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe in-memory approval store. Approvals expire after {@code ttl}.
 */
public final class InMemoryApprovalStore implements ApprovalStore {

    private final Map<String, ApprovalRecord> records = new ConcurrentHashMap<>();
    private final Clock clock;
    private final java.time.Duration ttl;

    public InMemoryApprovalStore() {
        this(Clock.systemUTC(), java.time.Duration.ofMinutes(10));
    }

    public InMemoryApprovalStore(Clock clock, java.time.Duration ttl) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.ttl = ttl == null ? java.time.Duration.ofMinutes(10) : ttl;
    }

    @Override
    public synchronized ApprovalRecord request(ApprovalRecord record) {
        expireNow();
        for (ApprovalRecord existing : records.values()) {
            if ((existing.status() == ApprovalStatus.PENDING || existing.status() == ApprovalStatus.APPROVED)
                    && existing.matches(invocationOf(record))) {
                return existing;
            }
        }
        records.put(record.id(), record);
        return record;
    }

    private ToolInvocation invocationOf(ApprovalRecord record) {
        return new ToolInvocation(record.toolName(), record.argumentsJson(), "",
                new GuardContext(record.userId(), java.util.Set.of(), ""), Map.of());
    }

    @Override
    public synchronized Optional<ApprovalRecord> findReusable(ToolInvocation invocation) {
        expireNow();
        for (ApprovalRecord record : records.values()) {
            if (record.matches(invocation)
                    && (record.status() == ApprovalStatus.PENDING || record.status() == ApprovalStatus.APPROVED)) {
                return Optional.of(record);
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized ApprovalRecord approve(String approvalId, String actor) {
        expireNow();
        ApprovalRecord record = require(approvalId);
        if (record.status() != ApprovalStatus.PENDING) {
            throw new IllegalStateException("approval " + approvalId + " is " + record.status() + ", not PENDING");
        }
        ApprovalRecord approved = record.approve(actor, clock.instant());
        records.put(approvalId, approved);
        return approved;
    }

    @Override
    public synchronized ApprovalRecord reject(String approvalId, String actor) {
        expireNow();
        ApprovalRecord record = require(approvalId);
        if (record.status() != ApprovalStatus.PENDING) {
            throw new IllegalStateException("approval " + approvalId + " is " + record.status() + ", not PENDING");
        }
        ApprovalRecord rejected = record.reject(actor, clock.instant());
        records.put(approvalId, rejected);
        return rejected;
    }

    @Override
    public synchronized Optional<ApprovalRecord> consume(String approvalId) {
        expireNow();
        ApprovalRecord record = records.get(approvalId);
        if (record == null || record.status() != ApprovalStatus.APPROVED) {
            return Optional.empty();
        }
        ApprovalRecord consumed = record.consume(clock.instant());
        records.put(approvalId, consumed);
        return Optional.of(consumed);
    }

    @Override
    public synchronized List<ApprovalRecord> list() {
        expireNow();
        List<ApprovalRecord> result = new ArrayList<>(records.values());
        result.sort(Comparator.comparing(ApprovalRecord::createdAt).reversed());
        return List.copyOf(result);
    }

    public ApprovalRecord get(String approvalId) {
        expireNow();
        return records.get(approvalId);
    }

    private ApprovalRecord require(String approvalId) {
        ApprovalRecord record = records.get(approvalId);
        if (record == null) {
            throw new IllegalArgumentException("unknown approval: " + approvalId);
        }
        return record;
    }

    private void expireNow() {
        Instant now = clock.instant();
        for (Map.Entry<String, ApprovalRecord> entry : records.entrySet()) {
            ApprovalRecord record = entry.getValue();
            if (record.status() == ApprovalStatus.PENDING && record.isExpiredAt(now)) {
                entry.setValue(record.expire());
            }
        }
    }
}
