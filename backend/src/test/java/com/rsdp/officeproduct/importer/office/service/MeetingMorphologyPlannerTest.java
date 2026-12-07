package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeetingMorphologyPlannerTest {
    @Test void centersLayoutBoundsInsideRoomBounds() {
        ObjectMapper json = new ObjectMapper();
        var zone = json.createObjectNode();
        zone.set("polygon", json.valueToTree(List.of(List.of(0, 0), List.of(1000, 0), List.of(1000, 1000), List.of(0, 1000))));
        var semantics = MeetingRoomSemantics.parse(zone);
        var planner = new MeetingMorphologyPlanner();
        var layout = new MeetingWizardLayoutPlanner.Bounds(-100, -200, 100, 200);
        var room = new MeetingWizardLayoutPlanner.Bounds(0, 0, 1000, 1000);

        var variants = planner.variants("FORMAL_MEETING", layout, room, semantics, null, List.of());

        assertFalse(variants.isEmpty());
        assertEquals(500, variants.get(0).dx(), 0.001);
        assertEquals(500, variants.get(0).dy(), 0.001);
    }

    @Test void diagonalScreenUsesExactRotatedTableCorners() {
        ObjectMapper json = new ObjectMapper();
        var zone = json.createObjectNode();
        zone.set("polygon", json.valueToTree(List.of(List.of(0, 10000), List.of(10000, 0), List.of(20000, 10000), List.of(10000, 20000))));
        zone.putObject("meetingSemantics").putObject("screenWall").put("vertexA", 1).put("vertexB", 2);
        var semantics = MeetingRoomSemantics.parse(zone);
        var template = new MeetingWizardLayoutPlanner.Template("table", "视频桌", "table", "会议", 2960, 850, "test");
        var table = new MeetingWizardLayoutPlanner.Piece("MAIN_TABLE", template, 2960, 850, 0, 0, 45, 0);
        var layout = new MeetingWizardLayoutPlanner.Bounds(-1000, -1000, 1000, 1000);
        var room = new MeetingWizardLayoutPlanner.Bounds(0, 0, 20000, 20000);

        var variant = new MeetingMorphologyPlanner().variants("VIDEO_MEETING", layout, room, semantics, null, List.of(table)).get(0);

        double minProjection = Double.MAX_VALUE;
        double angle = Math.toRadians(table.rotation());
        for (double x : new double[] {-table.width() / 2, table.width() / 2}) for (double y : new double[] {-table.depth() / 2, table.depth() / 2}) {
            double px = variant.dx() + x * Math.cos(angle) - y * Math.sin(angle);
            double py = variant.dy() + x * Math.sin(angle) + y * Math.cos(angle);
            minProjection = Math.min(minProjection, (-px + py) / Math.sqrt(2));
        }
        double screenProjection = (-15000 + 5000) / Math.sqrt(2);
        assertEquals(1200, minProjection - screenProjection, 0.01);
    }
}
