package br.com.capitulando.controller;

import br.com.capitulando.service.WorldService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import java.util.*;

@RestController
@RequestMapping("/world/{kind}")
public class WorldController {
    private final WorldService service;

    public WorldController(WorldService service) {
        this.service = service;
    }

    @GetMapping
    public List<Map<String, Object>> list(@PathVariable String kind, @RequestParam(required = false) UUID storyId,
            @AuthenticationPrincipal Jwt jwt) {
        return service.list(kind, id(jwt), storyId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable String kind, @RequestBody JsonNode data,
            @AuthenticationPrincipal Jwt jwt) {
        return service.save(kind, id(jwt), null, data);
    }

    @PutMapping("/{recordId}")
    public Map<String, Object> update(@PathVariable String kind, @PathVariable UUID recordId,
            @RequestBody JsonNode data, @AuthenticationPrincipal Jwt jwt) {
        return service.save(kind, id(jwt), recordId, data);
    }

    @DeleteMapping("/{recordId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String kind, @PathVariable UUID recordId, @AuthenticationPrincipal Jwt jwt) {
        service.delete(kind, id(jwt), recordId);
    }

    private UUID id(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
