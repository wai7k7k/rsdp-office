package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.officeproduct.importer.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeetingLayoutFixtureTest {
    private final ObjectMapper json = new ObjectMapper();
    private MeetingWizardLayoutPlanner planner;
    private MeetingWizardRuleService rules;

    @BeforeEach void setup() throws Exception {
        planner = new MeetingWizardLayoutPlanner(json);
        planner.afterPropertiesSet();
        rules = new MeetingWizardRuleService(json);
        rules.afterPropertiesSet();
    }

    @Test void typicalRoomsProduceDeterministicValidatedRankedCandidates() throws Exception {
        Path directory = Path.of(MeetingLayoutFixtureTest.class.getResource("/meeting-layout/rooms").toURI());
        List<Path> fixtures;
        try (var paths = Files.list(directory)) { fixtures = paths.filter(path -> path.getFileName().toString().endsWith(".json")).sorted().toList(); }
        assertEquals(20, fixtures.size());
        for (Path fixture : fixtures) {
            ObjectNode zone = (ObjectNode) json.readTree(Files.readString(fixture));
            boolean expectSuccess = zone.remove("expectSuccess").asBoolean();
            var requirements = requirements();
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
                if (!expectSuccess) {
                    assertThrows(BusinessException.class, () -> planner.plans("MW-" + fixture.getFileName(), zone, requirements, objects(zone), 3), fixture.toString());
                    return;
                }
                var first = assertDoesNotThrow(() -> planner.plans("MW-" + fixture.getFileName(), zone, requirements, objects(zone), 3), fixture.toString());
                var second = assertDoesNotThrow(() -> planner.plans("MW-" + fixture.getFileName(), zone, requirements, objects(zone), 3), fixture.toString());
                assertFalse(first.isEmpty(), fixture.toString());
                assertEquals(first.stream().map(MeetingWizardLayoutPlanner.Plan::layoutFingerprint).toList(),
                    second.stream().map(MeetingWizardLayoutPlanner.Plan::layoutFingerprint).toList(), fixture.toString());
                for (int index = 1; index < first.size(); index++) {
                    assertTrue(first.get(index - 1).score().total() >= first.get(index).score().total(), fixture.toString());
                }
            }, fixture.toString());
        }
    }

    private com.fasterxml.jackson.databind.node.ArrayNode objects(ObjectNode zone) { return json.createArrayNode().add(zone.deepCopy()); }

    private ObjectNode requirements() {
        var usage = rules.answer("SMALL", rules.emptyAnswers(), "usage", answer("FORMAL_MEETING"));
        JsonNode answers = usage.answers();
        String next = usage.path().nextNodeId();
        while (!MeetingWizardRuleService.REVIEW_NODE.equals(next)) {
            var card = rules.currentCard("SMALL", answers);
            String option = card.path("options").get(0).path("id").asText();
            var result = rules.answer("SMALL", answers, next, answer(option));
            answers = result.answers();
            next = result.path().nextNodeId();
        }
        return rules.normalizeReview("SMALL", answers, json.createObjectNode()
            .put("normalAttendees", 4).put("peakAttendees", 4).put("localVideoAttendees", 4).put("seatedAttendees", 4));
    }

    private com.rsdp.officeproduct.importer.office.dto.MeetingWizardAnswerRequest answer(String option) {
        var request = new com.rsdp.officeproduct.importer.office.dto.MeetingWizardAnswerRequest();
        request.setWizardRevision(1);
        request.setOptionIds(List.of(option));
        return request;
    }
}
