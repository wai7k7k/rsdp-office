package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.officeproduct.importer.common.BusinessException;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardAnswerRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MeetingWizardLayoutPlannerTest {
    private final ObjectMapper json = new ObjectMapper();
    private MeetingWizardRuleService rules;
    private MeetingWizardLayoutPlanner planner;

    @BeforeEach void setup() throws Exception {
        rules = new MeetingWizardRuleService(json);
        rules.afterPropertiesSet();
        planner = new MeetingWizardLayoutPlanner(json);
        planner.afterPropertiesSet();
    }

    @Test void smallFormalMeetingGeneratesExactTableAndChairCountWithReuseAllocation() throws Exception {
        JsonNode requirements = requirements("SMALL", "FORMAL_MEETING", 4, false, true);
        MeetingWizardLayoutPlanner.Plan plan = planner.plan("MW-1", zone(3000, 4000), requirements,
            objects(zone(3000, 4000)));

        List<JsonNode> furniture = furniture(plan.objects(), "MAIN_CHAIR");
        assertEquals(1, furniture(plan.objects(), "MAIN_TABLE").size());
        assertEquals(4, furniture.size());
        assertEquals("REUSE", furniture.get(0).path("meetingWizard").path("allocation").asText());
        assertEquals("REUSE", furniture.get(1).path("meetingWizard").path("allocation").asText());
        assertEquals("PURCHASE", furniture.get(2).path("meetingWizard").path("allocation").asText());
        assertEquals("PURCHASE", furniture.get(3).path("meetingWizard").path("allocation").asText());
    }

    @Test void allTenConfiguredBranchesGenerateOrFailClearly() throws Exception {
        int passed = 0;
        var supported = java.util.Set.of("MICRO:ROUND_TABLE", "MICRO:VIDEO_MEETING", "MICRO:HIGH_TABLE",
            "SMALL:ROUND_TABLE", "SMALL:FORMAL_MEETING", "SMALL:VIDEO_MEETING", "SMALL:HIGH_TABLE",
            "MEDIUM:FORMAL_MEETING", "MEDIUM:VIDEO_MEETING", "MEDIUM:HIGH_TABLE");
        for (String area : new String[] {"MICRO", "SMALL", "MEDIUM"}) {
            for (String usage : new String[] {"ROUND_TABLE", "FORMAL_MEETING", "VIDEO_MEETING", "HIGH_TABLE"}) {
                if (!supported.contains(area + ":" + usage)) continue;
                JsonNode requirements = requirements(area, usage, "MICRO".equals(area) ? 2 : "SMALL".equals(area) ? 4 : 8,
                    false, false);
                int size = "MICRO".equals(area) ? 3000 : "SMALL".equals(area) ? 4000 : 7000;
                planner.plan("MW-" + area + usage, zone(size, size), requirements, objects(zone(size, size)));
                passed++;
            }
        }
        assertEquals(10, passed);
    }

    @Test void mediumFormalMeetingAddsObserverChairsAndDeskPlaces() throws Exception {
        JsonNode requirements = requirements("MEDIUM", "FORMAL_MEETING", 8, true, false);
        MeetingWizardLayoutPlanner.Plan plan = planner.plan("MW-OBSERVER", zone(6000, 7000), requirements,
            objects(zone(6000, 7000)));

        assertEquals(4, furniture(plan.objects(), "OBSERVER_CHAIR").size());
        assertEquals(1, furniture(plan.objects(), "OBSERVER_DESK_PLACE").size());
        assertEquals(2, role(requirements, "OBSERVER_DESK_PLACE").path("demandQty").asInt());
    }

    @Test void insufficientSpaceNeverSilentlyReducesSeats() throws Exception {
        JsonNode requirements = requirements("SMALL", "FORMAL_MEETING", 8, false, false);
        BusinessException error = assertThrows(BusinessException.class,
            () -> planner.plan("MW-TINY", zone(1200, 1200), requirements, objects(zone(1200, 1200))));
        assertTrue(error.getMessage().contains("未减少席位"));
    }

    @Test void symmetricRoundTableRotationsProduceOnlyOneVisualCandidate() throws Exception {
        JsonNode requirements = requirements("SMALL", "ROUND_TABLE", 4, false, false);
        ObjectNode exactFitZone = zone(2780, 2780);

        var plans = planner.plans("MW-SYMMETRIC", exactFitZone, requirements, objects(exactFitZone), 3);

        assertEquals(1, plans.size(), "圆桌四椅的对称旋转不应被包装成多张布局卡");
        assertEquals(1, furniture(plans.get(0).objects(), "MAIN_TABLE").size());
        assertEquals(4, furniture(plans.get(0).objects(), "VISITOR_CHAIR").size());
    }

    @Test void plannerReturnsMultipleDistinctValidatedDraftsWithoutApplyingThem() throws Exception {
        JsonNode requirements = requirements("SMALL", "FORMAL_MEETING", 4, false, false);
        ArrayNode original = objects(zone(4000, 4000));
        int originalSize = original.size();
        var plans = planner.plans("MW-MULTI", zone(4000, 4000), requirements, original, 3);
        assertTrue(plans.size() > 1);
        assertEquals(plans.size(), plans.stream().map(MeetingWizardLayoutPlanner.Plan::layoutFingerprint).distinct().count());
        assertTrue(plans.stream().map(plan -> furniture(plan.objects(), "MAIN_TABLE").get(0).path("rotation").asInt()).distinct().count() > 1,
            "候选应优先体现不同方向，而不是同一方向的相邻锚点");
        assertEquals(originalSize, original.size());
    }
    @Test void layoutFingerprintDetectsGeometryChangesButAllowsLaterProductBinding() throws Exception {
        JsonNode requirements = requirements("SMALL", "ROUND_TABLE", 4, false, false);
        MeetingWizardLayoutPlanner.Plan plan = planner.plan("MW-FINGERPRINT", zone(3000, 4000), requirements,
            objects(zone(3000, 4000)));
        String original = plan.layoutFingerprint();
        ObjectNode first = (ObjectNode) furniture(plan.objects(), "VISITOR_CHAIR").get(0);
        first.put("productId", "REAL-SKU-LATER");
        assertEquals(original, planner.layoutFingerprint(plan.objects(), "MW-FINGERPRINT"));
        first.put("x", first.path("x").asDouble() + 10);
        assertNotEquals(original, planner.layoutFingerprint(plan.objects(), "MW-FINGERPRINT"));
    }

    @Test void videoLayoutFacesScreenAndStartsBehindPodiumClearance() throws Exception {
        ObjectNode zone = zone(4000, 4000);
        zone.putObject("meetingSemantics").putObject("screenWall").put("vertexA", 0).put("vertexB", 1);
        zone.with("meetingSemantics").putObject("podium")
            .put("x", 1400).put("y", 0).put("w", 1200).put("h", 600).put("rotation", 0);
        JsonNode requirements = requirements("SMALL", "VIDEO_MEETING", 4, false, false);

        var plan = planner.plan("MW-SCREEN", zone, requirements, objects(zone));

        JsonNode table = furniture(plan.objects(), "MAIN_TABLE").get(0);
        assertEquals(0, table.path("rotation").asInt());
        assertEquals(1800, table.path("y").asDouble(), 0.001);
        assertEquals("VIDEO", plan.placement().key());
        assertTrue(plan.placement().description().contains("屏幕"));
    }

    @Test void screenOnRightWallRotatesVideoLayoutTowardIt() throws Exception {
        ObjectNode zone = zone(5000, 4000);
        zone.putObject("meetingSemantics").putObject("screenWall").put("vertexA", 1).put("vertexB", 2);
        JsonNode requirements = requirements("SMALL", "VIDEO_MEETING", 4, false, false);

        var plan = planner.plan("MW-SCREEN-RIGHT", zone, requirements, objects(zone));

        JsonNode table = furniture(plan.objects(), "MAIN_TABLE").get(0);
        assertEquals(90, table.path("rotation").asInt());
        JsonNode chair = furniture(plan.objects(), "VIDEO_CHAIR").get(0);
        double tableCenterX = table.path("x").asDouble() + table.path("h").asDouble() / 2;
        double chairCenterX = chair.path("x").asDouble() + chair.path("h").asDouble() / 2;
        assertTrue(chairCenterX < tableCenterX);
    }

    @Test void channelsSplitAvailableIntervalsAndCenterTheSelectedSegment() throws Exception {
        ObjectNode zone = zone(8000, 5000);
        zone.putObject("layoutPreferences").putArray("channels").addObject()
            .put("orientation", "vertical").put("offsetMm", 3000).put("widthMm", 1000);
        JsonNode requirements = requirements("SMALL", "FORMAL_MEETING", 4, false, false);

        var plan = planner.plan("MW-CHANNEL", zone, requirements, objects(zone));

        JsonNode table = furniture(plan.objects(), "MAIN_TABLE").get(0);
        assertEquals(5750, table.path("x").asDouble() + table.path("w").asDouble() / 2, 0.001);
        assertEquals("BOARDROOM", plan.placement().key());
    }

    @Test void candidatesAreRankedByDesignScoreWithExplanations() throws Exception {
        JsonNode requirements = requirements("SMALL", "FORMAL_MEETING", 4, false, false);
        ObjectNode zone = zone(4000, 4000);

        var plans = planner.plans("MW-SCORED", zone, requirements, objects(zone), 3);

        assertFalse(plans.isEmpty());
        for (int index = 1; index < plans.size(); index++) {
            assertTrue(plans.get(index - 1).score().total() >= plans.get(index).score().total());
        }
        assertTrue(plans.get(0).score().total() > 0);
        assertFalse(plans.get(0).score().reasons().isEmpty());
        assertEquals("BOARDROOM", plans.get(0).placement().key());
    }

    private JsonNode requirements(String area, String usage, int peak, boolean observers, boolean reuse) {
        var usageResult = rules.answer(area, rules.emptyAnswers(), "usage", answer(usage));
        JsonNode answers = usageResult.answers();
        String next = usageResult.path().nextNodeId();
        while (!MeetingWizardRuleService.REVIEW_NODE.equals(next)) {
            JsonNode card = rules.currentCard(area, answers);
            String option = card.path("options").get(0).path("id").asText();
            if (observers && "旁听配置".equals(card.path("title").asText())) {
                option = card.path("options").get(2).path("id").asText();
            }
            var result = rules.answer(area, answers, next, answer(option));
            answers = result.answers();
            next = result.path().nextNodeId();
        }
        ObjectNode input = json.createObjectNode();
        input.put("normalAttendees", peak).put("peakAttendees", peak)
            .put("localVideoAttendees", peak).put("seatedAttendees", peak);
        if (observers) input.put("observerAttendees", 4).put("observerDeskAttendees", 2);
        if (reuse) input.putArray("reuseItems").addObject()
            .put("reuseKey", "existing-chairs").put("roleCode", "MAIN_CHAIR").put("qty", 2).put("dimensionsConfirmed", true);
        return rules.normalizeReview(area, answers, input);
    }

    private MeetingWizardAnswerRequest answer(String option) {
        MeetingWizardAnswerRequest request = new MeetingWizardAnswerRequest();
        request.setWizardRevision(1);
        request.setOptionIds(List.of(option));
        return request;
    }

    private ObjectNode zone(int width, int depth) {
        ObjectNode zone = json.createObjectNode();
        zone.put("id", "ZONE-1").put("kind", "zone").put("zoneType", "MEETING_ROOM").put("reviewUnit", "mm");
        zone.put("actualWidthMm", width).put("actualDepthMm", depth);
        zone.putArray("polygon").addArray().add(0).add(0);
        zone.withArray("polygon").addArray().add(width).add(0);
        zone.withArray("polygon").addArray().add(width).add(depth);
        zone.withArray("polygon").addArray().add(0).add(depth);
        return zone;
    }

    private ArrayNode objects(JsonNode zone) { return json.createArrayNode().add(zone.deepCopy()); }

    private List<JsonNode> furniture(JsonNode objects, String role) {
        List<JsonNode> result = new java.util.ArrayList<>();
        for (JsonNode item : objects) if (role.equals(item.path("meetingWizard").path("roleCode").asText())) result.add(item);
        result.sort((a, b) -> a.path("id").asText().compareTo(b.path("id").asText()));
        return result;
    }

    private JsonNode role(JsonNode requirements, String code) {
        for (JsonNode role : requirements.path("roles")) if (code.equals(role.path("roleCode").asText())) return role;
        return json.missingNode();
    }
}

