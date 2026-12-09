package br.com.capitulando.service;

import br.com.capitulando.dto.CharacterRelationshipRequest;
import br.com.capitulando.model.Character;
import br.com.capitulando.model.CharacterRelationship;
import br.com.capitulando.model.Story;
import br.com.capitulando.repository.CharacterRelationshipRepository;
import br.com.capitulando.repository.CharacterRepository;
import br.com.capitulando.repository.StoryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Relacionamentos: regras e autorização com mocks e stubs")
class CharacterRelationshipServiceTest {
    @Mock
    private CharacterRelationshipRepository repository;
    @Mock
    private CharacterRepository characters;
    @Mock
    private StoryRepository stories;
    @InjectMocks
    private CharacterRelationshipService service;

    private final UUID owner = UUID.randomUUID();
    private final UUID storyId = UUID.randomUUID();
    private final UUID sourceId = UUID.randomUUID();
    private final UUID targetId = UUID.randomUUID();

    @ParameterizedTest(name = "nível {0} deve resultar em {1}")
    @CsvSource(value = { "null,3", "-1,1", "4,4", "9,9", "12,10" }, nullValues = "null")
    void save_deveNormalizarTipoENivelEPersistirVinculos(Integer level, int expected) {
        var story = new Story();
        story.setId(storyId);
        when(stories.findByIdAndProfileId(storyId, owner)).thenReturn(Optional.of(story));
        stubCharacters();
        UUID savedId = UUID.randomUUID();
        when(repository.save(any(CharacterRelationship.class))).thenAnswer(invocation -> {
            CharacterRelationship saved = invocation.getArgument(0);
            saved.setId(savedId);
            return saved;
        });

        var result = service.save(storyId, owner, request(level));

        var captor = ArgumentCaptor.forClass(CharacterRelationship.class);
        verify(repository).save(captor.capture());
        assertAll(
                () -> assertSame(story, captor.getValue().getStory()),
                () -> assertEquals(savedId, result.id()),
                () -> assertEquals(sourceId, result.sourceCharacterId()),
                () -> assertEquals(targetId, result.targetCharacterId()),
                () -> assertEquals("Amizade", result.type()),
                () -> assertEquals("Desde a infância", result.description()),
                () -> assertEquals(expected, result.level()));
        var order = inOrder(stories, characters, repository);
        order.verify(stories).findByIdAndProfileId(storyId, owner);
        order.verify(characters).countByIdInAndStory_IdAndStory_Profile_Id(List.of(sourceId, targetId), storyId, owner);
        order.verify(repository).save(captor.getValue());
    }

    @Test
    void save_deveRecusarHistoriaDeOutraContaSemConsultarPersonagens() {
        when(stories.findByIdAndProfileId(storyId, owner)).thenReturn(Optional.empty());

        var error = assertThrows(ResponseStatusException.class,
                () -> service.save(storyId, owner, request(3)));

        assertEquals(404, error.getStatusCode().value());
        verifyNoInteractions(characters, repository);
    }

    @Test
    void save_deveRecusarRelacionamentoDoPersonagemConsigoMesmo() {
        when(stories.findByIdAndProfileId(storyId, owner)).thenReturn(Optional.of(new Story()));

        var error = assertThrows(ResponseStatusException.class, () -> service.save(storyId, owner,
                new CharacterRelationshipRequest(sourceId, sourceId, "Amizade", null, 3)));

        assertEquals(400, error.getStatusCode().value());
        verifyNoInteractions(characters, repository);
    }

    @Test
    void save_deveRecusarPersonagemDeOutroLivroSemPersistir() {
        when(stories.findByIdAndProfileId(storyId, owner)).thenReturn(Optional.of(new Story()));
        when(characters.countByIdInAndStory_IdAndStory_Profile_Id(List.of(sourceId, targetId), storyId, owner))
                .thenReturn(1L);

        var error = assertThrows(ResponseStatusException.class,
                () -> service.save(storyId, owner, request(3)));

        assertEquals(404, error.getStatusCode().value());
        verify(characters, never()).getReferenceById(any());
        verifyNoInteractions(repository);
    }

