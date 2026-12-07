package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.officeproduct.importer.common.BusinessException;
import com.rsdp.officeproduct.importer.office.dto.CanvasDto;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardAnswerRequest;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardCreateRequest;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardReviewRequest;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardStateDto;
import com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizard;
import com.rsdp.officeproduct.importer.office.mapper.OfficeCanvasMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeCartMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardLayoutMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardSelectionMapper;
import com.rsdp.officeproduct.importer.office.mapper.OfficeWorkspaceLockMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OfficeMeetingWizardServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private OfficeProjectService projects;
    private OfficeProjectAccessService access;
    private OfficeWorkspaceLockMapper locks;
    private OfficeMeetingWizardMapper wizards;
    private OfficeMeetingWizardLayoutMapper layouts;
    private OfficeMeetingWizardSelectionMapper selections;
    private OfficeCanvasMapper canvases;
    private OfficeCartMapper carts;
    private OfficeService officeService;
    private MeetingWizardRuleService rules;
    private MeetingWizardLayoutPlanner layoutPlanner;
    private OfficeMeetingWizardService service;
    private CanvasDto canvas;

    @BeforeEach void setup() throws Exception {
        projects = mock(OfficeProjectService.class);
        access = mock(OfficeProjectAccessService.class);
        locks = mock(OfficeWorkspaceLockMapper.class);
        wizards = mock(OfficeMeetingWizardMapper.class);
        layouts = mock(OfficeMeetingWizardLayoutMapper.class);
        selections = mock(OfficeMeetingWizardSelectionMapper.class);
        canvases = mock(OfficeCanvasMapper.class);
        carts = mock(OfficeCartMapper.class);
        officeService = mock(OfficeService.class);
        rules = new MeetingWizardRuleService(json);
        rules.afterPropertiesSet();
        layoutPlanner = new MeetingWizardLayoutPlanner(json);
        layoutPlanner.afterPropertiesSet();
        service = new OfficeMeetingWizardService(projects, access, locks, wizards, layouts, selections,
            canvases, carts, officeService, rules, layoutPlanner, json);
        canvas = canvas("REAL");
        when(officeService.getCanvas("FLOOR-1")).thenReturn(canvas);
    }

    @Test void createsWizardFromConfirmedRealSpace() {
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(null);
        MeetingWizardStateDto state = service.createOrResume("FLOOR-1", "ZONE-1", createRequest());

        assertEquals("DRAFT", state.getStatus());
        assertEquals("COLLECTING", state.getDisplayStatus());
        assertEquals("usage", state.getCurrentNodeId());
        assertEquals("SMALL", state.getSpace().getAreaBand());
        assertEquals(1, state.getRevision());
        verify(wizards).insert(any(OfficeMeetingWizard.class));
        verify(locks).lockWorkspace("FLOOR-1");
        verify(access).requireFloorPermission("FLOOR-1", OfficeProjectPermission.EDIT);
    }

    @Test void meetingWizardRequiresAnnotatedDoor() {
        @SuppressWarnings("unchecked")
        Map<String, Object> zone = (Map<String, Object>) canvas.getObjects().get(0);
        zone.remove("obstacles");
        assertTrue(assertThrows(BusinessException.class,
            () -> service.createOrResume("FLOOR-1", "ZONE-1", createRequest())).getMessage().contains("尚未标注门洞"));
        verify(wizards, never()).insert(any(OfficeMeetingWizard.class));
    }

    @Test void demoSpaceCannotCreateWizard() {
        when(officeService.getCanvas("FLOOR-1")).thenReturn(canvas("DEMO"));
        assertThrows(BusinessException.class,
            () -> service.createOrResume("FLOOR-1", "ZONE-1", createRequest()));
        verify(wizards, never()).insert(any(OfficeMeetingWizard.class));
    }

    @Test void staleWizardRevisionCannotOverwriteAnswers() {
        OfficeMeetingWizard wizard = existingWizard();
        wizard.setRevision(2);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);
        MeetingWizardAnswerRequest request = new MeetingWizardAnswerRequest();
        request.setWizardRevision(1);
        request.setOptionIds(List.of("ROUND_TABLE"));

        BusinessException error = assertThrows(BusinessException.class,
            () -> service.saveAnswer("FLOOR-1", "ZONE-1", "usage", request));
        assertEquals(409, error.getCode());
        verify(wizards, never()).updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test void repeatedCurrentAnswerIsANoOp() throws Exception {
        OfficeMeetingWizard wizard = existingWizard();
        var answered = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("ROUND_TABLE", 2));
        wizard.setAnswersJson(rules.canonical(answered.answers()));
        wizard.setCurrentNodeId(answered.path().nextNodeId());
        wizard.setRevision(2);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);

        MeetingWizardStateDto state = service.saveAnswer("FLOOR-1", "ZONE-1", "usage", answer("ROUND_TABLE", 2));

        assertEquals(2, state.getRevision());
        assertEquals(answered.path().nextNodeId(), state.getCurrentNodeId());
        assertEquals(answered.path().nextNodeId(), state.getCurrentCard().path("nodeId").asText());
        verify(wizards, never()).updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test void repeatedHistoricalAnswerPresentsNextCardWithoutChangingProgress() {
        OfficeMeetingWizard wizard = existingWizard();
        var complete = completeSmallRoundTable();
        String mainNode = complete.path().visitedNodeIds().get(1);
        String chairNode = complete.path().visitedNodeIds().get(2);
        String mainOption = complete.answers().path(mainNode).path("optionIds").get(0).asText();
        wizard.setAnswersJson(rules.canonical(complete.answers()));
        wizard.setCurrentNodeId(MeetingWizardRuleService.REVIEW_NODE);
        wizard.setRevision(2);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);

        MeetingWizardStateDto state = service.saveAnswer("FLOOR-1", "ZONE-1", mainNode, answer(mainOption, 2));

        assertEquals(chairNode, state.getCurrentCard().path("nodeId").asText());
        assertEquals(MeetingWizardRuleService.REVIEW_NODE, state.getCurrentNodeId());
        assertEquals(2, state.getRevision());
        assertEquals(List.of("SAVE_ANSWER"), state.getAvailableActions());
        verify(wizards, never()).updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test void repeatedLastAnswerPresentsReviewWithoutChangingProgress() {
        OfficeMeetingWizard wizard = existingWizard();
        var complete = completeSmallRoundTable();
        String chairNode = complete.path().visitedNodeIds().get(2);
        String chairOption = complete.answers().path(chairNode).path("optionIds").get(0).asText();
        wizard.setAnswersJson(rules.canonical(complete.answers()));
        wizard.setCurrentNodeId(MeetingWizardRuleService.REVIEW_NODE);
        wizard.setRevision(2);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);

        MeetingWizardStateDto state = service.saveAnswer("FLOOR-1", "ZONE-1", chairNode, answer(chairOption, 2));

        assertEquals(MeetingWizardRuleService.REVIEW_NODE, state.getCurrentCard().path("nodeId").asText());
        assertEquals(MeetingWizardRuleService.REVIEW_NODE, state.getCurrentNodeId());
        assertEquals(2, state.getRevision());
        assertEquals(List.of("SAVE_REVIEW"), state.getAvailableActions());
        verify(wizards, never()).updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test void changedHistoricalAnswerStillTrimsLaterAnswers() {
        OfficeMeetingWizard wizard = existingWizard();
        var complete = completeSmallRoundTable();
        String mainNode = complete.path().visitedNodeIds().get(1);
        String chairNode = complete.path().visitedNodeIds().get(2);
        String mainOption = complete.answers().path(mainNode).path("optionIds").get(0).asText();
        String changedOption = null;
        for (var option : rules.cardAt("SMALL", complete.answers(), mainNode).path("options")) {
            if (!mainOption.equals(option.path("id").asText())) {
                changedOption = option.path("id").asText();
                break;
            }
        }
        assertNotNull(changedOption);
        var changed = rules.answer("SMALL", complete.answers(), mainNode, answer(changedOption, 2));
        String expectedNext = changed.path().nextNodeId();
        assertNotEquals(chairNode, expectedNext);
        wizard.setAnswersJson(rules.canonical(complete.answers()));
        wizard.setCurrentNodeId(MeetingWizardRuleService.REVIEW_NODE);
        wizard.setRevision(2);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);
        when(wizards.selectById("MW-1")).thenReturn(wizard);
        when(wizards.updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
            .thenAnswer(call -> {
                wizard.setCurrentNodeId(call.getArgument(2));
                wizard.setAnswersJson(call.getArgument(4));
                wizard.setRequirementsJson(call.getArgument(5));
                wizard.setRequirementsFingerprint(call.getArgument(6));
                wizard.setRevision(wizard.getRevision() + 1);
                return 1;
            });

        MeetingWizardStateDto state = service.saveAnswer("FLOOR-1", "ZONE-1", mainNode, answer(changedOption, 2));

        assertEquals(expectedNext, state.getCurrentCard().path("nodeId").asText());
        assertEquals(expectedNext, state.getCurrentNodeId());
        assertEquals(changedOption, state.getAnswers().path(mainNode).path("optionIds").get(0).asText());
        assertFalse(state.getAnswers().has(chairNode));
        assertEquals(3, state.getRevision());
        verify(wizards).updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test void resumingChangedSpaceRebasesOnlyUnappliedLayoutDraft() {
        OfficeMeetingWizard wizard = existingWizard();
        var complete = completeSmallRoundTable();
        var review = rules.normalizeReview("SMALL", complete.answers(), json.createObjectNode()
            .put("normalAttendees", 4).put("peakAttendees", 4));
        wizard.setAnswersJson(rules.canonical(complete.answers()));
        wizard.setRequirementsJson(rules.canonical(review));
        wizard.setCurrentNodeId(MeetingWizardRuleService.REVIEW_NODE);
        wizard.setSpaceFingerprint("OLD");
        wizard.setStatus("SELECTING");
        wizard.setSelectedLayoutId("ML-OLD");
        wizard.setLayoutInputFingerprint("OLD_INPUT");
        wizard.setLayoutFingerprint("OLD_LAYOUT");
        wizard.setRevision(41);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);
        when(wizards.selectById("MW-1")).thenReturn(wizard);
        when(wizards.rebaseUnappliedSpace(any(), any(), any(), any(), any(), any(), any()))
            .thenAnswer(call -> {
                wizard.setSpaceFingerprint(call.getArgument(2));
                wizard.setBaseCanvasRevision(call.getArgument(3));
                wizard.setBaseSchemeToken(call.getArgument(4));
                wizard.setStatus("DRAFT");
                wizard.setSelectedLayoutId(null);
                wizard.setLayoutInputFingerprint(null);
                wizard.setLayoutFingerprint(null);
                wizard.setRevision(wizard.getRevision() + 1);
                return 1;
            });

        MeetingWizardStateDto state = service.createOrResume("FLOOR-1", "ZONE-1", createRequest());

        assertEquals("READY_TO_GENERATE", state.getDisplayStatus());
        assertEquals("DRAFT", state.getStatus());
        assertEquals(42, state.getRevision());
        assertNull(state.getSelectedLayoutId());
        assertNotNull(state.getAnswers());
        assertNotNull(state.getReview());
        assertEquals(state.getSpace().getSpaceFingerprint(), wizard.getSpaceFingerprint());
        assertTrue(state.getIssues().stream().noneMatch(issue -> "SPACE_CHANGED".equals(issue.getCode())));
        verify(layouts).deleteByWizard("MW-1");
        verify(selections).deleteByWizard("MW-1");
    }

    @Test void resumingChangedSpaceDoesNotRebaseAppliedLayout() {
        OfficeMeetingWizard wizard = existingWizard();
        wizard.setSpaceFingerprint("OLD");
        wizard.setStatus("COMPLETED");
        wizard.setSelectedLayoutId("ML-APPLIED");
        wizard.setAppliedCanvasRevision(6);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);

        MeetingWizardStateDto state = service.createOrResume("FLOOR-1", "ZONE-1", createRequest());

        assertEquals("INVALID", state.getDisplayStatus());
        assertEquals("SPACE_CHANGED", state.getIssues().get(0).getCode());
        verify(wizards, never()).rebaseUnappliedSpace(any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(layouts, selections);
    }
    @Test void geometryChangeIsReportedWithoutDeletingAnswers() {
        OfficeMeetingWizard wizard = existingWizard();
        wizard.setSpaceFingerprint("OLD");
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);

        MeetingWizardStateDto state = service.get("FLOOR-1", "ZONE-1");

        assertEquals("INVALID", state.getDisplayStatus());
        assertEquals("SPACE_CHANGED", state.getIssues().get(0).getCode());
        assertNotNull(state.getAnswers());
        assertTrue(state.getAvailableActions().isEmpty());
    }

    @Test void savesServerCalculatedReviewAndIncrementsRevision() {
        OfficeMeetingWizard wizard = existingWizard();
        var usage = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("ROUND_TABLE", 1));
        String mainNode = usage.path().nextNodeId();
        String mainOption = rules.currentCard("SMALL", usage.answers()).path("options").get(0).path("id").asText();
        var withMain = rules.answer("SMALL", usage.answers(), mainNode, answer(mainOption, 1));
        String chairNode = withMain.path().nextNodeId();
        String chairOption = rules.currentCard("SMALL", withMain.answers()).path("options").get(0).path("id").asText();
        var complete = rules.answer("SMALL", withMain.answers(), chairNode, answer(chairOption, 1));
        wizard.setAnswersJson(rules.canonical(complete.answers()));
        wizard.setCurrentNodeId(MeetingWizardRuleService.REVIEW_NODE);
        wizard.setRevision(2);
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);
        when(wizards.selectById("MW-1")).thenReturn(wizard);
        when(wizards.updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
            .thenAnswer(call -> {
                wizard.setCurrentNodeId(call.getArgument(2));
                wizard.setAnswersJson(call.getArgument(4));
                wizard.setRequirementsJson(call.getArgument(5));
                wizard.setRequirementsFingerprint(call.getArgument(6));
                wizard.setRevision(wizard.getRevision() + 1);
                return 1;
            });
        MeetingWizardReviewRequest request = new MeetingWizardReviewRequest();
        request.setWizardRevision(2);
        request.setReviewInput(json.createObjectNode()
            .put("normalAttendees", 4).put("peakAttendees", 4));

        MeetingWizardStateDto state = service.saveReview("FLOOR-1", "ZONE-1", request);

        assertEquals(3, state.getRevision());
        assertEquals("READY_TO_GENERATE", state.getDisplayStatus());
        assertEquals(4, state.getReview().path("roles").get(1).path("netQty").asInt());
        verify(wizards).updateProgress(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    private MeetingWizardRuleService.AnswerResult completeSmallRoundTable() {
        var usage = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("ROUND_TABLE", 1));
        String mainNode = usage.path().nextNodeId();
        String mainOption = rules.currentCard("SMALL", usage.answers()).path("options").get(0).path("id").asText();
        var withMain = rules.answer("SMALL", usage.answers(), mainNode, answer(mainOption, 1));
        String chairNode = withMain.path().nextNodeId();
        String chairOption = rules.currentCard("SMALL", withMain.answers()).path("options").get(0).path("id").asText();
        return rules.answer("SMALL", withMain.answers(), chairNode, answer(chairOption, 1));
    }

    private MeetingWizardCreateRequest createRequest() {
        MeetingWizardCreateRequest request = new MeetingWizardCreateRequest();
        request.setBaseCanvasRevision(7);
        request.setSchemeToken("SCHEME");
        return request;
    }

    private MeetingWizardAnswerRequest answer(String optionId, int revision) {
        MeetingWizardAnswerRequest request = new MeetingWizardAnswerRequest();
        request.setWizardRevision(revision);
        request.setOptionIds(List.of(optionId));
        return request;
    }

    private OfficeMeetingWizard existingWizard() {
        OfficeMeetingWizard wizard = new OfficeMeetingWizard();
        wizard.setWizardId("MW-1");
        wizard.setFloorId("FLOOR-1");
        wizard.setZoneId("ZONE-1");
        wizard.setRuleVersion("V1.3");
        wizard.setStatus("DRAFT");
        wizard.setCurrentNodeId("usage");
        wizard.setRevision(1);
        wizard.setBaseCanvasRevision(7);
        wizard.setBaseSchemeToken("SCHEME");
        wizard.setSpaceFingerprint(MeetingWizardSpaceSupport.fingerprint(json,
            MeetingWizardSpaceSupport.findZone(json.valueToTree(canvas.getObjects()), "ZONE-1")));
        wizard.setAnswersJson("{}");
        return wizard;
    }

    private CanvasDto canvas(String evidenceKind) {
        CanvasDto canvas = new CanvasDto();
        canvas.setProjectId("FLOOR-1");
        canvas.setRevision(7);
        canvas.setSchemeToken("SCHEME");
        Map<String, Object> zone = new java.util.LinkedHashMap<>();
        zone.put("id", "ZONE-1");
        zone.put("kind", "zone");
        zone.put("zoneType", "MEETING_ROOM");
        zone.put("reviewUnit", "mm");
        zone.put("evidenceKind", evidenceKind);
        zone.put("actualWidthMm", 3000);
        zone.put("actualDepthMm", 4000);
        zone.put("polygon", List.of(List.of(0, 0), List.of(3000, 0), List.of(3000, 4000), List.of(0, 4000)));
        zone.put("reviewConfirmation", Map.of("status", "CONFIRMED"));
        zone.put("obstacles", List.of(Map.of("obstacleId", "DOOR-1", "kind", "DOOR_CLEARANCE", "spaceId", "ZONE-1")));
        canvas.setObjects(List.of(zone));
        canvas.setFiles(List.of());
        return canvas;
    }
}


