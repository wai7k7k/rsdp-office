package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.officeproduct.importer.common.BusinessException;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardAnswerRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeetingWizardRuleServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private MeetingWizardRuleService rules;

    @BeforeEach void setup() throws Exception {
        rules = new MeetingWizardRuleService(json);
        rules.afterPropertiesSet();
    }

    @Test void microSpaceDoesNotAllowFormalMeeting() {
        MeetingWizardAnswerRequest request = answer("FORMAL_MEETING");
        assertThrows(BusinessException.class,
            () -> rules.answer("MICRO", rules.emptyAnswers(), "usage", request));
    }

    @Test void smallFormalMeetingFollowsServerSideBranch() {
        var result = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("FORMAL_MEETING"));
        assertEquals("small_formal_meeting_001", result.path().nextNodeId());
        JsonNode card = rules.currentCard("SMALL", result.answers());
        assertEquals("主家具款式", card.path("title").asText());
        assertTrue(card.path("options").size() >= 2);
    }

    @Test void changingUsageClearsOnlyDownstreamAnswers() {
        var formal = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("FORMAL_MEETING"));
        String mainNode = formal.path().nextNodeId();
        String mainOption = firstOption(mainNode, "SMALL", formal.answers());
        var withMain = rules.answer("SMALL", formal.answers(), mainNode, answer(mainOption));
        String chairNode = withMain.path().nextNodeId();
        String chairOption = firstOption(chairNode, "SMALL", withMain.answers());
        var complete = rules.answer("SMALL", withMain.answers(), chairNode, answer(chairOption));
        assertEquals(MeetingWizardRuleService.REVIEW_NODE, complete.path().nextNodeId());

        var video = rules.answer("SMALL", complete.answers(), "usage", answer("VIDEO_MEETING"));
        assertTrue(video.answers().has("usage"));
        assertFalse(video.answers().has(mainNode));
        assertFalse(video.answers().has(chairNode));
        assertEquals("small_video_meeting_001", video.path().nextNodeId());
    }

    @Test void selectingSameEarlierAnswerPreservesCompatibleDownstreamAnswers() {
        var usage = rules.answer("MICRO", rules.emptyAnswers(), "usage", answer("ROUND_TABLE"));
        String mainNode = usage.path().nextNodeId();
        String mainOption = firstOption(mainNode, "MICRO", usage.answers());
        var withMain = rules.answer("MICRO", usage.answers(), mainNode, answer(mainOption));
        String chairNode = withMain.path().nextNodeId();
        String chairOption = firstOption(chairNode, "MICRO", withMain.answers());
        var complete = rules.answer("MICRO", withMain.answers(), chairNode, answer(chairOption));

        var repeated = rules.answer("MICRO", complete.answers(), mainNode, answer(mainOption));
        assertEquals(complete.answers(), repeated.answers());
        assertEquals(MeetingWizardRuleService.REVIEW_NODE, repeated.path().nextNodeId());
    }

    @Test void standingHighTableProducesZeroStools() {
        var usage = rules.answer("MICRO", rules.emptyAnswers(), "usage", answer("HIGH_TABLE"));
        String mainNode = usage.path().nextNodeId();
        String mainOption = firstOption(mainNode, "MICRO", usage.answers());
        var withMain = rules.answer("MICRO", usage.answers(), mainNode, answer(mainOption));
        String seatingNode = withMain.path().nextNodeId();
        String standing = optionByLabel(seatingNode, "MICRO", withMain.answers(), "全程站谈");
        var complete = rules.answer("MICRO", withMain.answers(), seatingNode, answer(standing));
        JsonNode review = reviewInput(2, 2);
        ((com.fasterxml.jackson.databind.node.ObjectNode) review).putArray("purchaseRoles").add("HIGH_TABLE");
        JsonNode normalized = rules.normalizeReview("MICRO", complete.answers(), review);

        JsonNode stool = normalized.path("roles").get(1);
        assertEquals("BAR_STOOL", stool.path("roleCode").asText());
        assertEquals(0, stool.path("demandQty").asInt());
        assertEquals(0, stool.path("netQty").asInt());
        assertEquals(0, normalized.path("reviewInput").path("seatedAttendees").asInt());
    }

    @Test void reviewRejectsInvalidPeopleAndUnknownTrainingCases() {
        var usage = rules.answer("MICRO", rules.emptyAnswers(), "usage", answer("ROUND_TABLE"));
        String mainNode = usage.path().nextNodeId();
        var withMain = rules.answer("MICRO", usage.answers(), mainNode,
            answer(firstOption(mainNode, "MICRO", usage.answers())));
        String chairNode = withMain.path().nextNodeId();
        var complete = rules.answer("MICRO", withMain.answers(), chairNode,
            answer(firstOption(chairNode, "MICRO", withMain.answers())));
        JsonNode invalidPeople = reviewInput(5, 4);
        assertThrows(BusinessException.class,
            () -> rules.normalizeReview("MICRO", complete.answers(), invalidPeople));
        JsonNode training = reviewInput(2, 2);
        ((com.fasterxml.jackson.databind.node.ObjectNode) training).putArray("trainingCases").add("CLASSROOM");
        assertThrows(BusinessException.class,
            () -> rules.normalizeReview("MICRO", complete.answers(), training));
    }

    @Test void mediumFormalMeetingCalculatesObserverChairsAndDeskPlacesSeparately() {
        var usage = rules.answer("MEDIUM", rules.emptyAnswers(), "usage", answer("FORMAL_MEETING"));
        String mainNode = usage.path().nextNodeId();
        var withMain = rules.answer("MEDIUM", usage.answers(), mainNode,
            answer(firstOption(mainNode, "MEDIUM", usage.answers())));
        String chairNode = withMain.path().nextNodeId();
        var withChair = rules.answer("MEDIUM", withMain.answers(), chairNode,
            answer(firstOption(chairNode, "MEDIUM", withMain.answers())));
        String observerNode = withChair.path().nextNodeId();
        String withDesks = optionByLabel(observerNode, "MEDIUM", withChair.answers(), "旁听椅加条桌");
        var withObserverMode = rules.answer("MEDIUM", withChair.answers(), observerNode, answer(withDesks));
        String observerChairNode = withObserverMode.path().nextNodeId();
        var complete = rules.answer("MEDIUM", withObserverMode.answers(), observerChairNode,
            answer(firstOption(observerChairNode, "MEDIUM", withObserverMode.answers())));
        JsonNode review = reviewInput(8, 8);
        ((com.fasterxml.jackson.databind.node.ObjectNode) review).put("observerAttendees", 4)
            .put("observerDeskAttendees", 2);

        JsonNode normalized = rules.normalizeReview("MEDIUM", complete.answers(), review);

        assertEquals(4, normalized.path("roles").size());
        assertEquals("OBSERVER_CHAIR", normalized.path("roles").get(2).path("roleCode").asText());
        assertEquals(4, normalized.path("roles").get(2).path("netQty").asInt());
        assertEquals("OBSERVER_DESK_PLACE", normalized.path("roles").get(3).path("roleCode").asText());
        assertEquals(2, normalized.path("roles").get(3).path("netQty").asInt());
    }
    @Test void everyConfiguredOptionPathReachesReview() {
        for (String band : List.of("MICRO", "SMALL", "MEDIUM")) {
            JsonNode root = rules.currentCard(band, rules.emptyAnswers());
            assertTrue(root.path("options").size() > 0);
            for (JsonNode option : root.path("options")) {
                var start = rules.answer(band, rules.emptyAnswers(), "usage",
                    answer(option.path("id").asText()));
                assertEveryPathReachesReview(band, start.answers(), 0);
            }
        }
    }

    @Test void cardsExposePdfPresentationAndReviewMetadata() {
        var usage = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("FORMAL_MEETING"));
        JsonNode mainCard = rules.currentCard("SMALL", usage.answers());
        assertEquals("主桌希望怎样落座？", mainCard.path("question").asText());
        assertEquals(17, mainCard.path("sourcePage").asInt());
        assertEquals("p017-card01-diagram.webp", mainCard.path("options").get(0).path("imageKey").asText());
        assertFalse(mainCard.path("options").get(0).path("description").asText().isBlank());

        String mainOption = mainCard.path("options").get(0).path("id").asText();
        var withMain = rules.answer("SMALL", usage.answers(), "small_formal_meeting_001", answer(mainOption));
        JsonNode chairCard = rules.currentCard("SMALL", withMain.answers());
        String chairOption = chairCard.path("options").get(0).path("id").asText();
        var complete = rules.answer("SMALL", withMain.answers(), "small_formal_meeting_002", answer(chairOption));
        JsonNode review = rules.currentCard("SMALL", complete.answers());
        assertEquals("REVIEW", review.path("type").asText());
        assertEquals(19, review.path("sourcePage").asInt());
        assertEquals(3, review.path("questions").size());
        assertEquals("FORMAL_MEETING", review.path("usage").asText());
        assertEquals("NONE", review.path("observerMode").asText());
    }

    @Test void usageCardsUseConfirmedPdfArtwork() {
        assertEquals("p002-card01-a02.webp", optionImage("MICRO", "圆桌洽谈"));
        assertEquals("p002-card02-c01.webp", optionImage("MICRO", "视频会议"));
        assertEquals("p002-card03-m01.webp", optionImage("MICRO", "高桌讨论"));
        assertEquals("p027-card03-c01.webp", optionImage("MEDIUM", "视频会议"));
        assertEquals("p027-card04-m01.webp", optionImage("MEDIUM", "高桌讨论"));
        assertEquals("p027-card02-b01.webp", optionImage("MEDIUM", "正式会议"));
    }

    @Test void historicalCardLookupDoesNotChangeDecisionProgress() {
        var usage = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("ROUND_TABLE"));
        String canonicalBefore = rules.canonical(usage.answers());
        JsonNode historical = rules.cardAt("SMALL", usage.answers(), "usage");
        assertEquals("usage", historical.path("nodeId").asText());
        assertEquals("这间会议室主要怎么用？", historical.path("question").asText());
        assertEquals(canonicalBefore, rules.canonical(usage.answers()));
        assertEquals("small_round_table_001", rules.path("SMALL", usage.answers()).nextNodeId());
        assertThrows(BusinessException.class,
            () -> rules.cardAt("SMALL", usage.answers(), "small_formal_meeting_001"));
    }

    private void assertEveryPathReachesReview(String band, JsonNode answers, int depth) {
        assertTrue(depth < 20, "Decision path is unexpectedly deep");
        var path = rules.path(band, answers);
        if (MeetingWizardRuleService.REVIEW_NODE.equals(path.nextNodeId())) return;
        JsonNode card = rules.currentCard(band, answers);
        assertTrue(card.path("options").size() > 0, "Dead-end node: " + path.nextNodeId());
        for (JsonNode option : card.path("options")) {
            var next = rules.answer(band, answers, path.nextNodeId(), answer(option.path("id").asText()));
            assertEveryPathReachesReview(band, next.answers(), depth + 1);
        }
    }
    private MeetingWizardAnswerRequest answer(String optionId) {
        MeetingWizardAnswerRequest request = new MeetingWizardAnswerRequest();
        request.setOptionIds(List.of(optionId));
        return request;
    }

    private String firstOption(String nodeId, String areaBand, JsonNode answers) {
        return rules.currentCard(areaBand, answers).path("options").get(0).path("id").asText();
    }

    private String optionImage(String areaBand, String label) {
        for (JsonNode option : rules.currentCard(areaBand, rules.emptyAnswers()).path("options")) {
            if (label.equals(option.path("label").asText())) return option.path("imageKey").asText();
        }
        throw new AssertionError("Missing option " + label);
    }

    private String optionByLabel(String nodeId, String areaBand, JsonNode answers, String label) {
        for (JsonNode option : rules.currentCard(areaBand, answers).path("options")) {
            if (label.equals(option.path("label").asText())) return option.path("id").asText();
        }
        throw new AssertionError("Missing option " + label);
    }

    private JsonNode reviewInput(int normal, int peak) {
        var input = json.createObjectNode();
        input.put("normalAttendees", normal);
        input.put("peakAttendees", peak);
        input.putObject("budget").put("mode", "NONE");
        return input;
    }
}




