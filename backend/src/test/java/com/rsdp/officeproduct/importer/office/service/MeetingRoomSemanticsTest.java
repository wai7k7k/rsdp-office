package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.officeproduct.importer.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeetingRoomSemanticsTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void legacyRoomHasNoScreenOrPodiumButKeepsDoorAndChannels() {
        ObjectNode zone = room();
        addDoor(zone, "DOOR-1", 1000);
        zone.putObject("layoutPreferences").putArray("channels").addObject()
            .put("orientation", "vertical").put("offsetMm", 3000).put("widthMm", 1200);

        MeetingRoomSemantics semantics = MeetingRoomSemantics.parse(zone);

        assertNull(semantics.screenNormal());
        assertNull(semantics.podium());
        assertEquals(1, semantics.entrances().size());
        assertEquals(1200, semantics.channels().get(0).path("widthMm").asInt());
    }

    @Test void derivesInwardNormalFromScreenWall() {
        ObjectNode zone = room();
        zone.putObject("meetingSemantics").putObject("screenWall").put("vertexA", 0).put("vertexB", 1);

        MeetingRoomSemantics semantics = MeetingRoomSemantics.parse(zone);

        assertEquals(0, semantics.screenNormal().x(), 0.0001);
        assertEquals(1, semantics.screenNormal().y(), 0.0001);
        assertEquals("SCREEN_0_1", semantics.screenWallKey());
    }

    @Test void selectsMainEntranceAndConvertsDoorGeometryToRoomCoordinates() {
        ObjectNode zone = room();
        addDoor(zone, "DOOR-1", 500);
        addDoor(zone, "DOOR-2", 2500);
        zone.putObject("meetingSemantics").put("mainEntranceObstacleId", "DOOR-2");

        MeetingRoomSemantics semantics = MeetingRoomSemantics.parse(zone);

        assertEquals("DOOR-2", semantics.mainEntrance().id());
        assertEquals(2950, semantics.mainEntrance().centerX(), 0.0001);
        assertEquals(450, semantics.mainEntrance().centerY(), 0.0001);
    }

    @Test void missingMainEntrancePointerFallsBackToFirstDoor() {
        ObjectNode zone = room();
        addDoor(zone, "DOOR-1", 500);
        zone.putObject("meetingSemantics").put("mainEntranceObstacleId", "DELETED");

        assertEquals("DOOR-1", MeetingRoomSemantics.parse(zone).mainEntrance().id());
    }

    @Test void rejectsInvalidPresentSemantics() {
        ObjectNode invalidWall = room();
        invalidWall.putObject("meetingSemantics").putObject("screenWall").put("vertexA", 0).put("vertexB", 9);
        assertThrows(BusinessException.class, () -> MeetingRoomSemantics.parse(invalidWall));

        ObjectNode invalidPodium = room();
        invalidPodium.putObject("meetingSemantics").putObject("podium")
            .put("x", 100).put("y", 100).put("w", 0).put("h", 600);
        assertThrows(BusinessException.class, () -> MeetingRoomSemantics.parse(invalidPodium));
    }

    private ObjectNode room() {
        ObjectNode zone = json.createObjectNode();
        zone.put("id", "ZONE-1").put("kind", "zone").put("zoneType", "MEETING_ROOM").put("reviewUnit", "mm");
        zone.set("polygon", json.valueToTree(List.of(List.of(0, 0), List.of(6000, 0), List.of(6000, 4000), List.of(0, 4000))));
        return zone;
    }

    private void addDoor(ObjectNode zone, String id, double x) {
        ObjectNode door = zone.withArray("obstacles").addObject();
        door.put("obstacleId", id).put("kind", "DOOR_CLEARANCE").put("spaceId", "ZONE-1");
        var outer = door.putObject("geometry").put("type", "POLYGON").put("coordinateSystem", "WORLD_MM").putArray("outer");
        for (var point : List.of(List.of(x, 0.0), List.of(x + 900, 0.0), List.of(x + 900, -900.0), List.of(x, -900.0))) {
            outer.addArray().add(point.get(0)).add(point.get(1));
        }
    }
}
