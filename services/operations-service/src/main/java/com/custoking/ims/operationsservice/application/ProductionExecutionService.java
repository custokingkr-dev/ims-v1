package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.production.ProductionExecution;
import com.custoking.ims.operationsservice.application.production.ProductionExecution.*;
import com.custoking.ims.operationsservice.infrastructure.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.outbox.OutboxWriter;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import static com.custoking.ims.operationsservice.application.production.ProductionExecution.*;

/** Canonical order lock surrounds all sibling actions, receipts and monotonic status recording. Peers run outside it. */
@Service
public class ProductionExecutionService {
    private final ProductionExecutionRepository repo;private final WorkflowRequestScope scope;private final TransactionTemplate tx;
    private final Clock clock;private final CatalogOrderGateway catalog;private final TrackerStatusOutbox statuses;
    private final OutboxWriter outbox;private final OperatorDirectoryClient directory;
    public ProductionExecutionService(ProductionExecutionRepository repo,WorkflowRequestScope scope,TransactionTemplate tx,Clock clock,CatalogOrderGateway catalog,TrackerStatusOutbox statuses,OutboxWriter outbox,OperatorDirectoryClient directory){this.repo=repo;this.scope=scope;this.tx=tx;this.clock=clock;this.catalog=catalog;this.statuses=statuses;this.outbox=outbox;this.directory=directory;}
    private com.custoking.ims.operationsservice.application.orderworkflow.VendorLookup vendors;
    @org.springframework.beans.factory.annotation.Autowired public void configureVendors(com.custoking.ims.operationsservice.application.orderworkflow.VendorLookup vendors){this.vendors=vendors;}
    private PlatformDateAlertClient dateDelivery;
    @org.springframework.beans.factory.annotation.Autowired public void configureDateDelivery(PlatformDateAlertClient delivery){this.dateDelivery=delivery;}
    public boolean exists(String order){return tx.execute(x->{repo.bypass();return repo.find(order,false).isPresent();});}
    public Optional<Group> machineSnapshot(String order){return tx.execute(x->{repo.bypass();return repo.find(order,false);});}
    public OrderWorkflowService.Created create(OrderWorkflowService.CreateWorkflow cmd){
        if(!"AWARDS_V1".equals(cmd.productionProfile()))throw bad("Unsupported production profile");
        if(cmd.placedAt()==null||cmd.productionFacts()==null||cmd.orderedCount()<=0||cmd.designGeneration()!=null&&cmd.designGeneration()<0)throw bad("Valid placement time, count and canonical production facts are required");
        var result=tx.execute(x->{repo.bypass();repo.creationLock(cmd.orderId());repo.seed(defaults());var prior=repo.find(cmd.orderId(),true);
            if(prior.isPresent()){var g=prior.get();if(g.schoolId!=cmd.schoolId()||!Objects.equals(g.categoryCode,cmd.categoryCode())||!canonical(g.facts).equals(canonical(cmd.productionFacts()))||!g.placedAt.equals(cmd.placedAt().toInstant())||(g.approvedOrderDetails == null && g.orderedCount!=cmd.orderedCount()))throw conflict("Canonical production composition differs from the original placement");return new OrderWorkflowService.Created(stableId(g.orderId),false);}
            var g=ProductionExecution.create(cmd.orderId(),cmd.schoolId(),cmd.categoryCode(),cmd.orderNumber(),cmd.schoolName(),cmd.placedAt().toInstant(),cmd.timeZone(),cmd.assigneeUserId(),cmd.productionFacts(),repo.effective(cmd.placedAt().toInstant(),cmd.schoolId()),cmd.designGeneration()==null?0:cmd.designGeneration());
            g.orderDetailsBilling = Boolean.TRUE.equals(cmd.productionFacts().get("orderDetailsBilling"));
            Object sourceVersion=cmd.productionFacts().get("sourceVersion");if(sourceVersion instanceof Number number&&number.longValue()>=0)g.catalogSourceVersion=number.longValue();
            Object required=cmd.productionFacts().get("requiredByDate");if(required!=null&&!required.toString().isBlank()){LocalDate.parse(required.toString());g.requiredByDate=required.toString();}
            if(g.orderedCount!=cmd.orderedCount())throw bad("Captured line counts do not equal orderedCount");repo.insert(g);recordStatus(g);return new OrderWorkflowService.Created(stableId(g.orderId),true);
        });statuses.attempt(cmd.orderId());return result;
    }
    OrderDetailsBillingEnrollment.Workflow billingEnrollment(String orderId, Long reserveVersion, boolean release) {
        OrderWorkflowAccess.requireSetup();
        return tx.execute(transaction -> {
            var group = clear(orderId, false, reserveVersion != null);
            boolean active = group.tracks.stream().allMatch(track -> track.stages.stream()
                    .filter(stage -> stage.status.equals("ACTIVE")).anyMatch(stage -> "ORDER_DETAILS".equals(stage.key)));
            if (reserveVersion != null) {
                if (!active || group.version != reserveVersion) throw conflict("Workflow changed after review. Refresh the preview.");
                boolean required = !release;
                if (group.orderDetailsBilling != required) {
                    group.orderDetailsBilling = required;
                    group.version++;
                    group.history.add(new History(UUID.randomUUID(), null, "ORDER_DETAILS",
                            required ? "ORDER_DETAILS_BILLING_RESERVED" : "ORDER_DETAILS_BILLING_RELEASED",
                            TenantContext.get().userId(), clock.instant(), Map.of()));
                    repo.save(group);
                }
            }
            return new OrderDetailsBillingEnrollment.Workflow(group.version, active, group.categoryCode, group.orderDetailsBilling);
        });
    }

