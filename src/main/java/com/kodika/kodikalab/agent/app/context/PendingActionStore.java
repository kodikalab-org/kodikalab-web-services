package com.kodika.kodikalab.agent.app.context;

import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import com.kodika.kodikalab.competitions.officialresult.dto.OfficialResultRequest;
import com.kodika.kodikalab.teams.studygroup.CreateStudyGroupRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class PendingActionStore {
    public static final String CONVERSATION_KEY = "actionConversationId";
    private static final Duration PROPOSAL_TTL = Duration.ofMinutes(5);
    private static final Duration RESULT_TTL = Duration.ofMinutes(15);
    private static final int LIMIT = 1000;
    public enum Type { JOIN_GROUP, CREATE_GROUP, OFFICIAL_RESULT }
    public enum State { INCOMPLETE, PENDING, EXECUTING, EXECUTED, CANCELLED, FAILED, UNKNOWN }
    public sealed interface Operation permits Join, Create, Official { }
    public record Join(Integer groupId) implements Operation { }
    public record Create(CreateStudyGroupRequest request) implements Operation { }
    public record Official(Integer competitionId, OfficialResultRequest request) implements Operation { }
    public record Entry(String id, Integer userId, String conversationId, Type type, Map<String, Object> fields,
                        Operation operation, String summary, Instant createdAt, Instant expiresAt,
                        State state, AgentResponse result) {
        public Entry { fields = Map.copyOf(fields); }
    }
    private final Map<String, Entry> entries = new HashMap<>();
    /** Options offered for a draft: entry id, then option message, then the data that option adds. */
    private final Map<String, Map<String, Map<String, Object>>> offers = new HashMap<>();
    public record Selection(Type type, Map<String, Object> changes) { }
    private final Clock clock;

    public PendingActionStore() { this(Clock.systemUTC()); }
    PendingActionStore(Clock clock) { this.clock = clock; }

    public synchronized Optional<Entry> active(Integer userId, String conversationId) {
        clean();
        return entries.values().stream().filter(e -> e.userId().equals(userId)
                && e.conversationId().equals(conversationId) && (e.state() == State.INCOMPLETE || e.state() == State.PENDING
                || e.state() == State.EXECUTING || e.state() == State.UNKNOWN)).findFirst();
    }

    /** Replaces the options of a draft; an empty map removes them. */
    public synchronized void offer(Entry draft, Map<String, Map<String, Object>> options) {
        if (options.isEmpty()) offers.remove(draft.id());
        else offers.put(draft.id(), Map.copyOf(options));
    }

    /** The option of the current draft of this person and conversation whose message is exactly this text. */
    public synchronized Optional<Selection> selection(Integer userId, String conversationId, String message) {
        return active(userId, conversationId)
                .filter(e -> e.state() == State.INCOMPLETE || e.state() == State.PENDING)
                .flatMap(e -> Optional.ofNullable(offers.getOrDefault(e.id(), Map.of()).get(message.strip()))
                        .map(changes -> new Selection(e.type(), changes)));
    }

    public synchronized Entry edit(Integer userId, String conversationId, Type type, Map<String, Object> changes) {
        return edit(userId, conversationId, type, changes, false);
    }

    public synchronized Entry edit(Integer userId, String conversationId, Type type, Map<String, Object> changes, boolean reset) {
        Entry previous = active(userId, conversationId).orElse(null);
        if (previous != null && (previous.state() == State.EXECUTING || previous.state() == State.UNKNOWN)) {
            throw new ConflictException("La operación está en ejecución o su resultado requiere comprobación; no la repitas");
        }
        Map<String, Object> fields = new HashMap<>();
        if (previous != null && previous.type() == type && !reset) fields.putAll(previous.fields());
        fields.putAll(changes);
        if (previous != null && previous.type() == type && !reset && previous.fields().equals(fields)) return previous;
        if (entries.size() >= LIMIT) throw new ServiceUnavailableException("Hay demasiadas propuestas activas; intenta más tarde");
        if (previous != null) replace(previous, State.CANCELLED, null, RESULT_TTL);
        Instant now = clock.instant();
        Entry entry = new Entry(UUID.randomUUID().toString(), userId, conversationId, type, fields, null, "",
                now, now.plus(PROPOSAL_TTL), State.INCOMPLETE, null);
        entries.put(entry.id(), entry);
        return entry;
    }

    public synchronized Entry ready(Entry draft, Operation operation, String summary) {
        Entry current = require(draft.userId(), draft.conversationId(), draft.id());
        if (current.state() != State.INCOMPLETE && current.state() != State.PENDING) throw unavailable();
        if (current.state() == State.PENDING && (!operation.equals(current.operation()) || !summary.equals(current.summary()))) {
            replace(current, State.CANCELLED, null, RESULT_TTL);
            throw new ConflictException("La propuesta cambió; vuelve a prepararla antes de confirmar");
        }
        Entry ready = new Entry(current.id(), current.userId(), current.conversationId(), current.type(), current.fields(),
                operation, summary, current.createdAt(), current.expiresAt(), State.PENDING, null);
        entries.put(ready.id(), ready);
        offers.remove(ready.id());
        return ready;
    }

    public synchronized Entry claim(Integer userId, String conversationId, String id) {
        Entry entry = require(userId, conversationId, id);
        if (entry.state() == State.EXECUTED) return entry;
        if (entry.state() != State.PENDING) throw unavailable();
        return replace(entry, State.EXECUTING, null, RESULT_TTL);
    }

    public synchronized Entry reject(Integer userId, String conversationId, String id) {
        Entry entry = require(userId, conversationId, id);
        if (entry.state() != State.PENDING && entry.state() != State.INCOMPLETE) throw unavailable();
        return replace(entry, State.CANCELLED, null, RESULT_TTL);
    }

    public synchronized void finish(Entry claimed, State state, AgentResponse result) {
        Entry current = entries.get(claimed.id());
        if (current == null || current.state() != State.EXECUTING) throw unavailable();
        replace(current, state, result, RESULT_TTL);
    }

    private Entry require(Integer userId, String conversationId, String id) {
        clean();
        Entry entry = entries.get(id);
        if (entry == null) throw unavailable();
        if (!entry.userId().equals(userId) || !entry.conversationId().equals(conversationId)) {
            throw new NotFoundException("La acción no existe en esta conversación");
        }
        return entry;
    }

    private Entry replace(Entry e, State state, AgentResponse result, Duration ttl) {
        Entry updated = new Entry(e.id(), e.userId(), e.conversationId(), e.type(), e.fields(), e.operation(), e.summary(),
                e.createdAt(), clock.instant().plus(ttl), state, result);
        entries.put(e.id(), updated);
        return updated;
    }

    private void clean() {
        entries.values().removeIf(e -> e.state() != State.EXECUTING && !clock.instant().isBefore(e.expiresAt()));
        offers.keySet().retainAll(entries.keySet());
    }

    private static ConflictException unavailable() {
        return new ConflictException("La acción venció, fue sustituida, ya se procesó o no está disponible; no se ejecutó nuevamente");
    }
}
