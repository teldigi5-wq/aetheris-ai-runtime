package io.aetheris.orchestrator.api;
import jakarta.servlet.http.HttpServletRequest;
import io.aetheris.orchestrator.mission.*;
import io.aetheris.orchestrator.task.TaskEvent;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController @RequestMapping("/api/orchestrator/missions")
public class MissionController {
    private final MissionService missions; public MissionController(MissionService missions){this.missions=missions;}
    @PostMapping public MissionSessionView create(@RequestBody CreateMissionRequest r,HttpServletRequest http){return missions.createOwned(r,VerifiedOwner.uid(http));}
    @GetMapping public List<MissionSessionView> recent(HttpServletRequest http){return missions.recentOwned(VerifiedOwner.uid(http));}
    @PostMapping("/{id}/tasks/{taskId}") public MissionSessionView attach(@PathVariable UUID id,@PathVariable UUID taskId,HttpServletRequest http){return missions.attachOwned(id,taskId,VerifiedOwner.uid(http));}
    @PostMapping("/{id}/status/{status}") public MissionSessionView status(@PathVariable UUID id,@PathVariable MissionStatus status,HttpServletRequest http){return missions.statusOwned(id,status,VerifiedOwner.uid(http));}
    @PostMapping("/{id}/messages") public MissionMessageEntity message(@PathVariable UUID id,@RequestBody MissionMessageRequest r,HttpServletRequest http){return missions.messageOwned(id,r,VerifiedOwner.uid(http));}
    @GetMapping("/{id}/messages") public List<MissionMessageEntity> messages(@PathVariable UUID id,HttpServletRequest http){return missions.messagesOwned(id,VerifiedOwner.uid(http));}
    @GetMapping("/{id}/task-events") public List<TaskEvent> events(@PathVariable UUID id,HttpServletRequest http){return missions.taskEventsOwned(id,VerifiedOwner.uid(http));}
}