    static long stableId(String order){return Integer.toUnsignedLong(order.hashCode())+1;}
    private Group clear(String order, boolean write) { return clear(order, write, write); }

    private Group clear(String order, boolean write, boolean lock) {
        OrderWorkflowAccess.role(write);
        scope.applyOperatorScope();
        var group = repo.find(order, lock).orElseThrow(OrderWorkflowAccess::notFound);
        OrderWorkflowAccess.requireScope(group.schoolId, group.categoryCode);
        return group;
    }
    public Map<String,Object> view(String order){return tx.execute(x->wire(clear(order,false)));}
    public Map<String,Object> list(String category,Long school,String status,String q,int limit,int offset){return tx.execute(x->{OrderWorkflowAccess.role(false);scope.applyOperatorScope();var all=repo.list().stream().filter(g->TenantContext.get().isPlatformOrderAdmin()||TenantContext.get().operatorMayWork(g.schoolId,g.categoryCode)).filter(g->category==null||category.equals(g.categoryCode)).filter(g->school==null||school==g.schoolId).filter(g->status==null||status.equals(g.status)).filter(g->q==null||(g.orderId+" "+g.orderNumber+" "+g.schoolName).toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT))).toList();return Map.of("items",all.stream().skip(Math.max(0,offset)).limit(Math.max(1,Math.min(100,limit))).map(this::wire).toList(),"total",all.size());});}
    public Map<String,Object> action(String order,String track,String stage,Action action){
        // Read and authenticate before calling Catalogue. Exact stage version is checked again after peer evidence is read.
        var before=tx.execute(x->clear(order,false));var member=track(before,track);
        boolean advancing = action != null && ("COMPLETE".equals(action.action()) || "APPROVE".equals(action.action()));
        boolean billingCompletion = advancing && "ORDER_DETAILS".equals(stage);
        var billing = billingCompletion && before.orderDetailsBilling ? OrderDetailsBillingGate.read(catalog, order) : null;
        String proof=null;
        if(advancing&&Set.of("DESIGN_SUBMISSION","HEAD_APPROVAL","SAMPLE_VERIFICATION").contains(stage))proof=proof(catalog.draftImages(order),member);
        String evidence=proof;var result=tx.execute(x->{var g=clear(order,true);
            boolean refreshDetails = billingCompletion && g.orderDetailsBilling && g.approvedOrderDetails == null;
            int count = billingCompletion && g.orderDetailsBilling ? OrderDetailsBillingGate.requireInvoiceSent(billing) : 0;
            if(action!=null&&action.values()!=null&&action.values().get("vendorIds")!=null)validateVendors(action.values().get("vendorIds"));boolean changed=act(g,track,stage,action,TenantContext.get().userId(),TenantContext.get().isOperatorSuperAdmin(),clock.instant(),evidence);
            if(changed){
                if (refreshDetails) applyApprovedOrderDetails(g, billing, count);
                repo.save(g);recordStatus(g);
            }return wire(g);});statuses.attempt(order);return result;
    }
    private void applyApprovedOrderDetails(Group group, CatalogOrderGateway.QuotationStatus billing, int count) {
        var facts = billing.productionFacts();
        if (facts == null) throw conflict("The invoiced order specifications are unavailable. Reload and try again.");
        var profiles = group.tracks.stream().map(track -> repo.revision(track.revisionId, group.schoolId).orElseThrow()).toList();
        var approved = ProductionExecution.create(group.orderId, group.schoolId, group.categoryCode, group.orderNumber,
                group.schoolName, group.placedAt, group.timeZone, null, facts, profiles, group.designGeneration);
        if (count != approved.orderedCount || group.tracks.size() != approved.tracks.size()) {
            throw conflict("The invoiced order no longer matches the captured production path");
        }
        for (var existing : group.tracks) {
            var replacement = track(approved, existing.key);
            if (!existing.lineKeys.equals(replacement.lineKeys) || !existing.revisionId.equals(replacement.revisionId)) {
                throw conflict("The invoiced Sub Items no longer match the captured production path");
            }
            existing.orderedCount = replacement.orderedCount;
            existing.counts = replacement.counts;
            for (var stage : existing.stages) {
                var revised = replacement.stages.stream().filter(item -> item.key.equals(stage.key)).findFirst().orElseThrow();
                stage.expectedCounts = revised.expectedCounts;
                stage.version++;
            }
            existing.version++;
        }
        group.orderedCount = count;
        group.requiredByDate = Objects.toString(facts.get("requiredByDate"), null);
        group.approvedOrderDetails = facts;
    }

    static String proof(List<CatalogOrderGateway.DraftImage> images,Track track){
        if(images==null)return null;var member=images.stream().filter(i->i.lineKey()!=null&&track.lineKeys.contains(i.lineKey().toString())).sorted(Comparator.comparingLong(CatalogOrderGateway.DraftImage::id)).toList();
        if(track.lineKeys.stream().anyMatch(line->member.stream().noneMatch(i->i.lineKey().toString().equals(line))))return null;
        return canonical(member.stream().map(i->List.of(i.id(),i.lineKey().toString(),i.checksumSha256()==null?"":i.checksumSha256())).toList());
    }
    private void validateVendors(Object value){String csv=String.valueOf(value);if(csv.isBlank())return;List<Long> ids;try{ids=Arrays.stream(csv.split(",",-1)).map(String::strip).map(Long::valueOf).distinct().toList();}catch(RuntimeException invalid){throw bad("Select current vendor directory IDs");}if(ids.isEmpty()||ids.size()>100||ids.stream().anyMatch(id->id<=0))throw bad("Select current vendor directory IDs");if(vendors==null)throw new IllegalStateException("Vendor directory unavailable");var found=vendors.vendors(ids);if(found.size()!=ids.size()||found.stream().anyMatch(v->!v.active()||v.sample()))throw bad("Selected production vendors must be active current directory records");}
    private void recordStatus(Group g){int total=g.tracks.stream().mapToInt(t->t.stages.size()).sum();int completed=(int)g.tracks.stream().flatMap(t->t.stages.stream()).filter(s->s.status.equals("COMPLETED")).count();
        statuses.recordProduction(g.orderId,g.schoolId,g.status,g.version,new CatalogOrderGateway.WorkflowStep("AWARDS_V1",Math.min(total,completed+1),g.status.equals("COMPLETED")?"Completed":"Production in progress",total,completed));}
    public Map<String,Object> templates(Long school){return tx.execute(x->{OrderWorkflowAccess.requireSetup();repo.bypass();repo.seed(defaults());return Map.of("profiles",repo.effective(clock.instant(),school==null?0:school));});}
    public record ProfileChange(long expectedVersion,UUID requestId,List<StageDefinition> stages,Long schoolId) { }
    public Profile preview(String key,ProfileChange request){return changeProfile(key,request,false);}
    public Profile publish(String key,ProfileChange request){return changeProfile(key,request,true);}
    private Profile changeProfile(String key,ProfileChange request,boolean publish){return tx.execute(x->{OrderWorkflowAccess.requireSetup();repo.bypass();repo.creationLock("profile:"+key+":"+(request==null||request.schoolId()==null?0:request.schoolId()));repo.seed(defaults());if(request==null||request.requestId()==null)throw bad("requestId is required");long school=request.schoolId()==null?0:request.schoolId();if(school<0)throw bad("schoolId must be positive");if(request.stages()==null)throw bad("Typed stages are required");String identity=canonical(List.of(key,school,request.expectedVersion(),request.stages(),TenantContext.get().userId()));var prior=repo.published(request.requestId());if(prior.isPresent()){if(!prior.get().identity().equals(identity))throw conflict("requestId already has another profile payload");return prior.get().profile();}
        var baseline=defaults().stream().filter(p->p.key().equals(key)).findFirst().orElseThrow(()->bad("Unknown production profile"));validateProfile(baseline,request.stages());var current=repo.effective(clock.instant(),school).stream().filter(p->p.key().equals(key)).findFirst().orElseThrow();if(current.version()!=request.expectedVersion())throw conflict("Profile changed; reload before publishing");
        var next=new Profile(key,current.categoryCode(),current.variant(),current.label(),current.version()+1,UUID.randomUUID(),List.copyOf(request.stages()));if(publish)repo.publish(next,school,clock.instant(),request.requestId(),identity);return next;
    });}
    public record MigrationChange(long expectedVersion,UUID requestId,String previewId,Map<String,UUID> targetRevisions) { }
    public Map<String,Object> migrationPreview(String order){return migrationPreview(order,Map.of());}
    public Map<String,Object> migrationPreview(String order,Map<String,UUID> targets){
        OrderWorkflowAccess.requireSetup();var snapshot=machineSnapshot(order);
        if(snapshot.isEmpty()){var context=catalog.whatsappContext(order);if(context==null||!order.equals(context.orderId())||context.schoolId()<=0)throw OrderWorkflowAccess.notFound();return Map.of("orderId",order,"schoolId",context.schoolId(),"categoryCode",Objects.toString(context.categoryCode(),""),"eligible",false,"tracks",List.of(),"blockers",List.of("Legacy execution has no trusted AWARDS_V1 composition receipt","Supply sources, stable line membership and completed approval mappings require explicit review; automatic migration is refused"));}
        return tx.execute(x->{repo.bypass();var g=repo.find(order,true).orElseThrow(OrderWorkflowAccess::notFound);return migrationPlan(g,targets);});
    }
    private Map<String,Object> migrationPlan(Group g,Map<String,UUID> supplied){
        repo.seed(defaults());var blockers=new ArrayList<String>();if(!g.status.equals("IN_PROGRESS"))blockers.add("Completed execution is retained and cannot be upgraded");if(g.designWrites.values().stream().anyMatch(w->"PENDING".equals(w.get("state"))))blockers.add("Catalogue design receipt must resolve before migration");var targets=new LinkedHashMap<String,UUID>();var current=repo.effective(clock.instant(),g.schoolId);
        for(var t:g.tracks){UUID target=supplied==null?null:supplied.get(t.key);String profileKey=g.categoryCode.equals("TIES")?"TIES_"+t.key:g.categoryCode;if(target==null)target=current.stream().filter(p->p.key().equals(profileKey)).map(Profile::revisionId).findFirst().orElse(null);if(target==null){blockers.add("No published target for "+t.key);continue;}targets.put(t.key,target);var profile=repo.revision(target,g.schoolId);if(profile.isEmpty()||!profile.get().key().equals(profileKey)){blockers.add("Target revision does not belong to "+t.key+" and this school");continue;}if(!t.stages.stream().map(s->s.key).toList().equals(profile.get().stages().stream().map(StageDefinition::key).toList()))blockers.add("Protected stage sequence cannot map for "+t.key);for(var stage:t.stages){var next=profile.get().stages().stream().filter(s->s.key().equals(stage.key)).findFirst();if(next.isEmpty()||!Objects.equals(stage.approvalRole,next.get().approvalRole()))blockers.add("Reviewer milestone cannot map for "+t.key+"/"+stage.key);}}
        if(supplied!=null&&supplied.keySet().stream().anyMatch(key->g.tracks.stream().noneMatch(t->t.key.equals(key))))blockers.add("Target contains a foreign track");if(targets.entrySet().stream().allMatch(e->track(g,e.getKey()).revisionId.equals(e.getValue())))blockers.add("No track has a different published revision");
        String previewId=UUID.nameUUIDFromBytes(canonical(List.of(g.orderId,g.version,targets)).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();var result=new LinkedHashMap<String,Object>();result.put("orderId",g.orderId);result.put("eligible",blockers.isEmpty());result.put("expectedVersion",g.version);result.put("previewId",previewId);result.put("targetRevisions",targets);result.put("blockers",blockers);result.put("tracks",wire(g).get("tracks"));result.put("beforeEstimatedCompletionDate",estimate(g));var after=tools.jackson.databind.json.JsonMapper.builder().build().convertValue(g,Group.class);if(blockers.isEmpty())migrateStages(after,targets,false);result.put("afterTracks",wire(after).get("tracks"));result.put("afterEstimatedCompletionDate",estimate(after));return result;
    }
    private void migrateStages(Group g,Map<String,UUID> targets,boolean history){
        var targetProfiles=targets.values().stream().map(id->repo.revision(id,g.schoolId).orElseThrow()).toList();var rebuilt=ProductionExecution.create(g.orderId,g.schoolId,g.categoryCode,g.orderNumber,g.schoolName,g.placedAt,g.timeZone,null,g.approvedOrderDetails == null ? g.facts : g.approvedOrderDetails,targetProfiles,g.designGeneration);
        for(var t:g.tracks){UUID target=targets.get(t.key);if(t.revisionId.equals(target))continue;var next=track(rebuilt,t.key);UUID previous=t.revisionId;for(int i=0;i<t.stages.size();i++){var s=t.stages.get(i);if(s.status.equals("COMPLETED"))continue;var proposed=next.stages.get(i);s.title=proposed.title;s.slaHours=proposed.slaHours;for(var f:s.fields)if(proposed.fields.stream().noneMatch(n->n.key().equals(f.key())))proposed.fields.add(f);for(var c:s.checks)if(proposed.checks.stream().noneMatch(n->n.key().equals(c.key())))proposed.checks.add(c);s.fields=proposed.fields;s.checks=proposed.checks;s.expectedCounts=proposed.expectedCounts;s.version++;}t.revisionId=target;t.version++;if(history)g.history.add(new History(UUID.randomUUID(),t.key,null,"PROFILE_MIGRATED",TenantContext.get().userId(),clock.instant(),Map.of("fromRevisionId",previous,"toRevisionId",target)));}
    }
    public Map<String,Object> migrationApply(String order){throw bad("Reviewed previewId, expectedVersion, requestId and targetRevisions are required");}
    public Map<String,Object> migrationApply(String order,MigrationChange request){OrderWorkflowAccess.requireSetup();if(request==null||request.requestId()==null||request.previewId()==null||request.targetRevisions()==null)throw bad("Reviewed migration identity is required");return tx.execute(x->{repo.bypass();var g=repo.find(order,true).orElseThrow(OrderWorkflowAccess::notFound);String identity=canonical(request);var prior=g.requests.get(request.requestId().toString());if(prior!=null){if(prior.actor()!=TenantContext.get().userId()||!prior.identity().equals(identity))throw conflict("Migration requestId already has another payload");return wire(g);}if(g.version!=request.expectedVersion())throw conflict("Production order changed since preview; review a fresh preview");var preview=migrationPlan(g,request.targetRevisions());if(!Boolean.TRUE.equals(preview.get("eligible"))||!request.previewId().equals(preview.get("previewId")))throw conflict("Migration preview has blockers or changed targets; review again");LocalDate before=estimate(g);migrateStages(g,request.targetRevisions(),true);g.version++;captureDateAlert(g,before,estimate(g),TenantContext.get().userId());g.requests.put(request.requestId().toString(),new Receipt(identity,TenantContext.get().userId()));repo.save(g);recordStatus(g);return wire(g);});}
    private void captureDateAlert(Group g,LocalDate before,LocalDate after,long actor){if(Objects.equals(before,after))return;DateAlert alert=new DateAlert();UUID event=UUID.randomUUID();alert.event=new com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent(event,g.orderId,g.schoolId,g.categoryCode,1,"Estimated Completion",g.version,before==null?null:before.toString(),after==null?null:after.toString(),actor,clock.instant());g.dateAlerts.put(event.toString(),alert);}
    public int drainDateAlerts(int limit){if(dateDelivery==null)return 0;var orders=tx.execute(x->repo.pendingDateOrders(Math.max(0,Math.min(5,limit))));int sent=0;for(String order:orders){var before=machineSnapshot(order).orElseThrow();for(var entry:before.dateAlerts.entrySet()){if(!entry.getValue().state.equals("PENDING"))continue;try{var event=entry.getValue().event;if(event.occurredAt().isAfter(clock.instant().minus(Duration.ofHours(24))))dateDelivery.enqueue(event);tx.executeWithoutResult(x->{repo.bypass();var g=repo.find(order,true).orElseThrow();var alert=g.dateAlerts.get(entry.getKey());if(alert!=null)alert.state=event.occurredAt().isAfter(clock.instant().minus(Duration.ofHours(24)))?"RELAYED":"EXPIRED";repo.save(g);});sent++;}catch(RuntimeException unavailable){/* Same immutable event ID remains queued for an idempotent relay retry. */}}}return sent;}
    public OrderDateAlertPolicy.Policy datePolicy(String order,UUID event){var before=machineSnapshot(order).orElseThrow(OrderWorkflowAccess::notFound);var alert=before.dateAlerts.get(event.toString());if(alert==null)throw OrderWorkflowAccess.notFound();var policy=automationPolicy(order,alert.event.occurredAt(),"ORDER_PLACED",before.schoolId);if(policy.status().equals("SUPPRESSED"))return new OrderDateAlertPolicy.Policy(event,order,before.schoolId,before.orderNumber,before.schoolName,null,List.of(),"SUPPRESSED");
        var identities=alert.identities==null?policy.recipients():alert.identities;var recipients=new ArrayList<OrderDateAlertPolicy.Recipient>();var contacts=new ArrayList<OperatorDirectoryClient.WhatsappContact>();for(var identity:identities)if(identity.role().equals("OPERATOR"))contacts.addAll(directory.whatsappRecipients(before.schoolId,before.categoryCode,identity.userId()));if(identities.stream().noneMatch(i->i.role().equals("OPERATOR")))contacts.addAll(directory.whatsappRecipients(before.schoolId,before.categoryCode,null));
        for(var identity:identities){boolean eligible=policy.recipients().stream().anyMatch(i->i.key().equals(identity.key())&&i.identityEligible());var contact=contacts.stream().filter(c->Objects.equals(c.userId(),identity.userId())&&(identity.role().equals("OPERATOR")?c.role().equals("OPERATIONS"):c.role().equals(identity.role()))).findFirst().orElse(null);String phone=contact==null?null:com.custoking.ims.operationsservice.application.whatsapp.WhatsappNumbers.canonical(contact.phone());boolean enabled=eligible&&contact!=null&&contact.enabled()&&phone!=null;recipients.add(new OrderDateAlertPolicy.Recipient(identity.key(),identity.role(),identity.userId(),phone,enabled,contact==null?0:contact.version(),eligible?enabled?null:"CONSENT_REQUIRED":"NO_LONGER_ELIGIBLE",eligible));}
        tx.executeWithoutResult(x->{repo.bypass();var g=repo.find(order,true).orElseThrow();if(g.version!=before.version)throw conflict("Order changed while resolving date recipients; retry");var current=g.dateAlerts.get(event.toString());if(current.identities==null){current.identities=List.copyOf(identities);repo.save(g);}});return new OrderDateAlertPolicy.Policy(event,order,before.schoolId,before.orderNumber,before.schoolName,"Staff #"+alert.event.actorId(),List.copyOf(recipients),"ACTIVE");
    }
    public OrderWorkflowService.DesignFileAccess designAccess(String order,long user,String role,UUID revision,UUID line){
        var before=machineSnapshot(order).orElseThrow(OrderWorkflowAccess::notFound);Track t;
        try{t=member(before,line,revision);}catch(org.springframework.web.server.ResponseStatusException invalid){return new OrderWorkflowService.DesignFileAccess(false,invalid.getReason());}
        boolean allowed="OPERATOR_SUPERADMIN".equals(role)||"OPERATIONS".equals(role)&&Objects.equals(t.assigneeUserId,user)&&directory.eligible(user,before.schoolId,before.categoryCode);
        String active=t.stages.stream().filter(s->s.status.equals("ACTIVE")).map(s->s.key).findFirst().orElse("");
        if(verifiedReference(t))return new OrderWorkflowService.DesignFileAccess(false,"Verified Readymade/Cotton references require exact Operator Superadmin to reopen Order Details with a reason before replacement");
        boolean phase=Set.of("ORDER_DETAILS","PRODUCTION_PLANNING","DESIGNING").contains(active);
        if(!allowed||!phase)return new OrderWorkflowService.DesignFileAccess(false,"Assigned Operations and an open intake/planning/design stage are required; Operator Superadmin must reopen approved work first");
        return new OrderWorkflowService.DesignFileAccess(true,null);
    }
    private static boolean verifiedReference(Track t){return t.stages.stream().noneMatch(s->s.key.equals("DESIGNING"))&&t.stages.stream().anyMatch(s->s.key.equals("ORDER_DETAILS")&&s.status.equals("COMPLETED"));}
    public OrderWorkflowService.DesignFileAccess reserveDesign(String order,UUID request,long user,String role,UUID revision,UUID line){
        var access=designAccess(order,user,role,revision,line);if(!access.allowed())return access;
        return tx.execute(x->{repo.bypass();var g=repo.find(order,true).orElseThrow(OrderWorkflowAccess::notFound);var t=member(g,line,revision);if(!"OPERATOR_SUPERADMIN".equals(role)&&!("OPERATIONS".equals(role)&&Objects.equals(t.assigneeUserId,user)))return new OrderWorkflowService.DesignFileAccess(false,"Track assignment changed; reload artwork access");var previous=g.designWrites.get(request.toString());String identity=canonical(List.of(user,role,revision,line));
            if(previous!=null){if(!identity.equals(previous.get("identity")))throw conflict("Design request identity has another payload");return new OrderWorkflowService.DesignFileAccess("PENDING".equals(previous.get("state")),"PENDING".equals(previous.get("state"))?null:"Design request is already resolved");}
            if(g.designWrites.values().stream().anyMatch(w->"PENDING".equals(w.get("state"))))return new OrderWorkflowService.DesignFileAccess(false,"Another design write is awaiting Catalogue receipt resolution");
            if(verifiedReference(t))return new OrderWorkflowService.DesignFileAccess(false,"Verified references require exact Operator Superadmin to reopen Order Details before replacement");
            String active=t.stages.stream().filter(st->st.status.equals("ACTIVE")).map(st->st.key).findFirst().orElse("");if(!Set.of("ORDER_DETAILS","PRODUCTION_PLANNING","DESIGNING").contains(active))return new OrderWorkflowService.DesignFileAccess(false,"Production stage changed; reload artwork access");
            var receipt=new LinkedHashMap<String,Object>();receipt.put("identity",identity);receipt.put("state","PENDING");receipt.put("lineKey",line.toString());receipt.put("trackKey",t.key);receipt.put("userId",user);g.designWrites.put(request.toString(),receipt);repo.save(g);return new OrderWorkflowService.DesignFileAccess(true,null);
        });
    }
    public void finishDesign(String order,UUID request,String state,long generation,UUID line){
        if(!Set.of("COMMITTED","ABORTED").contains(state)||generation<0)throw bad("Resolved state and nonnegative generation are required");
        tx.executeWithoutResult(x->{repo.bypass();var g=repo.find(order,true).orElseThrow(OrderWorkflowAccess::notFound);var receipt=g.designWrites.get(request.toString());if(receipt==null)throw OrderWorkflowAccess.notFound();
            if(line==null||!line.toString().equals(receipt.get("lineKey")))throw conflict("Design receipt lineKey does not match the original reservation");
            if(!"PENDING".equals(receipt.get("state"))){if(!state.equals(receipt.get("state"))||((Number)receipt.get("generation")).longValue()!=generation)throw conflict("Design receipt is already resolved differently");return;}
            if(state.equals("COMMITTED")&&generation>g.designGeneration){var t=track(g,receipt.get("trackKey").toString());g.designGeneration=generation;t.designGeneration=generation;t.version++;g.version++;for(var stage:t.stages){stage.version++;stage.approvalProof=null;stage.data.remove("approvedBy");stage.data.remove("approvedAt");for(String check:List.of("designsVerified","designPrepared","currentDesignSubmitted","submissionVerified"))stage.data.remove(check);}
                g.history.add(new History(UUID.randomUUID(),t.key,null,"DESIGN_REVISION_COMMITTED",((Number)receipt.get("userId")).longValue(),clock.instant(),Map.of("lineKey",line.toString(),"generation",generation)));recordStatus(g);
            }
            receipt.put("state",state);receipt.put("generation",generation);repo.save(g);
        });
    }
    public int reconcileDesigns(int limit){var orders=tx.execute(x->repo.pendingDesignOrders(Math.max(0,Math.min(limit,5))));int resolved=0;for(String order:orders){var g=machineSnapshot(order).orElseThrow();for(var entry:g.designWrites.entrySet()){if(!"PENDING".equals(entry.getValue().get("state")))continue;try{var receipt=catalog.resolveDesignWrite(order,UUID.fromString(entry.getKey()));finishDesign(order,UUID.fromString(entry.getKey()),receipt.state(),receipt.generation(),UUID.fromString(entry.getValue().get("lineKey").toString()));resolved++;}catch(RuntimeException unavailable){/* Durable pending receipt stays frozen for the next bounded relay. */}}}return resolved;}
    public OrderAutomationPolicy.Policy automationPolicy(String order,Instant occurred,String event,long school){
        if(occurred==null||!OrderAutomationPolicy.TRIGGERS.contains(event)||school<=0)throw bad("occurredAt, eventType and schoolId are required");var before=machineSnapshot(order).orElseThrow(OrderWorkflowAccess::notFound);if(before.schoolId!=school)throw OrderWorkflowAccess.notFound();
        var context=catalog.whatsappContext(order);if(context==null||context.schoolId()!=school||!order.equals(context.orderId())||context.status()==null)throw new IllegalStateException("Canonical production order context unavailable");
        before.requiredByDate=context.requiredByDate();var date=estimate(before);String status=context.status().toUpperCase(Locale.ROOT);boolean completed=before.status.equals("COMPLETED")&&Set.of("DELIVERED","FULFILLED","COMPLETED").contains(status);
        boolean suppressed=event.equals("ORDER_COMPLETED")?!completed:OrderAutomationPolicy.TERMINAL.contains(status)||!before.status.equals("IN_PROGRESS");if(event.equals("ESTIMATED_COMPLETION_OVERDUE"))suppressed|=date==null||clock.instant().isBefore(date.plusDays(1).atStartOfDay(ZoneId.of(before.timeZone)).toInstant());
        Map<String,OrderAutomationPolicy.Recipient> recipients=new LinkedHashMap<>();if(!suppressed){recipients.put("SCHOOL",new OrderAutomationPolicy.Recipient("SCHOOL","SCHOOL",null,true));var assignees=before.tracks.stream().map(t->t.assigneeUserId).filter(Objects::nonNull).distinct().toList();if(assignees.isEmpty())assignees=Collections.singletonList(null);for(Long operator:assignees){var contacts=directory.whatsappRecipients(school,before.categoryCode,operator);if(operator!=null)recipients.put("OPERATOR:"+operator,new OrderAutomationPolicy.Recipient("OPERATOR:"+operator,"OPERATOR",operator,contacts.stream().anyMatch(c->c.userId()==operator&&"OPERATIONS".equals(c.role()))));contacts.stream().filter(c->"OPERATOR_SUPERADMIN".equals(c.role())).forEach(c->recipients.put("OPERATOR_SUPERADMIN:"+c.userId(),new OrderAutomationPolicy.Recipient("OPERATOR_SUPERADMIN:"+c.userId(),"OPERATOR_SUPERADMIN",c.userId(),true)));}}
        var after=machineSnapshot(order).orElseThrow();if(after.version!=before.version)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Production order changed while resolving policy; retry");
        return new OrderAutomationPolicy.Policy(order,school,before.categoryCode,before.orderNumber,before.schoolName,before.categoryCode,suppressed?"SUPPRESSED":status,date==null?null:date.toString(),before.timeZone,List.copyOf(recipients.values()));
    }
    public void refreshAutomation(String order,Long sourceVersion,Instant changed){
        var context=catalog.whatsappContext(order);
        tx.executeWithoutResult(x->{repo.bypass();var g=repo.find(order,true).orElseThrow(OrderWorkflowAccess::notFound);if(context==null||context.schoolId()!=g.schoolId||!order.equals(context.orderId()))throw new IllegalStateException("Canonical context unavailable");if(sourceVersion!=null&&sourceVersion<g.catalogSourceVersion)return;g.requiredByDate=context.requiredByDate();if(sourceVersion!=null)g.catalogSourceVersion=sourceVersion;g.refreshAt=clock.instant();repo.save(g);});
    }
    public int drainAutomation(int limit){var due=tx.execute(x->repo.due(Math.max(0,Math.min(limit,10))));int count=0;for(String order:due){try{var before=machineSnapshot(order).orElseThrow();var context=catalog.whatsappContext(order);if(context==null||!order.equals(context.orderId())||context.schoolId()!=before.schoolId)throw new IllegalStateException("Canonical context unavailable");
            tx.executeWithoutResult(x->{repo.bypass();var g=repo.find(order,true).orElseThrow();if(g.version!=before.version)return;g.requiredByDate=context.requiredByDate();var date=estimate(g);Instant now=clock.instant();Instant next=now.plus(Duration.ofMinutes(5));if(g.status.equals("IN_PROGRESS")&&!OrderAutomationPolicy.TERMINAL.contains(context.status().toUpperCase(Locale.ROOT))&&date!=null){Instant midnight=date.plusDays(1).atStartOfDay(ZoneId.of(g.timeZone)).toInstant();if(!now.isBefore(midnight)&&g.overdueDates.add(date.toString())){UUID event=UUID.randomUUID();Map<String,Object> payload=new LinkedHashMap<>();payload.put("eventId",event.toString());payload.put("eventType","ESTIMATED_COMPLETION_OVERDUE");payload.put("orderId",g.orderId);payload.put("schoolId",g.schoolId);payload.put("categoryCode",g.categoryCode);payload.put("orderNumber",g.orderNumber);payload.put("schoolName",g.schoolName);payload.put("itemLabel",g.categoryCode);payload.put("occurredAt",midnight.toString());payload.put("sourceVersion",g.version);payload.put("completionDate",date.toString());payload.put("timeZone",g.timeZone);outbox.append("order.automation.v1","OrderAutomation:"+event,"CatalogOrder",g.orderId,g.schoolId,payload);}if(midnight.isAfter(now)&&midnight.isBefore(next))next=midnight;}g.refreshAt=next;repo.save(g);});count++;
        }catch(RuntimeException unavailable){/* Existing trigger retries without acknowledging an occurrence. */}}return count;}
    private Map<String,Object> wire(Group g){var result=new LinkedHashMap<String,Object>();result.put("orderId",g.orderId);result.put("orderNumber",g.orderNumber);result.put("categoryCode",g.categoryCode);result.put("schoolId",g.schoolId);result.put("schoolName",g.schoolName);result.put("orderedCount",g.orderedCount);result.put("placedAt",g.placedAt);result.put("timeZone",g.timeZone);result.put("requiredByDate",g.requiredByDate);result.put("estimatedCompletionDate",estimate(g));result.put("status",g.status);result.put("version",g.version);result.put("history",g.history);
        result.put("orderDetailsBilling", g.orderDetailsBilling);
        result.put("tracks",g.tracks.stream().map(t->{var track=new LinkedHashMap<String,Object>();track.put("key",t.key);track.put("label",t.label);track.put("orderedCount",t.orderedCount);track.put("lineKeys",t.lineKeys);track.put("revisionId",t.revisionId);track.put("version",t.version);track.put("assigneeUserId",t.assigneeUserId);track.put("currentStage",t.stages.stream().filter(s->s.status.equals("ACTIVE")).map(s->s.key).findFirst().orElse(null));track.put("completedStages",t.stages.stream().filter(s->s.status.equals("COMPLETED")).count());track.put("stages",t.stages.stream().map(s->{var stage=new LinkedHashMap<String,Object>();stage.put("key",s.key);stage.put("title",s.title);stage.put("slaHours",s.slaHours);stage.put("status",s.status);stage.put("version",s.version);stage.put("startedAt",s.startedAt);stage.put("dueAt",s.dueAt);stage.put("fields",s.fields);stage.put("checks",s.checks);stage.put("approvalRole",s.approvalRole);stage.put("data",s.data);boolean active=s.status.equals("ACTIVE"),osa=TenantContext.get().isOperatorSuperAdmin(),act=OrderWorkflowAccess.canAct()&&(osa||Objects.equals(t.assigneeUserId,TenantContext.get().userId()));stage.put("canSave",active&&act);stage.put("canComplete",active&&act&&s.approvalRole==null);stage.put("canApprove",active&&act&&osa&&s.approvalRole!=null);stage.put("canReopen",OrderWorkflowAccess.canAct()&&osa&&!s.status.equals("LOCKED"));stage.put("errors",errors(g,t,s));return stage;}).toList());return track;}).toList());return result;
    }
}
