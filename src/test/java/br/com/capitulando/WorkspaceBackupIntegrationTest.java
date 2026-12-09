package br.com.capitulando;

import br.com.capitulando.dto.auth.RegisterRequest;
import br.com.capitulando.repository.UserRepository;
import br.com.capitulando.security.JwtService;
import br.com.capitulando.service.AccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WorkspaceBackupIntegrationTest {
        @Autowired
        MockMvc mvc;
        @Autowired
        ObjectMapper mapper;
        @Autowired
        AccountService accounts;
        @Autowired
        UserRepository users;
        @Autowired
        JwtService jwt;

        record Account(UUID id, String token) {
        }

        Account account() {
                String name = "writer-" + UUID.randomUUID();
                var result = accounts.register(new RegisterRequest(name, name + "@example.com", "Password123!"));
                accounts.verifyEmail(result.verificationToken());
                return new Account(result.userId(),
                                jwt.generateAccessToken(users.findById(result.userId()).orElseThrow()));
        }

        JsonNode request(Account a, MockHttpServletRequestBuilder request, int status) throws Exception {
                String body = mvc
                                .perform(Objects.requireNonNull(
                                                request.header("Authorization", "Bearer " + a.token())
                                                                .contentType("application/json")))
                                .andExpect(status().is(status)).andReturn().getResponse().getContentAsString();
                return body.isBlank() ? mapper.nullNode() : mapper.readTree(body);
        }

        String story(Account a) throws Exception {
                return request(a, post("/stories").content("{\"title\":\"Livro\"}"), 201).get("id").asString();
        }

        @Test
        void deletingLinkedChapterKeepsTimelineEventAndConvertsRecoveryToDraft() throws Exception {
                var author = account();
                String book = story(author);
                String chapters = "/stories/" + book + "/chapters";
                String chapter = request(author, post(chapters).content("{\"title\":\"Encontro\"}"), 201)
                                .path("id").asString();
                var event = request(author, post("/world/events").content("""
                                {"story":{"id":"%s"},"chapter":{"id":"%s"},"title":"Conversa"}
                                """.formatted(book, chapter)), 201);
                request(author, put("/workspace/writing").content("""
                                {"revision":0,"value":{"projectId":"%s","chapterId":"%s",
                                  "chapterRevision":3,"chapterVersion":3,"type":"chapter","kind":"chapter",
                                  "title":"Edição pendente","content":"Texto preservado"}}
                                """.formatted(book, chapter)), 200);

                request(author, delete(chapters + "/" + chapter), 204);
                request(author, get(chapters + "/" + chapter), 404);
                var remainingEvent = request(author, get("/world/events"), 200).get(0);
                assertEquals(event.path("id"), remainingEvent.path("id"));
                assertTrue(remainingEvent.path("chapter").isNull());
                var recovery = request(author, get("/workspace"), 200).path("writing");
                assertEquals(2, recovery.path("revision").asLong());
                var text = recovery.path("value");
                assertEquals(book, text.path("projectId").asString());
                assertNull(text.path("chapterId").asString(null));
                assertEquals(0, text.path("chapterRevision").asInt());
                assertEquals(0, text.path("chapterVersion").asInt());
                assertEquals("draft", text.path("type").asString());
                assertEquals("draft", text.path("kind").asString());
                assertEquals("DRAFT", text.path("status").asString());
                assertEquals("Texto preservado", text.path("content").asString());
        }

        @Test
        void editingWorldRecordsWithExistingLinksPreservesTheirStory() throws Exception {
                var author = account();
                String book = story(author);
                String chapter = request(author, post("/stories/" + book + "/chapters")
                                .content("{\"title\":\"Encontro\"}"), 201).path("id").asString();
                String location = request(author, post("/world/locations").content("""
                                {"story":{"id":"%s"},"name":"Porto"}
                                """.formatted(book)), 201).path("id").asString();
                String event = request(author, post("/world/events").content("""
                                {"story":{"id":"%s"},"chapter":{"id":"%s"},"location":{"id":"%s"},
                                  "title":"Conversa","sequenceOrder":1}
                                """.formatted(book, chapter, location)), 201).path("id").asString();
                String organization = request(author, post("/world/organizations").content("""
                                {"story":{"id":"%s"},"headquartersLocation":{"id":"%s"},"name":"Guarda"}
                                """.formatted(book, location)), 201).path("id").asString();
                String sublocation = request(author, post("/world/locations").content("""
                                {"story":{"id":"%s"},"parentLocation":{"id":"%s"},"name":"Cais"}
                                """.formatted(book, location)), 201).path("id").asString();
                String character = request(author, post("/characters").content("""
                                {"story":{"id":"%s"},"name":"Lia"}
                                """.formatted(book)), 201).path("id").asString();
                String otherCharacter = request(author, post("/characters").content("""
                                {"story":{"id":"%s"},"name":"Tomás"}
                                """.formatted(book)), 201).path("id").asString();
                String membership = request(author, post("/world/character-organizations").content("""
                                {"story":{"id":"%s"},"character":{"id":"%s"},"organization":{"id":"%s"}}
                                """.formatted(book, character, organization)), 201).path("id").asString();
                String participation = request(author, post("/world/event-characters").content("""
                                {"story":{"id":"%s"},"event":{"id":"%s"},"character":{"id":"%s"}}
                                """.formatted(book, event, character)), 201).path("id").asString();

                assertAll("Edições com vínculos existentes",
                                () -> {
                                        request(author, put("/world/events/" + event)
                                                        .content("""
                                                                        {"story":{"id":"%s"},"chapter":{"id":"%s"},"location":{"id":"%s"},
                                                                          "title":"Conversa","sequenceOrder":3}
                                                                        """
                                                                        .formatted(book, chapter, location)),
                                                        200);
                                        var saved = request(author, get("/world/events?storyId=" + book), 200).get(0);
                                        assertEquals(3, saved.path("sequenceOrder").asInt());
                                        assertEquals(chapter, saved.path("chapter").path("id").asString());
                                        assertEquals(location, saved.path("location").path("id").asString());
                                },
                                () -> {
                                        var renamed = request(author,
                                                        put("/world/organizations/" + organization)
                                                                        .content("""
                                                                                        {"headquartersLocation":{"id":"%s"},"name":"Guarda do Porto"}
                                                                                        """
                                                                                        .formatted(location)),
                                                        200);
                                        assertEquals("Guarda do Porto", renamed.path("name").asString());
                                        assertEquals(location,
                                                        renamed.path("headquartersLocation").path("id").asString());
                                },
                                () -> {
                                        var renamed = request(author, put("/world/locations/" + sublocation).content("""
                                                        {"parentLocation":{"id":"%s"},"name":"Cais Novo"}
                                                        """.formatted(location)), 200);
                                        assertEquals("Cais Novo", renamed.path("name").asString());
                                        assertEquals(location, renamed.path("parentLocation").path("id").asString());
                                },
                                () -> {
                                        var updated = request(
                                                        author, put("/world/character-organizations/" + membership)
                                                                        .content("""
                                                                                        {"character":{"id":"%s"},"organization":{"id":"%s"},
                                                                                          "role":"Capitã"}
                                                                                        """
                                                                                        .formatted(character,
                                                                                                        organization)),
                                                        200);
                                        assertEquals("Capitã", updated.path("role").asString());
                                        assertEquals(character, updated.path("character").path("id").asString());
                                        assertEquals(organization, updated.path("organization").path("id").asString());
                                },
                                () -> {
                                        var updated = request(author, put("/world/event-characters/" + participation)
                                                        .content("""
                                                                        {"event":{"id":"%s"},"character":{"id":"%s"}}
                                                                        """.formatted(event, otherCharacter)), 200);
                                        assertEquals(event, updated.path("event").path("id").asString());
                                        assertEquals(otherCharacter, updated.path("character").path("id").asString());
                                });
        }

        @Test
        void chapterRevisionsRejectStaleAndMissingVersionsAndSurviveBackup() throws Exception {
                var a = account();
                String book = story(a);
                var chapter = request(a, post("/stories/" + book + "/chapters").content(
                                "{\"title\":\"Primeiro\",\"content\":\"Original\"}"), 201);
                String path = "/stories/" + book + "/chapters/" + chapter.path("id").asString();
                assertEquals(0, chapter.path("revision").asLong());
                var saved = request(a, put(path).content(
                                "{\"title\":\"Primeiro\",\"content\":\"Nova versão\",\"revision\":0}"), 200);
                assertEquals(1, saved.path("revision").asLong());
                request(a, put(path).content("{\"title\":\"Antigo\",\"content\":\"Perdido\",\"revision\":0}"), 409);
                request(a, put(path).content("{\"title\":\"Sem revisão\"}"), 409);
                assertEquals("Nova versão", request(a, get(path), 200).path("content").asString());
                var backup = request(a, get("/backup"), 200);
                request(a, post("/backup").content(backup.toString()), 204);
                String restoredBook = request(a, get("/stories"), 200).get(0).path("id").asString();
                var restored = request(a, get("/stories/" + restoredBook + "/chapters"), 200).get(0);
                assertEquals("Nova versão", restored.path("content").asString());
                assertEquals(0, restored.path("revision").asLong());
        }

        @Test
        void simultaneousChapterUpdatesAllowOnlyOneWriter() throws Exception {
                var a = account();
                String book = story(a);
                String chapter = request(a, post("/stories/" + book + "/chapters").content(
                                "{\"title\":\"Concorrência\"}"), 201).path("id").asString();
                String path = "/stories/" + book + "/chapters/" + chapter;
                ExecutorService executor = Executors.newFixedThreadPool(2);
                CountDownLatch gate = new CountDownLatch(1);
                try {
                        List<Future<Integer>> futures = new ArrayList<>();
                        for (String text : List.of("Sessão A", "Sessão B")) {
                                futures.add(executor.submit(() -> {
                                        if (!gate.await(10, TimeUnit.SECONDS))
                                                throw new IllegalStateException("Timeout");
                                        return mvc.perform(put(path).header("Authorization", "Bearer " + a.token())
                                                        .contentType("application/json")
                                                        .content("{\"title\":\"Concorrência\",\"content\":\"" + text
                                                                        + "\",\"revision\":0}"))
                                                        .andReturn().getResponse().getStatus();
                                }));
                        }
                        gate.countDown();
                        List<Integer> statuses = new ArrayList<>();
                        for (Future<Integer> future : futures)
                                statuses.add(future.get(15, TimeUnit.SECONDS));
                        Collections.sort(statuses);
                        assertEquals(List.of(200, 409), statuses);
                        assertEquals(1, request(a, get(path), 200).path("revision").asLong());
                } finally {
                        executor.shutdownNow();
                }
        }

        @Test
        void backupRejectsCyclicMissingAndForeignParentsWithoutChangingCurrentData() throws Exception {
                var a = account();
                String book = story(a);
                String otherBook = story(a);
                String root = request(a, post("/world/locations").content(
                                "{\"name\":\"Raiz\",\"story\":{\"id\":\"" + book + "\"}}"), 201).path("id").asString();
                String child = request(a, post("/world/locations").content(
                                "{\"name\":\"Filho\",\"story\":{\"id\":\"" + book + "\"},\"parentLocation\":{\"id\":\""
                                                + root + "\"}}"),
                                201).path("id").asString();
                String other = request(a, post("/world/locations").content(
                                "{\"name\":\"Outro\",\"story\":{\"id\":\"" + otherBook + "\"}}"), 201).path("id")
                                .asString();
                var original = request(a, get("/backup"), 200);
                for (String invalidParent : List.of(root, child, other, UUID.randomUUID().toString())) {
                        var backup = mapper.treeToValue(original,
                                        br.com.capitulando.service.BackupService.Backup.class);
                        var row = backup.records().get("Location").stream()
                                        .filter(location -> root.equals(location.get("id"))).findFirst().orElseThrow();
                        row.put("parentLocation", Map.of("id", invalidParent));
                        request(a, post("/backup").content(mapper.writeValueAsString(backup)), 400);
                        var unchanged = request(a, get("/world/locations?storyId=" + book), 200);
                        assertEquals(2, unchanged.size());
                        var exported = request(a, get("/backup"), 200);
                        assertEquals(original.path("records"), exported.path("records"));
                }
        }

        @Test
        void workspaceIsPrivateAndRejectsForeignStoriesAndStaleRevisions() throws Exception {
                var a = account();
                var b = account();
                String id = story(a);
                String value = "{\"revision\":0,\"value\":[{\"id\":\"idea\",\"projectId\":\"" + id
                                + "\",\"content\":\"Segredo\"}]}";
                request(a, put("/workspace/ideas").content(value), 200);
                assertEquals(0, request(b, get("/workspace"), 200).get("ideas").get("value").size());
                request(b, put("/workspace/ideas").content(value), 400);
                request(a, put("/workspace/ideas").content(value), 409);
                request(a, put("/workspace/goals").content(
                                "{\"revision\":0,\"value\":[{\"id\":\"goal\",\"title\":\"Meta\",\"unit\":\"palavras\",\"current\":-1,\"target\":1}]}"),
                                400);
                request(a, put("/workspace/unknown").content("{\"revision\":0,\"value\":{}}"), 400);
        }

        @Test
        void backupRestoresContentWithNewIdsWithoutChangingAnotherAccount() throws Exception {
                var a = account();
                var b = account();
                String id = story(a);
                String untouched = story(b);
                String first = request(a,
                                post("/characters").content("{\"name\":\"Ana\",\"story\":{\"id\":\"" + id + "\"}}"),
                                201).get("id").asString();
                String second = request(a,
                                post("/characters").content("{\"name\":\"Bia\",\"story\":{\"id\":\"" + id + "\"}}"),
                                201).get("id").asString();
                request(a, post("/stories/" + id + "/character-relationships")
                                .content("{\"sourceCharacterId\":\"" + first
                                                + "\",\"targetCharacterId\":\"" + second + "\",\"type\":\"Amigas\"}"),
                                201);
                request(a, post("/stories/" + id + "/chapters")
                                .content("{\"title\":\"Capítulo\",\"content\":\"<p><b>Texto</b></p>\"}"), 201);
                request(a, put("/workspace/ideas").content(
                                "{\"revision\":0,\"value\":[{\"id\":\"idea\",\"projectId\":\"" + id
                                                + "\",\"content\":\"Ideia\"}]}"),
                                200);
                String backup = request(a, get("/backup"), 200).toString();
                assertFalse(backup.contains("passwordHash"));
                assertFalse(backup.contains("verificationToken"));
                request(a, post("/backup").content(Objects.requireNonNull(backup)), 204);
                var stories = request(a, get("/stories"), 200);
                assertEquals(1, stories.size());
                String restored = stories.get(0).get("id").asString();
                assertNotEquals(id, restored);
                assertEquals(2, request(a, get("/characters"), 200).size());
                assertEquals(1, request(a, get("/stories/" + restored + "/character-relationships"), 200).size());
                assertEquals(restored,
                                request(a, get("/workspace"), 200).get("ideas").get("value").get(0).get("projectId")
                                                .asString());
                assertEquals(untouched, request(b, get("/stories"), 200).get(0).get("id").asString());
                request(a, delete("/backup"), 204);
                assertEquals(0, request(a, get("/stories"), 200).size());
                assertEquals(1, request(b, get("/stories"), 200).size());
        }

        @Test
        void malformedBackupRollsBackAndChapterHtmlIsSanitized() throws Exception {
                var a = account();
                String id = story(a);
                var chapter = request(a, post("/stories/" + id + "/chapters").content(
                                "{\"title\":\"Texto\",\"content\":\"<p onclick='evil()'><b>Seguro</b><img src=x onerror='evil()'><script>evil()</script></p>\"}"),
                                201);
                assertEquals("<p><b>Seguro</b></p>", chapter.get("content").asString());
                var backup = mapper.createObjectNode();
                backup.put("schemaVersion", 1);
                backup.set("records", mapper.createObjectNode());
                backup.set("workspace", mapper.createObjectNode());
                request(a, post("/backup").content(Objects.requireNonNull(backup.toString())), 400);
                assertEquals(id, request(a, get("/stories"), 200).get(0).get("id").asString());
                request(a, post("/stories").content("{\"title\":\"\"}"), 400);
        }

        @Test
        void structuredWorldResourcesEnforceOwnershipAndSameStoryReferences() throws Exception {
                var a = account();
                var b = account();
                String first = story(a);
                String second = story(a);
                String location = request(a,
                                post("/world/locations").content(
                                                "{\"name\":\"Cidade\",\"story\":{\"id\":\"" + first + "\"}}"),
                                201)
                                .get("id").asString();
                request(b, put("/world/locations/" + location).content("{\"name\":\"Intruso\"}"), 404);
                request(b, delete("/world/locations/" + location), 404);
                assertEquals(0, request(b, get("/world/locations"), 200).size());
                request(a, post("/world/organizations").content("{\"name\":\"Guilda\",\"story\":{\"id\":\"" + second
                                + "\"},\"headquartersLocation\":{\"id\":\"" + location + "\"}}"), 400);
                request(a, post("/world/organizations").content("{\"name\":\"Guilda\",\"story\":{\"id\":\"" + first
                                + "\"},\"headquartersLocation\":{\"id\":\"" + location + "\"}}"), 201);
                request(a, post("/world/events").content("{\"title\":\"Encontro\",\"story\":{\"id\":\"" + first
                                + "\"},\"location\":{\"id\":\"" + location + "\"}}"), 201);
                String backup = request(a, get("/backup"), 200).toString();
                request(a, post("/backup").content(Objects.requireNonNull(backup)), 204);
                assertEquals(1, request(a, get("/world/locations"), 200).size());
                assertEquals(1, request(a, get("/world/organizations"), 200).size());
                assertEquals(1, request(a, get("/world/events"), 200).size());
        }

        @Test
        void concurrentChapterCreationKeepsUniquePositions() throws Exception {
                var a = account();
                String id = story(a);
                try (var pool = Executors.newFixedThreadPool(2)) {
                        var first = pool
                                        .submit(() -> request(a, post("/stories/" + id + "/chapters")
                                                        .content("{\"title\":\"A\"}"), 201));
                        var second = pool
                                        .submit(() -> request(a, post("/stories/" + id + "/chapters")
                                                        .content("{\"title\":\"B\"}"), 201));
                        assertNotEquals(first.get(15, TimeUnit.SECONDS).get("orderIndex").asInt(),
                                        second.get(15, TimeUnit.SECONDS).get("orderIndex").asInt());
                }
        }

        @Test
        void worldCatalogLinksCanBeClearedAndLocationCyclesAreRejected() throws Exception {
                var a = account();
                String story = story(a);
                String otherStory = story(a);
                String race = request(a,
                                post("/races").content("{\"name\":\"Elfos\",\"story\":{\"id\":\"" + story + "\"}}"),
                                201).get("id").asString();
                String character = request(a, post("/characters").content("{\"name\":\"Clara\",\"story\":{\"id\":\""
                                + story + "\"},\"race\":{\"id\":\"" + race + "\"}}"), 201).get("id").asString();
                String creature = request(a, post("/creatures").content("{\"name\":\"Guardião\",\"story\":{\"id\":\""
                                + story + "\"},\"race\":{\"id\":\"" + race + "\"}}"), 201).get("id").asString();
                request(a, post("/creatures").content("{\"name\":\"Intruso\",\"story\":{\"id\":\"" + otherStory
                                + "\"},\"race\":{\"id\":\"" + race + "\"}}"), 404);
                request(a, put("/characters/" + character).content("{\"name\":\"Clara\"}"), 200);
                request(a, put("/creatures/" + creature).content("{\"name\":\"Guardião\"}"), 200);
                assertEquals(race, request(a, get("/characters/" + character), 200).path("race").path("id").asString());
                assertEquals(race, request(a, get("/creatures/" + creature), 200).path("race").path("id").asString());
                request(a, put("/characters/" + character).content("{\"name\":\"Clara\",\"race\":null}"), 200);
                request(a, put("/creatures/" + creature).content("{\"name\":\"Guardião\",\"race\":null}"), 200);
                assertTrue(request(a, get("/characters/" + character), 200).get("race").isNull());
                assertTrue(request(a, get("/creatures/" + creature), 200).get("race").isNull());
                request(a, delete("/races/" + race), 204);
                String parent = request(a,
                                post("/world/locations").content(
                                                "{\"name\":\"Reino\",\"story\":{\"id\":\"" + story + "\"}}"),
                                201).get("id").asString();
                String child = request(a,
                                post("/world/locations").content("{\"name\":\"Cidade\",\"story\":{\"id\":\"" + story
                                                + "\"},\"parentLocation\":{\"id\":\"" + parent + "\"}}"),
                                201).get("id").asString();
                request(a, put("/world/locations/" + parent).content("{\"parentLocation\":{\"id\":\"" + child + "\"}}"),
                                400);
                var locations = request(a, get("/world/locations?storyId=" + story), 200);
                assertEquals(2, locations.size());
                for (JsonNode location : locations) {
                        assertTrue(location.hasNonNull("id"));
                        assertEquals(story, location.path("story").path("id").asString());
                }
                var exported = request(a, get("/backup"), 200);
                for (JsonNode location : exported.path("records").path("Location"))
                        assertTrue(location.hasNonNull("id"));
                request(a, post("/backup").content(Objects.requireNonNull(exported.toString())), 204);
        }

        @Autowired
        org.springframework.jdbc.core.JdbcTemplate jdbc;

        @Test
        void collectionsUseOwnTablesAndImportLegacyBackupWithoutCopies() throws Exception {
                var a = account();
                String book = story(a);
                var backup = (tools.jackson.databind.node.ObjectNode) request(a, get("/backup"), 200);
                var documents = (tools.jackson.databind.node.ObjectNode) backup.get("workspace");
                documents.set("ideas",
                                mapper.readTree("{\"revision\":0,\"value\":[{\"id\":\"legacy_idea\",\"projectId\":\""
                                                + book + "\",\"content\":\"Ideia antiga\",\"category\":\"Mundo\"}]}"));
                documents.set("goals", mapper
                                .readTree("{\"revision\":0,\"value\":[{\"id\":\"legacy_goal\",\"title\":\"Escrever\","
                                                + "\"unit\":\"palavras\",\"current\":400,\"target\":500,\"completed\":false}]}"));
                request(a, post("/backup").content(backup.toString()), 204);
                assertEquals(1, jdbc.queryForObject("select count(*) from ideas where profile_id=?", Integer.class,
                                a.id()));
                assertEquals(1, jdbc.queryForObject("select count(*) from goals where profile_id=?", Integer.class,
                                a.id()));
                assertEquals(0, jdbc.queryForObject("select count(*) from workspace_sections where id in (?,?)",
                                Integer.class, a.id() + ":ideas", a.id() + ":goals"));
                assertEquals("Mundo", jdbc.queryForObject("select category from ideas where profile_id=?", String.class,
                                a.id()));
                var current = request(a, get("/workspace"), 200);
                assertEquals("legacy_idea", current.path("ideas").path("value").get(0).path("id").asString());
                assertEquals(400, current.path("goals").path("value").get(0).path("current").asInt());
                var canonical = request(a, get("/backup"), 200);
                assertFalse(canonical.path("workspace").has("ideas"));
                assertFalse(canonical.path("workspace").has("goals"));
                request(a, post("/backup").content(canonical.toString()), 204);
                assertEquals(1, request(a, get("/workspace"), 200).path("ideas").path("value").size());
                assertEquals(1, request(a, get("/workspace"), 200).path("goals").path("value").size());
                String restoredBook = request(a, get("/stories"), 200).get(0).path("id").asString();
                request(a, delete("/stories/" + restoredBook), 204);
                assertEquals(0, jdbc.queryForObject("select count(*) from ideas where profile_id=?", Integer.class,
                                a.id()));
                assertEquals(1, jdbc.queryForObject("select count(*) from goals where profile_id=?", Integer.class,
                                a.id()));
        }
}
