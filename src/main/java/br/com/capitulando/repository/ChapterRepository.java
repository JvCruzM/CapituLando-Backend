package br.com.capitulando.repository;

import br.com.capitulando.model.Chapter;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

@Repository
public interface ChapterRepository extends JpaRepository<Chapter, UUID> {
        List<Chapter> findByStoryIdAndStoryProfileIdOrderByOrderIndexAsc(UUID storyId, UUID profileId);

        Optional<Chapter> findByIdAndStoryIdAndStoryProfileId(UUID id, UUID storyId, UUID profileId);

        Optional<Chapter> findTopByStoryIdOrderByOrderIndexDesc(UUID storyId);

        @Modifying
        @Query("update Event e set e.chapter = null, e.updatedAt = :now"
                        + " where e.story.id = :storyId and e.chapter.id = :chapterId")
        void detachEvents(@Param("storyId") UUID storyId, @Param("chapterId") UUID chapterId,
                        @Param("now") Instant now);
}
