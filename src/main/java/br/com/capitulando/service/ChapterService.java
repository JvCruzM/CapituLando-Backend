package br.com.capitulando.service;

import br.com.capitulando.dto.ChapterRequest;
import br.com.capitulando.dto.ChapterResponse;
import br.com.capitulando.model.Chapter;
import br.com.capitulando.model.ChapterStatus;
import br.com.capitulando.model.Story;
import br.com.capitulando.model.User;
import br.com.capitulando.repository.ChapterRepository;
import br.com.capitulando.repository.StoryRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@org.springframework.transaction.annotation.Transactional
public class ChapterService {

    private final ChapterRepository repository;
    private final StoryRepository storyRepository;
    private final EntityManager em;
    private final WorkspaceService workspace;

    public ChapterService(ChapterRepository repository, StoryRepository storyRepository,
            EntityManager em, WorkspaceService workspace) {
        this.repository = repository;
        this.storyRepository = storyRepository;
        this.em = em;
        this.workspace = workspace;
    }

    public List<ChapterResponse> findAll(UUID storyId, UUID profileId) {
        findOwnedStory(storyId, profileId);
        return repository.findByStoryIdAndStoryProfileIdOrderByOrderIndexAsc(storyId, profileId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    public ChapterResponse findById(UUID storyId, UUID chapterId, UUID profileId) {
        return toResponse(findOwnedChapter(storyId, chapterId, profileId));
    }

    public ChapterResponse save(UUID storyId, UUID profileId, ChapterRequest request) {
        Story story = storyRepository.lockOwned(storyId, profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "História não encontrada."));
        Instant now = Instant.now();

        Chapter chapter = new Chapter();
        chapter.setStory(story);
        chapter.setOrderIndex(request.orderIndex() == null ? nextOrderIndex(storyId) : request.orderIndex());
        chapter.setTitle(request.title().trim());
        chapter.setContent(clean(request.content()));
        chapter.setStatus(request.status() == null ? ChapterStatus.DRAFT : request.status());
        chapter.setWordCount(countWords(request.content()));
        chapter.setCreatedAt(now);
        chapter.setUpdatedAt(now);
        if (chapter.getStatus() == ChapterStatus.PUBLISHED) {
            chapter.setPublishedAt(now);
        }

        return toResponse(repository.save(chapter));
    }

    public ChapterResponse update(UUID storyId, UUID chapterId, UUID profileId, ChapterRequest request) {
        Chapter existing = findOwnedChapter(storyId, chapterId, profileId);
        if (request.revision() == null || request.revision() != existing.getRevision())
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Este capítulo foi alterado em outra sessão ou sua cópia não tem revisão. Seu texto foi preservado; carregue a versão atual ou salve sua cópia como novo rascunho.");
        existing.setOrderIndex(request.orderIndex() == null ? existing.getOrderIndex() : request.orderIndex());
        existing.setTitle(request.title().trim());
        existing.setContent(clean(request.content()));
        existing.setWordCount(countWords(request.content()));
        if (request.status() != null) {
            existing.setStatus(request.status());
            if (request.status() == ChapterStatus.PUBLISHED && existing.getPublishedAt() == null) {
                existing.setPublishedAt(Instant.now());
            }
        }
        existing.setUpdatedAt(Instant.now());

        Chapter saved = repository.save(existing);
        repository.flush();
        return toResponse(saved);
    }

    public void delete(UUID storyId, UUID chapterId, UUID profileId) {
        em.find(User.class, profileId, LockModeType.PESSIMISTIC_WRITE);
        Chapter chapter = findOwnedChapter(storyId, chapterId, profileId);
        em.lock(chapter.getStory(), LockModeType.PESSIMISTIC_WRITE);
        repository.detachEvents(storyId, chapterId, Instant.now());
        workspace.detachDeletedChapter(profileId, chapterId);
        repository.delete(chapter);
    }

    private Story findOwnedStory(UUID storyId, UUID profileId) {
        return storyRepository.findByIdAndProfileId(storyId, profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "História não encontrada."));
    }

    private Chapter findOwnedChapter(UUID storyId, UUID chapterId, UUID profileId) {
        return repository.findByIdAndStoryIdAndStoryProfileId(chapterId, storyId, profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Capítulo não encontrado."));
    }

    private Integer nextOrderIndex(UUID storyId) {
        return repository.findTopByStoryIdOrderByOrderIndexDesc(storyId)
                .map(chapter -> chapter.getOrderIndex() + 1)
                .orElse(1);
    }

    private String clean(String value) {
        if (value == null)
            return "";
        return org.jsoup.Jsoup.clean(value, "", org.jsoup.safety.Safelist.none().addTags(
                "p", "br", "div", "span", "b", "strong", "i", "em", "u", "h1", "h2", "h3", "blockquote", "ul", "ol",
                "li"),
                new org.jsoup.nodes.Document.OutputSettings().prettyPrint(false));
    }

    private Integer countWords(String content) {
        if (content == null || content.isBlank()) {
            return 0;
        }
        String plainText = content
                .replaceAll("(?s)<[^>]*>", " ")
                .replace("&nbsp;", " ")
                .replace("&#160;", " ");
        return plainText.trim().isEmpty() ? 0 : plainText.trim().split("\\s+").length;
    }

    private ChapterResponse toResponse(Chapter chapter) {
        return new ChapterResponse(
                chapter.getId(),
                chapter.getStory().getId(),
                chapter.getOrderIndex(),
                chapter.getTitle(),
                chapter.getContent(),
                chapter.getWordCount(),
                chapter.getStatus(),
                chapter.getPublishedAt(),
                chapter.getCreatedAt(),
                chapter.getUpdatedAt(),
                chapter.getRevision());
    }
}
