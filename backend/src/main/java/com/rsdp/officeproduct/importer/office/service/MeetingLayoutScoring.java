package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.core.io.ClassPathResource;
import com.rsdp.officeproduct.importer.common.BusinessException;

import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Six-dimensional, deterministic design-quality scoring; never mutates candidate geometry. */
public final class MeetingLayoutScoring {
    private final JsonNode rules;

    public MeetingLayoutScoring(ObjectMapper json) throws IOException {
        try (InputStream input = new ClassPathResource("office/meeting-wizard/v1.4/layout-design-rules.json").getInputStream()) {
            rules = json.readTree(input);
        }
    }

    public record Result(int total, Map<String, Integer> dimensions, List<String> reasons, List<String> penalties) {}

    public Result score(ArrayNode objects, JsonNode zone, JsonNode requirements) {
        MeetingRoomSemantics semantics = MeetingRoomSemantics.parse(zone);
        List<JsonNode> furniture = furniture(objects, zone.path("id").asText());
        List<JsonNode> candidate = candidateFurniture(furniture);
        List<JsonNode> seats = candidate.stream().filter(this::isSeat).toList();
        Map<String, Integer> dimensions = new LinkedHashMap<>();
        List<String> reasons = new ArrayList<>();
        List<String> penalties = new ArrayList<>();

        int required = 0, fulfilled = 0;
        for (String code : List.of("VISITOR_CHAIR", "MAIN_CHAIR", "VIDEO_CHAIR", "BAR_STOOL")) {
            for (JsonNode role : requirements.path("roles")) if (code.equals(role.path("roleCode").asText())) {
                required += role.path("demandQty").asInt();
                fulfilled += (int) seats.stream().filter(item -> code.equals(item.path("meetingWizard").path("roleCode").asText())).count();
            }
        }
        if (required == 0 && seats.isEmpty()) {
            for (JsonNode role : requirements.path("roles")) if ("MAIN_TABLE".equals(role.path("roleCode").asText())) required = role.path("demandQty").asInt();
            fulfilled = required;
        }
        int fulfillment = required <= 0 ? weight("fulfillment") : (int) Math.rint(weight("fulfillment") * Math.min(1, fulfilled / (double) required));
        dimensions.put("fulfillment", fulfillment);
        if (required > 0) reasons.add("满足 " + Math.min(required, fulfilled) + "/" + required + " 个主要席位需求");
        if (fulfilled < required) penalties.add("主要席位缺口 " + (required - fulfilled));

        Grid grid = grid(zone, furniture);
        int circulation = weight("circulation");
        int unreachable = 0;
        if (semantics.mainEntrance() == null) {
            reasons.add("旧数据未指定主入口，通行维度按兼容满分处理");
        } else if (seats.isEmpty()) {
            reasons.add("主入口通路可核验，无独立座椅目标");
        } else {
            var entrance = semantics.mainEntrance();
            boolean entranceBlocked = furniture.stream().anyMatch(item -> furnitureShape(item).contains(entrance.centerX(), entrance.centerY()));
            boolean[] reached = entranceBlocked ? new boolean[grid.blocked().length] : reachable(grid, entrance);
            for (JsonNode seat : seats) if (!reachableSeat(grid, reached, seat)) unreachable++;
            circulation = (int) Math.rint(weight("circulation") * (seats.size() - unreachable) / (double) seats.size());
            if (unreachable == 0) reasons.add("主入口至全部座位均有采样通路");
            else penalties.add(unreachable + " 个座位从主入口不可达");
        }
        dimensions.put("circulation", circulation);

        int clearance = weight("clearance");
        int obstructed = 0;
        for (JsonNode seat : seats) if (rearBlocked(seat, zone, furniture, semantics)) obstructed++;
        if (!seats.isEmpty()) {
            clearance = (int) Math.rint(weight("clearance") * (seats.size() - obstructed) / (double) seats.size());
            if (obstructed == 0) reasons.add("椅后活动区未被家具或门扇压占");
            else penalties.add(obstructed + " 个座位的椅后净空不足");
        }
        dimensions.put("clearance", clearance);

        int facing = weight("facing");
        if ("VIDEO_MEETING".equals(requirements.path("usage").asText()) && semantics.screenNormal() != null && !seats.isEmpty()) {
            int correctlyFacing = 0;
            for (JsonNode seat : seats) if (facingScore(seat, semantics.screenNormal()) + 1e-9 >= Math.cos(Math.PI / 4)) correctlyFacing++;
            facing = (int) Math.rint(weight("facing") * correctlyFacing / (double) seats.size());
            if (correctlyFacing == seats.size()) reasons.add("全部座位朝向屏幕墙");
            else penalties.add((seats.size() - correctlyFacing) + " 个座位朝向偏离屏幕");
        }
        dimensions.put("facing", facing);

        int balance = balance(candidate, zone);
        dimensions.put("balance", balance);
        if (balance >= weight("balance") * 0.8) reasons.add("组合居中，周边留白相对均衡");
        else penalties.add("组合偏离房间中心，周边留白不均");

        int continuity = continuity(grid);
        dimensions.put("continuity", continuity);
        if (continuity >= weight("continuity")) reasons.add("剩余空间保持连续");
        else penalties.add("家具有可能切出狭窄或偏僻的剩余空间");

        int total = (int) Math.rint(dimensions.values().stream().mapToInt(Integer::intValue).sum());
        int severePenalty = 0;
        if (unreachable > 0) severePenalty += rules.path("scoring").path("severePenalty").asInt(10);
        if (obstructed > 0) severePenalty += rules.path("scoring").path("severePenalty").asInt(10);
        total = Math.max(0, Math.min(100, total - severePenalty));
        return new Result(total, Map.copyOf(dimensions), List.copyOf(reasons), List.copyOf(penalties));
    }

