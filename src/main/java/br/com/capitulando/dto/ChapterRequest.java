package br.com.capitulando.dto;

import br.com.capitulando.model.ChapterStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChapterRequest(
                @NotBlank @Size(max = 200) String title,
                @Size(max = 2000000) String content,
                @jakarta.validation.constraints.Min(1) Integer orderIndex,
                ChapterStatus status,
                @jakarta.validation.constraints.PositiveOrZero Long revision) {
}
