package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class MeetingLayoutScoringTest {
    private final ObjectMapper json = new ObjectMapper();
    private MeetingLayoutScoring scoring;

    @BeforeEach void setup() throws Exception {
        scoring = new MeetingLayoutScoring(json);
    }

    @Test void legacyRoomUsesNeutralFacingScore() {
        ObjectNode zone = zone();
        ArrayNode objects = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 0));

        var result = scoring.score(objects, zone, requirements());

        assertEquals(15, result.dimensions().get("facing"));
        assertTrue(result.total() > 0);
        assertEquals(result, scoring.score(objects, zone, requirements()));
    }

    @Test void chairsFacingScreenScoreHigherThanChairsFacingAway() {
        ObjectNode zone = zone();
        zone.putObject("meetingSemantics").putObject("screenWall").put("vertexA", 0).put("vertexB", 1);
        ArrayNode facing = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 180));
        ArrayNode away = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 0));

        var good = scoring.score(facing, zone, requirements("VIDEO_MEETING"));
        var bad = scoring.score(away, zone, requirements("VIDEO_MEETING"));

        assertTrue(good.total() > bad.total());
        assertEquals(15, good.dimensions().get("facing"));
        assertEquals(0, bad.dimensions().get("facing"));
        assertTrue(bad.penalties().stream().anyMatch(item -> item.contains("朝向")));
    }

    @Test void blockedMainEntranceIsPenalizedBeyondDimensionWeight() {
        ObjectNode zone = zone();
        addDoor(zone);
        ArrayNode clear = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 180));
        ArrayNode blocked = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 180));
        blocked.add(chair("BLOCKER", 0, 0, 0));

        var accessible = scoring.score(clear, zone, requirements("VIDEO_MEETING"));
        var inaccessible = scoring.score(blocked, zone, requirements("VIDEO_MEETING"));

        assertTrue(accessible.total() > inaccessible.total());
        assertTrue(inaccessible.total() <= 70);
        assertTrue(inaccessible.penalties().stream().anyMatch(item -> item.contains("入口") || item.contains("不可达")));
    }

    @Test void facingThresholdKeepsFortyFiveDegreePrecision() {
        ObjectNode zone = zone();
        zone.putObject("meetingSemantics").putObject("screenWall").put("vertexA", 0).put("vertexB", 1);
        ArrayNode boundary = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 135));
        ArrayNode outside = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 134));

        assertEquals(15, scoring.score(boundary, zone, requirements("VIDEO_MEETING")).dimensions().get("facing"));
        assertEquals(0, scoring.score(outside, zone, requirements("VIDEO_MEETING")).dimensions().get("facing"));
    }

    @Test void veryLargeRoomUsesBoundedSamplingGrid() {
        ObjectNode zone = zone();
        zone.set("polygon", json.valueToTree(List.of(List.of(0, 0), List.of(1000000, 0), List.of(1000000, 1000000), List.of(0, 1000000))));
        ArrayNode objects = json.createArrayNode().add(zone.deepCopy()).add(chair("CHAIR-1", 3000, 2000, 0));

        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            var result = scoring.score(objects, zone, requirements());
            assertTrue(result.total() > 0);
            assertEquals(15, result.dimensions().get("facing"));
        });
    }

    private ObjectNode zone() {
        ObjectNode zone = json.createObjectNode();
        zone.put("id", "ZONE-1").put("kind", "zone").put("zoneType", "MEETING_ROOM").put("reviewUnit", "mm");
        zone.set("polygon", json.valueToTree(List.of(List.of(0, 0), List.of(6000, 0), List.of(6000, 4000), List.of(0, 4000))));
        return zone;
    }

    private ObjectNode chair(String id, double x, double y, double rotation) {
        ObjectNode item = json.createObjectNode();
        item.put("id", id).put("kind", "furniture").put("zoneId", "ZONE-1")
            .put("x", x).put("y", y).put("w", 460).put("h", 520).put("rotation", rotation).put("layoutRole", "seat");
        item.putObject("moduleSnapshot").put("kind", "chair");
        return item;
    }

    private void addDoor(ObjectNode zone) {
        ObjectNode door = zone.putArray("obstacles").addObject();
        door.put("obstacleId", "DOOR-1").put("kind", "DOOR_CLEARANCE");
        var outer = door.putObject("geometry").putArray("outer");
        for (var point : List.of(List.of(0, 0), List.of(900, 0), List.of(900, -900), List.of(0, -900))) {
            outer.addArray().add(point.get(0)).add(point.get(1));
        }
    }

    private ObjectNode requirements() { return requirements("FORMAL_MEETING"); }
    private ObjectNode requirements(String usage) {
        ObjectNode requirements = json.createObjectNode().put("usage", usage);
        requirements.putArray("roles").addObject().put("roleCode", "MAIN_CHAIR").put("demandQty", 1);
        return requirements;
    }
}
