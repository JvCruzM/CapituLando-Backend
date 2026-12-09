package br.com.capitulando.service;

import br.com.capitulando.model.*;
import jakarta.persistence.*;
import jakarta.validation.Validator;
import org.hibernate.Hibernate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.*;

@Service
@Transactional
public class WorldService {
    private static final Map<String, Class<?>> TYPES = Map.of("locations", Location.class,
            "organizations", Organization.class, "events", Event.class, "character-organizations",
            CharacterOrganization.class,
            "event-characters", EventCharacter.class, "goals", Goal.class, "ideas", Idea.class, "rules",
            WorldRule.class);
    private final EntityManager em;
    private final ObjectMapper mapper;
    private final Validator validator;

    public WorldService(EntityManager em, ObjectMapper mapper, Validator validator) {
        this.em = em;
        this.mapper = mapper;
        this.validator = validator;
    }

    public List<Map<String, Object>> list(String kind, UUID owner, UUID storyId) {
        Class<?> type = type(kind);
        if (storyId != null)
            ownedStory(storyId, owner);
        String path = Set.of(Goal.class, Idea.class).contains(type) ? "profile.id" : "story.profile.id";
        var query = em.createQuery("select e from " + type.getSimpleName() + " e where e." + path + " = :owner"
                + (storyId == null ? "" : " and e.story.id = :story"), type).setParameter("owner", owner);
        if (storyId != null)
            query.setParameter("story", storyId);
        return query.getResultList().stream().map(this::response).toList();
    }

    public Map<String, Object> save(String kind, UUID owner, UUID id, JsonNode input) {
        Class<?> type = type(kind);
        if (Set.of(Goal.class, Idea.class).contains(type))
            em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE);
        try {
            Object entity = id == null ? type.getDeclaredConstructor().newInstance()
                    : Hibernate.unproxy(owned(type, id, owner));
            UUID storyId = input.path("story").hasNonNull("id")
                    ? UUID.fromString(input.path("story").path("id").asString())
                    : null;
            if (storyId == null && id != null) {
                Field field = type.getDeclaredField("story");
                field.setAccessible(true);
                Story story = (Story) field.get(entity);
                if (story != null)
                    storyId = story.getId();
            }
            if (storyId == null && !Set.of(Goal.class, Idea.class).contains(type))
                throw bad("Selecione uma história.");
            Story story = storyId == null ? null : ownedStory(storyId, owner);
            for (Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers()))
                    continue;
                field.setAccessible(true);
                String name = field.getName();
                if (Set.of("id", "clientId", "createdAt", "updatedAt").contains(name))
                    continue;
                if (field.getType() == Profile.class) {
                    field.set(entity, em.find(Profile.class, owner));
                    continue;
                }
                if (field.getType() == Story.class) {
                    field.set(entity, story);
                    continue;
                }
                if (!input.has(name))
                    continue;
                JsonNode value = input.get(name);
                if (field.isAnnotationPresent(ManyToOne.class)) {
                    if (value.isNull()) {
                        field.set(entity, null);
                        continue;
                    }
                    UUID reference = UUID.fromString(value.path("id").asString());
                    Object target = em.find(field.getType(), reference);
                    if (target == null)
                        throw bad("Vínculo não encontrado.");
                    Field storyField = field.getType().getDeclaredField("story");
                    storyField.setAccessible(true);
                    // The loaded relation can still be represented by a Hibernate proxy.
                    Story targetStory = (Story) storyField.get(Hibernate.unproxy(target));
                    if (targetStory == null || !targetStory.getId().equals(storyId))
                        throw bad("O vínculo deve pertencer à mesma história.");
                    if (id != null && reference.equals(id))
                        throw bad("Um registro não pode ser seu próprio vínculo.");
                    if (entity instanceof Location && field.getName().equals("parentLocation")) {
                        Set<UUID> ancestors = new HashSet<>();
                        Location ancestor = (Location) target;
                        while (ancestor != null) {
                            if (!ancestors.add(ancestor.getId()) || ancestor.getId().equals(id))
                                throw bad("Um local não pode pertencer a um de seus próprios sublocais.");
                            ancestor = ancestor.getParentLocation();
                        }
                    }
                    field.set(entity, target);
                } else
                    field.set(entity, value.isNull() ? null : mapper.treeToValue(value, field.getType()));
            }
            for (String name : List.of("createdAt", "updatedAt")) {
                try {
                    Field f = type.getDeclaredField(name);
                    f.setAccessible(true);
                    if (name.equals("updatedAt") || f.get(entity) == null)
                        f.set(entity, Instant.now());
                } catch (NoSuchFieldException ignored) {
                }
            }
            for (Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                ManyToOne relation = field.getAnnotation(ManyToOne.class);
                if (relation != null && !relation.optional() && field.get(entity) == null)
                    throw bad("Preencha os vínculos obrigatórios.");
            }
            var errors = validator.validate(entity);
            if (!errors.isEmpty())
                throw bad("Confira os campos obrigatórios e limites do registro.");
            if (entity instanceof Goal goal
                    && (goal.getCurrentValue() < 0 || goal.getTargetValue() == null || goal.getTargetValue() <= 0))
                throw bad("Meta inválida.");
            if (id == null)
                em.persist(entity);
            em.flush();
            return response(entity);
        } catch (ReflectiveOperationException ex) {
            throw bad("Registro inválido.");
        }
    }

    public void delete(String kind, UUID owner, UUID id) {
        Class<?> type = type(kind);
        if (Set.of(Goal.class, Idea.class).contains(type))
            em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE);
        em.remove(owned(type, id, owner));
        em.flush();
    }

    private Object owned(Class<?> type, UUID id, UUID owner) {
        String path = Set.of(Goal.class, Idea.class).contains(type) ? "profile.id" : "story.profile.id";
        return em
                .createQuery("select e from " + type.getSimpleName() + " e where e.id=:id and e." + path + "=:owner",
                        type)
                .setParameter("id", id).setParameter("owner", owner).getResultStream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Registro não encontrado."));
    }

    private Story ownedStory(UUID id, UUID owner) {
        var story = em.find(Story.class, id);
        if (story == null || !story.getProfile().getId().equals(owner))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "História não encontrada.");
        return story;
    }

    private Class<?> type(String kind) {
        Class<?> type = TYPES.get(kind);
        if (type == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso não encontrado.");
        return type;
    }

    private Map<String, Object> response(Object entity) {
        entity = Hibernate.unproxy(entity);
        Map<String, Object> result = new LinkedHashMap<>();
        for (Field f : entity.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers()))
                continue;
            try {
                f.setAccessible(true);
                Object value = f.get(entity);
                if (value != null && f.isAnnotationPresent(ManyToOne.class))
                    value = Map.of("id", em.getEntityManagerFactory().getPersistenceUnitUtil().getIdentifier(value));
                result.put(f.getName(), value);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException(ex);
            }
        }
        return result;
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
