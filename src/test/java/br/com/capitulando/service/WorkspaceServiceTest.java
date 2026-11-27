package br.com.capitulando.service;

import br.com.capitulando.model.Profile;
import br.com.capitulando.model.Story;
import br.com.capitulando.model.User;
import br.com.capitulando.model.WorkspaceSection;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Workspace: revisões, validação e isolamento com Mockito")
class WorkspaceServiceTest {
    @Mock
    private EntityManager em;

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID owner = UUID.randomUUID();
    private WorkspaceService service;

    @BeforeEach
    void setUp() {
        service = new WorkspaceService(em, mapper);
    }

    @Test
    void save_deveCriarDocumentoComPrimeiraRevisao() {
        when(em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE)).thenReturn(new User());
        var input = document(0, "{\"themeMode\":\"dark\"}");

        var invalidSection = assertThrows(ResponseStatusException.class,
                () -> service.save(owner, "desconhecida", input));
        assertEquals(400, invalidSection.getStatusCode().value());
        verifyNoInteractions(em);

        var result = service.save(owner, "settings", input);

        var captor = ArgumentCaptor.forClass(WorkspaceSection.class);
        verify(em).persist(captor.capture());
        assertAll(
                () -> assertEquals(owner + ":settings", captor.getValue().getId()),
                () -> assertEquals(1, captor.getValue().getRevision()),
                () -> assertEquals(input.value(), mapper.readTree(captor.getValue().getContent())),
                () -> assertEquals(1, result.revision()),
                () -> assertEquals(input.value(), result.value()));
        var order = inOrder(em);
        order.verify(em).find(User.class, owner, LockModeType.PESSIMISTIC_WRITE);
        order.verify(em).find(WorkspaceSection.class, owner + ":settings");
        order.verify(em).persist(captor.getValue());
    }

    @Test
    void save_deveAtualizarDocumentoExistenteEIncrementarRevisao() {
        var row = row("settings", 4, "{\"themeMode\":\"light\"}");
        when(em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE)).thenReturn(new User());
        when(em.find(WorkspaceSection.class, row.getId())).thenReturn(row);

        var result = service.save(owner, "settings", document(4, "{\"themeMode\":\"dark\"}"));

        assertEquals(5, result.revision());
        assertEquals(5, row.getRevision());
        assertEquals("dark", mapper.readTree(row.getContent()).path("themeMode").asString());
        verify(em, never()).persist(any());
    }

    @Test
    void save_deveRecusarRevisaoAntigaSemSobrescreverDados() {
        var row = row("settings", 4, "{\"themeMode\":\"light\"}");
        when(em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE)).thenReturn(new User());
        when(em.find(WorkspaceSection.class, row.getId())).thenReturn(row);

        var error = assertThrows(ResponseStatusException.class,
                () -> service.save(owner, "settings", document(3, "{\"themeMode\":\"dark\"}")));

        assertEquals(409, error.getStatusCode().value());
        assertEquals(4, row.getRevision());
        assertEquals("light", mapper.readTree(row.getContent()).path("themeMode").asString());
        verify(em, never()).persist(any());
    }

    @Test
    void save_deveRecusarContaInexistenteSemCriarDocumento() {
        when(em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE)).thenReturn(null);

        var error = assertThrows(ResponseStatusException.class,
                () -> service.save(owner, "settings", document(0, "{}")));

        assertEquals(404, error.getStatusCode().value());
        verify(em, never()).find(WorkspaceSection.class, owner + ":settings");
        verify(em, never()).persist(any());
    }

    @ParameterizedTest(name = "recusa {0}: {1}")
    @CsvSource(delimiter = '|', value = {
            "settings | []",
            "ideas | {}",
            "settings | {\"themeMode\":\"sepia\"}",
            "settings | {\"reminderTime\":\"25:00\"}",
            "settings | {\"dailyReminder\":\"true\"}",
            "goals | [{\"id\":\"g1\",\"title\":\"\",\"unit\":\"palavras\",\"current\":0,\"target\":10}]",
            "goals | [{\"id\":\"g1\",\"title\":\"Escrever\",\"unit\":\"palavras\",\"current\":0.5,\"target\":10}]"
    })
    void save_deveRejeitarDocumentoInvalidoAntesDeAcessarBanco(String section, String json) {
        var input = mock(WorkspaceService.Document.class);
        when(input.value()).thenReturn(mapper.readTree(json));

        var error = assertThrows(ResponseStatusException.class,
                () -> service.save(owner, section, input));

        assertEquals(400, error.getStatusCode().value());
        verify(input, atLeastOnce()).value();
        verifyNoInteractions(em);
    }

    @Test
    void save_deveRecusarIdsRepetidosSemPersistir() {
        when(em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE)).thenReturn(new User());
        String goal = "{\"id\":\"g1\",\"title\":\"Escrever\",\"unit\":\"palavras\",\"current\":0,\"target\":10}";

        var error = assertThrows(ResponseStatusException.class,
                () -> service.save(owner, "goals", document(0, "[" + goal + "," + goal + "]")));

        assertEquals(400, error.getStatusCode().value());
        verify(em, never()).persist(any());
    }

    @Test
    void save_deveRecusarIdeiaVinculadaAHistoriaDeOutraConta() {
        UUID storyId = UUID.randomUUID();
        var profile = new Profile();
        profile.setId(UUID.randomUUID());
        var story = new Story();
        story.setProfile(profile);
        when(em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE)).thenReturn(new User());
        when(em.find(br.com.capitulando.model.CollectionRevision.class, owner + ":ideas")).thenReturn(null);
        when(em.find(Story.class, storyId)).thenReturn(story);
        var input = document(0, "[{\"id\":\"i1\",\"content\":\"Ideia\",\"projectId\":\"" + storyId + "\"}]");

        var error = assertThrows(ResponseStatusException.class, () -> service.save(owner, "ideas", input));

        assertEquals(400, error.getStatusCode().value());
        verify(em, never()).persist(any());
    }

    @Test
    void read_deveRetornarValoresPadraoParaContaSemDocumentos() {
        var query = mock(jakarta.persistence.Query.class);
        when(em.createQuery(anyString())).thenReturn(query);
        when(query.setParameter(eq("owner"), eq(owner))).thenReturn(query);
        when(query.getResultList()).thenReturn(java.util.List.of());
        when(em.find(eq(br.com.capitulando.model.CollectionRevision.class), anyString())).thenReturn(null);
        when(em.find(eq(WorkspaceSection.class), anyString())).thenReturn(null);
        when(em.find(Profile.class, owner)).thenReturn(null);
        var result = service.read(owner);

        assertEquals(WorkspaceService.SECTIONS, result.keySet());
        for (String section : WorkspaceService.SECTIONS) {
            assertEquals(0, result.get(section).revision());
            assertTrue(result.get(section).value().isEmpty());
        }
        assertTrue(result.get("ideas").value().isArray());
        assertTrue(result.get("settings").value().isObject());
        verify(em, times(WorkspaceService.SECTIONS.size() - 2)).find(eq(WorkspaceSection.class), anyString());
        verify(em).find(Profile.class, owner);
        verify(em, never()).persist(any());
    }

    @Test
    void removeStory_devePreservarRegistrosDeOutrosLivros() {
        UUID removedStory = UUID.randomUUID();
        UUID keptStory = UUID.randomUUID();
        var query = mock(jakarta.persistence.Query.class);
        when(em.createQuery(anyString())).thenReturn(query);
        when(query.setParameter(eq("owner"), eq(owner))).thenReturn(query);
        when(query.setParameter(eq("story"), eq(removedStory))).thenReturn(query);
        var row = row("concepts", 2, "[{\"id\":\"remover\",\"projectId\":\"" + removedStory
                + "\"},{\"id\":\"manter\",\"projectId\":\"" + keptStory + "\"}]");
        when(em.find(WorkspaceSection.class, row.getId())).thenReturn(row);

        service.removeStory(owner, removedStory);

        var remaining = mapper.readTree(row.getContent());
        assertEquals(1, remaining.size());
        assertEquals("manter", remaining.get(0).path("id").asString());
        assertEquals(3, row.getRevision());
        verify(em, never()).remove(any());
    }

    private WorkspaceService.Document document(long revision, String json) {
        return new WorkspaceService.Document(revision, mapper.readTree(json));
    }

    private WorkspaceSection row(String section, long revision, String content) {
        var row = new WorkspaceSection();
        row.setId(owner + ":" + section);
        row.setRevision(revision);
        row.setContent(content);
        return row;
    }
}
