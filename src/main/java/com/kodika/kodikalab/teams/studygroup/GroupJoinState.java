package com.kodika.kodikalab.teams.studygroup;

/** Estado y cupo de un grupo tal como están en la base en este instante. */
public record GroupJoinState(GroupStatus status, Integer maxCapacity) {
}
