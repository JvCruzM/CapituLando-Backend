package br.com.capitulando.service;

import br.com.capitulando.dto.ChapterRequest;
import br.com.capitulando.dto.ChapterResponse;
import br.com.capitulando.model.Chapter;
import br.com.capitulando.model.ChapterStatus;
import br.com.capitulando.model.Profile;
import br.com.capitulando.model.Story;
import br.com.capitulando.model.User;
import br.com.capitulando.repository.ChapterRepository;
import br.com.capitulando.repository.StoryRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class ChapterServiceTest {

        @Mock
        private ChapterRepository repository;
        @Mock
        private StoryRepository storyRepository;
        @Mock
        private EntityManager em;
        @Mock
        private WorkspaceService workspace;
        @InjectMocks
        private ChapterService service;

        @Test
        void save_deveCriarCapituloVinculadoEContarPalavras() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                when(storyRepository.lockOwned(story.getId(), profileId)).thenReturn(Optional.of(story));
                when(repository.findTopByStoryIdOrderByOrderIndexDesc(story.getId())).thenReturn(Optional.empty());
                when(repository.save(any(Chapter.class))).thenAnswer(invocation -> {
                        Chapter chapter = invocation.getArgument(0);
                        chapter.setId(UUID.randomUUID());
                        return chapter;
                });

                ChapterResponse result = service.save(story.getId(), profileId,
                                new ChapterRequest("  Primeiro capítulo  ", "Uma história começa aqui.", null, null,
                                                0L));

                assertEquals(story.getId(), result.storyId());
                assertEquals(1, result.orderIndex());
                assertEquals("Primeiro capítulo", result.title());
                assertEquals(4, result.wordCount());
                assertEquals(ChapterStatus.DRAFT, result.status());
                assertNotNull(result.createdAt());
                verify(repository).save(any(Chapter.class));
        }

        @Test
        void save_deveRecusarHistoriaDeOutroPerfil() {
                UUID storyId = UUID.randomUUID();
                UUID profileId = UUID.randomUUID();
                when(storyRepository.lockOwned(storyId, profileId)).thenReturn(Optional.empty());

                var error = assertThrows(ResponseStatusException.class, () -> service.save(storyId, profileId,
                                new ChapterRequest("Capítulo", "Conteúdo", null, null, 0L)));
                assertEquals(404, error.getStatusCode().value());
                verifyNoInteractions(repository);
        }

        @Test
        void save_deveContarPalavrasDoConteudoFormatadoSemContarTags() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                when(storyRepository.lockOwned(story.getId(), profileId)).thenReturn(Optional.of(story));
                when(repository.findTopByStoryIdOrderByOrderIndexDesc(story.getId())).thenReturn(Optional.empty());
                when(repository.save(any(Chapter.class))).thenAnswer(invocation -> {
                        Chapter chapter = invocation.getArgument(0);
                        chapter.setId(UUID.randomUUID());
                        return chapter;
                });

                ChapterResponse result = service.save(story.getId(), profileId,
                                new ChapterRequest("Capítulo", "<p>Uma</p><p>história com quatro palavras</p>", null,
                                                null, 0L));

                assertEquals(5, result.wordCount());
                verify(repository).save(any(Chapter.class));
        }

        @Test
        void update_deveAtualizarSomenteCapituloDaHistoriaEPerfilInformados() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                UUID chapterId = UUID.randomUUID();
                Chapter existing = new Chapter();
                existing.setId(chapterId);
                existing.setStory(story);
                existing.setOrderIndex(1);
                existing.setTitle("Antigo");
                existing.setContent("texto velho");
                existing.setCreatedAt(Instant.now());
                existing.setUpdatedAt(Instant.now());
                when(repository.findByIdAndStoryIdAndStoryProfileId(chapterId, story.getId(), profileId))
                                .thenReturn(Optional.of(existing));
                when(repository.save(existing)).thenReturn(existing);

                ChapterResponse result = service.update(story.getId(), chapterId, profileId,
                                new ChapterRequest("Novo", "  uma   história\ncom palavras  ", null,
                                                ChapterStatus.IN_REVIEW, 0L));

                assertEquals("Novo", result.title());
                assertEquals(4, result.wordCount());
                assertEquals(ChapterStatus.IN_REVIEW, result.status());
                verify(repository).save(existing);
        }

        @Test
        void save_deveUsarProximaOrdemERegistrarPublicacao() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                Chapter last = new Chapter();
                last.setOrderIndex(7);
                when(storyRepository.lockOwned(story.getId(), profileId)).thenReturn(Optional.of(story));
                when(repository.findTopByStoryIdOrderByOrderIndexDesc(story.getId())).thenReturn(Optional.of(last));
                when(repository.save(any(Chapter.class))).thenAnswer(invocation -> invocation.getArgument(0));

                var result = service.save(story.getId(), profileId,
                                new ChapterRequest("Publicação", "Texto final", null, ChapterStatus.PUBLISHED, 0L));

                assertEquals(8, result.orderIndex());
                assertEquals(ChapterStatus.PUBLISHED, result.status());
                assertEquals(result.createdAt(), result.publishedAt());
                assertNotNull(result.publishedAt());
                verify(repository).save(any(Chapter.class));
        }

        @Test
        void save_deveSanitizarHtmlPreservandoFormatacaoPermitida() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                when(storyRepository.lockOwned(story.getId(), profileId)).thenReturn(Optional.of(story));
                when(repository.save(any(Chapter.class))).thenAnswer(invocation -> invocation.getArgument(0));

                service.save(story.getId(), profileId, new ChapterRequest("Seguro",
                                "<p onclick=\"alert(1)\">Olá <strong>mundo</strong></p><script>alert(1)</script>",
                                2, ChapterStatus.DRAFT, 0L));

                var captor = ArgumentCaptor.forClass(Chapter.class);
                verify(repository).save(captor.capture());
                assertEquals("<p>Olá <strong>mundo</strong></p>", captor.getValue().getContent());
                assertNull(captor.getValue().getPublishedAt());
                verify(repository, never()).findTopByStoryIdOrderByOrderIndexDesc(any());
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = { "   ", "<p></p>", "<p>&nbsp;&#160;</p>" })
        void save_deveContarZeroPalavrasEmConteudoVazio(String content) {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                when(storyRepository.lockOwned(story.getId(), profileId)).thenReturn(Optional.of(story));
                when(repository.save(any(Chapter.class))).thenAnswer(invocation -> invocation.getArgument(0));

                var result = service.save(story.getId(), profileId,
                                new ChapterRequest("Vazio", content, 1, null, 0L));

                assertEquals(0, result.wordCount());
                verify(repository).save(any(Chapter.class));
                if (content == null)
                        assertEquals("", result.content());
        }

        @Test
        void update_devePreservarDataDaPrimeiraPublicacao() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                Chapter chapter = new Chapter();
                chapter.setId(UUID.randomUUID());
                chapter.setStory(story);
                chapter.setOrderIndex(3);
                Instant publication = Instant.parse("2026-01-01T00:00:00Z");
                chapter.setPublishedAt(publication);
                chapter.setStatus(ChapterStatus.PUBLISHED);
                when(repository.findByIdAndStoryIdAndStoryProfileId(chapter.getId(), story.getId(), profileId))
                                .thenReturn(Optional.of(chapter));
                when(repository.save(chapter)).thenReturn(chapter);

                var result = service.update(story.getId(), chapter.getId(), profileId,
                                new ChapterRequest("Revisado", "Novo texto", null, ChapterStatus.PUBLISHED, 0L));

                assertEquals(publication, result.publishedAt());
                assertEquals(3, result.orderIndex());
                assertEquals(2, result.wordCount());
                verify(repository).save(chapter);
        }

        @Test
        void update_deveRegistrarPrimeiraPublicacaoDeRascunho() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                Chapter chapter = new Chapter();
                chapter.setId(UUID.randomUUID());
                chapter.setStory(story);
                chapter.setStatus(ChapterStatus.DRAFT);
                when(repository.findByIdAndStoryIdAndStoryProfileId(chapter.getId(), story.getId(), profileId))
                                .thenReturn(Optional.of(chapter));
                when(repository.save(chapter)).thenReturn(chapter);

                var result = service.update(story.getId(), chapter.getId(), profileId,
                                new ChapterRequest("Publicado", "Texto final", 4, ChapterStatus.PUBLISHED, 0L));

                assertNotNull(result.publishedAt());
                assertEquals(ChapterStatus.PUBLISHED, result.status());
                assertEquals(4, result.orderIndex());
                verify(repository).save(chapter);
        }

        @Test
        void update_deveRecusarCapituloInacessivelSemSalvar() {
                UUID storyId = UUID.randomUUID();
                UUID chapterId = UUID.randomUUID();
                UUID profileId = UUID.randomUUID();
                when(repository.findByIdAndStoryIdAndStoryProfileId(chapterId, storyId, profileId))
                                .thenReturn(Optional.empty());

                var error = assertThrows(ResponseStatusException.class,
                                () -> service.update(storyId, chapterId, profileId,
                                                new ChapterRequest("Alterado", "Texto", null, null, 0L)));

                assertEquals(404, error.getStatusCode().value());
                verify(repository, never()).save(any());
        }

        @Test
        void update_deveRecusarRevisaoAusenteOuDesatualizadaSemAlterarTexto() {
                UUID owner = UUID.randomUUID();
                Story story = story(owner);
                Chapter chapter = new Chapter();
                chapter.setId(UUID.randomUUID());
                chapter.setStory(story);
                chapter.setContent("Texto original");
                when(repository.findByIdAndStoryIdAndStoryProfileId(chapter.getId(), story.getId(), owner))
                                .thenReturn(Optional.of(chapter));

                for (Long revision : new Long[] { null, 1L }) {
                        var error = assertThrows(ResponseStatusException.class,
                                        () -> service.update(story.getId(), chapter.getId(), owner,
                                                        new ChapterRequest("Outro", "Texto antigo", null, null,
                                                                        revision)));
                        assertEquals(409, error.getStatusCode().value());
                        assertEquals("Texto original", chapter.getContent());
                }
                verify(repository, never()).save(any());
                verify(repository, never()).flush();
        }

        @Test
        void delete_deveExcluirCapituloDaHistoriaEDaConta() {
                UUID profileId = UUID.randomUUID();
                Story story = story(profileId);
                Chapter chapter = new Chapter();
                chapter.setId(UUID.randomUUID());
                chapter.setStory(story);
                when(repository.findByIdAndStoryIdAndStoryProfileId(chapter.getId(), story.getId(), profileId))
                                .thenReturn(Optional.of(chapter));

                service.delete(story.getId(), chapter.getId(), profileId);

                verify(em).find(User.class, profileId, LockModeType.PESSIMISTIC_WRITE);
                verify(em).lock(story, LockModeType.PESSIMISTIC_WRITE);
                verify(repository).detachEvents(eq(story.getId()), eq(chapter.getId()), any(Instant.class));
                verify(workspace).detachDeletedChapter(profileId, chapter.getId());
                verify(repository).delete(chapter);
        }

        @Test
        void delete_deveRecusarCapituloInacessivelSemExcluir() {
                UUID storyId = UUID.randomUUID();
                UUID chapterId = UUID.randomUUID();
                UUID profileId = UUID.randomUUID();
                when(repository.findByIdAndStoryIdAndStoryProfileId(chapterId, storyId, profileId))
                                .thenReturn(Optional.empty());

                var error = assertThrows(ResponseStatusException.class,
                                () -> service.delete(storyId, chapterId, profileId));

                assertEquals(404, error.getStatusCode().value());
                verify(repository, never()).detachEvents(any(), any(), any());
                verifyNoInteractions(workspace);
                verify(repository, never()).delete(any());
        }

        private Story story(UUID profileId) {
                Profile profile = new Profile();
                profile.setId(profileId);
                Story story = new Story();
                story.setId(UUID.randomUUID());
                story.setProfile(profile);
                return story;
        }
}
