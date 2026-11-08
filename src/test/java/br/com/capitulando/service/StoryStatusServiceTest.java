package br.com.capitulando.service;

import br.com.capitulando.model.StoryStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;

class StoryStatusServiceTest {

    private final StoryStatusService service = new StoryStatusService();

    @Test
    void findAll_deveRetornarTodosOsStatusDisponiveis() {
        StoryStatus[] available = StoryStatus.values();
        try (var statusCatalog = mockStatic(StoryStatus.class)) {
            statusCatalog.when(StoryStatus::values).thenReturn(available);

            assertEquals(List.of(available), service.findAll());

            statusCatalog.verify(StoryStatus::values);
        }
    }
}
