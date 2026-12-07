package com.rsdp.officeproduct.importer.office.service;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.officeproduct.importer.common.BusinessException;
import com.rsdp.officeproduct.importer.office.dto.*;
import com.rsdp.officeproduct.importer.office.entity.*;
import com.rsdp.officeproduct.importer.office.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

/** Draft flow: layout cards -> batched products -> one atomic project-list commit. */
@Service @RequiredArgsConstructor
public class OfficeMeetingWizardGuidedService {
 private final OfficeMeetingWizardService wizardService; private final OfficeProjectAccessService access;
 private final OfficeWorkspaceLockMapper workspaceLocks; private final OfficeMeetingWizardMapper wizards;
 private final OfficeMeetingWizardLayoutMapper layouts; private final OfficeMeetingWizardSelectionMapper selections;
 private final OfficeCartMapper carts; private final OfficeCanvasMapper canvasMapper; private final OfficeService officeService; private final MeetingWizardRuleService rules;
 private final MeetingWizardLayoutPlanner planner; private final ObjectMapper json;

 @Transactional public MeetingWizardLayoutCandidatesResultDto generate(String floorId,String zoneId,MeetingWizardLayoutRequest request){
  access.requireFloorPermission(floorId,OfficeProjectPermission.EDIT);workspaceLocks.lockWorkspace(floorId);
  OfficeMeetingWizard wizard=wizard(floorId,zoneId);if(request==null)throw new BusinessException("生成布局请求不能为空");
  CanvasDto canvas=officeService.getCanvas(floorId);JsonNode zone=zone(canvas,zoneId);requireSpace(wizard,zone);
  if(read(wizard.getRequirementsJson())==null)throw new BusinessException("请先完成并保存需求核对");
  String input=fingerprint(wizard);List<OfficeMeetingWizardLayout> existing=layouts.selectByWizard(wizard.getWizardId());
  boolean currentPresentation=existing.stream().allMatch(item->{JsonNode metrics=read(item.getMetricsJson());return metrics.hasNonNull("layoutDescription")&&metrics.hasNonNull("score")&&metrics.hasNonNull("morphologyKey");});
  if(input.equals(wizard.getLayoutInputFingerprint())&&!existing.isEmpty()&&currentPresentation&&(Objects.equals(request.getWizardRevision(),wizard.getRevision())||Objects.equals(request.getWizardRevision(),wizard.getRevision()-1)))
   return candidatesResult(wizard,zone,existing);
  revision(wizard,request.getWizardRevision());if(!Objects.equals(canvas.getRevision(),request.getCanvasRevision())||!Objects.equals(canvas.getSchemeToken(),request.getSchemeToken()))throw new BusinessException(409,"画布已变化，请刷新后重新生成布局");
  String policy=policy(request.getExistingFurniturePolicy());ArrayNode original=retainedForPlanning(json.valueToTree(canvas.getObjects()),zoneId,policy);
  JsonNode requirements=read(wizard.getRequirementsJson());
  List<MeetingWizardLayoutPlanner.Plan> plans=planner.plans(wizard.getWizardId(),zone,requirements,original,12);
  // Layout generation is geometric only; catalog matching belongs to product selection and final validation.
  List<OfficeMeetingWizardLayout> available=new ArrayList<>();
  for(MeetingWizardLayoutPlanner.Plan plan:plans){ArrayNode modules=modulesOnly(plan.objects(),wizard.getWizardId());OfficeMeetingWizardLayout item=new OfficeMeetingWizardLayout();
   item.setLayoutId("ML-"+UUID.randomUUID());item.setWizardId(wizard.getWizardId());item.setCandidateKey(plan.layoutFingerprint());item.setObjectsJson(modules.toString());
   item.setInputFingerprint(input);item.setLayoutFingerprint(plan.layoutFingerprint());item.setCreatedAt(LocalDateTime.now());
   item.setMetricsJson(metrics(modules,requirements,plan).toString());
   item.setName(layoutName(item,available.size(),plan));item.setSortOrder(available.size());available.add(item);if(available.size()>=3)break;}
  if(available.isEmpty())throw new BusinessException("当前需求下没有满足空间、通道和重叠约束的布局，请调整需求或更换空间");
  layouts.deleteByWizard(wizard.getWizardId());selections.deleteByWizard(wizard.getWizardId());
  for(OfficeMeetingWizardLayout item:available)layouts.insert(item);
  if(wizards.updateLayoutCandidates(wizard.getWizardId(),wizard.getRevision(),input,policy,canvas.getRevision(),canvas.getSchemeToken(),access.currentUserId(),LocalDateTime.now())!=1)throw conflict();
  return candidatesResult(wizards.selectById(wizard.getWizardId()),zone,layouts.selectByWizard(wizard.getWizardId()));
 }
 public MeetingWizardLayoutCandidatesResultDto candidates(String floorId,String zoneId){access.requireFloorAccess(floorId);OfficeMeetingWizard wizard=wizard(floorId,zoneId);
  JsonNode zone=zone(officeService.getCanvas(floorId),zoneId);requireSpace(wizard,zone);List<OfficeMeetingWizardLayout> items=layouts.selectByWizard(wizard.getWizardId());
  if(!items.isEmpty()){String input=fingerprint(wizard);if(!input.equals(wizard.getLayoutInputFingerprint())||items.stream().anyMatch(item->!input.equals(item.getInputFingerprint())))
   throw new BusinessException(409,"需求或答案已变化，请重新生成布局候选");}
  return candidatesResult(wizard,zone,items);}
 @Transactional public MeetingWizardGroupsResultDto selectLayout(String floorId,String zoneId,MeetingWizardLayoutSelectionRequest request){
  access.requireFloorPermission(floorId,OfficeProjectPermission.EDIT);workspaceLocks.lockWorkspace(floorId);OfficeMeetingWizard wizard=wizard(floorId,zoneId);
  revision(wizard,request==null?null:request.getWizardRevision());OfficeMeetingWizardLayout selected=selectedLayout(wizard,request.getLayoutId());String input=fingerprint(wizard);
  if(!input.equals(selected.getInputFingerprint())||!input.equals(wizard.getLayoutInputFingerprint()))throw new BusinessException(409,"需求已变化，请重新生成布局候选");
  String requestedPolicy=policy(request.getExistingFurniturePolicy());if(!requestedPolicy.equals(wizard.getExistingFurniturePolicy())&&!"REPLACE_ZONE".equals(requestedPolicy))throw new BusinessException("现有家具处理策略与本次候选不一致");
  String previous=wizard.getSelectedLayoutId();if(wizards.selectDraftLayout(wizard.getWizardId(),wizard.getRevision(),selected.getLayoutId(),selected.getLayoutFingerprint(),access.currentUserId(),LocalDateTime.now())!=1)throw conflict();
  if(previous!=null&&!previous.equals(selected.getLayoutId()))retainCompatibleSelections(wizard,selected);return groups(floorId,zoneId);
 }
 public MeetingWizardGroupsResultDto groups(String floorId,String zoneId){access.requireFloorAccess(floorId);OfficeMeetingWizard wizard=wizard(floorId,zoneId);CanvasDto canvas=officeService.getCanvas(floorId);
  JsonNode zone=zone(canvas,zoneId);requireSpace(wizard,zone);OfficeMeetingWizardLayout layout=selectedLayout(wizard,wizard.getSelectedLayoutId());
  if(!fingerprint(wizard).equals(layout.getInputFingerprint())||!fingerprint(wizard).equals(wizard.getLayoutInputFingerprint()))throw new BusinessException(409,"需求或答案已变化，请重新生成布局候选");
  return groupsResult(wizard,canvas,zone,layout);}
 public MeetingWizardProductCandidatesResultDto productCandidates(String floorId,String zoneId,String groupId,MeetingWizardCandidateRequest request){
  access.requireFloorAccess(floorId);OfficeMeetingWizard wizard=wizard(floorId,zoneId);revision(wizard,request==null?null:request.getWizardRevision());
  OfficeMeetingWizardLayout layout=selectedLayout(wizard,request.getLayoutId());if(!Objects.equals(wizard.getSelectedLayoutId(),layout.getLayoutId()))throw new BusinessException(409,"布局选择已变化，请刷新候选");
  MeetingWizardGroupsResultDto current=groups(floorId,zoneId);MeetingWizardGroupDto group=current.getGroups().stream().filter(g->g.getGroupId().equals(groupId)).findFirst().orElseThrow(()->new BusinessException("家具组不存在"));
  if(group.getPurchaseCount()<=0)throw new BusinessException("该家具组无需新增采购");List<OfficeProductDto> catalog=officeService.listOfficeProducts();String catalogHash=catalogFingerprint(catalog);
  BigDecimal otherSelectedTotal=selectedTotalExcept(wizard,groupId,current.getGroups());CatalogEvaluation evaluation=evaluate(wizard,group,layout,catalog,otherSelectedTotal);List<CandidateScore> eligible=evaluation.eligible();
  MeetingWizardProductCandidatesResultDto result=new MeetingWizardProductCandidatesResultDto();result.setGroupId(groupId);
  result.setConstraintFingerprint(group.getHardConstraintFingerprint());result.setCatalogFingerprint(catalogHash);result.getFilterSummary().put("availableVariantCount",catalog.size());result.getFilterSummary().put("eligibleCount",eligible.size());result.getExcludedByReason().putAll(evaluation.excluded());
  int offset=cursorOffset(request.getCursor(),group.getHardConstraintFingerprint(),catalogHash,eligible.size());int limit=request.getLimit()==null?6:Math.max(1,Math.min(6,request.getLimit()));
  for(CandidateScore scored:eligible.subList(Math.min(offset,eligible.size()),Math.min(offset+limit,eligible.size()))){var item=new MeetingWizardProductCandidatesResultDto.Item();item.setMatch(scored.match());item.setQuantity(group.getPurchaseCount());
   item.setUnitPrice(scored.match().getProduct().getPrice());if(item.getUnitPrice()!=null)item.setSubtotal(item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())));
   item.getMatchReasons().add(scored.match().getMatchReason());item.getMatchReasons().add("真实尺寸适配当前布局预留");result.getCandidates().add(item);}
  int next=offset+result.getCandidates().size();result.setHasMore(next<eligible.size());if(result.isHasMore())result.setNextCursor(cursor(group.getHardConstraintFingerprint(),catalogHash,next));
  if(eligible.isEmpty())result.getIssues().add(new MeetingWizardStateDto.Issue("NO_ELIGIBLE_PRODUCT","BLOCKER","当前商品库没有可进入该家具组的商品（"+exclusionMessage(evaluation.excluded())+"）。可更换布局或返回调整需求，系统不会放宽硬条件"));return result;
 }
 @Transactional public MeetingWizardGroupsResultDto selectProduct(String floorId,String zoneId,String groupId,MeetingWizardProductSelectionRequest request){
  access.requireFloorPermission(floorId,OfficeProjectPermission.EDIT);workspaceLocks.lockWorkspace(floorId);OfficeMeetingWizard wizard=wizard(floorId,zoneId);revision(wizard,request.getWizardRevision());
  OfficeMeetingWizardLayout layout=selectedLayout(wizard,request.getLayoutId());if(!Objects.equals(wizard.getSelectedLayoutId(),layout.getLayoutId()))throw new BusinessException(409,"布局选择已变化，请刷新候选");
  MeetingWizardGroupsResultDto current=groups(floorId,zoneId);MeetingWizardGroupDto group=current.getGroups().stream().filter(g->g.getGroupId().equals(groupId)).findFirst().orElseThrow(()->new BusinessException("家具组不存在"));
  if(!Objects.equals(group.getHardConstraintFingerprint(),request.getConstraintFingerprint()))throw new BusinessException(409,"当前家具组约束已变化，请重新查看候选");
  OfficeProductDto product=officeService.currentProductVariant(request.getRspuId(),request.getVariantId());if(product==null)throw new BusinessException("商品变体已不可用，请查看下一批候选");
  ModuleRecommendationDto.Candidate match=match(group,layout,product);if(match==null)throw new BusinessException("商品规格已变化或不再适配当前布局，请重新选择");
  if(exceedsHardBudget(wizard,group,product,selectedTotalExcept(wizard,groupId,current.getGroups())))throw new BusinessException(409,"当前选择将超过硬预算，请更换商品或返回调整预算");
  if("COMPLETED".equals(wizard.getStatus()))canvasMapper.retireProposalConfirmations(wizard.getFloorId());
  LocalDateTime now=LocalDateTime.now();OfficeMeetingWizardSelection selection=selections.selectByGroup(wizard.getWizardId(),groupId);boolean exists=selection!=null;if(!exists)selection=new OfficeMeetingWizardSelection();
  selection.setSelectionId(exists?selection.getSelectionId():"MWS-"+UUID.randomUUID());selection.setWizardId(wizard.getWizardId());selection.setGroupId(groupId);selection.setLayoutId(layout.getLayoutId());
  selection.setProductId(product.getId());selection.setVariantId(product.getVariantId());selection.setRspuId(product.getRspuId());ObjectNode snapshot=json.valueToTree(match);snapshot.put("wizardDraft",true);
  selection.setProductSnapshotJson(snapshot.toString());selection.setConstraintFingerprint(group.getHardConstraintFingerprint());selection.setUpdatedAt(now);if(!exists)selection.setCreatedAt(now);
  if(exists)selections.updateById(selection);else selections.insert(selection);if(wizards.touch(wizard.getWizardId(),wizard.getRevision(),access.currentUserId(),now)!=1)throw conflict();return groups(floorId,zoneId);
 }
 @Transactional public MeetingWizardGroupsResultDto clearProduct(String floorId,String zoneId,String groupId,MeetingWizardWizardRevisionRequest request){
  access.requireFloorPermission(floorId,OfficeProjectPermission.EDIT);workspaceLocks.lockWorkspace(floorId);OfficeMeetingWizard wizard=wizard(floorId,zoneId);revision(wizard,request.getWizardRevision());
  if("COMPLETED".equals(wizard.getStatus()))canvasMapper.retireProposalConfirmations(wizard.getFloorId());
  selections.deleteByGroup(wizard.getWizardId(),groupId);if(wizards.touch(wizard.getWizardId(),wizard.getRevision(),access.currentUserId(),LocalDateTime.now())!=1)throw conflict();return groups(floorId,zoneId);
 }
 public MeetingWizardValidationResultDto validate(String floorId,String zoneId,MeetingWizardWizardRevisionRequest request){access.requireFloorAccess(floorId);
  OfficeMeetingWizard wizard=wizard(floorId,zoneId);revision(wizard,request.getWizardRevision());return validation(wizard,officeService.getCanvas(floorId));}
 @Transactional public MeetingWizardValidationResultDto confirm(String floorId,String zoneId,MeetingWizardWizardRevisionRequest request){
  access.requireFloorPermission(floorId,OfficeProjectPermission.EDIT);workspaceLocks.lockWorkspace(floorId);OfficeMeetingWizard wizard=wizard(floorId,zoneId);CanvasDto canvas=officeService.getCanvas(floorId);
  if("COMPLETED".equals(wizard.getStatus())&&Objects.equals(wizard.getAppliedCanvasRevision(),canvas.getRevision()))return validation(wizard,canvas);
  revision(wizard,request.getWizardRevision());MeetingWizardValidationResultDto checked=validation(wizard,canvas);if(!checked.isCanConfirm())throw new BusinessException(409,"仍有必需家具或商品校验未通过，请调整后生成清单");
  OfficeMeetingWizardLayout layout=selectedLayout(wizard,wizard.getSelectedLayoutId());ArrayNode objects=json.valueToTree(canvas.getObjects());ArrayNode merged=json.createArrayNode();String policy=policy(wizard.getExistingFurniturePolicy());
  Set<String> replacedLineIds=new HashSet<>();
  for(JsonNode item:objects){boolean zoneFurniture="furniture".equals(item.path("kind").asText())&&zoneId.equals(item.path("zoneId").asText());if(!zoneFurniture){merged.add(item.deepCopy());continue;}
   boolean wizardFurniture=!item.path("meetingWizard").path("wizardId").asText().isBlank();boolean replace="REPLACE_ZONE".equals(policy)||("REPLACE_WIZARD_LAYOUT".equals(policy)&&wizardFurniture);
   if(!replace){if("ERROR".equals(policy))throw new BusinessException(409,"当前空间已有家具，请明确确认替换后生成清单");merged.add(item.deepCopy());continue;}
   String oldLine=item.path("productSelection").path("cartLineId").asText("");replacedLineIds.add(oldLine.isBlank()?lineId(floorId,item.path("id").asText()):oldLine);}
  ArrayNode modules=read(layout.getObjectsJson()).deepCopy();Map<String,OfficeMeetingWizardSelection> byGroup=selectionMap(wizard.getWizardId());List<OfficeCart> newLines=new ArrayList<>();
  Map<String,ObjectNode> currentSnapshots=new HashMap<>();Map<String,MeetingWizardGroupDto> groupsById=new HashMap<>();for(MeetingWizardGroupDto group:checked.getGroups())groupsById.put(group.getGroupId(),group);
  for(JsonNode module:modules){ObjectNode item=(ObjectNode)module;String roleCode=item.path("meetingWizard").path("roleCode").asText();String allocation=item.path("meetingWizard").path("allocation").asText();
   if("PURCHASE".equals(allocation)){String roleGroupId="meeting-wizard:"+wizard.getWizardId()+":"+roleCode;OfficeMeetingWizardSelection selection=byGroup.get(roleGroupId);if(selection==null)throw new BusinessException("必需家具组尚未选择商品："+roleCode);
    ObjectNode currentSnapshot=currentSnapshots.computeIfAbsent(roleGroupId,key->{
     OfficeProductDto current=officeService.currentProductVariant(selection.getRspuId(),selection.getVariantId());ModuleRecommendationDto.Candidate currentMatch=current==null?null:match(groupsById.get(key),layout,current);
     if(currentMatch==null)throw new BusinessException("商品已不可用或规格变化："+roleCode);ObjectNode value=json.valueToTree(currentMatch);selection.setProductSnapshotJson(value.toString());selections.updateById(selection);return value;});
    ObjectNode productSelection=currentSnapshot.deepCopy();String lineId=lineId(floorId,item.path("id").asText());productSelection.put("cartLineId",lineId);productSelection.put("sourceCanvasRevision",canvas.getRevision());
    String currentProductId=productSelection.path("product").path("id").asText();item.put("productId",currentProductId);item.set("productSelection",productSelection);
    OfficeCart line=new OfficeCart();line.setLineId(lineId);line.setProjectId(floorId);line.setZoneId(zoneId);line.setZoneName(zone(canvas,zoneId).path("name").asText(zoneId));line.setProductId(currentProductId);line.setQty(1);line.setCreatedAt(LocalDateTime.now());line.setUpdatedAt(LocalDateTime.now());newLines.add(line);
   }else{item.put("productId","");item.remove("productSelection");}merged.add(item);}
  // 只清理被替换家具明确关联的行；独立手工购物车行不因向导确认而丢失。
  for(OfficeCart existing:carts.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<OfficeCart>().eq("project_id",floorId).eq("zone_id",zoneId)))
   if(replacedLineIds.contains(existing.getLineId()))carts.deleteById(existing.getLineId());
  for(OfficeCart line:newLines){OfficeCart old=carts.selectById(line.getLineId());if(old==null)carts.insert(line);else if(floorId.equals(old.getProjectId()))carts.updateById(line);else throw new BusinessException("清单行归属冲突");}
  CanvasDto saved=officeService.replaceSchemeCanvas(save(canvas,merged));LocalDateTime now=LocalDateTime.now();
  if(wizards.completeDraft(wizard.getWizardId(),wizard.getRevision(),saved.getRevision(),access.currentUserId(),now)!=1)throw conflict();
  MeetingWizardValidationResultDto result=validation(wizards.selectById(wizard.getWizardId()),saved);result.setCanvas(saved);result.setCartItems(officeService.listCart(floorId));return result;
 }
 private MeetingWizardValidationResultDto validation(OfficeMeetingWizard wizard,CanvasDto canvas){
  MeetingWizardGroupsResultDto base=groupsResult(wizard,canvas,zone(canvas,wizard.getZoneId()),selectedLayout(wizard,wizard.getSelectedLayoutId()));MeetingWizardValidationResultDto result=new MeetingWizardValidationResultDto();
  result.setWizard(base.getWizard());result.setGroups(base.getGroups());result.setSummary(base.getSummary());result.getIssues().addAll(base.getIssues());result.setCanConfirm(true);
  for(MeetingWizardGroupDto group:base.getGroups()){if(group.getPurchaseCount()<=0)continue;OfficeMeetingWizardSelection selection=selections.selectByGroup(wizard.getWizardId(),group.getGroupId());
   var line=new MeetingWizardValidationResultDto.ProcurementLine();line.setGroupId(group.getGroupId());line.setRoleCode(group.getRoleCode());line.setDemandQty(group.getRequiredCount());line.setReuseQty(group.getReuseCount());line.setNetQty(group.getPurchaseCount());result.getProcurement().add(line);
   if(selection==null){line.setStatus("PENDING");result.setCanConfirm(false);result.getIssues().add(new MeetingWizardStateDto.Issue("REQUIRED_GROUP_PENDING","BLOCKER",group.getName()+"尚未选择商品"));continue;}
   OfficeProductDto current=officeService.currentProductVariant(selection.getRspuId(),selection.getVariantId());ModuleRecommendationDto.Candidate match=current==null?null:match(group,selectedLayout(wizard,wizard.getSelectedLayoutId()),current);
   if(match==null){line.setStatus("INVALID");result.setCanConfirm(false);result.getIssues().add(new MeetingWizardStateDto.Issue("PRODUCT_CHANGED","BLOCKER",group.getName()+"商品已不可用或规格变化"));continue;}
   line.setProductId(current.getId());line.setVariantId(current.getVariantId());line.setName(current.getName());line.setUnitPrice(current.getPrice());
   if(current.getPrice()==null){result.setPriceComplete(false);line.setStatus("PRICE_PENDING");}else{line.setSubtotal(current.getPrice().multiply(BigDecimal.valueOf(line.getNetQty())));result.setGoodsTotal(result.getGoodsTotal().add(line.getSubtotal()));line.setStatus("READY");}}
  applyBusinessRules(wizard,result);
  if(!"COMPLETED".equals(wizard.getStatus()))result.getWizard().setDisplayStatus(result.isCanConfirm()?"READY_TO_CONFIRM":"PRODUCT_SELECTION");
  result.setCanvas(canvas);result.setCartItems(officeService.listCart(wizard.getFloorId()));return result;
 }
 private MeetingWizardGroupsResultDto groupsResult(OfficeMeetingWizard wizard,CanvasDto canvas,JsonNode zone,OfficeMeetingWizardLayout layout){
  requireSpace(wizard,zone);String input=fingerprint(wizard);
  if(!input.equals(layout.getInputFingerprint())||!input.equals(wizard.getLayoutInputFingerprint()))throw new BusinessException(409,"需求或答案已变化，请重新生成布局候选");
  MeetingWizardGroupsResultDto result=new MeetingWizardGroupsResultDto();MeetingWizardStateDto state=wizardService.get(wizard.getFloorId(),wizard.getZoneId());state.setSelectedLayoutId(layout.getLayoutId());
  // Guided layouts are drafts; absence from the formal canvas before /confirm is expected.
  state.getIssues().removeIf(issue->"LAYOUT_CHANGED".equals(issue.getCode())||"LAYOUT_REQUIRED".equals(issue.getCode()));
  state.setDisplayStatus("COMPLETED".equals(wizard.getStatus())?"COMPLETED":"PRODUCT_SELECTION");result.setWizard(state);JsonNode requirements=read(wizard.getRequirementsJson());ArrayNode objects=read(layout.getObjectsJson());Map<String,OfficeMeetingWizardSelection> selected=selectionMap(wizard.getWizardId());
  for(JsonNode role:requirements.path("roles")){MeetingWizardGroupDto group=group(wizard,objects,role,selected.get("meeting-wizard:"+wizard.getWizardId()+":"+role.path("roleCode").asText()));result.getGroups().add(group);var summary=result.getSummary();
   summary.setTotalGroups(summary.getTotalGroups()+1);summary.setRequiredCount(summary.getRequiredCount()+group.getRequiredCount());summary.setPurchaseCount(summary.getPurchaseCount()+group.getPurchaseCount());summary.setSelectedCount(summary.getSelectedCount()+group.getSelectedCount());
   if("PENDING".equals(group.getStatus()))summary.setPendingGroups(summary.getPendingGroups()+1);if("SELECTED".equals(group.getStatus()))summary.setSelectedGroups(summary.getSelectedGroups()+1);}
  result.getIssues().addAll(state.getIssues());return result;
 }
 private MeetingWizardGroupDto group(OfficeMeetingWizard wizard,ArrayNode objects,JsonNode role,OfficeMeetingWizardSelection selection){
  String code=role.path("roleCode").asText();MeetingWizardGroupDto group=new MeetingWizardGroupDto();group.setGroupId("meeting-wizard:"+wizard.getWizardId()+":"+code);group.setRoleCode(code);group.setName(roleName(code));
  group.setRequiredCount(role.path("demandQty").asInt());group.setReuseCount(role.path("reuseQty").asInt());group.setPurchaseCount(role.path("netQty").asInt());group.setRequired(group.getRequiredCount()>0);List<JsonNode> modules=new ArrayList<>();
  for(JsonNode item:objects)if(code.equals(item.path("meetingWizard").path("roleCode").asText()))modules.add(item);modules.sort(Comparator.comparing(i->i.path("id").asText()));for(JsonNode item:modules)group.getModuleIds().add(item.path("id").asText());
  // 条桌需求按桌位人数表达，但真实 SKU 与购物车按实际桌模块数采购（当前一张条桌承载两个桌位）。
  if("OBSERVER_DESK_PLACE".equals(code)&&!modules.isEmpty()){
   group.setReuseCount((int)modules.stream().filter(item->"REUSE".equals(item.path("meetingWizard").path("allocation").asText())).count());
   group.setPurchaseCount((int)modules.stream().filter(item->"PURCHASE".equals(item.path("meetingWizard").path("allocation").asText())).count());}
  if(!modules.isEmpty()){JsonNode first=modules.get(0);group.setReservedFootprint(new MeetingWizardGroupDto.ReservedFootprint(first.path("furnitureTemplateId").asText(),first.path("label").asText(),first.path("w").asDouble(),first.path("h").asDouble(),first.path("moduleSnapshot").path("sizeSource").asText("V1.3 图块预留，非 SKU")));
   group.setHardConstraintFingerprint(first.path("meetingWizard").path("hardConstraintFingerprint").asText());}
  if(selection!=null){group.setSelectedProduct(read(selection.getProductSnapshotJson()));group.setSelectedCount(group.getPurchaseCount());}boolean included=role.path("purchaseIncluded").asBoolean();
  if(group.getRequiredCount()==0||(!included&&group.getReuseCount()==0))group.setStatus("EXCLUDED");else if(group.getPurchaseCount()==0)group.setStatus("REUSE");else if(selection!=null)group.setStatus("SELECTED");else group.setStatus("PENDING");return group;
 }
 private CatalogEvaluation evaluate(OfficeMeetingWizard wizard,MeetingWizardGroupDto group,OfficeMeetingWizardLayout layout,List<OfficeProductDto> catalog,BigDecimal otherSelectedTotal){
  List<CandidateScore> result=new ArrayList<>();Map<String,Integer> excluded=new LinkedHashMap<>();JsonNode target=targetModule(group,layout);
  for(OfficeProductDto product:catalog){String reason=null;
   if(group.getReservedFootprint()==null)reason="LAYOUT_CONSTRAINT_MISSING";
   else if(product.getWidthMm()==null||product.getDepthMm()==null)reason="DIMENSION_MISSING";
   else if(target==null||OfficeFurnitureRelevance.target(target)==null)reason="LAYOUT_CONSTRAINT_MISSING";
   else{var relevance=OfficeFurnitureRelevance.match(OfficeFurnitureRelevance.target(target),product);if(relevance==null)reason="ROLE_MISMATCH";}
   if(reason==null){var match=OfficeProductMatching.match(product,BigDecimal.valueOf(group.getReservedFootprint().getWidthMm()),BigDecimal.valueOf(group.getReservedFootprint().getDepthMm()),false);
    if(match==null)reason="FOOTPRINT_NOT_FIT";else if(exceedsHardBudget(wizard,group,product,otherSelectedTotal))reason="HARD_BUDGET_EXCEEDED";
    else{var relevance=OfficeFurnitureRelevance.match(OfficeFurnitureRelevance.target(target),product);match.setMatchReason(relevance.reason());match.setRelevanceScore(BigDecimal.valueOf(relevance.points()).add(match.getFitRatio().multiply(BigDecimal.valueOf(15))));result.add(new CandidateScore(product,match));}}
   if(reason!=null)excluded.merge(reason,1,Integer::sum);}
  result.sort((a,b)->{int compared=b.match().getRelevanceScore().compareTo(a.match().getRelevanceScore());if(compared!=0)return compared;compared=a.product().getId().compareTo(b.product().getId());return compared!=0?compared:a.product().getVariantId().compareTo(b.product().getVariantId());});return new CatalogEvaluation(result,excluded);}
 private JsonNode targetModule(MeetingWizardGroupDto group,OfficeMeetingWizardLayout layout){
  for(JsonNode item:read(layout.getObjectsJson()))if(group.getRoleCode().equals(item.path("meetingWizard").path("roleCode").asText()))return item;return null;}
 private BigDecimal selectedTotalExcept(OfficeMeetingWizard wizard,String excludedGroupId,List<MeetingWizardGroupDto> groups){
  if(budgetAmount(wizard,"HARD")==null)return BigDecimal.ZERO;BigDecimal total=BigDecimal.ZERO;Map<String,OfficeMeetingWizardSelection> selected=selectionMap(wizard.getWizardId());
  for(MeetingWizardGroupDto group:groups){if(group.getGroupId().equals(excludedGroupId)||group.getPurchaseCount()<=0)continue;OfficeMeetingWizardSelection selection=selected.get(group.getGroupId());if(selection==null)continue;
   OfficeProductDto current=officeService.currentProductVariant(selection.getRspuId(),selection.getVariantId());if(current!=null&&current.getPrice()!=null)total=total.add(current.getPrice().multiply(BigDecimal.valueOf(group.getPurchaseCount())));}return total;}
 private boolean exceedsHardBudget(OfficeMeetingWizard wizard,MeetingWizardGroupDto group,OfficeProductDto product,BigDecimal otherSelectedTotal){
  BigDecimal limit=budgetAmount(wizard,"HARD");return limit!=null&&product.getPrice()!=null&&otherSelectedTotal.add(product.getPrice().multiply(BigDecimal.valueOf(group.getPurchaseCount()))).compareTo(limit)>0;}
 private BigDecimal budgetAmount(OfficeMeetingWizard wizard,String expectedMode){
  JsonNode budget=read(wizard.getRequirementsJson()).path("reviewInput").path("budget");if(!expectedMode.equals(budget.path("mode").asText("NONE"))||!budget.path("amount").isNumber())return null;
  return new BigDecimal(budget.path("amount").asText());}
 private void applyBusinessRules(OfficeMeetingWizard wizard,MeetingWizardValidationResultDto result){
  JsonNode input=read(wizard.getRequirementsJson()).path("reviewInput");JsonNode budget=input.path("budget");String mode=budget.path("mode").asText("NONE");result.setBudgetMode(mode);
  if(!"NONE".equals(mode)&&budget.path("amount").isNumber()){BigDecimal amount=new BigDecimal(budget.path("amount").asText());result.setBudgetRemaining(amount.subtract(result.getGoodsTotal()));
   if("HARD".equals(mode)&&!result.isPriceComplete()){result.setCanConfirm(false);result.getIssues().add(new MeetingWizardStateDto.Issue("HARD_BUDGET_PRICE_UNKNOWN","NEEDS_INFO","硬预算方案仍有商品待报价，无法核验预算上限"));}
   if(result.getGoodsTotal().compareTo(amount)>0){boolean hard="HARD".equals(mode);if(hard)result.setCanConfirm(false);
    result.getIssues().add(new MeetingWizardStateDto.Issue(hard?"HARD_BUDGET_EXCEEDED":"SOFT_BUDGET_EXCEEDED",hard?"BLOCKER":"WARNING","当前商品合计 "+result.getGoodsTotal()+" 元，"+(hard?"超过硬预算 ":"超过软预算 ")+amount+" 元"));}}
  String requiredDate=input.path("delivery").path("requiredDate").asText("");if(!requiredDate.isBlank()){result.setDeliveryStatus("PENDING");result.setCanConfirm(false);
   result.getIssues().add(new MeetingWizardStateDto.Issue("DELIVERY_DATA_MISSING","NEEDS_INFO","已要求最迟交付日期 "+requiredDate+"，但当前商品数据没有交期与安装周期，需补充资料后确认"));}}
 private String exclusionMessage(Map<String,Integer> excluded){
  if(excluded.isEmpty())return "布局约束或商品目录为空";Map<String,String> labels=Map.of("DIMENSION_MISSING","缺真实宽深","ROLE_MISMATCH","角色或品类不符","FOOTPRINT_NOT_FIT","超出预留或尺寸差过大","HARD_BUDGET_EXCEEDED","超硬预算","LAYOUT_CONSTRAINT_MISSING","布局约束缺失");
  List<String> parts=new ArrayList<>();for(var entry:excluded.entrySet())parts.add(labels.getOrDefault(entry.getKey(),entry.getKey())+" "+entry.getValue()+" 款");return String.join("；",parts);}

 private String layoutName(OfficeMeetingWizardLayout layout,int order,MeetingWizardLayoutPlanner.Plan plan){
  JsonNode table=null;for(JsonNode item:read(layout.getObjectsJson())){String role=item.path("meetingWizard").path("roleCode").asText();if("MAIN_TABLE".equals(role)||"HIGH_TABLE".equals(role)){table=item;break;}}
  if(table==null)return "方案 "+(char)('A'+order);boolean round="round-table".equals(table.path("moduleSnapshot").path("kind").asText());
  boolean turned=Math.round(table.path("rotation").asDouble())%180==90;double actualWidth=turned?table.path("h").asDouble():table.path("w").asDouble();double actualDepth=turned?table.path("w").asDouble():table.path("h").asDouble();
  String direction=round?"圆桌":actualWidth>=actualDepth?"横向":"纵向";return "方案 "+(char)('A'+order)+" · "+direction+" · "+plan.placement().label()+" · "+plan.score().total()+" 分";}
 private record CatalogEvaluation(List<CandidateScore> eligible,Map<String,Integer> excluded){}
 private ModuleRecommendationDto.Candidate match(MeetingWizardGroupDto group,OfficeMeetingWizardLayout layout,OfficeProductDto product){
  if(group.getReservedFootprint()==null||product==null)return null;JsonNode target=targetModule(group,layout);
  if(target==null||OfficeFurnitureRelevance.target(target)==null)return null;var relevance=OfficeFurnitureRelevance.match(OfficeFurnitureRelevance.target(target),product);if(relevance==null)return null;
  var match=OfficeProductMatching.match(product,BigDecimal.valueOf(group.getReservedFootprint().getWidthMm()),BigDecimal.valueOf(group.getReservedFootprint().getDepthMm()),false);if(match==null)return null;
  match.setMatchReason(relevance.reason());match.setRelevanceScore(BigDecimal.valueOf(relevance.points()).add(match.getFitRatio().multiply(BigDecimal.valueOf(15))));return match;}
 private MeetingWizardLayoutCandidatesResultDto candidatesResult(OfficeMeetingWizard wizard,JsonNode zone,List<OfficeMeetingWizardLayout> items){MeetingWizardLayoutCandidatesResultDto result=new MeetingWizardLayoutCandidatesResultDto();
  MeetingWizardStateDto state=wizardService.get(wizard.getFloorId(),wizard.getZoneId());
  if(!"INVALID".equals(state.getDisplayStatus())&&state.getIssues().stream().noneMatch(issue->"LAYOUT_REQUIRED".equals(issue.getCode())))state.setDisplayStatus("LAYOUT_SELECTION");
  result.setWizard(state);
  for(OfficeMeetingWizardLayout item:items){MeetingWizardLayoutCandidateDto dto=new MeetingWizardLayoutCandidateDto();dto.setLayoutId(item.getLayoutId());dto.setName(item.getName());dto.setLayoutFingerprint(item.getLayoutFingerprint());
   dto.setZone(zone.deepCopy());dto.setObjects(read(item.getObjectsJson()));dto.setMetrics(read(item.getMetricsJson()));result.getCandidates().add(dto);}return result;}
 private void retainCompatibleSelections(OfficeMeetingWizard wizard,OfficeMeetingWizardLayout layout){Set<String> valid=new HashSet<>();for(JsonNode item:read(layout.getObjectsJson()))valid.add(item.path("meetingWizard").path("hardConstraintFingerprint").asText());
  for(OfficeMeetingWizardSelection selection:selections.selectByWizard(wizard.getWizardId())){if(!valid.contains(selection.getConstraintFingerprint()))selections.deleteByGroup(wizard.getWizardId(),selection.getGroupId());
   else{selection.setLayoutId(layout.getLayoutId());selection.setUpdatedAt(LocalDateTime.now());selections.updateById(selection);}}}
 private ArrayNode retainedForPlanning(ArrayNode original,String zoneId,String policy){boolean any=false;for(JsonNode item:original)if("furniture".equals(item.path("kind").asText())&&zoneId.equals(item.path("zoneId").asText()))any=true;
  if(any&&"ERROR".equals(policy))throw new BusinessException(409,"当前空间已有家具。请明确确认替换本空间现有家具后再生成；其他空间不会受影响");if(!any||"ERROR".equals(policy))return original;
  ArrayNode retained=json.createArrayNode();for(JsonNode item:original){boolean zoneFurniture="furniture".equals(item.path("kind").asText())&&zoneId.equals(item.path("zoneId").asText());
   boolean wizardFurniture=!item.path("meetingWizard").path("wizardId").asText().isBlank();if(!zoneFurniture||("REPLACE_WIZARD_LAYOUT".equals(policy)&&!wizardFurniture))retained.add(item.deepCopy());}return retained;}
 private ArrayNode modulesOnly(ArrayNode objects,String wizardId){ArrayNode result=json.createArrayNode();for(JsonNode item:objects)if(wizardId.equals(item.path("meetingWizard").path("wizardId").asText()))result.add(item.deepCopy());return result;}
 private ObjectNode metrics(ArrayNode modules,JsonNode requirements,MeetingWizardLayoutPlanner.Plan plan){ObjectNode result=json.createObjectNode();result.put("furnitureCount",modules.size());result.put("layoutDescription",plan.placement().description());
  result.put("morphologyKey",plan.placement().key());result.put("morphologyLabel",plan.placement().label());result.put("score",plan.score().total());
  result.set("scoreReasons",json.valueToTree(plan.score().reasons()));result.set("scorePenalties",json.valueToTree(plan.score().penalties()));result.set("scoreDimensions",json.valueToTree(plan.score().dimensions()));
  result.put("scoreRuleVersion",rules.currentVersion()+"/V1.4-draft");int seats=0;int observerSeats=0;
  for(JsonNode item:modules){String role=item.path("meetingWizard").path("roleCode").asText();if(role.contains("CHAIR")||"BAR_STOOL".equals(role))seats++;if("OBSERVER_CHAIR".equals(role))observerSeats++;
   if("MAIN_TABLE".equals(role)||"HIGH_TABLE".equals(role)){result.put("mainTableWidthMm",item.path("w").asDouble());result.put("mainTableDepthMm",item.path("h").asDouble());result.put("mainTableName",item.path("label").asText());}}
  int reuse=0,purchase=0;for(JsonNode role:requirements.path("roles")){reuse+=role.path("reuseQty").asInt();purchase+=role.path("netQty").asInt();}
  result.put("seatCount",seats);result.put("observerSeatCount",observerSeats);result.put("reuseCount",reuse);result.put("purchaseCount",purchase);result.set("roles",requirements.path("roles").deepCopy());
  ArrayNode features=result.putArray("features");features.add(seats+" 个席位");if(observerSeats>0)features.add(observerSeats+" 个旁听席");if(reuse>0)features.add("复用 "+reuse+" 件");features.add("空间、通道与重叠校验通过");return result;}
 private SaveCanvasRequest save(CanvasDto canvas,ArrayNode objects){SaveCanvasRequest save=new SaveCanvasRequest();save.setProjectId(canvas.getProjectId());save.setRevision(canvas.getRevision()+1);save.setSchemeToken(canvas.getSchemeToken());
  save.setMode(canvas.getMode());save.setDesignZoneId(canvas.getDesignZoneId());save.setObjects(json.convertValue(objects,new com.fasterxml.jackson.core.type.TypeReference<List<Object>>(){}));save.setFiles(canvas.getFiles());save.setBlank(canvas.getBlank());return save;}
 private String catalogFingerprint(List<OfficeProductDto> products){StringBuilder value=new StringBuilder();products.stream().sorted(Comparator.comparing(OfficeProductDto::getId)).forEach(p->value.append(p.getId()).append(':').append(p.getVariantId()).append(':').append(p.getWidthMm()).append(':').append(p.getDepthMm()).append(':').append(p.getPrice()).append('\n'));return MeetingWizardSpaceSupport.sha256(value.toString());}
 private String cursor(String constraint,String catalog,int offset){return Base64.getUrlEncoder().withoutPadding().encodeToString((constraint+":"+catalog+":"+offset).getBytes(StandardCharsets.UTF_8));}
 private int cursorOffset(String value,String constraint,String catalog,int size){if(value==null||value.isBlank())return 0;try{String[] parts=new String(Base64.getUrlDecoder().decode(value),StandardCharsets.UTF_8).split(":");
   if(parts.length!=3||!parts[0].equals(constraint)||!parts[1].equals(catalog))throw new BusinessException(409,"候选条件或商品目录已变化，请从第一批重新查看");return Math.max(0,Math.min(size,Integer.parseInt(parts[2])));}
  catch(IllegalArgumentException error){throw new BusinessException("候选分页游标无效",error);}}
 private Map<String,OfficeMeetingWizardSelection> selectionMap(String wizardId){Map<String,OfficeMeetingWizardSelection> result=new HashMap<>();for(var item:selections.selectByWizard(wizardId))result.put(item.getGroupId(),item);return result;}
 private OfficeMeetingWizardLayout selectedLayout(OfficeMeetingWizard wizard,String layoutId){if(layoutId==null||layoutId.isBlank())throw new BusinessException(409,"请先选择一套布局");
  OfficeMeetingWizardLayout layout=layouts.selectByWizardAndId(wizard.getWizardId(),layoutId);if(layout==null)throw new BusinessException(409,"布局候选已失效，请重新生成");return layout;}
 private OfficeMeetingWizard wizard(String floorId,String zoneId){OfficeMeetingWizard wizard=wizards.selectByZone(floorId,zoneId);if(wizard==null)throw new BusinessException("当前空间尚未创建会议选品向导");return wizard;}
 private void revision(OfficeMeetingWizard wizard,Integer revision){if(revision==null||!Objects.equals(wizard.getRevision(),revision))throw conflict();}
 private BusinessException conflict(){return new BusinessException(409,"向导已在其他页面更新，请刷新后继续");}
 private JsonNode zone(CanvasDto canvas,String zoneId){if(canvas==null)throw new BusinessException("当前楼层画布不存在");return MeetingWizardSpaceSupport.findZone(json.valueToTree(canvas.getObjects()),zoneId);}
 private void requireSpace(OfficeMeetingWizard wizard,JsonNode zone){if(!MeetingWizardSpaceSupport.fingerprint(json,zone).equals(wizard.getSpaceFingerprint()))throw new BusinessException(409,"空间几何或现场约束已变化，请重新核对");}
 private String fingerprint(OfficeMeetingWizard wizard){return MeetingWizardSpaceSupport.sha256(wizard.getRuleVersion()+"\n"+wizard.getSpaceFingerprint()+"\n"+rules.canonical(read(wizard.getAnswersJson()))+"\n"+rules.canonical(read(wizard.getRequirementsJson())));}
 private String policy(String value){String result=value==null||value.isBlank()?"ERROR":value;if(!List.of("ERROR","REPLACE_ZONE","REPLACE_WIZARD_LAYOUT").contains(result))throw new BusinessException("现有家具处理策略无效");return result;}
 private String lineId(String floorId,String furnitureId){return "module-"+UUID.nameUUIDFromBytes((floorId+":"+furnitureId).getBytes(StandardCharsets.UTF_8));}
 private String roleName(String code){return Map.of("MAIN_TABLE","主桌","HIGH_TABLE","高桌","VISITOR_CHAIR","访客椅","MAIN_CHAIR","主桌会议椅","VIDEO_CHAIR","视频会议椅","BAR_STOOL","吧凳","OBSERVER_CHAIR","旁听椅","OBSERVER_DESK_PLACE","旁听条桌位").getOrDefault(code,code);}
 @SuppressWarnings("unchecked") private <T extends JsonNode> T read(String value){if(value==null||value.isBlank())return null;try{return (T)json.readTree(value);}catch(JsonProcessingException error){throw new BusinessException("向导草稿无法读取",error);}}
 private record CandidateScore(OfficeProductDto product,ModuleRecommendationDto.Candidate match){}
}


