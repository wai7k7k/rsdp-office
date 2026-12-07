package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.officeproduct.importer.common.BusinessException;
import com.rsdp.officeproduct.importer.office.dto.CanvasDto;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardAnswerRequest;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardLayoutRequest;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardLayoutResultDto;
import com.rsdp.officeproduct.importer.office.dto.SaveCanvasRequest;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OfficeMeetingWizardLayoutServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private OfficeMeetingWizardMapper wizards;
    private OfficeCartMapper carts;
    private OfficeService office;
    private OfficeMeetingWizardService service;
    private MeetingWizardRuleService rules;
    private OfficeMeetingWizard wizard;
    private CanvasDto original;
    private AtomicReference<CanvasDto> current;
    private OfficeMeetingWizardGuidedService guided;
    private com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardLayoutMapper layoutMapper;
    private com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardSelectionMapper selectionMapper;
    private final List<com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardLayout> drafts = new java.util.ArrayList<>();
    private final List<com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardSelection> selections = new java.util.ArrayList<>();

    @BeforeEach void setup() throws Exception {
        OfficeProjectService projects = mock(OfficeProjectService.class);
        OfficeProjectAccessService access = mock(OfficeProjectAccessService.class);
        OfficeWorkspaceLockMapper locks = mock(OfficeWorkspaceLockMapper.class);
        wizards = mock(OfficeMeetingWizardMapper.class);
        carts = mock(OfficeCartMapper.class);
        office = mock(OfficeService.class);
        rules = new MeetingWizardRuleService(json);
        rules.afterPropertiesSet();
        MeetingWizardLayoutPlanner planner = new MeetingWizardLayoutPlanner(json);
        planner.afterPropertiesSet();
        service = new OfficeMeetingWizardService(projects, access, locks, wizards,
            mock(com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardLayoutMapper.class), mock(com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardSelectionMapper.class),
            mock(OfficeCanvasMapper.class), carts, office, rules, planner, json);
        original = canvas(7, "SCHEME", false);
        current = new AtomicReference<>(original);
        wizard = reviewedWizard();
        when(wizards.selectByZone("FLOOR-1", "ZONE-1")).thenReturn(wizard);
        when(wizards.selectById("MW-1")).thenReturn(wizard);
        when(office.getCanvas("FLOOR-1")).thenAnswer(call -> current.get());
        when(office.listCart("FLOOR-1")).thenReturn(List.of());
        when(carts.selectList(any())).thenReturn(List.of());
        when(office.replaceSchemeCanvas(any())).thenAnswer(call -> {
            SaveCanvasRequest request = call.getArgument(0);
            CanvasDto saved = new CanvasDto();
            saved.setProjectId("FLOOR-1");
            saved.setRevision(request.getRevision());
            saved.setSchemeToken("NEW-SCHEME");
            saved.setMode(request.getMode());
            saved.setDesignZoneId(request.getDesignZoneId());
            saved.setObjects(request.getObjects());
            saved.setFiles(request.getFiles());
            saved.setBlank(request.getBlank());
            current.set(saved);
            return saved;
        });
        layoutMapper = mock(com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardLayoutMapper.class);
        selectionMapper = mock(com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardSelectionMapper.class);
        when(layoutMapper.selectByWizard("MW-1")).thenAnswer(call -> List.copyOf(drafts));
        when(layoutMapper.selectByWizardAndId(eq("MW-1"), anyString())).thenAnswer(call -> drafts.stream()
            .filter(item -> item.getLayoutId().equals(call.getArgument(1))).findFirst().orElse(null));
        doAnswer(call -> { drafts.add(call.getArgument(0)); return 1; }).when(layoutMapper).insert(any(com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardLayout.class));
        doAnswer(call -> { drafts.clear(); return 1; }).when(layoutMapper).deleteByWizard("MW-1");
        when(selectionMapper.selectByWizard("MW-1")).thenAnswer(call -> List.copyOf(selections));
        when(selectionMapper.selectByGroup(eq("MW-1"), anyString())).thenAnswer(call -> selections.stream()
            .filter(item -> item.getGroupId().equals(call.getArgument(1))).findFirst().orElse(null));
        doAnswer(call -> { selections.removeIf(item -> item.getGroupId().equals(call.getArgument(1))); return 1; })
            .when(selectionMapper).deleteByGroup(eq("MW-1"), anyString());
        doAnswer(call -> { selections.add(call.getArgument(0)); return 1; })
            .when(selectionMapper).insert(any(com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardSelection.class));
        doAnswer(call -> {
            com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardSelection changed = call.getArgument(0);
            selections.removeIf(item -> item.getSelectionId().equals(changed.getSelectionId())); selections.add(changed); return 1;
        }).when(selectionMapper).updateById(any(com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardSelection.class));
        OfficeMeetingWizardService states = mock(OfficeMeetingWizardService.class);
        when(states.get("FLOOR-1", "ZONE-1")).thenAnswer(call -> {
            var state = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardStateDto();
            state.setWizardId("MW-1"); state.setFloorId("FLOOR-1"); state.setZoneId("ZONE-1"); state.setRevision(wizard.getRevision());
            state.setStatus(wizard.getStatus()); state.setExistingFurniturePolicy(wizard.getExistingFurniturePolicy());
            state.setSpace(new com.rsdp.officeproduct.importer.office.dto.MeetingWizardStateDto.SpaceSummary()); return state;
        });
        guided = new OfficeMeetingWizardGuidedService(states, access, locks, wizards, layoutMapper, selectionMapper, carts,
            mock(OfficeCanvasMapper.class), office, rules, planner, json);
        when(office.listOfficeProducts()).thenReturn(List.of(product("TABLE", "会议桌", 2100, 800), product("CHAIR", "会议椅", 460, 520)));
        when(office.currentProductVariant(anyString(), anyString())).thenAnswer(call -> office.listOfficeProducts().stream()
            .filter(item -> item.getRspuId().equals(call.getArgument(0)) && item.getVariantId().equals(call.getArgument(1)))
            .findFirst().orElse(null));
        when(wizards.updateLayoutCandidates(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            wizard.setLayoutInputFingerprint(call.getArgument(2)); wizard.setExistingFurniturePolicy(call.getArgument(3));
            wizard.setRevision(wizard.getRevision() + 1); return 1;
        });        when(wizards.updateLayout(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            wizard.setCurrentNodeId(call.getArgument(2));
            wizard.setStatus("SELECTING");
            wizard.setLayoutInputFingerprint(call.getArgument(3));
            wizard.setLayoutFingerprint(call.getArgument(4));
            wizard.setAppliedCanvasRevision(call.getArgument(5));
            wizard.setRevision(wizard.getRevision() + 1);
            return 1;
        });
        when(wizards.selectDraftLayout(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            wizard.setStatus("SELECTING"); wizard.setSelectedLayoutId(call.getArgument(2));
            wizard.setLayoutFingerprint(call.getArgument(3)); wizard.setAppliedCanvasRevision(null);
            wizard.setRevision(wizard.getRevision() + 1); return 1;
        });
        when(wizards.touch(any(), any(), any(), any())).thenAnswer(call -> {
            if ("COMPLETED".equals(wizard.getStatus())) { wizard.setStatus("SELECTING"); wizard.setAppliedCanvasRevision(null); }
            wizard.setRevision(wizard.getRevision() + 1); return 1;
        });
        when(wizards.completeDraft(any(), any(), any(), any(), any())).thenAnswer(call -> {
            wizard.setStatus("COMPLETED"); wizard.setAppliedCanvasRevision(call.getArgument(2));
            wizard.setRevision(wizard.getRevision() + 1); return 1;
        });
    }

    @Test void guidedGenerationStoresCardsWithoutTouchingCanvasOrCart() {
        int originalRevision = current.get().getRevision();
        var result = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));
        assertFalse(result.getCandidates().isEmpty());
        assertTrue(result.getCandidates().size() <= 3);
        assertFalse(result.getCandidates().get(0).getMetrics().has("productAvailability"));
        verify(office, never()).listOfficeProducts();
        assertTrue(result.getCandidates().get(0).getMetrics().path("mainTableWidthMm").asDouble() > 0);
        assertEquals(originalRevision, current.get().getRevision());
        assertEquals(drafts.size(), result.getCandidates().size());
        verify(office, never()).replaceSchemeCanvas(any());
        verify(carts, never()).deleteByZone(any(), any());
    }
    @Test void guidedCandidatesExposeMorphologyScoresAndReasons() {
        var generated = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));

        assertFalse(generated.getCandidates().isEmpty());
        for (var candidate : generated.getCandidates()) {
            assertEquals("BOARDROOM", candidate.getMetrics().path("morphologyKey").asText());
            assertTrue(candidate.getMetrics().path("score").isInt());
            assertTrue(candidate.getMetrics().path("scoreReasons").isArray());
            assertTrue(candidate.getMetrics().path("scorePenalties").isArray());
            assertFalse(candidate.getMetrics().path("scoreDimensions").isMissingNode());
        }
        for (int index = 1; index < generated.getCandidates().size(); index++) {
            assertTrue(generated.getCandidates().get(index - 1).getMetrics().path("score").asInt()
                >= generated.getCandidates().get(index).getMetrics().path("score").asInt());
        }
    }

    @Test void guidedLayoutNamesUseActualTableRotation() {
        var generated = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));

        assertTrue(generated.getCandidates().size() >= 2);
        assertTrue(generated.getCandidates().get(0).getName().matches("方案 A · (横向|纵向) · 董事会议 · \\d+ 分"));
        assertTrue(generated.getCandidates().get(1).getName().matches("方案 B · (横向|纵向) · 董事会议 · \\d+ 分"));
        assertNotEquals(generated.getCandidates().get(0).getName().split(" · ")[1], generated.getCandidates().get(1).getName().split(" · ")[1]);
    }
    @Test void guidedRoundLayoutNameDoesNotClaimHorizontal() throws Exception {
        configureSmallRoundWizard();

        var generated = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));

        assertEquals(1, generated.getCandidates().size(), "中心区域内的小幅平移不应凑成三张卡");
        assertTrue(generated.getCandidates().get(0).getName().matches("方案 A · 圆桌 · 圆桌会议 · \\d+ 分"));
    }
    @Test void guidedRoundCandidatesDoNotUseAnchorOffsetsAsDistinctDesigns() throws Exception {
        configureSmallRoundWizard();
        resizeCurrentZone(6000, 6000);

        var generated = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));

        assertEquals(1, generated.getCandidates().size());
        assertTrue(generated.getCandidates().get(0).getMetrics().path("layoutDescription").asText().contains("居中"));
    }
    @Test void legacyCenterOffsetCardsAreRebuiltWithPlacementSemantics() throws Exception {
        configureSmallRoundWizard();
        guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));
        drafts.forEach(item -> item.setMetricsJson("{}"));

        var regenerated = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));

        assertEquals(1, regenerated.getCandidates().size());
        assertTrue(regenerated.getCandidates().stream().allMatch(item -> item.getMetrics().hasNonNull("layoutDescription")));
    }
    @Test void guidedGenerationDoesNotRequireProductsAndSelectionReportsMissingCatalog() {
        when(office.listOfficeProducts()).thenReturn(List.of());
        var generated = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));
        assertFalse(generated.getCandidates().isEmpty());
        assertEquals(drafts.size(), generated.getCandidates().size());
        verify(office, never()).listOfficeProducts();

        var selection = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardLayoutSelectionRequest();
        selection.setWizardRevision(wizard.getRevision()); selection.setLayoutId(generated.getCandidates().get(0).getLayoutId());
        selection.setExistingFurniturePolicy("ERROR"); guided.selectLayout("FLOOR-1", "ZONE-1", selection);
        var candidatesRequest = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardCandidateRequest();
        candidatesRequest.setWizardRevision(wizard.getRevision()); candidatesRequest.setLayoutId(wizard.getSelectedLayoutId());
        var candidates = guided.productCandidates("FLOOR-1", "ZONE-1", "meeting-wizard:MW-1:MAIN_TABLE", candidatesRequest);
        assertTrue(candidates.getCandidates().isEmpty());
        assertTrue(candidates.getIssues().stream().anyMatch(issue -> "NO_ELIGIBLE_PRODUCT".equals(issue.getCode())));

        var revision = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardWizardRevisionRequest();
        revision.setWizardRevision(wizard.getRevision());
        assertFalse(guided.validate("FLOOR-1", "ZONE-1", revision).isCanConfirm());
        verify(office, never()).replaceSchemeCanvas(any());
    }
    @Test void guidedProductCandidatesExplainExclusionsAndKeepDraftSelectionOffCanvas() {
        selectFirstLayout();
        var request = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardCandidateRequest();
        request.setWizardRevision(wizard.getRevision()); request.setLayoutId(wizard.getSelectedLayoutId());
        var candidates = guided.productCandidates("FLOOR-1", "ZONE-1", "meeting-wizard:MW-1:MAIN_TABLE", request);
        assertEquals(1, candidates.getCandidates().size());
        assertEquals(2, candidates.getFilterSummary().get("availableVariantCount"));
        assertEquals(1, candidates.getExcludedByReason().get("ROLE_MISMATCH"));

        selectProduct("MAIN_TABLE", "TABLE");
        assertEquals(1, selections.size());
        assertEquals("TABLE", selections.get(0).getProductId());
        verify(office, never()).replaceSchemeCanvas(any());
        verify(carts, never()).deleteByZone(any(), any());
    }
    @Test void hardBudgetRejectsSelectionWithoutPartialDraft() throws Exception {
        setBusinessRules("HARD", 100, null);
        var table = product("TABLE", "会议桌", 2100, 800); table.setPrice(java.math.BigDecimal.valueOf(2800));
        var chair = product("CHAIR", "会议椅", 460, 520); chair.setPrice(java.math.BigDecimal.valueOf(680));
        when(office.listOfficeProducts()).thenReturn(List.of(table, chair));
        selectFirstLayout();
        BusinessException error = assertThrows(BusinessException.class, () -> selectProduct("MAIN_TABLE", "TABLE"));
        assertTrue(error.getMessage().contains("硬预算"));
        assertTrue(selections.isEmpty());
        verify(office, never()).replaceSchemeCanvas(any());
    }
    @Test void finalValidationReportsSoftBudgetAndConfirmWritesOnce() throws Exception {
        setBusinessRules("SOFT", 100, null);
        var table = product("TABLE", "会议桌", 2100, 800); table.setPrice(java.math.BigDecimal.valueOf(2800));
        var chair = product("CHAIR", "会议椅", 460, 520); chair.setPrice(java.math.BigDecimal.valueOf(680));
        when(office.listOfficeProducts()).thenReturn(List.of(table, chair));
        selectFirstLayout(); selectProduct("MAIN_TABLE", "TABLE"); selectProduct("MAIN_CHAIR", "CHAIR");
        var revision = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardWizardRevisionRequest();
        revision.setWizardRevision(wizard.getRevision());
        var validation = guided.validate("FLOOR-1", "ZONE-1", revision);
        assertTrue(validation.isCanConfirm());
        assertEquals("READY_TO_CONFIRM", validation.getWizard().getDisplayStatus());
        assertEquals(0, validation.getGoodsTotal().compareTo(java.math.BigDecimal.valueOf(4160)));
        assertTrue(validation.getIssues().stream().anyMatch(issue -> "SOFT_BUDGET_EXCEEDED".equals(issue.getCode())));

        table.setPrice(java.math.BigDecimal.valueOf(3000)); // 选品后、确认前发生真实价格变化
        var confirmed = guided.confirm("FLOOR-1", "ZONE-1", revision);
        assertEquals("COMPLETED", confirmed.getWizard().getStatus());
        assertEquals(0, confirmed.getGoodsTotal().compareTo(java.math.BigDecimal.valueOf(4360)));
        assertEquals(8, confirmed.getCanvas().getRevision());
        verify(office, times(1)).replaceSchemeCanvas(any());
        verify(carts, never()).deleteByZone(any(), any());
        verify(carts, times(3)).insert(any(com.rsdp.officeproduct.importer.office.entity.OfficeCart.class));
    }
    @Test void requiredDeliveryDateNeedsRealLeadTimeBeforeConfirmation() throws Exception {
        setBusinessRules("NONE", null, "2026-12-20");
        selectFirstLayout(); selectProduct("MAIN_TABLE", "TABLE"); selectProduct("MAIN_CHAIR", "CHAIR");
        var revision = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardWizardRevisionRequest();
        revision.setWizardRevision(wizard.getRevision());
        var validation = guided.validate("FLOOR-1", "ZONE-1", revision);
        assertFalse(validation.isCanConfirm());
        assertEquals("PENDING", validation.getDeliveryStatus());
        assertTrue(validation.getIssues().stream().anyMatch(issue -> "DELIVERY_DATA_MISSING".equals(issue.getCode())));
        verify(office, never()).replaceSchemeCanvas(any());
    }
    @Test void observerDeskPlacesUsePhysicalTableQuantityForCandidates() throws Exception {
        configureMediumObserverWizard();
        when(office.listOfficeProducts()).thenReturn(List.of(product("TABLE", "会议桌", 2400, 1100),
            product("CHAIR", "会议椅", 460, 520), product("OBSERVER-CHAIR", "会议椅", 480, 520),
            product("OBSERVER-DESK", "会议桌", 1400, 450)));
        selectFirstLayout();
        var group = guided.groups("FLOOR-1", "ZONE-1").getGroups().stream()
            .filter(item -> "OBSERVER_DESK_PLACE".equals(item.getRoleCode())).findFirst().orElseThrow();
        assertEquals(4, group.getRequiredCount());
        assertEquals(2, group.getModuleIds().size());
        assertEquals(2, group.getPurchaseCount());
        var request = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardCandidateRequest();
        request.setWizardRevision(wizard.getRevision()); request.setLayoutId(wizard.getSelectedLayoutId());
        var candidates = guided.productCandidates("FLOOR-1", "ZONE-1", group.getGroupId(), request);
        assertEquals(1, candidates.getCandidates().size());
        assertEquals(2, candidates.getCandidates().get(0).getQuantity());
    }
    @Test void completedWizardReopensWhenSelectionChanges() {
        selectFirstLayout(); selectProduct("MAIN_TABLE", "TABLE"); selectProduct("MAIN_CHAIR", "CHAIR");
        var revision = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardWizardRevisionRequest();
        revision.setWizardRevision(wizard.getRevision()); guided.confirm("FLOOR-1", "ZONE-1", revision);
        assertEquals("COMPLETED", wizard.getStatus());

        selectProduct("MAIN_TABLE", "TABLE");
        assertEquals("SELECTING", wizard.getStatus());
        assertNull(wizard.getAppliedCanvasRevision());
    }
    @Test void staleSpaceCannotRestoreOldLayoutCandidates() {
        guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));
        wizard.setSpaceFingerprint("OLD");
        BusinessException error = assertThrows(BusinessException.class, () -> guided.candidates("FLOOR-1", "ZONE-1"));
        assertEquals(409, error.getCode());
    }
    @Test void confirmPreservesIndependentManualCartLines() {
        selectFirstLayout(); selectProduct("MAIN_TABLE", "TABLE"); selectProduct("MAIN_CHAIR", "CHAIR");
        var manual = new com.rsdp.officeproduct.importer.office.entity.OfficeCart();
        manual.setLineId("MANUAL-1"); manual.setProjectId("FLOOR-1"); manual.setZoneId("ZONE-1"); manual.setProductId("MANUAL-PRODUCT"); manual.setQty(1);
        when(carts.selectList(any())).thenReturn(List.of(manual));
        var revision = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardWizardRevisionRequest();
        revision.setWizardRevision(wizard.getRevision()); guided.confirm("FLOOR-1", "ZONE-1", revision);

        verify(carts, never()).deleteById(any(java.io.Serializable.class));
        verify(carts, never()).deleteByZone(any(), any());
    }
    @Test void guidedReplaceWizardLayoutPreservesManualFurniture() {
        current.set(canvas(7, "SCHEME", true));
        java.util.Map<String, Object> oldWizard = new java.util.LinkedHashMap<>();
        oldWizard.put("id", "OLD-WIZARD"); oldWizard.put("kind", "furniture"); oldWizard.put("zoneId", "ZONE-1");
        oldWizard.put("productId", ""); oldWizard.put("x", 800); oldWizard.put("y", 800); oldWizard.put("w", 500); oldWizard.put("h", 500);
        oldWizard.put("rotation", 0); oldWizard.put("layoutConfirmed", true); oldWizard.put("meetingWizard", Map.of("wizardId", "MW-1"));
        current.get().getObjects().add(oldWizard);

        var generated = guided.generate("FLOOR-1", "ZONE-1", request("REPLACE_WIZARD_LAYOUT"));
        assertFalse(generated.getCandidates().isEmpty());
        var selection = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardLayoutSelectionRequest();
        selection.setWizardRevision(wizard.getRevision()); selection.setLayoutId(generated.getCandidates().get(0).getLayoutId());
        selection.setExistingFurniturePolicy("REPLACE_WIZARD_LAYOUT"); guided.selectLayout("FLOOR-1", "ZONE-1", selection);
        selectProduct("MAIN_TABLE", "TABLE"); selectProduct("MAIN_CHAIR", "CHAIR");
        var revision = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardWizardRevisionRequest();
        revision.setWizardRevision(wizard.getRevision()); guided.confirm("FLOOR-1", "ZONE-1", revision);

        assertTrue(current.get().getObjects().stream().anyMatch(item -> item instanceof Map<?, ?> map && "OLD-FURNITURE".equals(map.get("id"))));
        assertTrue(current.get().getObjects().stream().noneMatch(item -> item instanceof Map<?, ?> map && "OLD-WIZARD".equals(map.get("id"))));
        verify(carts, never()).deleteByZone(any(), any());
    }
    @Test void generatesFormalLayoutPersistsSelectingGroupsAndIsIdempotent() {
        MeetingWizardLayoutRequest initialRequest = request("ERROR");
        MeetingWizardLayoutResultDto result = service.generateLayout("FLOOR-1", "ZONE-1", initialRequest);

        assertEquals(8, result.getCanvas().getRevision());
        assertEquals("NEW-SCHEME", result.getCanvas().getSchemeToken());
        assertEquals("SELECTING", result.getWizard().getStatus());
        assertEquals("WAITING_SELECTION", result.getWizard().getDisplayStatus());
        assertEquals(2, result.getGroups().size());
        assertEquals(4, result.getGroups().get(1).getRequiredCount());
        assertEquals(2, result.getGroups().get(1).getReuseCount());
        assertEquals(2, result.getGroups().get(1).getPurchaseCount());
        assertEquals(5, result.getSummary().getRequiredCount());
        verify(carts, never()).deleteByZone(any(), any());

        MeetingWizardLayoutResultDto repeated = service.generateLayout("FLOOR-1", "ZONE-1", initialRequest);
        assertEquals(8, repeated.getCanvas().getRevision());
        verify(office, times(1)).replaceSchemeCanvas(any());
        verify(wizards, times(1)).updateLayout(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test void existingFurnitureRequiresExplicitReplacementAndClearsZoneCart() {
        current.set(canvas(7, "SCHEME", true));
        BusinessException conflict = assertThrows(BusinessException.class,
            () -> service.generateLayout("FLOOR-1", "ZONE-1", request("ERROR")));
        assertEquals(409, conflict.getCode());
        verify(office, never()).replaceSchemeCanvas(any());
        verify(carts, never()).deleteByZone(any(), any());

        MeetingWizardLayoutResultDto result = service.generateLayout("FLOOR-1", "ZONE-1", request("REPLACE_ZONE"));
        assertTrue(result.getCanvas().getObjects().stream().noneMatch(item -> item instanceof Map<?, ?> map
            && "OLD-FURNITURE".equals(map.get("id"))));
        verify(carts).deleteByZone("FLOOR-1", "ZONE-1");
    }

    @Test void staleCanvasTokenAndWizardRevisionReturnConflict() {
        MeetingWizardLayoutRequest wrongToken = request("ERROR");
        wrongToken.setSchemeToken("WRONG");
        BusinessException token = assertThrows(BusinessException.class,
            () -> service.generateLayout("FLOOR-1", "ZONE-1", wrongToken));
        assertEquals(409, token.getCode());

        MeetingWizardLayoutRequest wrongRevision = request("ERROR");
        wrongRevision.setWizardRevision(99);
        BusinessException revision = assertThrows(BusinessException.class,
            () -> service.generateLayout("FLOOR-1", "ZONE-1", wrongRevision));
        assertEquals(409, revision.getCode());
        verify(office, never()).replaceSchemeCanvas(any());
    }

    @Test void changedRequirementsAndChangedGeneratedFurnitureInvalidateGroups() {
        service.generateLayout("FLOOR-1", "ZONE-1", request("ERROR"));
        @SuppressWarnings("unchecked")
        Map<String, Object> moved = current.get().getObjects().stream()
            .filter(item -> item instanceof Map<?, ?> map && "furniture".equals(map.get("kind")))
            .map(item -> (Map<String, Object>) item).findFirst().orElseThrow();
        moved.put("x", ((Number) moved.get("x")).doubleValue() + 10);
        BusinessException changed = assertThrows(BusinessException.class,
            () -> service.getGroups("FLOOR-1", "ZONE-1", 8, "NEW-SCHEME"));
        assertTrue(changed.getMessage().contains("LAYOUT_CHANGED"));
    }

    @Test void changedRequirementsDemandANewLayoutInsteadOfReusingOldGroups() throws Exception {
        service.generateLayout("FLOOR-1", "ZONE-1", request("ERROR"));
        JsonNode answers = json.readTree(wizard.getAnswersJson());
        var input = json.createObjectNode().put("normalAttendees", 5).put("peakAttendees", 5);
        wizard.setRequirementsJson(rules.canonical(rules.normalizeReview("SMALL", answers, input)));

        var state = service.get("FLOOR-1", "ZONE-1");
        assertEquals("READY_TO_GENERATE", state.getDisplayStatus());
        assertTrue(state.getIssues().stream().anyMatch(issue -> "LAYOUT_REQUIRED".equals(issue.getCode())));
        BusinessException error = assertThrows(BusinessException.class,
            () -> service.getGroups("FLOOR-1", "ZONE-1", 8, "NEW-SCHEME"));
        assertTrue(error.getMessage().contains("需求或答案已变化"));
    }

    private void configureSmallRoundWizard() throws Exception {
        var usage = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("ROUND_TABLE"));
        JsonNode answers = usage.answers(); String next = usage.path().nextNodeId();
        while (!MeetingWizardRuleService.REVIEW_NODE.equals(next)) {
            JsonNode card = rules.currentCard("SMALL", answers);
            var result = rules.answer("SMALL", answers, next, answer(card.path("options").get(0).path("id").asText()));
            answers = result.answers(); next = result.path().nextNodeId();
        }
        var input = json.createObjectNode().put("normalAttendees", 4).put("peakAttendees", 4);
        wizard.setAnswersJson(rules.canonical(answers));
        wizard.setRequirementsJson(rules.canonical(rules.normalizeReview("SMALL", answers, input)));
    }
    private void resizeCurrentZone(int width, int depth) {
        @SuppressWarnings("unchecked") Map<String, Object> zone = (Map<String, Object>) current.get().getObjects().get(0);
        zone.put("actualWidthMm", width); zone.put("actualDepthMm", depth);
        zone.put("polygon", List.of(List.of(0, 0), List.of(width, 0), List.of(width, depth), List.of(0, depth)));
        wizard.setSpaceFingerprint(MeetingWizardSpaceSupport.fingerprint(json, json.valueToTree(zone)));
    }
    private void configureMediumObserverWizard() throws Exception {
        var usage = rules.answer("MEDIUM", rules.emptyAnswers(), "usage", answer("FORMAL_MEETING"));
        JsonNode answers = usage.answers(); String next = usage.path().nextNodeId();
        while (!MeetingWizardRuleService.REVIEW_NODE.equals(next)) {
            JsonNode card = rules.currentCard("MEDIUM", answers);
            String option = card.path("options").get(0).path("id").asText();
            if ("旁听配置".equals(card.path("title").asText())) option = card.path("options").get(2).path("id").asText();
            var result = rules.answer("MEDIUM", answers, next, answer(option)); answers = result.answers(); next = result.path().nextNodeId();
        }
        var input = json.createObjectNode().put("normalAttendees", 8).put("peakAttendees", 8)
            .put("observerAttendees", 4).put("observerDeskAttendees", 4);
        wizard.setAnswersJson(rules.canonical(answers));
        wizard.setRequirementsJson(rules.canonical(rules.normalizeReview("MEDIUM", answers, input)));
        @SuppressWarnings("unchecked") Map<String, Object> zone = (Map<String, Object>) current.get().getObjects().get(0);
        zone.put("actualWidthMm", 6000); zone.put("actualDepthMm", 7000);
        zone.put("polygon", List.of(List.of(0, 0), List.of(6000, 0), List.of(6000, 7000), List.of(0, 7000)));
        wizard.setSpaceFingerprint(MeetingWizardSpaceSupport.fingerprint(json, json.valueToTree(zone)));
    }
    private void selectFirstLayout() {
        var generated = guided.generate("FLOOR-1", "ZONE-1", request("ERROR"));
        var selection = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardLayoutSelectionRequest();
        selection.setWizardRevision(wizard.getRevision()); selection.setLayoutId(generated.getCandidates().get(0).getLayoutId());
        selection.setExistingFurniturePolicy("ERROR");
        guided.selectLayout("FLOOR-1", "ZONE-1", selection);
    }
    private void selectProduct(String roleCode, String productId) {
        var group = guided.groups("FLOOR-1", "ZONE-1").getGroups().stream()
            .filter(item -> item.getRoleCode().equals(roleCode)).findFirst().orElseThrow();
        var product = office.listOfficeProducts().stream().filter(item -> item.getId().equals(productId)).findFirst().orElseThrow();
        var selection = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardProductSelectionRequest();
        selection.setWizardRevision(wizard.getRevision()); selection.setLayoutId(wizard.getSelectedLayoutId());
        selection.setRspuId(product.getRspuId()); selection.setVariantId(product.getVariantId());
        selection.setConstraintFingerprint(group.getHardConstraintFingerprint());
        guided.selectProduct("FLOOR-1", "ZONE-1", group.getGroupId(), selection);
    }
    private void setBusinessRules(String budgetMode, Integer amount, String requiredDate) throws Exception {
        var requirements = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(wizard.getRequirementsJson());
        var input = (com.fasterxml.jackson.databind.node.ObjectNode) requirements.get("reviewInput");
        var budget = input.putObject("budget"); budget.put("mode", budgetMode); if (amount != null) budget.put("amount", amount);
        if (requiredDate != null) input.putObject("delivery").put("requiredDate", requiredDate);
        wizard.setRequirementsJson(rules.canonical(requirements));
    }
    private MeetingWizardLayoutRequest request(String policy) {
        MeetingWizardLayoutRequest request = new MeetingWizardLayoutRequest();
        request.setWizardRevision(wizard.getRevision());
        request.setCanvasRevision(current.get().getRevision());
        request.setSchemeToken(current.get().getSchemeToken());
        request.setExistingFurniturePolicy(policy);
        return request;
    }

    private com.rsdp.officeproduct.importer.office.dto.OfficeProductDto product(String id, String category, int width, int depth) {
        var product = new com.rsdp.officeproduct.importer.office.dto.OfficeProductDto();
        product.setId(id); product.setRspuId("RSPU"); product.setVariantId(id + "-VARIANT"); product.setName(category);
        product.setCategoryPath(List.of(category)); product.setWidthMm(java.math.BigDecimal.valueOf(width));
        product.setDepthMm(java.math.BigDecimal.valueOf(depth)); return product;
    }
    private OfficeMeetingWizard reviewedWizard() {
        var usage = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("FORMAL_MEETING"));
        JsonNode answers = usage.answers();
        String next = usage.path().nextNodeId();
        while (!MeetingWizardRuleService.REVIEW_NODE.equals(next)) {
            JsonNode card = rules.currentCard("SMALL", answers);
            var result = rules.answer("SMALL", answers, next, answer(card.path("options").get(0).path("id").asText()));
            answers = result.answers();
            next = result.path().nextNodeId();
        }
        var review = json.createObjectNode().put("normalAttendees", 4).put("peakAttendees", 4);
        review.putArray("reuseItems").addObject().put("reuseKey", "chairs").put("roleCode", "MAIN_CHAIR")
            .put("qty", 2).put("dimensionsConfirmed", true);
        OfficeMeetingWizard value = new OfficeMeetingWizard();
        value.setWizardId("MW-1");
        value.setFloorId("FLOOR-1");
        value.setZoneId("ZONE-1");
        value.setRuleVersion("V1.3");
        value.setStatus("DRAFT");
        value.setCurrentNodeId("REVIEW");
        value.setRevision(3);
        value.setAnswersJson(rules.canonical(answers));
        value.setRequirementsJson(rules.canonical(rules.normalizeReview("SMALL", answers, review)));
        value.setSpaceFingerprint(MeetingWizardSpaceSupport.fingerprint(json,
            MeetingWizardSpaceSupport.findZone(json.valueToTree(original.getObjects()), "ZONE-1")));
        return value;
    }

    private MeetingWizardAnswerRequest answer(String option) {
        MeetingWizardAnswerRequest request = new MeetingWizardAnswerRequest();
        request.setWizardRevision(1);
        request.setOptionIds(List.of(option));
        return request;
    }

    private CanvasDto canvas(int revision, String token, boolean withFurniture) {
        CanvasDto canvas = new CanvasDto();
        canvas.setProjectId("FLOOR-1");
        canvas.setRevision(revision);
        canvas.setSchemeToken(token);
        canvas.setMode("design");
        canvas.setDesignZoneId("ZONE-1");
        java.util.Map<String, Object> zone = new java.util.LinkedHashMap<>();
        zone.put("id", "ZONE-1");
        zone.put("kind", "zone");
        zone.put("zoneType", "MEETING_ROOM");
        zone.put("reviewUnit", "mm");
        zone.put("evidenceKind", "REAL");
        zone.put("actualWidthMm", 3000);
        zone.put("actualDepthMm", 4000);
        zone.put("polygon", List.of(List.of(0, 0), List.of(3000, 0), List.of(3000, 4000), List.of(0, 4000)));
        zone.put("reviewConfirmation", Map.of("status", "CONFIRMED"));
        java.util.List<Object> objects = new java.util.ArrayList<>();
        objects.add(zone);
        if (withFurniture) {
            java.util.Map<String, Object> old = new java.util.LinkedHashMap<>();
            old.put("id", "OLD-FURNITURE"); old.put("kind", "furniture"); old.put("zoneId", "ZONE-1");
            old.put("productId", ""); old.put("x", 100); old.put("y", 100); old.put("w", 500); old.put("h", 500);
            old.put("rotation", 0); old.put("layoutConfirmed", false);
            objects.add(old);
        }
        canvas.setObjects(objects);
        canvas.setFiles(List.of());
        canvas.setBlank(false);
        return canvas;
    }
}



