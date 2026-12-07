package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.rsdp.officeproduct.importer.common.BusinessException;
import com.rsdp.officeproduct.importer.office.dto.*;
import com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizard;
import com.rsdp.officeproduct.importer.office.mapper.OfficeCanvasMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeCartMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardLayoutMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardSelectionMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeWorkspaceLockMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OfficeMeetingWizardService {
    private final OfficeProjectService projectService;
    private final OfficeProjectAccessService access;
    private final OfficeWorkspaceLockMapper workspaceLocks;
    private final OfficeMeetingWizardMapper wizardMapper;
    private final OfficeMeetingWizardLayoutMapper layoutMapper;
    private final OfficeMeetingWizardSelectionMapper selectionMapper;
    private final OfficeCanvasMapper canvasMapper;
    private final OfficeCartMapper cartMapper;
    private final OfficeService officeService;
    private final MeetingWizardRuleService ruleService;
    private final MeetingWizardLayoutPlanner layoutPlanner;
    private final ObjectMapper json;

    @Value("${office.space-review.door-gate.enabled:true}")
    private boolean doorGateEnabled = true;

    @Transactional
    public MeetingWizardStateDto createOrResume(String floorId, String zoneId, MeetingWizardCreateRequest request) {
        projectService.requireFloor(floorId);
        access.requireFloorPermission(floorId, OfficeProjectPermission.EDIT);
        workspaceLocks.lockWorkspace(floorId);
        CanvasDto canvas = officeService.getCanvas(floorId);
        if (request == null || canvas == null
            || !Objects.equals(canvas.getRevision(), request.getBaseCanvasRevision())
            || !Objects.equals(canvas.getSchemeToken(), request.getSchemeToken())) {
            throw new BusinessException("画布已变化，请刷新后重新进入向导");
        }
        JsonNode objects = json.valueToTree(canvas.getObjects());
        OfficeCanvasReviewPolicy.requireSpacesReviewConfirmed(objects);
        JsonNode zone = MeetingWizardSpaceSupport.findZone(objects, zoneId);
        if (doorGateEnabled) OfficeCanvasReviewPolicy.requireDoorAnnotation(zone);
        OfficeCanvasReviewPolicy.requireZoneValid(zone);
        if ("DEMO".equals(zone.path("evidenceKind").asText())) {
            throw new BusinessException("演示空间不能创建正式选品向导");
        }

        OfficeMeetingWizard existing = wizardMapper.selectByZone(floorId, zoneId);
        if (existing != null) {
            existing = rebaseUnappliedSpace(existing, canvas, zone);
            return toState(existing, canvas, zone);
        }

        LocalDateTime now = LocalDateTime.now();
        OfficeMeetingWizard wizard = new OfficeMeetingWizard();
        wizard.setWizardId("MW-" + UUID.randomUUID());
        wizard.setFloorId(floorId);
        wizard.setZoneId(zoneId);
        wizard.setRuleVersion(ruleService.currentVersion());
        wizard.setStatus("DRAFT");
        wizard.setCurrentNodeId(ruleService.initialNodeId());
        wizard.setRevision(1);
        wizard.setBaseCanvasRevision(canvas.getRevision());
        wizard.setBaseSchemeToken(canvas.getSchemeToken());
        wizard.setSpaceFingerprint(MeetingWizardSpaceSupport.fingerprint(json, zone));
        wizard.setAnswersJson(ruleService.canonical(ruleService.emptyAnswers()));
        wizard.setCreatedBy(access.currentUserId());
        wizard.setUpdatedBy(access.currentUserId());
        wizard.setCreatedAt(now);
        wizard.setUpdatedAt(now);
        wizardMapper.insert(wizard);
        return toState(wizard, canvas, zone);
    }

    public MeetingWizardStateDto get(String floorId, String zoneId) {
        return get(floorId, zoneId, null);
    }

    public MeetingWizardStateDto get(String floorId, String zoneId, String nodeId) {
        access.requireFloorAccess(floorId);
        OfficeMeetingWizard wizard = wizardMapper.selectByZone(floorId, zoneId);
        if (wizard == null) return null;
        CanvasDto canvas = officeService.getCanvas(floorId);
        if (canvas == null) throw new BusinessException("当前楼层画布不存在");
        JsonNode zone = MeetingWizardSpaceSupport.findZone(json.valueToTree(canvas.getObjects()), zoneId);
        MeetingWizardStateDto state = toState(wizard, canvas, zone);
        if (nodeId != null && !nodeId.isBlank() && !"INVALID".equals(state.getDisplayStatus())) {
            presentCard(state, state.getSpace().getAreaBand(), state.getAnswers(), nodeId);
        }
        return state;
    }

    private void presentCard(MeetingWizardStateDto state, String areaBand, JsonNode answers, String nodeId) {
        state.setCurrentCard(ruleService.cardAt(areaBand, answers, nodeId));
        state.getAvailableActions().clear();
        state.getAvailableActions().add(MeetingWizardRuleService.REVIEW_NODE.equals(nodeId) ? "SAVE_REVIEW" : "SAVE_ANSWER");
    }

    @Transactional
    public MeetingWizardStateDto saveAnswer(String floorId, String zoneId, String nodeId,
                                            MeetingWizardAnswerRequest request) {
        access.requireFloorPermission(floorId, OfficeProjectPermission.EDIT);
        workspaceLocks.lockWorkspace(floorId);
        OfficeMeetingWizard wizard = requireWizard(floorId, zoneId);
        requireRevision(wizard, request == null ? null : request.getWizardRevision());
        CanvasDto canvas = officeService.getCanvas(floorId);
        JsonNode zone = currentZone(canvas, zoneId);
        String areaBand = requireCurrentSpace(wizard, zone);
        ObjectNodeAnswers answers = answers(wizard);

        MeetingWizardRuleService.AnswerResult result = ruleService.answer(
            areaBand, answers.value(), nodeId, request);
        JsonNode requirements = rebuildRequirements(areaBand, result.answers(), answers.requirements());
        String nextNode = result.path().nextNodeId();
        boolean unchanged = OfficeSpaceReviewSupport.jsonEquivalent(answers.value(), result.answers());
        MeetingWizardStateDto state;
        if (unchanged
            && Objects.equals(wizard.getCurrentNodeId(), nextNode)
            && OfficeSpaceReviewSupport.jsonEquivalent(answers.requirements(), requirements)) {
            state = toState(wizard, canvas, zone);
        } else {
            state = saveProgress(wizard, canvas, zone, nextNode, result.answers(), requirements);
        }
        if (unchanged) {
            presentCard(state, areaBand, result.answers(), ruleService.nextAfter(areaBand, result.answers(), nodeId));
        }
        return state;
    }

    @Transactional
    public MeetingWizardStateDto saveReview(String floorId, String zoneId, MeetingWizardReviewRequest request) {
        access.requireFloorPermission(floorId, OfficeProjectPermission.EDIT);
        workspaceLocks.lockWorkspace(floorId);
        OfficeMeetingWizard wizard = requireWizard(floorId, zoneId);
        requireRevision(wizard, request == null ? null : request.getWizardRevision());
        CanvasDto canvas = officeService.getCanvas(floorId);
        JsonNode zone = currentZone(canvas, zoneId);
        String areaBand = requireCurrentSpace(wizard, zone);
        ObjectNodeAnswers answers = answers(wizard);
        JsonNode requirements = ruleService.normalizeReview(
            areaBand, answers.value(), request.getReviewInput());
        if (Objects.equals(wizard.getCurrentNodeId(), MeetingWizardRuleService.REVIEW_NODE)
            && OfficeSpaceReviewSupport.jsonEquivalent(answers.requirements(), requirements)) {
            return toState(wizard, canvas, zone);
        }
        return saveProgress(wizard, canvas, zone, MeetingWizardRuleService.REVIEW_NODE,
            answers.value(), requirements);
    }

    @Transactional
    public MeetingWizardLayoutResultDto generateLayout(String floorId, String zoneId, MeetingWizardLayoutRequest request) {
        access.requireFloorPermission(floorId, OfficeProjectPermission.EDIT);
        workspaceLocks.lockWorkspace(floorId);
        OfficeMeetingWizard wizard = requireWizard(floorId, zoneId);
        if (request == null) throw new BusinessException("生成布局请求不能为空");
        CanvasDto canvas = officeService.getCanvas(floorId);
        JsonNode zone = currentZone(canvas, zoneId);
        String areaBand = requireCurrentSpace(wizard, zone);
        ObjectNodeAnswers answers = answers(wizard);
        if (!MeetingWizardRuleService.REVIEW_NODE.equals(ruleService.path(areaBand, answers.value()).nextNodeId())
            || answers.requirements() == null) throw new BusinessException("请先完成并保存需求核对");
        for (JsonNode role : answers.requirements().path("roles")) {
            if (role.path("hasUnconfirmedReuse").asBoolean()) {
                throw new BusinessException("仍有复用家具规格未确认，请确认规格或移除该复用数量后再生成布局");
            }
        }
        String inputFingerprint = fingerprint(wizard, answers.value(), answers.requirements());

        // A repeated request may carry the pre-rotation token and previous wizard revision.
        if (Objects.equals(wizard.getLayoutInputFingerprint(), inputFingerprint)
            && Objects.equals(wizard.getAppliedCanvasRevision(), canvas.getRevision())
            && request.getCanvasRevision() != null
            && (Objects.equals(request.getWizardRevision(), wizard.getRevision())
                || Objects.equals(request.getWizardRevision(), wizard.getRevision() - 1))
            && (Objects.equals(request.getCanvasRevision(), canvas.getRevision())
                || request.getCanvasRevision() + 1 == canvas.getRevision())) {
            return layoutResult(wizard, canvas, zone);
        }

        requireRevision(wizard, request.getWizardRevision());
        if (!Objects.equals(canvas.getRevision(), request.getCanvasRevision())
            || !Objects.equals(canvas.getSchemeToken(), request.getSchemeToken())) {
            throw new BusinessException(409, "画布已变化，请刷新后重新生成布局");
        }
        String policy = request.getExistingFurniturePolicy() == null || request.getExistingFurniturePolicy().isBlank()
            ? "ERROR" : request.getExistingFurniturePolicy();
        if (!List.of("ERROR", "REPLACE_ZONE").contains(policy)) throw new BusinessException("现有家具处理策略无效");
        ArrayNode original = json.valueToTree(canvas.getObjects());
        List<JsonNode> existingFurniture = new ArrayList<>();
        for (JsonNode item : original) {
            if ("furniture".equals(item.path("kind").asText()) && zoneId.equals(item.path("zoneId").asText())) {
                existingFurniture.add(item);
            }
        }
        if (!existingFurniture.isEmpty() && !"REPLACE_ZONE".equals(policy)) {
            throw new BusinessException(409, "当前空间已有家具。请明确确认替换本空间现有家具后再生成；其他空间不会受影响");
        }
        if ("REPLACE_ZONE".equals(policy)) {
            ArrayNode retained = json.createArrayNode();
            for (JsonNode item : original) {
                if (!("furniture".equals(item.path("kind").asText()) && zoneId.equals(item.path("zoneId").asText()))) {
                    retained.add(item.deepCopy());
                }
            }
            original = retained;
        }

        MeetingWizardLayoutPlanner.Plan plan = layoutPlanner.plan(wizard.getWizardId(), zone, answers.requirements(), original);
        SaveCanvasRequest save = new SaveCanvasRequest();
        save.setProjectId(floorId);
        save.setRevision(canvas.getRevision() + 1);
        save.setSchemeToken(canvas.getSchemeToken());
        save.setMode(canvas.getMode());
        save.setDesignZoneId(canvas.getDesignZoneId());
        save.setObjects(json.convertValue(plan.objects(), new com.fasterxml.jackson.core.type.TypeReference<List<Object>>() {}));
        save.setFiles(canvas.getFiles());
        save.setBlank(canvas.getBlank());
        if ("REPLACE_ZONE".equals(policy)) cartMapper.deleteByZone(floorId, zoneId);
        CanvasDto saved = officeService.replaceSchemeCanvas(save);
        int changed = wizardMapper.updateLayout(wizard.getWizardId(), wizard.getRevision(), MeetingWizardRuleService.REVIEW_NODE,
            inputFingerprint, plan.layoutFingerprint(), saved.getRevision(), access.currentUserId(), LocalDateTime.now());
        if (changed != 1) throw new BusinessException(409, "向导已在其他页面更新，请刷新后继续");
        OfficeMeetingWizard refreshed = wizardMapper.selectById(wizard.getWizardId());
        JsonNode savedZone = MeetingWizardSpaceSupport.findZone(json.valueToTree(saved.getObjects()), zoneId);
        return layoutResult(refreshed, saved, savedZone);
    }

    public MeetingWizardGroupsResultDto getGroups(String floorId, String zoneId, Integer canvasRevision, String schemeToken) {
        access.requireFloorAccess(floorId);
        OfficeMeetingWizard wizard = requireWizard(floorId, zoneId);
        CanvasDto canvas = officeService.getCanvas(floorId);
        if (canvas == null || !Objects.equals(canvas.getRevision(), canvasRevision)
            || !Objects.equals(canvas.getSchemeToken(), schemeToken)) {
            throw new BusinessException(409, "画布已变化，请刷新后重新读取选品分组");
        }
        JsonNode zone = currentZone(canvas, zoneId);
        requireCurrentSpace(wizard, zone);
        return groupsResult(wizard, canvas, zone);
    }

    private MeetingWizardLayoutResultDto layoutResult(OfficeMeetingWizard wizard, CanvasDto canvas, JsonNode zone) {
        MeetingWizardLayoutResultDto result = new MeetingWizardLayoutResultDto();
        copyGroups(groupsResult(wizard, canvas, zone), result);
        result.setCanvas(canvas);
        result.setCartItems(officeService.listCart(wizard.getFloorId()));
        return result;
    }

    private MeetingWizardGroupsResultDto groupsResult(OfficeMeetingWizard wizard, CanvasDto canvas, JsonNode zone) {
        ObjectNodeAnswers answers = answers(wizard);
        if (answers.requirements() == null || wizard.getAppliedCanvasRevision() == null
            || !List.of("SELECTING", "COMPLETED").contains(wizard.getStatus())) {
            throw new BusinessException(409, "请先生成当前需求的试排布局");
        }
        String inputFingerprint = fingerprint(wizard, answers.value(), answers.requirements());
        if (!Objects.equals(wizard.getLayoutInputFingerprint(), inputFingerprint)) {
            throw new BusinessException(409, "需求或答案已变化，请重新生成布局后再选品");
        }
        JsonNode objects = json.valueToTree(canvas.getObjects());
        String currentLayoutFingerprint = layoutPlanner.layoutFingerprint(objects, wizard.getWizardId());
        if (!Objects.equals(wizard.getLayoutFingerprint(), currentLayoutFingerprint)) {
            throw new BusinessException(409, "LAYOUT_CHANGED：本次生成的家具已被移动、删除或替换，请重新生成或恢复后再选品");
        }
        MeetingWizardGroupsResultDto result = new MeetingWizardGroupsResultDto();
        result.setWizard(toState(wizard, canvas, zone));
        for (JsonNode role : answers.requirements().path("roles")) {
            MeetingWizardGroupDto group = group(wizard, objects, role);
            result.getGroups().add(group);
            var summary = result.getSummary();
            summary.setTotalGroups(summary.getTotalGroups() + 1);
            summary.setRequiredCount(summary.getRequiredCount() + group.getRequiredCount());
            summary.setPurchaseCount(summary.getPurchaseCount() + group.getPurchaseCount());
            summary.setSelectedCount(summary.getSelectedCount() + group.getSelectedCount());
            if ("PENDING".equals(group.getStatus())) summary.setPendingGroups(summary.getPendingGroups() + 1);
            if ("SELECTED".equals(group.getStatus())) summary.setSelectedGroups(summary.getSelectedGroups() + 1);
        }
        result.getIssues().addAll(result.getWizard().getIssues());
        return result;
    }

    private MeetingWizardGroupDto group(OfficeMeetingWizard wizard, JsonNode objects, JsonNode role) {
        String roleCode = role.path("roleCode").asText();
        String groupId = "meeting-wizard:" + wizard.getWizardId() + ":" + roleCode;
        MeetingWizardGroupDto group = new MeetingWizardGroupDto();
        group.setGroupId(groupId);
        group.setRoleCode(roleCode);
        group.setName(roleName(roleCode));
        group.setRequiredCount(role.path("demandQty").asInt());
        group.setReuseCount(role.path("reuseQty").asInt());
        group.setPurchaseCount(role.path("netQty").asInt());
        group.setRequired(group.getRequiredCount() > 0);
        List<JsonNode> modules = new ArrayList<>();
        for (JsonNode item : objects) {
            if ("furniture".equals(item.path("kind").asText())
                && wizard.getWizardId().equals(item.path("meetingWizard").path("wizardId").asText())
                && roleCode.equals(item.path("meetingWizard").path("roleCode").asText())) modules.add(item);
        }
        modules.sort((a, b) -> a.path("id").asText().compareTo(b.path("id").asText()));
        for (JsonNode item : modules) {
            group.getModuleIds().add(item.path("id").asText());
            if (!item.path("productId").asText().isBlank()) group.setSelectedCount(group.getSelectedCount() + 1);
        }
        if (!modules.isEmpty()) {
            JsonNode first = modules.get(0);
            JsonNode snapshot = first.path("moduleSnapshot");
            group.setReservedFootprint(new MeetingWizardGroupDto.ReservedFootprint(
                first.path("furnitureTemplateId").asText(), first.path("label").asText(snapshot.path("name").asText()),
                first.path("w").asDouble(), first.path("h").asDouble(),
                snapshot.path("sizeSource").asText("V1.3 图块预留，非 SKU")));
            group.setHardConstraintFingerprint(first.path("meetingWizard").path("hardConstraintFingerprint").asText());
            for (JsonNode item : modules) {
                if (!Objects.equals(group.getHardConstraintFingerprint(),
                    item.path("meetingWizard").path("hardConstraintFingerprint").asText())) {
                    group.getIssues().add(new MeetingWizardStateDto.Issue("CONSTRAINT_CHANGED", "BLOCKER", "同组家具约束不一致，请重新生成"));
                }
            }
        }
        boolean included = role.path("purchaseIncluded").asBoolean();
        if (group.getRequiredCount() == 0 || (!included && group.getReuseCount() == 0)) group.setStatus("EXCLUDED");
        else if (group.getPurchaseCount() == 0) group.setStatus("REUSE");
        else if (group.getSelectedCount() >= group.getPurchaseCount()) group.setStatus("SELECTED");
        else group.setStatus("PENDING");
        group.setSelectedProduct(null);
        return group;
    }

    private String roleName(String roleCode) {
        return Map.of("MAIN_TABLE", "主桌", "HIGH_TABLE", "高桌", "VISITOR_CHAIR", "访客椅",
            "MAIN_CHAIR", "主桌会议椅", "VIDEO_CHAIR", "视频会议椅", "BAR_STOOL", "吧凳",
            "OBSERVER_CHAIR", "旁听椅", "OBSERVER_DESK_PLACE", "旁听条桌位").getOrDefault(roleCode, roleCode);
    }

    private void copyGroups(MeetingWizardGroupsResultDto source, MeetingWizardLayoutResultDto target) {
        target.setWizard(source.getWizard());
        target.setGroups(source.getGroups());
        target.setSummary(source.getSummary());
        target.setIssues(source.getIssues());
    }

    private MeetingWizardStateDto saveProgress(OfficeMeetingWizard wizard, CanvasDto canvas, JsonNode zone,
                                                String nextNode, JsonNode newAnswers, JsonNode requirements) {
        String requirementsFingerprint = requirements == null ? null : fingerprint(wizard, newAnswers, requirements);
        boolean requirementsChanged = !Objects.equals(wizard.getRequirementsFingerprint(), requirementsFingerprint);
        String status = wizard.getStatus();
        LocalDateTime completedAt = wizard.getCompletedAt();
        if (requirementsChanged && "COMPLETED".equals(status)) {
            status = wizard.getAppliedCanvasRevision() == null ? "DRAFT" : "SELECTING";
            completedAt = null;
        }
        if (requirementsChanged && !"DRAFT".equals(wizard.getStatus())) {
            canvasMapper.retireProposalConfirmations(wizard.getFloorId());
        }
        int changed = wizardMapper.updateProgress(wizard.getWizardId(), wizard.getRevision(), nextNode, status,
            ruleService.canonical(newAnswers), requirements == null ? null : ruleService.canonical(requirements),
            requirementsFingerprint, completedAt, access.currentUserId(), LocalDateTime.now());
        if (changed != 1) throw new BusinessException(409, "向导已在其他页面更新，请刷新后继续");
        return toState(wizardMapper.selectById(wizard.getWizardId()), canvas, zone);
    }

    private String fingerprint(OfficeMeetingWizard wizard, JsonNode answers, JsonNode requirements) {
        return MeetingWizardSpaceSupport.sha256(wizard.getRuleVersion() + "\n" + wizard.getSpaceFingerprint()
            + "\n" + ruleService.canonical(answers) + "\n" + ruleService.canonical(requirements));
    }

    private JsonNode rebuildRequirements(String areaBand, JsonNode answers, JsonNode previous) {
        if (previous == null || !previous.isObject() || previous.get("reviewInput") == null) return null;
        try {
            return ruleService.normalizeReview(areaBand, answers, previous.get("reviewInput"));
        } catch (BusinessException invalidPreviousReview) {
            return null;
        }
    }

    private OfficeMeetingWizard requireWizard(String floorId, String zoneId) {
        OfficeMeetingWizard wizard = wizardMapper.selectByZone(floorId, zoneId);
        if (wizard == null) throw new BusinessException("当前空间尚未创建会议选品向导");
        return wizard;
    }

    private void requireRevision(OfficeMeetingWizard wizard, Integer expected) {
        if (expected == null || !Objects.equals(wizard.getRevision(), expected)) {
            throw new BusinessException(409, "向导已在其他页面更新，请刷新后继续");
        }
    }

    private JsonNode currentZone(CanvasDto canvas, String zoneId) {
        if (canvas == null) throw new BusinessException("当前楼层画布不存在");
        return MeetingWizardSpaceSupport.findZone(json.valueToTree(canvas.getObjects()), zoneId);
    }

    private OfficeMeetingWizard rebaseUnappliedSpace(OfficeMeetingWizard wizard, CanvasDto canvas, JsonNode zone) {
        String currentFingerprint = MeetingWizardSpaceSupport.fingerprint(json, zone);
        if (currentFingerprint.equals(wizard.getSpaceFingerprint()) || wizard.getAppliedCanvasRevision() != null) {
            return wizard;
        }
        int changed = wizardMapper.rebaseUnappliedSpace(wizard.getWizardId(), wizard.getRevision(),
            currentFingerprint, canvas.getRevision(), canvas.getSchemeToken(), access.currentUserId(), LocalDateTime.now());
        if (changed != 1) throw new BusinessException(409, "向导已在其他页面更新，请刷新后继续");
        layoutMapper.deleteByWizard(wizard.getWizardId());
        selectionMapper.deleteByWizard(wizard.getWizardId());
        return wizardMapper.selectById(wizard.getWizardId());
    }
    private String requireCurrentSpace(OfficeMeetingWizard wizard, JsonNode zone) {
        String fingerprint = MeetingWizardSpaceSupport.fingerprint(json, zone);
        if (!fingerprint.equals(wizard.getSpaceFingerprint())) {
            throw new BusinessException(409, "空间几何或现场约束已变化，请重新核对空间后再修改向导");
        }
        BigDecimal area = MeetingWizardSpaceSupport.areaSquareMeters(zone);
        return MeetingWizardSpaceSupport.areaBand(area);
    }

    private record ObjectNodeAnswers(JsonNode value, JsonNode requirements) {}

    private ObjectNodeAnswers answers(OfficeMeetingWizard wizard) {
        return new ObjectNodeAnswers(readJson(wizard.getAnswersJson()), readJson(wizard.getRequirementsJson()));
    }

    private JsonNode readJson(String value) {
        if (value == null || value.isBlank()) return null;
        try { return json.readTree(value); }
        catch (JsonProcessingException error) { throw new BusinessException("向导记录无法读取", error); }
    }

    private boolean addRequirementIssues(MeetingWizardStateDto state) {
        boolean needsInformation = false;
        for (JsonNode role : state.getReview() != null ? state.getReview().path("roles") : json.createArrayNode()) {
            if (role.path("hasUnconfirmedReuse").asBoolean()) {
                needsInformation = true;
                state.getIssues().add(new MeetingWizardStateDto.Issue("REUSE_DIMENSIONS_UNCONFIRMED", "NEEDS_INFO",
                    "角色 " + role.path("roleCode").asText() + " 存在规格未确认的原家具，未计入可复用数量"));
            }
            if (role.path("unallocatedReuseQty").asInt() > 0) {
                state.getIssues().add(new MeetingWizardStateDto.Issue("REUSE_NOT_ALLOCATED", "WARNING",
                    "角色 " + role.path("roleCode").asText() + " 有超出当前需求的复用家具未分配"));
            }
        }
        return needsInformation;
    }
    private MeetingWizardStateDto toState(OfficeMeetingWizard wizard, CanvasDto canvas, JsonNode zone) {
        MeetingWizardStateDto state = new MeetingWizardStateDto();
        state.setWizardId(wizard.getWizardId());
        state.setFloorId(wizard.getFloorId());
        state.setZoneId(wizard.getZoneId());
        state.setRuleVersion(wizard.getRuleVersion());
        state.setLatestRuleVersion(ruleService.currentVersion());
        state.setStatus(wizard.getStatus());
        state.setRevision(wizard.getRevision());
        state.setCanvasRevision(canvas.getRevision());
        state.setSchemeToken(canvas.getSchemeToken());
        state.setAppliedCanvasRevision(wizard.getAppliedCanvasRevision());
        state.setSelectedLayoutId(wizard.getSelectedLayoutId());
        state.setExistingFurniturePolicy(wizard.getExistingFurniturePolicy());
        state.setAnswers(readJson(wizard.getAnswersJson()));
        state.setReview(readJson(wizard.getRequirementsJson()));

        BigDecimal area = MeetingWizardSpaceSupport.areaSquareMeters(zone);
        String areaBand = MeetingWizardSpaceSupport.areaBand(area);
        String spaceFingerprint = MeetingWizardSpaceSupport.fingerprint(json, zone);
        MeetingWizardStateDto.SpaceSummary space = new MeetingWizardStateDto.SpaceSummary();
        space.setAreaSquareMeters(area);
        space.setAreaBand(areaBand);
        space.setSpaceFingerprint(spaceFingerprint);
        state.setSpace(space);

        boolean stale = !spaceFingerprint.equals(wizard.getSpaceFingerprint());
        if (stale) {
            state.setDisplayStatus("INVALID");
            state.setCurrentNodeId(wizard.getCurrentNodeId());
            state.getIssues().add(new MeetingWizardStateDto.Issue("SPACE_CHANGED", "BLOCKER",
                "空间几何或现场约束已变化，旧答案已保留，但不能继续作为当前方案"));
            return state;
        }

        MeetingWizardRuleService.RulePath path = ruleService.path(areaBand, state.getAnswers());
        state.setCurrentNodeId(path.nextNodeId());
        state.setVisitedNodeIds(path.visitedNodeIds());
        state.setCurrentCard(ruleService.currentCard(areaBand, state.getAnswers()));
        boolean layoutState = "COMPLETED".equals(wizard.getStatus()) || "SELECTING".equals(wizard.getStatus());
        boolean layoutRequired = layoutState && state.getReview() != null
            && !Objects.equals(wizard.getLayoutInputFingerprint(), fingerprint(wizard, state.getAnswers(), state.getReview()));
        boolean layoutChanged = layoutState && !layoutRequired && wizard.getAppliedCanvasRevision() != null
            && !Objects.equals(wizard.getLayoutFingerprint(),
                layoutPlanner.layoutFingerprint(json.valueToTree(canvas.getObjects()), wizard.getWizardId()));
        if (layoutRequired) {
            state.setDisplayStatus("READY_TO_GENERATE");
            state.getIssues().add(new MeetingWizardStateDto.Issue("LAYOUT_REQUIRED", "WARNING",
                "需求或答案已变化，旧试排仍保留在画布上；重新生成前请确认替换本空间家具"));
        } else if (layoutChanged) {
            state.setDisplayStatus("READY_TO_GENERATE");
            state.getIssues().add(new MeetingWizardStateDto.Issue("LAYOUT_CHANGED", "BLOCKER",
                "本次生成的家具已被移动、删除或替换，请重新生成或恢复后再选品"));
        } else if ("COMPLETED".equals(wizard.getStatus())) state.setDisplayStatus("GENERATED");
        else if ("SELECTING".equals(wizard.getStatus())) state.setDisplayStatus("WAITING_SELECTION");
        else if (state.getReview() == null) state.setDisplayStatus("COLLECTING");
        else state.setDisplayStatus("READY_TO_GENERATE");
        boolean needsInformation = addRequirementIssues(state);

        if (MeetingWizardRuleService.REVIEW_NODE.equals(path.nextNodeId())) {
            state.getAvailableActions().add("SAVE_REVIEW");
        } else {
            state.getAvailableActions().add("SAVE_ANSWER");
        }
        if (needsInformation && "READY_TO_GENERATE".equals(state.getDisplayStatus())) {
            state.setDisplayStatus("NEEDS_INFO");
        }
        if (state.getReview() != null) {
            if ("WAITING_SELECTION".equals(state.getDisplayStatus()) || "GENERATED".equals(state.getDisplayStatus())) {
                state.getAvailableActions().add("VIEW_GROUPS");
            } else if ("READY_TO_GENERATE".equals(state.getDisplayStatus())) {
                state.getAvailableActions().add("GENERATE_LAYOUT");
            }
        }
        if (!ruleService.currentVersion().equals(wizard.getRuleVersion())) {
            state.getIssues().add(new MeetingWizardStateDto.Issue("RULE_VERSION_CHANGED", "WARNING",
                "当前向导仍按原规则版本执行，不会自动迁移答案"));
        }
        return state;
    }
}



