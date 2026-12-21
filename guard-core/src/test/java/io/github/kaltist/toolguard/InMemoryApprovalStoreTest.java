package io.github.kaltist.toolguard;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryApprovalStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-21T03:00:00Z");

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock(NOW);
    private final InMemoryApprovalStore store = new InMemoryApprovalStore(clock, Duration.ofMinutes(10));

    private static ToolInvocation invocation(String user, String tool, String args) {
        return new ToolInvocation(tool, args, "{}", new GuardContext(user, Set.of("user"), "t"), Map.of());
    }

    private ApprovalRecord pending(ToolInvocation invocation, Instant now, Instant expiresAt) {
        return ApprovalRecord.pending(invocation, "write", "danger-level", now, expiresAt);
    }

    @Test
    void duplicateRequestsReuseThePendingRecord() {
        ToolInvocation inv = invocation("u1", "refund", "{\"orderId\":1}");
        ApprovalRecord first = store.request(pending(inv, NOW, NOW.plusSeconds(600)));
        ApprovalRecord second = store.request(pending(inv, NOW, NOW.plusSeconds(600)));
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(store.list()).hasSize(1);
    }

    @Test
    void differentArgumentsGetDifferentApprovals() {
        ApprovalRecord a = store.request(pending(invocation("u1", "refund", "{\"orderId\":1}"), NOW, NOW.plusSeconds(600)));
        ApprovalRecord b = store.request(pending(invocation("u1", "refund", "{\"orderId\":2}"), NOW, NOW.plusSeconds(600)));
        assertThat(a.id()).isNotEqualTo(b.id());
        assertThat(store.list()).hasSize(2);
    }

    @Test
    void approveThenConsumeTransitionsThroughStates() {
        ApprovalRecord rec = store.request(pending(invocation("u1", "refund", "{}"), NOW, NOW.plusSeconds(600)));
        ApprovalRecord approved = store.approve(rec.id(), "admin");
        assertThat(approved.status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.decidedBy()).isEqualTo("admin");
        assertThat(store.consume(rec.id())).isPresent();
        assertThat(store.get(rec.id()).status()).isEqualTo(ApprovalStatus.CONSUMED);
    }

    @Test
    void consumeIsSingleUse() {
        ApprovalRecord rec = store.request(pending(invocation("u1", "refund", "{}"), NOW, NOW.plusSeconds(600)));
        store.approve(rec.id(), "admin");
        assertThat(store.consume(rec.id())).isPresent();
        assertThat(store.consume(rec.id())).isEmpty();
    }

    @Test
    void cannotApproveTwice() {
        ApprovalRecord rec = store.request(pending(invocation("u1", "refund", "{}"), NOW, NOW.plusSeconds(600)));
        store.approve(rec.id(), "admin");
        assertThatThrownBy(() -> store.approve(rec.id(), "admin")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectThenReuseFindsNothing() {
        ToolInvocation inv = invocation("u1", "refund", "{}");
        ApprovalRecord rec = store.request(pending(inv, NOW, NOW.plusSeconds(600)));
        store.reject(rec.id(), "admin");
        assertThat(store.findReusable(inv)).isEmpty();
        assertThat(store.get(rec.id()).status()).isEqualTo(ApprovalStatus.REJECTED);
    }

    @Test
    void expiredPendingApprovalsBecomeExpiredAndAreNotReusable() {
        ToolInvocation inv = invocation("u1", "refund", "{}");
        ApprovalRecord rec = store.request(pending(inv, NOW, NOW.plusSeconds(60)));
        clock.now = NOW.plusSeconds(61);
        assertThat(store.findReusable(inv)).isEmpty();
        assertThat(store.get(rec.id()).status()).isEqualTo(ApprovalStatus.EXPIRED);
        assertThatThrownBy(() -> store.approve(rec.id(), "admin")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void approvalsAreScopedToUser() {
        ApprovalRecord rec = store.request(pending(invocation("u1", "refund", "{}"), NOW, NOW.plusSeconds(600)));
        store.approve(rec.id(), "admin");
        assertThat(store.findReusable(invocation("u2", "refund", "{}"))).isEmpty();
        assertThat(store.findReusable(invocation("u1", "refund", "{}"))).isPresent();
    }
}
