package br.com.capitulando.service;

import br.com.capitulando.model.*;
import jakarta.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.*;

@Service
public class BackupService {
    private static final List<Class<?>> TYPES = List.of(Story.class, Race.class,
            br.com.capitulando.model.Character.class, Creature.class, Item.class, Location.class,
            Organization.class, Chapter.class, Event.class, CharacterOrganization.class,
            CharacterRelationship.class, EventCharacter.class, Goal.class, Idea.class, WorldRule.class);
    private final EntityManager em;
    private final ObjectMapper mapper;
    private final WorkspaceService workspace;
    private final jakarta.validation.Validator validator;

    public BackupService(EntityManager em, ObjectMapper mapper, WorkspaceService workspace,
            jakarta.validation.Validator validator) {
        this.em = em;
        this.mapper = mapper;
        this.workspace = workspace;
        this.validator = validator;
    }

    public record Backup(int schemaVersion, Instant exportedAt, Map<String, List<Map<String, Object>>> records,
            Map<String, WorkspaceService.Document> workspace) {
    }

    @Transactional(readOnly = true)
    public Backup export(UUID owner) {
        Map<String, List<Map<String, Object>>> records = new LinkedHashMap<>();
        for (Class<?> type : TYPES) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Object entity : owned(type, owner)) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (Field field : type.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers())
                            || field.isAnnotationPresent(org.hibernate.annotations.Formula.class))
                        continue;
                    field.setAccessible(true);
                    try {
                        Object value = field.get(entity);
                        if (value != null && field.isAnnotationPresent(ManyToOne.class)) {
                            value = Map.of("id",
                                    em.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(value));
                        }
                        row.put(field.getName(), value);
                    } catch (IllegalAccessException ex) {
                        throw new IllegalStateException(ex);
                    }
                }
                rows.add(row);
            }
            records.put(type.getSimpleName(), rows);
        }
        var documents = workspace.read(owner);
        documents.remove("ideas");
        documents.remove("goals");
        return new Backup(1, Instant.now(), records, documents);
    }

    @Transactional
    public void restore(UUID owner, Backup backup) {
        if (backup == null || backup.schemaVersion() != 1 || backup.records() == null || backup.workspace() == null)
            throw new IllegalArgumentException("Formato de backup incompatível.");
        long recordCount = 0;
        for (List<Map<String, Object>> rows : backup.records().values()) {
            if (rows == null)
                throw new IllegalArgumentException("Backup inválido.");
            recordCount += rows.size();
        }
        if (recordCount > 50_000)
            throw new IllegalArgumentException("Backup muito grande.");
        Set<String> supportedTypes = new HashSet<>();
        for (Class<?> type : TYPES)
            supportedTypes.add(type.getSimpleName());
        if (!backup.records().keySet().equals(supportedTypes))
            throw new IllegalArgumentException("O backup está incompleto ou contém registros desconhecidos.");
        validateLocationHierarchy(backup.records().get("Location"));
        lock(owner);
        clear(owner);
        Map<String, Object> references = new HashMap<>();
        Map<String, String> storyIds = new HashMap<>();
        List<Runnable> deferred = new ArrayList<>();
        for (Class<?> type : TYPES) {
            for (Map<String, Object> row : backup.records().getOrDefault(type.getSimpleName(), List.of())) {
                try {
                    String oldId = UUID.fromString(String.valueOf(row.get("id"))).toString();
                    Object entity = type.getDeclaredConstructor().newInstance();
                    for (Field field : type.getDeclaredFields()) {
                        if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getName().equals("id")
                                || field.isAnnotationPresent(Version.class)
                                || field.isAnnotationPresent(org.hibernate.annotations.Formula.class))
                            continue;
                        field.setAccessible(true);
                        Object value = row.get(field.getName());
                        if (field.isAnnotationPresent(ManyToOne.class)) {
                            if (field.getType() == Profile.class) {
                                field.set(entity, em.find(Profile.class, owner));
                                continue;
                            }
                            if (value == null)
                                continue;
                            String oldReference = mapper.valueToTree(value).path("id").asString();
                            Runnable assign = () -> {
                                Object target = references.get(field.getType().getSimpleName() + ":" + oldReference);
                                if (target == null)
                                    throw new IllegalArgumentException("O backup contém um vínculo inexistente.");
                                try {
                                    field.set(entity, target);
                                } catch (IllegalAccessException ex) {
                                    throw new IllegalStateException(ex);
                                }
                            };
                            if (field.getName().equals("parentLocation"))
                                deferred.add(assign);
                            else
                                assign.run();
                        } else if (value != null)
                            field.set(entity, mapper.convertValue(value, field.getType()));
                    }
                    if (!validator.validate(entity).isEmpty())
                        throw new IllegalArgumentException("O backup contém campos inválidos.");
                    em.persist(entity);
                    em.flush();
                    if (references.put(type.getSimpleName() + ":" + oldId, entity) != null)
                        throw new IllegalArgumentException("O backup contém identificadores repetidos.");
                    if (type == Story.class)
                        storyIds.put(oldId, ((Story) entity).getId().toString());
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalArgumentException("Registro inválido no backup.", ex);
                }
            }
        }
        for (Runnable action : deferred)
            action.run();
        for (String section : WorkspaceService.SECTIONS) {
            var document = backup.workspace().get(section);
            if (document == null)
                continue;
            JsonNode value = document.value();
            if (value.isArray()) {
                var copy = mapper.createArrayNode();
                for (JsonNode item : value) {
                    var object = mapper.createObjectNode();
                    item.properties().forEach(entry -> object.set(entry.getKey(), entry.getValue()));
                    if (item.hasNonNull("projectId")) {
                        String target = storyIds.get(item.get("projectId").asString());
                        if (target == null)
                            throw new IllegalArgumentException("História ausente no backup.");
                        object.put("projectId", target);
                    }
                    copy.add(object);
                }
                value = copy;
            }
            if (section.equals("writing") && value.hasNonNull("projectId")) {
                var object = mapper.createObjectNode();
                value.properties().forEach(entry -> object.set(entry.getKey(), entry.getValue()));
                String target = storyIds.get(value.path("projectId").asString());
                if (target == null)
                    throw new IllegalArgumentException("História da recuperação ausente no backup.");
                object.put("projectId", target);
                if (value.hasNonNull("chapterId")) {
                    Object chapter = references.get("Chapter:" + value.path("chapterId").asString());
                    if (chapter != null) {
                        object.put("chapterId", ((Chapter) chapter).getId().toString());
                        object.put("chapterRevision", ((Chapter) chapter).getRevision());
                    } else {
                        object.remove("chapterId");
                        object.remove("chapterRevision");
                    }
                }
                value = object;
            }
            if (RelationalCollections.supports(section)) {
                var current = workspace.read(owner).get(section);
                var merged = new LinkedHashMap<String, JsonNode>();
                for (JsonNode item : current.value())
                    merged.put(item.path("id").asString(), item);
                for (JsonNode item : value)
                    merged.put(item.path("id").asString(), item);
                var combined = mapper.createArrayNode();
                merged.values().forEach(combined::add);
                workspace.save(owner, section, new WorkspaceService.Document(current.revision(), combined));
            } else
                workspace.save(owner, section, new WorkspaceService.Document(0, value));
        }
        em.flush();
    }

    @Transactional
    public void clear(UUID owner) {
        lock(owner);
        for (Object entity : owned(Location.class, owner))
            ((Location) entity).setParentLocation(null);
        em.flush();
        List<Class<?>> reverse = new ArrayList<>(TYPES);
        Collections.reverse(reverse);
        for (Class<?> type : reverse)
            for (Object entity : owned(type, owner))
                em.remove(entity);
        em.flush();
        for (String section : List.of("ideas", "goals")) {
            var row = em.find(CollectionRevision.class, owner + ":" + section);
            if (row == null) {
                row = new CollectionRevision();
                row.setId(owner + ":" + section);
                row.setProfileId(owner);
                row.setSection(section);
                em.persist(row);
            }
            row.setRevision(row.getRevision() + 1);
        }
        for (String section : WorkspaceService.SECTIONS) {
            var row = em.find(WorkspaceSection.class, owner + ":" + section);
            if (row != null)
                em.remove(row);
        }
        em.flush();
    }

    private void validateLocationHierarchy(List<Map<String, Object>> locations) {
        Map<UUID, UUID> parents = new HashMap<>();
        Map<UUID, UUID> stories = new HashMap<>();
        for (Map<String, Object> location : locations) {
            JsonNode node = mapper.valueToTree(location);
            UUID id = backupId(node.path("id"));
            if (parents.containsKey(id))
                throw new IllegalArgumentException("O backup contém identificadores de locais repetidos.");
            stories.put(id, backupId(node.path("story").path("id")));
            parents.put(id, node.hasNonNull("parentLocation")
                    ? backupId(node.path("parentLocation").path("id"))
                    : null);
        }
        for (var entry : parents.entrySet()) {
            UUID parent = entry.getValue();
            if (parent != null && (!parents.containsKey(parent)
                    || !stories.get(entry.getKey()).equals(stories.get(parent))))
                throw new IllegalArgumentException("O backup contém um local pai inexistente ou de outra história.");
        }
        Set<UUID> validated = new HashSet<>();
        for (UUID id : parents.keySet()) {
            Set<UUID> path = new HashSet<>();
            UUID current = id;
            while (current != null && !validated.contains(current)) {
                if (!path.add(current))
                    throw new IllegalArgumentException("O backup contém um ciclo na hierarquia de locais.");
                current = parents.get(current);
            }
            validated.addAll(path);
        }
    }

    private UUID backupId(JsonNode value) {
        if (!value.isString())
            throw new IllegalArgumentException("O backup contém um identificador de local inválido.");
        return UUID.fromString(value.asString());
    }

    private List<?> owned(Class<?> type, UUID owner) {
        String path = Set.of(Story.class, Goal.class, Idea.class).contains(type) ? "profile.id" : "story.profile.id";
        return em.createQuery("select e from " + type.getSimpleName() + " e where e." + path + " = :owner", type)
                .setParameter("owner", owner).getResultList().stream()
                .map(entity -> org.hibernate.Hibernate.unproxy(entity)).toList();
    }

    private void lock(UUID owner) {
        if (em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE) == null)
            throw new IllegalArgumentException("Conta inválida.");
    }
}
