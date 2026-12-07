package io.aetheris.orchestrator.mission;

import io.aetheris.orchestrator.task.*;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class MissionService {
    private final MissionSessionRepository sessions; private final MissionMessageRepository messages; private final TaskService tasks; private final TaskEventStreamService events;
    public MissionService(MissionSessionRepository sessions,MissionMessageRepository messages,TaskService tasks,TaskEventStreamService events){this.sessions=sessions;this.messages=messages;this.tasks=tasks;this.events=events;}
    public MissionSessionView create(CreateMissionRequest r){if(r.title()==null||r.title().isBlank()||r.objective()==null||r.objective().isBlank())throw new IllegalArgumentException("Mission title and objective are required");return view(sessions.save(new MissionSessionEntity(UUID.randomUUID(),r.title().trim(),r.objective().trim())));}
    public List<MissionSessionView> recent(){return sessions.findTop100ByOrderByUpdatedAtDesc().stream().map(this::view).toList();}
    public MissionSessionEntity required(UUID id){return sessions.findById(id).orElseThrow(()->new NoSuchElementException("Unknown mission: "+id));}
    @Transactional public MissionSessionView attach(UUID id,UUID taskId){tasks.getRequired(taskId);MissionSessionEntity m=required(id);m.attach(taskId);return view(sessions.save(m));}
    @Transactional public MissionSessionView status(UUID id,MissionStatus status){MissionSessionEntity m=required(id);m.status(status);return view(sessions.save(m));}
    public MissionMessageEntity message(UUID id,MissionMessageRequest r){required(id);if(r.content()==null||r.content().isBlank())throw new IllegalArgumentException("Mission message content is required");if(r.taskId()!=null)tasks.getRequired(r.taskId());return messages.save(new MissionMessageEntity(UUID.randomUUID(),id,r.taskId(),r.speaker()==null?MissionSpeaker.OWNER:r.speaker(),r.content().trim()));}
    public List<MissionMessageEntity> messages(UUID id){required(id);return messages.findTop200ByMissionIdOrderByCreatedAtAsc(id);}
    public List<TaskEvent> taskEvents(UUID id){MissionSessionEntity m=required(id);return m.getTaskIds().stream().flatMap(taskId->events.history(taskId).stream()).sorted(Comparator.comparing(TaskEvent::timestamp)).toList();}

    // Owner-scoped operations for the verified HTTP caller (issue #23 practical scope).
    // "Missing", "historic ownerless" and "someone else's" are the same 404.
    public MissionSessionView createOwned(CreateMissionRequest r,long ownerUid){if(r.title()==null||r.title().isBlank()||r.objective()==null||r.objective().isBlank())throw new IllegalArgumentException("Mission title and objective are required");MissionSessionEntity m=new MissionSessionEntity(UUID.randomUUID(),r.title().trim(),r.objective().trim());m.bindVerifiedOwner(ownerUid);return view(sessions.save(m));}
    public List<MissionSessionView> recentOwned(long ownerUid){return sessions.findTop100ByOwnerIdentityUidOrderByUpdatedAtDesc(ownerUid).stream().map(this::view).toList();}
    public MissionSessionEntity requiredOwned(UUID id,long ownerUid){return sessions.findByIdAndOwnerIdentityUid(id,ownerUid).orElseThrow(()->new NoSuchElementException("Unknown mission: "+id));}
    @Transactional public MissionSessionView attachOwned(UUID id,UUID taskId,long ownerUid){tasks.getOwned(taskId,ownerUid);MissionSessionEntity m=requiredOwned(id,ownerUid);m.attach(taskId);return view(sessions.save(m));}
    @Transactional public MissionSessionView statusOwned(UUID id,MissionStatus status,long ownerUid){MissionSessionEntity m=requiredOwned(id,ownerUid);m.status(status);return view(sessions.save(m));}
    public MissionMessageEntity messageOwned(UUID id,MissionMessageRequest r,long ownerUid){requiredOwned(id,ownerUid);if(r.taskId()!=null)tasks.getOwned(r.taskId(),ownerUid);return message(id,r);}
    public List<MissionMessageEntity> messagesOwned(UUID id,long ownerUid){requiredOwned(id,ownerUid);return messages.findTop200ByMissionIdOrderByCreatedAtAsc(id);}
    /** Only events of tasks the caller owns, even if a historic CSV lists others. */
    public List<TaskEvent> taskEventsOwned(UUID id,long ownerUid){MissionSessionEntity m=requiredOwned(id,ownerUid);return m.getTaskIds().stream().filter(taskId->tasks.isOwnedBy(taskId,ownerUid)).flatMap(taskId->events.history(taskId).stream()).sorted(Comparator.comparing(TaskEvent::timestamp)).toList();}

    // Organization-aware variants (tenancy, platform #251); without a tenant key
    // they fall back to the per-user methods above.
    public MissionSessionView createFor(CreateMissionRequest r,io.aetheris.orchestrator.task.Caller c){if(c.tenantKey()==null)return createOwned(r,c.uid());if(r.title()==null||r.title().isBlank()||r.objective()==null||r.objective().isBlank())throw new IllegalArgumentException("Mission title and objective are required");MissionSessionEntity m=new MissionSessionEntity(UUID.randomUUID(),r.title().trim(),r.objective().trim());m.bindVerifiedOwner(c.uid(),c.tenantKey());return view(sessions.save(m));}
    public List<MissionSessionView> recentVisible(io.aetheris.orchestrator.task.Caller c){if(c.tenantKey()==null)return recentOwned(c.uid());return sessions.findVisibleInTenant(c.uid(),c.tenantKey(),org.springframework.data.domain.PageRequest.of(0,100)).stream().map(this::view).toList();}
    public MissionSessionEntity requiredVisible(UUID id,io.aetheris.orchestrator.task.Caller c){if(c.tenantKey()==null)return requiredOwned(id,c.uid());return sessions.findVisibleInTenant(id,c.uid(),c.tenantKey()).orElseThrow(()->new NoSuchElementException("Unknown mission: "+id));}
    private MissionSessionEntity requiredChangeable(UUID id,io.aetheris.orchestrator.task.Caller c){MissionSessionEntity m=requiredVisible(id,c);if(!m.createdBy(c.uid())&&!c.manager())throw new io.aetheris.orchestrator.task.ForbiddenOperationException("Only the mission's creator or an organization admin can change it");return m;}
    @Transactional public MissionSessionView attachVisible(UUID id,UUID taskId,io.aetheris.orchestrator.task.Caller c){tasks.getVisible(taskId,c);MissionSessionEntity m=requiredChangeable(id,c);m.attach(taskId);return view(sessions.save(m));}
    @Transactional public MissionSessionView statusVisible(UUID id,MissionStatus status,io.aetheris.orchestrator.task.Caller c){MissionSessionEntity m=requiredChangeable(id,c);m.status(status);return view(sessions.save(m));}
    public MissionMessageEntity messageVisible(UUID id,MissionMessageRequest r,io.aetheris.orchestrator.task.Caller c){requiredVisible(id,c);if(r.taskId()!=null)tasks.getVisible(r.taskId(),c);return message(id,r);}
    public List<MissionMessageEntity> messagesVisible(UUID id,io.aetheris.orchestrator.task.Caller c){requiredVisible(id,c);return messages.findTop200ByMissionIdOrderByCreatedAtAsc(id);}
    public List<TaskEvent> taskEventsVisible(UUID id,io.aetheris.orchestrator.task.Caller c){MissionSessionEntity m=requiredVisible(id,c);return m.getTaskIds().stream().filter(taskId->tasks.isVisible(taskId,c)).flatMap(taskId->events.history(taskId).stream()).sorted(Comparator.comparing(TaskEvent::timestamp)).toList();}
    private MissionSessionView view(MissionSessionEntity m){return new MissionSessionView(m.getId(),m.getTitle(),m.getObjective(),m.getStatus(),m.getTaskIds(),m.getCreatedAt(),m.getUpdatedAt(),"/api/orchestrator/live/events");}
}
