package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.rsdp.officeproduct.importer.common.BusinessException;

import java.util.ArrayList;
import java.util.List;

/** Deterministic room semantics shared by morphology generation and design scoring. */
public record MeetingRoomSemantics(
    Vector screenNormal,
    Vector screenAnchor,
    Vector roomAnchor,
    String screenWallKey,
    Rect podium,
    List<Rect> entrances,
    Rect mainEntrance,
    List<JsonNode> channels,
    double podiumGapMm
) {
    public record Vector(double x, double y) {}
    public record Rect(String id, double minX, double minY, double maxX, double maxY, double rotation) {
        double centerX() { return (minX + maxX) / 2; }
        double centerY() { return (minY + maxY) / 2; }
    }

    public static MeetingRoomSemantics parse(JsonNode zone) {
        JsonNode input = zone.path("meetingSemantics");
        if (!input.isMissingNode() && !input.isNull() && !input.isObject()) {
            throw new BusinessException("会议空间语义格式无效");
        }
        Vector screenNormal = null;
        Vector screenAnchor = null;
        String screenWallKey = null;
        if (input.hasNonNull("screenWall")) {
            JsonNode wall = input.get("screenWall");
            int a = wall.path("vertexA").asInt(-1);
            int b = wall.path("vertexB").asInt(-1);
            JsonNode polygon = zone.path("polygon");
            int count = polygon.isArray() ? polygon.size() : 0;
            if (a < 0 || b < 0 || a >= count || b >= count || a == b
                || ((a + 1) % count != b && (b + 1) % count != a)) {
                throw new BusinessException("屏幕墙必须选择同一条房间边");
            }
            JsonNode first = polygon.get(a);
            JsonNode second = polygon.get(b);
            double dx = second.get(0).asDouble() - first.get(0).asDouble();
            double dy = second.get(1).asDouble() - first.get(1).asDouble();
            double length = Math.hypot(dx, dy);
            if (length < 0.01) throw new BusinessException("屏幕墙所在边长度无效");
            double direction = signedArea(polygon) >= 0 ? 1 : -1;
            screenNormal = new Vector(-dy / length * direction, dx / length * direction);
            screenAnchor = new Vector((first.get(0).asDouble() + second.get(0).asDouble()) / 2,
                (first.get(1).asDouble() + second.get(1).asDouble()) / 2);
            screenWallKey = "SCREEN_" + a + "_" + b;
        }

        Rect podium = null;
        if (input.hasNonNull("podium")) {
            JsonNode value = input.get("podium");
            double x = finite(value, "x", "讲台");
            double y = finite(value, "y", "讲台");
            double width = finite(value, "w", "讲台");
            double depth = finite(value, "h", "讲台");
            double rotation = value.path("rotation").asDouble(0);
            if (width <= 0 || depth <= 0 || !Double.isFinite(rotation)) throw new BusinessException("讲台尺寸或角度无效");
            double radians = Math.toRadians(rotation);
            double centerX = x + width / 2;
            double centerY = y + depth / 2;
            double halfWidth = Math.abs(Math.cos(radians)) * width / 2 + Math.abs(Math.sin(radians)) * depth / 2;
            double halfDepth = Math.abs(Math.sin(radians)) * width / 2 + Math.abs(Math.cos(radians)) * depth / 2;
            podium = new Rect("PODIUM", centerX - halfWidth, centerY - halfDepth,
                centerX + halfWidth, centerY + halfDepth, rotation);
        }

        List<Rect> entrances = new ArrayList<>();
        for (JsonNode obstacle : zone.path("obstacles")) {
            if (!"DOOR_CLEARANCE".equals(obstacle.path("kind").asText())) continue;
            JsonNode outer = obstacle.path("geometry").path("outer");
            if (!outer.isArray() || outer.size() < 3) throw new BusinessException("门洞标注缺少有效几何");
            double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
            double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (JsonNode point : outer) {
                if (!point.isArray() || point.size() != 2 || !point.get(0).isNumber() || !point.get(1).isNumber()) {
                    throw new BusinessException("门洞标注坐标无效");
                }
                double x = point.get(0).asDouble();
                // Obstacle geometry is WORLD_MM Y-up; room polygons and placements use canvas Y-down.
                double y = -point.get(1).asDouble();
                if (!Double.isFinite(x) || !Double.isFinite(y)) throw new BusinessException("门洞标注坐标无效");
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            }
            entrances.add(new Rect(obstacle.path("obstacleId").asText(), minX, minY, maxX, maxY, 0));
        }
        Rect mainEntrance = null;
        String mainId = input.path("mainEntranceObstacleId").asText();
        for (Rect entrance : entrances) {
            if (mainEntrance == null || entrance.id().equals(mainId)) mainEntrance = entrance;
            if (entrance.id().equals(mainId)) break;
        }

        List<JsonNode> channels = new ArrayList<>();
        JsonNode channelInput = zone.path("layoutPreferences").path("channels");
        if (channelInput.isArray()) channelInput.forEach(channel -> channels.add(channel.deepCopy()));
        double podiumGap = input.path("podiumGapMm").asDouble(1200);
        if (!Double.isFinite(podiumGap) || podiumGap < 0) throw new BusinessException("讲台到首排距离无效");
        return new MeetingRoomSemantics(screenNormal, screenAnchor, roomAnchor(zone.path("polygon")), screenWallKey, podium, List.copyOf(entrances),
            mainEntrance, List.copyOf(channels), podiumGap);
    }

    private static double signedArea(JsonNode polygon) {
        double area = 0;
        for (int index = 0; index < polygon.size(); index++) {
            JsonNode a = polygon.get(index);
            JsonNode b = polygon.get((index + 1) % polygon.size());
            area += a.get(0).asDouble() * b.get(1).asDouble() - b.get(0).asDouble() * a.get(1).asDouble();
        }
        return area;
    }

    private static Vector roomAnchor(JsonNode polygon) {
        if (!polygon.isArray() || polygon.size() < 3) return null;
        double crossSum = 0, x = 0, y = 0;
        for (int index = 0; index < polygon.size(); index++) {
            JsonNode a = polygon.get(index), b = polygon.get((index + 1) % polygon.size());
            double cross = a.get(0).asDouble() * b.get(1).asDouble() - b.get(0).asDouble() * a.get(1).asDouble();
            crossSum += cross;
            x += (a.get(0).asDouble() + b.get(0).asDouble()) * cross;
            y += (a.get(1).asDouble() + b.get(1).asDouble()) * cross;
        }
        return Math.abs(crossSum) < 0.001 ? null : new Vector(x / (3 * crossSum), y / (3 * crossSum));
    }

    private static double finite(JsonNode value, String field, String label) {
        if (!value.path(field).isNumber() || !Double.isFinite(value.path(field).asDouble())) {
            throw new BusinessException(label + "坐标或尺寸无效");
        }
        return value.path(field).asDouble();
    }
}
