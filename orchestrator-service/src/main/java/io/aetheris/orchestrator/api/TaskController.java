package io.aetheris.orchestrator.api;

import io.aetheris.orchestrator.task.CreateTaskRequest;
import io.aetheris.orchestrator.task.TaskEntity;
import io.aetheris.orchestrator.task.TaskEvent;
import io.aetheris.orchestrator.task.TaskEventStreamService;
import io.aetheris.orchestrator.task.TaskService;
import io.aetheris.orchestrator.task.TaskTransitionRequest;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/orchestrator/tasks")
public class TaskController {

    private final TaskService tasks;
    private final TaskEventStreamService streams;

    public TaskController(TaskService tasks, TaskEventStreamService streams) {
        this.tasks = tasks;
        this.streams = streams;
    }

    @PostMapping
    public TaskEntity create(@Valid @RequestBody CreateTaskRequest request, HttpServletRequest http) {
        return tasks.createFor(request, VerifiedOwner.caller(http));
    }

    @GetMapping
    public List<TaskEntity> recent(@RequestParam(required = false) Long projectId, HttpServletRequest http) {
        return tasks.recentVisible(VerifiedOwner.caller(http), projectId);
    }

    @GetMapping("/{id}")
    public TaskEntity get(@PathVariable UUID id, HttpServletRequest http) {
        return tasks.getVisible(id, VerifiedOwner.caller(http));
    }

    @PostMapping("/{id}/transition")
    public TaskEntity transition(@PathVariable UUID id, @Valid @RequestBody TaskTransitionRequest request,
                                 HttpServletRequest http) {
        return tasks.transitionVisible(id, request, VerifiedOwner.caller(http));
    }

    @GetMapping("/{id}/events/history")
    public List<TaskEvent> history(@PathVariable UUID id, HttpServletRequest http) {
        tasks.getVisible(id, VerifiedOwner.caller(http));
        return streams.history(id);
    }

    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> events(@PathVariable UUID id, HttpServletRequest http) {
        // Plain 404 (no problem body): the stream's media type cannot carry one.
        if (!(http.getAttribute(OwnerlessTaskMissionHttpFilter.VERIFIED_OWNER_UID) instanceof Long)
                || !tasks.isVisible(id, VerifiedOwner.caller(http))) {
            return ResponseEntity.notFound().build();
        }
        SseEmitter emitter = streams.subscribe(id);
        try {
            for (TaskEvent event : streams.history(id)) {
                emitter.send(SseEmitter.event().name("task-replay").id(event.timestamp().toString()).data(event));
            }
            TaskEvent snapshot = tasks.snapshotEvent(id);
            emitter.send(SseEmitter.event().name("task-snapshot").id(snapshot.timestamp().toString()).data(snapshot));
        } catch (IOException exception) {
            emitter.completeWithError(exception);
        }
        return ResponseEntity.ok(emitter);
    }
}
