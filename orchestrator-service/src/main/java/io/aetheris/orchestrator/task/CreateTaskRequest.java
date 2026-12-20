package io.aetheris.orchestrator.task;

import io.aetheris.orchestrator.policy.OperationMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/**
 * {@code projectId} (optional) is an Identity project id. It is only a label
 * inside the caller's verified organization: it narrows list results and never
 * grants access to anything.
 */
public record CreateTaskRequest(
        @NotBlank String title,
        @NotBlank String command,
        OperationMode mode,
        @Positive Long projectId
) {
    public CreateTaskRequest(String title, String command, OperationMode mode) {
        this(title, command, mode, null);
    }
}