    @Test
    void update_devePreservarCriacaoEAtualizarDados() {
        var existing = relationship();
        Instant created = Instant.parse("2026-01-01T00:00:00Z");
        existing.setCreatedAt(created);
        when(repository.findByIdAndStory_IdAndStory_Profile_Id(existing.getId(), storyId, owner))
                .thenReturn(Optional.of(existing));
        stubCharacters();
        when(repository.save(existing)).thenReturn(existing);

        var result = service.update(storyId, existing.getId(), owner, request(5));

        assertEquals(created, result.createdAt());
        assertNotNull(result.updatedAt());
        assertEquals("Amizade", result.type());
        assertEquals(5, result.level());
        verify(repository).save(existing);
    }

    @Test
    void update_deveRecusarVinculoInacessivelSemAlterarPersonagens() {
        UUID id = UUID.randomUUID();
        when(repository.findByIdAndStory_IdAndStory_Profile_Id(id, storyId, owner)).thenReturn(Optional.empty());

        var error = assertThrows(ResponseStatusException.class,
                () -> service.update(storyId, id, owner, request(3)));

        assertEquals(404, error.getStatusCode().value());
        verifyNoInteractions(characters);
        verify(repository, never()).save(any());
    }

    @Test
    void delete_deveExcluirSomenteVinculoDaHistoriaEDaConta() {
        var existing = relationship();
        when(repository.findByIdAndStory_IdAndStory_Profile_Id(existing.getId(), storyId, owner))
                .thenReturn(Optional.of(existing));

        service.delete(storyId, existing.getId(), owner);

        verify(repository).delete(existing);
        verifyNoInteractions(characters);
    }

    @Test
    void delete_deveRecusarVinculoInacessivelSemExcluir() {
        UUID id = UUID.randomUUID();
        when(repository.findByIdAndStory_IdAndStory_Profile_Id(id, storyId, owner)).thenReturn(Optional.empty());

        var error = assertThrows(ResponseStatusException.class, () -> service.delete(storyId, id, owner));

        assertEquals(404, error.getStatusCode().value());
        verify(repository, never()).delete(any());
    }

    @Test
    void findAll_deveConverterVinculosDaHistoriaEmRespostas() {
        var existing = relationship();
        when(stories.findByIdAndProfileId(storyId, owner)).thenReturn(Optional.of(existing.getStory()));
        when(repository.findAllByStory_IdAndStory_Profile_IdOrderByCreatedAtAsc(storyId, owner))
                .thenReturn(List.of(existing));

        var result = service.findAll(storyId, owner);

        assertEquals(1, result.size());
        assertEquals(existing.getId(), result.getFirst().id());
        assertEquals(sourceId, result.getFirst().sourceCharacterId());
        assertEquals(targetId, result.getFirst().targetCharacterId());
        verify(repository).findAllByStory_IdAndStory_Profile_IdOrderByCreatedAtAsc(storyId, owner);
    }

    private void stubCharacters() {
        when(characters.countByIdInAndStory_IdAndStory_Profile_Id(List.of(sourceId, targetId), storyId, owner))
                .thenReturn(2L);
        when(characters.getReferenceById(sourceId)).thenReturn(character(sourceId));
        when(characters.getReferenceById(targetId)).thenReturn(character(targetId));
    }

    private CharacterRelationshipRequest request(Integer level) {
        return new CharacterRelationshipRequest(sourceId, targetId, "  Amizade  ", "Desde a infância", level);
    }

    private Character character(UUID id) {
        var character = new Character();
        character.setId(id);
        return character;
    }

    private CharacterRelationship relationship() {
        var story = new Story();
        story.setId(storyId);
        var relationship = new CharacterRelationship();
        relationship.setId(UUID.randomUUID());
        relationship.setStory(story);
        relationship.setSourceCharacter(character(sourceId));
        relationship.setTargetCharacter(character(targetId));
        return relationship;
    }
}
