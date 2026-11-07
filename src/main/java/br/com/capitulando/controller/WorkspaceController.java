package br.com.capitulando.controller;

import br.com.capitulando.service.WorkspaceService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/workspace")
public class WorkspaceController {
    private final WorkspaceService service;

    public WorkspaceController(WorkspaceService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, WorkspaceService.Document> read(@AuthenticationPrincipal Jwt jwt) {
        return service.read(UUID.fromString(jwt.getSubject()));
    }

    @PutMapping("/{section}")
    public WorkspaceService.Document save(@AuthenticationPrincipal Jwt jwt,
            @PathVariable String section, @RequestBody WorkspaceService.Document input) {
        return service.save(UUID.fromString(jwt.getSubject()), section, input);
    }
}
