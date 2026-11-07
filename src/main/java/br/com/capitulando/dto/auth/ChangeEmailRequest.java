package br.com.capitulando.dto.auth;

import jakarta.validation.constraints.*;

public record ChangeEmailRequest(@NotBlank @Email @Size(max = 320) String email, @NotBlank String currentPassword) {
}
