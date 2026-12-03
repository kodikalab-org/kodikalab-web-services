package com.kodika.kodikalab.teams;

import com.kodika.kodikalab.teams.grouphub.GroupHubService;
import com.kodika.kodikalab.teams.grouphub.GroupMemberResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/teams")
@Tag(name = "Equipos", description = "Hub del grupo: integrantes con su ranking.")
public class GroupHubController {

    private final GroupHubService groupHubService;

    public GroupHubController(GroupHubService groupHubService) {
        this.groupHubService = groupHubService;
    }

    // Hub - Integrantes activos con ranking, para el coach responsable y los integrantes ACTIVO
    @GetMapping("/{id}/members")
    public ResponseEntity<List<GroupMemberResponse>> getMembers(@PathVariable("id") Integer groupId) {
        return ResponseEntity.ok(groupHubService.getMembers(groupId));
    }
}
