package com.kodika.kodikalab.agent.app.context;

import static org.assertj.core.api.Assertions.*;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.*;
import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import java.time.*;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PendingActionStoreTests {
    private final MutableClock clock = new MutableClock();
    private final PendingActionStore store = new PendingActionStore(clock);
    private Entry ready(String conversation) {
        var draft = store.edit(1, conversation, Type.JOIN_GROUP, Map.of("groupName", "A"));
        return store.ready(draft, new Join(12), "Ingresar a A");
    }

    @Test void unchangedProposalRetainsItsIdAndDeadline() {
        Entry entry = ready("c"); clock.now = clock.now.plusSeconds(60);
        Entry same = store.edit(1, "c", Type.JOIN_GROUP, Map.of());
        assertThat(same.id()).isEqualTo(entry.id());
        assertThat(same.expiresAt()).isEqualTo(entry.expiresAt());
    }

    @Test void correctionsInvalidateThePreviousConfirmation() {
        Entry old = ready("c");
        Entry next = store.edit(1, "c", Type.JOIN_GROUP, Map.of("groupName", "B"));
        assertThat(next.id()).isNotEqualTo(old.id());
        assertThatThrownBy(() -> store.claim(1,"c",old.id())).isInstanceOf(ConflictException.class);
    }

    @Test void usersAndConversationsAreIsolated() {
        Entry entry = ready("c");
        assertThat(store.active(2, "c")).isEmpty();
        assertThat(store.active(1, "other")).isEmpty();
        assertThatThrownBy(() -> store.claim(2,"c",entry.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> store.claim(1,"other",entry.id())).isInstanceOf(NotFoundException.class);
    }

    @Test void proposalExpiresWithoutRenewalOnRead() {
        Entry entry = ready("c"); clock.now = clock.now.plusSeconds(299);
        assertThat(store.active(1,"c")).isPresent(); clock.now = clock.now.plusSeconds(1);
        assertThatThrownBy(() -> store.claim(1,"c",entry.id())).isInstanceOf(ConflictException.class);
    }

    @Test void cancellationAndIncompleteDraftCannotExecute() {
        Entry entry = ready("c"); store.reject(1,"c",entry.id());
        assertThatThrownBy(() -> store.claim(1,"c",entry.id())).isInstanceOf(ConflictException.class);
        Entry draft = store.edit(1,"c",Type.CREATE_GROUP,Map.of("name","B"));
        assertThatThrownBy(() -> store.claim(1,"c",draft.id())).isInstanceOf(ConflictException.class);
    }

    @Test void onlyOneConcurrentConfirmationCanClaimTheAction() throws Exception {
        Entry entry = ready("c"); AtomicInteger won = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch start = new CountDownLatch(1);
            var tasks = java.util.stream.IntStream.range(0,20).mapToObj(i -> executor.submit(() -> {
                start.await();
                try { store.claim(1,"c",entry.id()); won.incrementAndGet(); } catch (ConflictException expected) { }
                return null;
            })).toList();
            start.countDown(); for (var task : tasks) task.get(5, TimeUnit.SECONDS);
        }
        assertThat(won.get()).isEqualTo(1);
        assertThatThrownBy(() -> store.reject(1,"c",entry.id())).isInstanceOf(ConflictException.class);
    }

    @Test void successfulRetriesReturnTheStoredResponseForFifteenMinutes() {
        Entry entry = ready("c"); Entry claimed = store.claim(1,"c",entry.id());
        var response = new AgentResponse("c","actions","Guardado",null,null,null,null,null,null,null);
        store.finish(claimed, State.EXECUTED, response);
        assertThat(store.claim(1,"c",entry.id()).result()).isSameAs(response);
        clock.now = clock.now.plusSeconds(900);
        assertThatThrownBy(() -> store.claim(1,"c",entry.id())).isInstanceOf(ConflictException.class);
    }

    @Test void unknownResultBlocksAutomaticReplacementAndRestartDoesNotReconstruct() {
        Entry entry = ready("c"); Entry claimed = store.claim(1,"c",entry.id());
        store.finish(claimed,State.UNKNOWN,null);
        assertThatThrownBy(() -> store.edit(1,"c",Type.CREATE_GROUP,Map.of())).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> new PendingActionStore(clock).claim(1,"c",entry.id())).isInstanceOf(ConflictException.class);
    }

    @Test void capacityIsBoundedAndExpiredRecordsAreReclaimed() {
        for (int i=0;i<1000;i++) store.edit(1,"c"+i,Type.JOIN_GROUP,Map.of());
        assertThatThrownBy(() -> store.edit(1,"overflow",Type.JOIN_GROUP,Map.of())).isInstanceOf(ServiceUnavailableException.class);
        clock.now = clock.now.plusSeconds(300);
        assertThat(store.edit(1,"fresh",Type.JOIN_GROUP,Map.of())).isNotNull();
    }

    private static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
}
