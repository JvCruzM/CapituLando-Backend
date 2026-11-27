package br.com.capitulando.service;

import br.com.capitulando.model.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.Session;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;

final class RelationalCollections {
    private final EntityManager em;
    private final ObjectMapper mapper;

    RelationalCollections(EntityManager em, ObjectMapper mapper) {
        this.em = em;
        this.mapper = mapper;
    }

    static boolean supports(String section) {
        return Set.of("ideas", "goals").contains(section);
    }

    long revision(UUID owner, String section) {
        var row = em.find(CollectionRevision.class, owner + ":" + section);
        return row == null ? 0 : row.getRevision();
    }

    private List<?> rows(UUID owner, String section) {
        String type = section.equals("ideas") ? "Idea" : "Goal";
        return em.createQuery("select e from " + type
                + " e where e.profile.id=:owner order by e.sortOrder,e.createdAt,e.id")
                .setParameter("owner", owner).getResultList();
    }

    private String clientId(Object row) {
        return row instanceof Idea idea ? idea.getClientId() : ((Goal) row).getClientId();
    }

    WorkspaceService.Document read(UUID owner, String section) {
        var value = mapper.createArrayNode();
        for (Object row : rows(owner, section)) {
            ObjectNode item = mapper.createObjectNode();
            item.put("id", clientId(row));
            Story story;
            if (row instanceof Idea idea) {
                story = idea.getStory();
                item.put("content", idea.getContent());
                if (idea.getCategory() != null)
                    item.put("category", idea.getCategory());
                if (idea.getCreatedAt() != null)
                    item.put("createdAt", idea.getCreatedAt().toString());
            } else {
                var goal = (Goal) row;
                story = goal.getStory();
                item.put("title", goal.getTitle());
                item.put("unit", goal.getUnit());
                item.put("current", goal.getCurrentValue());
                item.put("target", goal.getTargetValue());
                item.put("completed", goal.getCompleted() != null ? goal.getCompleted()
                        : goal.getCurrentValue() >= goal.getTargetValue());
            }
            if (story != null)
                item.put("projectId", story.getId().toString());
            value.add(item);
        }
        return new WorkspaceService.Document(revision(owner, section), value);
    }

    private void suppressTriggers(boolean enabled) {
        var session = em.unwrap(Session.class);
        if (session != null && session.doReturningWork(
                connection -> connection.getMetaData().getDatabaseProductName().equals("PostgreSQL"))) {
            em.createNativeQuery("select set_config('capitulando.collection_write',:value,true)")
                    .setParameter("value", enabled ? "on" : "off").getSingleResult();
        }
    }

    WorkspaceService.Document write(UUID owner, String section, WorkspaceService.Document input) {
        var revision = em.find(CollectionRevision.class, owner + ":" + section);
        if (revision == null) {
            revision = new CollectionRevision();
            revision.setId(owner + ":" + section);
            revision.setProfileId(owner);
            revision.setSection(section);
            em.persist(revision);
            em.flush();
        } else {
            em.refresh(revision, LockModeType.PESSIMISTIC_WRITE);
        }
        if (revision.getRevision() != input.revision())
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Os dados mudaram em outra sessão. Atualize antes de salvar.");

        suppressTriggers(true);
        var existing = new HashMap<String, Object>();
        for (Object row : rows(owner, section))
            existing.put(clientId(row), row);
        Profile profile = em.find(Profile.class, owner);
        int position = 0;
        for (JsonNode item : input.value()) {
            String id = item.path("id").asString();
            Object row = existing.remove(id);
            boolean fresh = row == null;
            Story story = item.hasNonNull("projectId")
                    ? em.find(Story.class, UUID.fromString(item.path("projectId").asString()))
                    : null;
            if (section.equals("ideas")) {
                Idea idea = row == null ? new Idea() : (Idea) row;
                idea.setProfile(profile);
                idea.setClientId(id);
                idea.setStory(story);
                idea.setContent(item.path("content").asString());
                idea.setCategory(item.hasNonNull("category") ? item.path("category").asString() : null);
                idea.setSortOrder(position++);
                if (fresh && item.hasNonNull("createdAt")) {
                    try {
                        idea.setCreatedAt(Instant.parse(item.path("createdAt").asString()));
                    } catch (RuntimeException ignored) {
                    }
                }
                row = idea;
            } else {
                Goal goal = row == null ? new Goal() : (Goal) row;
                goal.setProfile(profile);
                goal.setClientId(id);
                goal.setStory(story);
                goal.setTitle(item.path("title").asString());
                goal.setUnit(item.path("unit").asString());
                goal.setCurrentValue(item.path("current").asInt());
                goal.setTargetValue(item.path("target").asInt());
                goal.setCompleted(item.hasNonNull("completed") ? item.path("completed").asBoolean() : null);
                goal.setSortOrder(position++);
                row = goal;
            }
            if (fresh)
                em.persist(row);
        }
        for (Object row : existing.values())
            em.remove(row);
        em.flush();
        revision.setRevision(input.revision() + 1);
        em.flush();
        suppressTriggers(false);
        return read(owner, section);
    }
}
