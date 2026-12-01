package com.kodika.kodikalab.agent.app.context;

import com.kodika.kodikalab.teams.studygroup.TeamSearchCriteria;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class TeamSearchContext {
    public static final String CONVERSATION_KEY = "teamSearchConversationId";
    private static final Duration TTL = Duration.ofMinutes(15);
    private static final int LIMIT = 1000;
    private final Clock clock;
    private final Map<Key, Entry> entries = new LinkedHashMap<>();

    public TeamSearchContext() { this(Clock.systemUTC()); }

    TeamSearchContext(Clock clock) { this.clock = clock; }

    public synchronized Optional<TeamSearchCriteria> find(Integer userId, String conversationId) {
        expire();
        Entry entry = entries.get(new Key(userId, conversationId));
        return entry == null ? Optional.empty() : Optional.of(entry.criteria());
    }

    public synchronized TeamSearchCriteria update(Integer userId, String conversationId, String availability,
                                                   String level, List<String> preferences, boolean reset) {
        expire();
        Key key = new Key(userId, conversationId);
        TeamSearchCriteria previous = reset ? null : find(userId, conversationId).orElse(null);
        var criteria = new TeamSearchCriteria(availability != null ? availability : previous == null ? null : previous.availability(),
                level != null ? level : previous == null ? null : previous.level(),
                preferences != null ? preferences : previous == null ? null : previous.preferences());
        if (!criteria.bounded()) throw new IllegalArgumentException("Acota la disponibilidad a 150 caracteres, el nivel a 50 y hasta 5 preferencias de 80 caracteres");
        entries.remove(key);
        while (entries.size() >= LIMIT) entries.remove(entries.keySet().iterator().next());
        entries.put(key, new Entry(criteria, clock.instant().plus(TTL)));
        return criteria;
    }

    private void expire() {
        Instant now = clock.instant();
        entries.values().removeIf(entry -> !now.isBefore(entry.expiresAt()));
    }

    private record Key(Integer userId, String conversationId) { }
    private record Entry(TeamSearchCriteria criteria, Instant expiresAt) { }
}