    private int weight(String key) { return rules.path("weights").path(key).asInt(); }

    private List<JsonNode> furniture(ArrayNode objects, String zoneId) {
        List<JsonNode> result = new ArrayList<>();
        for (JsonNode item : objects) if ("furniture".equals(item.path("kind").asText()) && zoneId.equals(item.path("zoneId").asText())) result.add(item);
        return result;
    }

    private List<JsonNode> candidateFurniture(List<JsonNode> furniture) {
        List<JsonNode> wizard = furniture.stream().filter(item -> !item.path("meetingWizard").path("wizardId").asText().isBlank()).toList();
        return wizard.isEmpty() ? furniture : wizard;
    }

    private boolean isSeat(JsonNode item) {
        String role = item.path("meetingWizard").path("roleCode").asText();
        String kind = item.path("moduleSnapshot").path("kind").asText();
        return "seat".equals(item.path("layoutRole").asText()) || role.contains("CHAIR") || "BAR_STOOL".equals(role)
            || kind.contains("chair") || kind.contains("stool");
    }

    private int balance(List<JsonNode> candidate, JsonNode zone) {
        if (candidate.isEmpty()) return 0;
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (JsonNode item : candidate) {
            Area shape = furnitureShape(item);
            var bounds = shape.getBounds2D();
            minX = Math.min(minX, bounds.getMinX()); minY = Math.min(minY, bounds.getMinY());
            maxX = Math.max(maxX, bounds.getMaxX()); maxY = Math.max(maxY, bounds.getMaxY());
        }
        var room = polygon(zone.path("polygon"), false).getBounds2D();
        double dx = ((minX + maxX) - (room.getMinX() + room.getMaxX())) / Math.max(1, room.getWidth());
        double dy = ((minY + maxY) - (room.getMinY() + room.getMaxY())) / Math.max(1, room.getHeight());
        double offset = Math.hypot(dx, dy) / 0.5;
        return (int) Math.rint(weight("balance") * Math.max(0, 1 - offset));
    }

    private double facingScore(JsonNode seat, MeetingRoomSemantics.Vector inward) {
        double angle = Math.toRadians(seat.path("rotation").asDouble());
        double facingX = -Math.sin(angle), facingY = Math.cos(angle);
        return facingX * -inward.x() + facingY * -inward.y();
    }

    private boolean rearBlocked(JsonNode seat, JsonNode zone, List<JsonNode> furniture, MeetingRoomSemantics semantics) {
        double angle = Math.toRadians(seat.path("rotation").asDouble());
        double facingX = -Math.sin(angle), facingY = Math.cos(angle);
        var bounds = furnitureShape(seat).getBounds2D();
        double depth = Math.abs(facingX) * bounds.getWidth() + Math.abs(facingY) * bounds.getHeight();
        double clearance = rules.path("chair").path("rearClearanceMinMm").asDouble(600);
        double x = bounds.getCenterX() - facingX * (depth / 2 + clearance);
        double y = bounds.getCenterY() - facingY * (depth / 2 + clearance);
        Area room = polygon(zone.path("polygon"), false);
        if (!room.contains(x, y)) return true;
        for (JsonNode item : furniture) if (item != seat && furnitureShape(item).contains(x, y)) return true;
        for (Area obstacle : obstacles(zone, true)) if (obstacle.contains(x, y)) return true;
        return false;
    }

    private Grid grid(JsonNode zone, List<JsonNode> furniture) {
        Area room = polygon(zone.path("polygon"), false);
        var bounds = room.getBounds2D();
        int size = rules.path("scoring").path("gridMm").asInt(200);
        double width = Math.max(1, bounds.getWidth()), height = Math.max(1, bounds.getHeight());
        if (!Double.isFinite(width) || !Double.isFinite(height)) throw new BusinessException("空间尺寸过大，无法进行通路评分");
        double gridSize = size;
        if (width / gridSize * (height / gridSize) > 10_000) gridSize = Math.sqrt(width * height / 10_000);
        int columns = Math.max(1, (int) Math.ceil(width / gridSize));
        int rows = Math.max(1, (int) Math.ceil(height / gridSize));
        while ((long) columns * rows > 10_000) {
            gridSize *= 1.01;
            columns = Math.max(1, (int) Math.ceil(width / gridSize));
            rows = Math.max(1, (int) Math.ceil(height / gridSize));
        }
        boolean[] blocked = new boolean[columns * rows];
        List<Area> obstacles = new ArrayList<>();
        furniture.forEach(item -> obstacles.add(furnitureShape(item)));
        obstacles.addAll(obstacles(zone, false));
        for (int y = 0; y < rows; y++) for (int x = 0; x < columns; x++) {
            double px = bounds.getMinX() + (x + 0.5) * gridSize, py = bounds.getMinY() + (y + 0.5) * gridSize;
            boolean value = !room.contains(px, py);
            if (!value) for (Area obstacle : obstacles) if (obstacle.getBounds2D().contains(px, py) && obstacle.contains(px, py)) { value = true; break; }
            blocked[y * columns + x] = value;
        }
        return new Grid(bounds.getMinX(), bounds.getMinY(), gridSize, columns, rows, blocked);
    }

