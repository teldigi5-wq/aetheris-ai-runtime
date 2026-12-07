package io.aetheris.orchestrator.api;
import jakarta.servlet.http.HttpServletRequest;
import io.aetheris.orchestrator.mission.*;
import io.aetheris.orchestrator.task.TaskEvent;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController @RequestMapping("/api/orchestrator/missions")
public class MissionController {
    private final MissionService missions; public MissionController(MissionService missions){this.missions=missions;}
    @PostMapping public MissionSessionView create(@RequestBody CreateMissionRequest r,HttpServletRequest http){return missions.createFor(r,VerifiedOwner.caller(http));}
    @GetMapping public List<MissionSessionView> recent(HttpServletRequest http){return missions.recentVisible(VerifiedOwner.caller(http));}
    @PostMapping("/{id}/tasks/{taskId}") public MissionSessionView attach(@PathVariable UUID id,@PathVariable UUID taskId,HttpServletRequest http){return missions.attachVisible(id,taskId,VerifiedOwner.caller(http));}
    @PostMapping("/{id}/status/{status}") public MissionSessionView status(@PathVariable UUID id,@PathVariable MissionStatus status,HttpServletRequest http){return missions.statusVisible(id,status,VerifiedOwner.caller(http));}
    @PostMapping("/{id}/messages") public MissionMessageEntity message(@PathVariable UUID id,@RequestBody MissionMessageRequest r,HttpServletRequest http){return missions.messageVisible(id,r,VerifiedOwner.caller(http));}
    @GetMapping("/{id}/messages") public List<MissionMessageEntity> messages(@PathVariable UUID id,HttpServletRequest http){return missions.messagesVisible(id,VerifiedOwner.caller(http));}
    @GetMapping("/{id}/task-events") public List<TaskEvent> events(@PathVariable UUID id,HttpServletRequest http){return missions.taskEventsVisible(id,VerifiedOwner.caller(http));}
}
