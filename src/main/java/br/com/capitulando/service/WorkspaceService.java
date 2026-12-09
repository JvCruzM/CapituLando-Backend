package br.com.capitulando.service;

import br.com.capitulando.model.WorkspaceSection;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.*;

@Service
public class WorkspaceService {
    public static final Set<String> SECTIONS = Set.of("goals", "ideas", "concepts", "events", "profile", "settings",
            "writing");
    private final EntityManager em;
    private final ObjectMapper mapper;
    private final RelationalCollections collections;

    public WorkspaceService(EntityManager em, ObjectMapper mapper) {
        this.em = em;
        this.mapper = mapper;
        this.collections = new RelationalCollections(em, mapper);
    }

    public record Document(long revision, JsonNode value) {
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String, Document> read(UUID userId) {
        Map<String, Document> result = new HashMap<>();
        for (String section : SECTIONS) {
            if (RelationalCollections.supports(section)) {
                result.put(section, collections.read(userId, section));
                continue;
            }
            WorkspaceSection row = em.find(WorkspaceSection.class, userId + ":" + section);
            result.put(section, row == null ? new Document(0, defaultValue(section, userId))
                    : new Document(row.getRevision(), mapper.readTree(row.getContent())));
        }
        return result;
    }

    @Transactional
    public Document save(UUID userId, String section, Document input) {
        if (!SECTIONS.contains(section) || input == null || input.value() == null
                || (isArray(section) ? !input.value().isArray() : !input.value().isObject()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Documento inválido.");
        validate(section, input.value(), userId);
        String json = mapper.writeValueAsString(input.value());
        if (json.length() > 5_000_000)
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Documento muito grande.");
        // Also serialize creation of the first document and backup/restore for this
        // account.
        if (em.find(br.com.capitulando.model.User.class, userId, LockModeType.PESSIMISTIC_WRITE) == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conta não encontrada.");
        String id = userId + ":" + section;
        WorkspaceSection row = RelationalCollections.supports(section) ? null : em.find(WorkspaceSection.class, id);
        long revision = RelationalCollections.supports(section) ? collections.revision(userId, section)
                : row == null ? 0 : row.getRevision();
        if (revision != input.revision())
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Os dados foram alterados em outra sessão. Recarregue antes de tentar novamente.");
        if (isArray(section)) {
            Set<String> ids = new HashSet<>();
            for (JsonNode item : input.value()) {
                if (!item.isObject() || !item.hasNonNull("id") || !ids.add(item.get("id").asString()))
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Registro inválido ou repetido.");
                if ((!section.equals("goals") && !section.equals("ideas")) || item.hasNonNull("projectId")) {
                    try {
                        UUID storyId = UUID.fromString(item.path("projectId").asString());
                        var story = em.find(br.com.capitulando.model.Story.class, storyId);
                        if (story == null || !story.getProfile().getId().equals(userId))
                            throw new IllegalArgumentException();
                    } catch (IllegalArgumentException ex) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Selecione uma história da sua conta.");
                    }
                }
                if (section.equals("goals")
                        && (item.path("current").asInt(-1) < 0 || item.path("target").asInt(0) <= 0)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A meta precisa ter valores válidos.");
                }
            }
        }
        if (RelationalCollections.supports(section))
            return collections.write(userId, section, input);
        if (row == null) {
            row = new WorkspaceSection();
            row.setId(id);
            row.setContent(json);
            row.setRevision(revision + 1);
            em.persist(row);
        } else {
            row.setContent(json);
            row.setRevision(revision + 1);
        }
        if (section.equals("profile") && input.value().hasNonNull("name")) {
            var profile = em.find(br.com.capitulando.model.Profile.class, userId);
            String name = input.value().path("name").asString().trim();
            if (name.isEmpty() || name.length() > 100)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nome inválido.");
            profile.setDisplayName(name);
            if (input.value().has("bio"))
                profile.setBio(input.value().path("bio").asString(""));
            if (input.value().has("avatarUrl"))
                profile.setAvatarImage(input.value().path("avatarUrl").asString(""));
        }
        return new Document(row.getRevision(), input.value());
    }

    @Transactional
    public void removeStory(UUID owner, UUID storyId) {
        for (String type : List.of("Idea", "Goal"))
            em.createQuery("delete from " + type + " e where e.profile.id=:owner and e.story.id=:story")
                    .setParameter("owner", owner).setParameter("story", storyId).executeUpdate();
        for (String section : List.of("concepts", "events")) {
            WorkspaceSection row = em.find(WorkspaceSection.class, owner + ":" + section);
            if (row == null)
                continue;
            var filtered = mapper.createArrayNode();
            for (JsonNode item : mapper.readTree(row.getContent()))
                if (!storyId.toString().equals(item.path("projectId").asString()))
                    filtered.add(item);
            row.setContent(mapper.writeValueAsString(filtered));
            row.setRevision(row.getRevision() + 1);
        }
    }

    void detachDeletedChapter(UUID owner, UUID chapterId) {
        WorkspaceSection row = em.find(WorkspaceSection.class, owner + ":writing");
        if (row != null && mapper.readTree(row.getContent()) instanceof ObjectNode writing
                && chapterId.toString().equals(writing.path("chapterId").asString())) {
            writing.putNull("chapterId").put("chapterRevision", 0).put("chapterVersion", 0)
                    .put("kind", "draft").put("type", "draft").put("status", "DRAFT");
            row.setContent(mapper.writeValueAsString(writing));
            row.setRevision(row.getRevision() + 1);
        }
    }

    private JsonNode defaultValue(String section, UUID owner) {
        if (!section.equals("profile"))
            return mapper.readTree(isArray(section) ? "[]" : "{}");
        var profile = em.find(br.com.capitulando.model.Profile.class, owner);
        if (profile == null)
            return mapper.createObjectNode();
        return mapper.valueToTree(Map.of("name", profile.getDisplayName(), "penName", profile.getDisplayName(),
                "bio", profile.getBio() == null ? "" : profile.getBio(), "avatarUrl",
                profile.getAvatarImage() == null ? "" : profile.getAvatarImage(),
                "email", profile.getUser().getEmail(), "favoriteGenres", List.of(), "quote", "", "websiteUrl", ""));
    }

    private void validate(String section, JsonNode value, UUID owner) {
        if (value.isArray()) {
            if (value.size() > 5000)
                throw invalid();
            for (JsonNode item : value) {
                text(item, "id", true, 100);
                if (section.equals("goals")) {
                    text(item, "title", true, 180);
                    text(item, "unit", true, 50);
                    if (!item.path("current").isIntegralNumber() || !item.path("target").isIntegralNumber())
                        throw invalid();
                    if (item.has("completed") && !item.get("completed").isBoolean())
                        throw invalid();
                } else if (section.equals("ideas")) {
                    text(item, "content", true, 100000);
                    text(item, "category", false, 100);
                    text(item, "createdAt", false, 100);
                } else if (section.equals("concepts")) {
                    text(item, "title", true, 150);
                    text(item, "description", true, 100000);
                    text(item, "region", false, 100);
                    if (!Set.of("Local", "Regra de Magia", "Lore / História", "Organização")
                            .contains(item.path("category").asString()))
                        throw invalid();
                    text(item, "notes", false, 100000);
                    text(item, "imageUrl", false, 2000000);
                } else {
                    text(item, "title", true, 200);
                    text(item, "yearOrDate", true, 100);
                    text(item, "description", false, 100000);
                    text(item, "characters", false, 5000);
                }
            }
        } else if (section.equals("settings")) {
            if (value.has("themeMode")
                    && !Set.of("system", "light", "dark").contains(value.get("themeMode").asString()))
                throw invalid();
            if (value.has("fontSize") && !Set.of("sm", "md", "lg").contains(value.get("fontSize").asString()))
                throw invalid();
            for (String key : List.of("dailyReminder", "goalAlerts"))
                if (value.has(key) && !value.get(key).isBoolean())
                    throw invalid();
            if (value.has("reminderTime")
                    && !value.get("reminderTime").asString().matches("([01][0-9]|2[0-3]):[0-5][0-9]"))
                throw invalid();
        } else if (section.equals("profile")) {
            for (String key : List.of("name", "penName", "email", "websiteUrl", "avatarUrl", "bio", "quote"))
                text(value, key, false, key.equals("avatarUrl") ? 2000000 : 100000);
            if (value.has("favoriteGenres")) {
                if (!value.get("favoriteGenres").isArray() || value.get("favoriteGenres").size() > 50)
                    throw invalid();
                for (JsonNode genre : value.get("favoriteGenres"))
                    if (!genre.isString() || genre.asString().length() > 100)
                        throw invalid();
            }
        } else {
            text(value, "title", false, 200);
            text(value, "content", false, 2000000);
            if (value.hasNonNull("projectId")) {
                UUID id = UUID.fromString(value.get("projectId").asString());
                var story = em.find(br.com.capitulando.model.Story.class, id);
                if (story == null || !story.getProfile().getId().equals(owner))
                    throw invalid();
            }
        }
    }

    private void text(JsonNode node, String field, boolean required, int max) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            if (required)
                throw invalid();
            return;
        }
        if (!value.isString() || value.asString().length() > max || (required && value.asString().isBlank()))
            throw invalid();
    }

    private ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Confira os campos e limites dos dados enviados.");
    }

    private boolean isArray(String section) {
        return !Set.of("profile", "settings", "writing").contains(section);
    }
}