    private boolean[] reachable(Grid grid, MeetingRoomSemantics.Rect entrance) {
        boolean[] reached = new boolean[grid.blocked().length];
        int startX = cell(entrance.centerX() - grid.minX(), grid.size());
        int startY = cell(entrance.centerY() - grid.minY(), grid.size());
        if (!inside(grid, startX, startY) || grid.blocked()[startY * grid.columns() + startX]) return reached;
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int start = startY * grid.columns() + startX;
        reached[start] = true;
        queue.add(start);
        while (!queue.isEmpty()) {
            int current = queue.remove(), x = current % grid.columns(), y = current / grid.columns();
            for (int[] delta : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = x + delta[0], ny = y + delta[1];
                if (!inside(grid, nx, ny)) continue;
                int next = ny * grid.columns() + nx;
                if (!grid.blocked()[next] && !reached[next]) { reached[next] = true; queue.add(next); }
            }
        }
        return reached;
    }

    private boolean reachableSeat(Grid grid, boolean[] reached, JsonNode seat) {
        var bounds = furnitureShape(seat).getBounds2D();
        int x = cell(bounds.getCenterX() - grid.minX(), grid.size()), y = cell(bounds.getCenterY() - grid.minY(), grid.size());
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int nx = x + dx, ny = y + dy;
            if (inside(grid, nx, ny) && reached[ny * grid.columns() + nx]) return true;
        }
        return false;
    }

    private int continuity(Grid grid) {
        int free = 0, largest = 0;
        boolean[] visited = new boolean[grid.blocked().length];
        for (int index = 0; index < grid.blocked().length; index++) {
            if (grid.blocked()[index] || visited[index]) continue;
            int count = 0;
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(index); visited[index] = true;
            while (!queue.isEmpty()) {
                int current = queue.remove(); count++; free++;
                int x = current % grid.columns(), y = current / grid.columns();
                for (int[] delta : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = x + delta[0], ny = y + delta[1];
                    if (!inside(grid, nx, ny)) continue;
                    int next = ny * grid.columns() + nx;
                    if (!grid.blocked()[next] && !visited[next]) { visited[next] = true; queue.add(next); }
                }
            }
            largest = Math.max(largest, count);
        }
        return free == 0 ? 0 : (int) Math.rint(weight("continuity") * largest / (double) free);
    }

    private int cell(double value, double size) { return (int) Math.floor(value / size); }
    private boolean inside(Grid grid, int x, int y) { return x >= 0 && y >= 0 && x < grid.columns() && y < grid.rows(); }

    private List<Area> obstacles(JsonNode zone, boolean includeDoors) {
        List<Area> result = new ArrayList<>();
        for (JsonNode obstacle : zone.path("obstacles")) {
            String kind = obstacle.path("kind").asText();
            if ("WINDOW".equals(kind) || (!includeDoors && "DOOR_CLEARANCE".equals(kind))) continue;
            result.add(polygon(obstacle.path("geometry").path("outer"), true));
        }
        return result;
    }

    private Area furnitureShape(JsonNode item) {
        double x = item.path("x").asDouble(), y = item.path("y").asDouble();
        double width = item.path("w").asDouble(), height = item.path("h").asDouble();
        double angle = Math.toRadians(item.path("rotation").asDouble());
        double centerX = x + width / 2, centerY = y + height / 2;
        Path2D.Double path = new Path2D.Double();
        double[][] corners = {{x, y}, {x + width, y}, {x + width, y + height}, {x, y + height}};
        for (int index = 0; index < corners.length; index++) {
            double dx = corners[index][0] - centerX, dy = corners[index][1] - centerY;
            double px = centerX + dx * Math.cos(angle) - dy * Math.sin(angle);
            double py = centerY + dx * Math.sin(angle) + dy * Math.cos(angle);
            if (index == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.closePath();
        return new Area(path);
    }

    private Area polygon(JsonNode points, boolean flipY) {
        Path2D.Double path = new Path2D.Double();
        for (int index = 0; points != null && index < points.size(); index++) {
            double x = points.get(index).get(0).asDouble(), y = points.get(index).get(1).asDouble() * (flipY ? -1 : 1);
            if (index == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.closePath();
        return new Area(path);
    }

    private record Grid(double minX, double minY, double size, int columns, int rows, boolean[] blocked) {}
}
