package com.kodika.kodikalab.competitions.competitionaccess;

import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competition.Competition;
import com.kodika.kodikalab.competitions.competition.CompetitionAccessType;
import com.kodika.kodikalab.competitions.competition.CompetitionRepository;
import com.kodika.kodikalab.competitions.competition.CompetitionValidationException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class CompetitionAccessServiceImpl implements CompetitionAccessService {
    private static final int MAX_KEY_BYTES = 72;

    private final CompetitionAccessRepository accessRepository;
    private final CompetitionRepository competitionRepository;
    private final CurrentUserResolver currentUserResolver;
    private final StudyGroupService groupService;
    private final GroupMembershipService membershipService;
    private final PasswordEncoder passwordEncoder;
    private final EntityManager entityManager;

    public CompetitionAccessServiceImpl(CompetitionAccessRepository accessRepository,
                                        CompetitionRepository competitionRepository,
                                        CurrentUserResolver currentUserResolver, StudyGroupService groupService,
                                        GroupMembershipService membershipService, PasswordEncoder passwordEncoder,
                                        EntityManager entityManager) {
        this.accessRepository = accessRepository;
        this.competitionRepository = competitionRepository;
        this.currentUserResolver = currentUserResolver;
        this.groupService = groupService;
        this.membershipService = membershipService;
        this.passwordEncoder = passwordEncoder;
        this.entityManager = entityManager;
    }

    // Sin @Transactional: una carrera por la restricción única no debe dejar la transacción marcada para rollback.
    @Override
    public CompetitionAccessResponse grant(Integer competitionId, AccessKeyRequest request) {
        User user = currentUserResolver.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO) {
            throw new ForbiddenException("La cuenta no está activa");
        }
        if (competitionId == null || competitionId <= 0) {
            throw new CompetitionValidationException(Map.of("competitionId", "Debe ser un entero positivo"));
        }
        Competition competition = competitionRepository.findById(competitionId)
                .orElseThrow(() -> new NotFoundException("La competencia no existe"));
        Integer teamId = competition.getGroup().getId();
        var team = groupService.findSummaryById(teamId).orElseThrow(() -> new NotFoundException("El equipo no existe"));
        if (user.getRole() == Role.COACH) {
            if (!user.getId().equals(team.coachUserId())) {
                throw new ForbiddenException("No es el coach responsable de este equipo");
            }
            return new CompetitionAccessResponse(competitionId, true);
        }
        boolean member = membershipService.findMembersByTeamId(teamId).stream().anyMatch(candidate -> candidate != null
                && user.getId().equals(candidate.userId()) && candidate.status() == MembershipStatus.ACTIVO);
        if (!member) {
            throw new ForbiddenException("No pertenece a este equipo");
        }
        if (competition.getAccessType() != CompetitionAccessType.PRIVADO_PASS
                || accessRepository.existsByCompetitionIdAndUserId(competitionId, user.getId())) {
            return new CompetitionAccessResponse(competitionId, true);
        }
        String key = request == null ? null : request.accessKey();
        if (key == null || key.isBlank()) {
            throw new CompetitionValidationException(Map.of("accessKey", "La clave de acceso es obligatoria"));
        }
        if (key.getBytes(StandardCharsets.UTF_8).length > MAX_KEY_BYTES
                || competition.getAccessKey() == null || !passwordEncoder.matches(key, competition.getAccessKey())) {
            throw new ContestKeyInvalidException();
        }
        CompetitionAccess access = new CompetitionAccess();
        access.setCompetition(entityManager.getReference(Competition.class, competitionId));
        access.setUser(entityManager.getReference(User.class, user.getId()));
        access.setGrantedAt(OffsetDateTime.now(ZoneOffset.UTC));
        try {
            accessRepository.saveAndFlush(access);
        } catch (DataIntegrityViolationException exception) {
            // Otra petición concedió el mismo acceso al mismo tiempo: el resultado es el mismo.
        }
        return new CompetitionAccessResponse(competitionId, true);
    }

    @Override
    public void requireAccess(Competition competition, User user) {
        if (competition.getAccessType() != CompetitionAccessType.PRIVADO_PASS || user.getRole() == Role.COACH) {
            return;
        }
        if (!accessRepository.existsByCompetitionIdAndUserId(competition.getId(), user.getId())) {
            throw new ContestKeyRequiredException();
        }
    }

    @Override
    public void requireAccess(Integer competitionId, User user) {
        competitionRepository.findById(competitionId).ifPresent(competition -> requireAccess(competition, user));
    }

    @Override
    public Set<Integer> grantedCompetitionIds(User user) {
        return accessRepository.findCompetitionIdsByUserId(user.getId());
    }
}
