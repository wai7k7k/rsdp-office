package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.officeproduct.importer.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Builds reserved meeting footprints and validates every candidate against the authoritative room geometry. */
@Service
@RequiredArgsConstructor
public class MeetingWizardLayoutPlanner implements InitializingBean {
    private static final double[] ANCHORS = {0.5, 0.25, 0.75, 0.375, 0.625, 0.125, 0.875};

    private final ObjectMapper json;
    private final MeetingMorphologyPlanner morphology = new MeetingMorphologyPlanner();
    private JsonNode config;
    private MeetingLayoutScoring scoring;

    @Value("${office.meeting-wizard.morphology.enabled:true}")
    private boolean morphologyEnabled = true;

    @Override
    public void afterPropertiesSet() throws IOException {
        try (InputStream input = new ClassPathResource("office/meeting-wizard/v1.3/layout-templates.json").getInputStream()) {
            config = json.readTree(input);
        }
        if (!MeetingWizardRuleService.CURRENT_VERSION.equals(config.path("version").asText())) {
            throw new IllegalStateException("Meeting wizard layout template version does not match");
        }
        scoring = new MeetingLayoutScoring(json);
    }

    public record Plan(ArrayNode objects, String layoutFingerprint, Placement placement, MeetingLayoutScoring.Result score) {}
    public record Placement(String key, String label, String description) {}
    private record Role(String code, int demand, int reuse, boolean purchaseIncluded) {}
    record Template(String id, String name, String kind, String category,
                            double width, double depth, String sizeSource) {}
    private record TableChoice(Template template, String pattern) {}
    record Piece(String roleCode, Template template, double width, double depth,
                         double centerX, double centerY, double rotation, int index) {}
    record Bounds(double minX, double minY, double maxX, double maxY) {
        double centerX() { return (minX + maxX) / 2; }
        double centerY() { return (minY + maxY) / 2; }
    }

    public Plan plan(String wizardId, JsonNode zone, JsonNode requirements, ArrayNode originalObjects) {
        return plans(wizardId, zone, requirements, originalObjects, 1).get(0);
    }

    /** Returns diverse, fully validated drafts. No canvas is mutated by this method. */
    public List<Plan> plans(String wizardId, JsonNode zone, JsonNode requirements, ArrayNode originalObjects, int limit) {
        if (requirements == null || !requirements.isObject() || !requirements.path("roles").isArray()) {
            throw new BusinessException("请先完成并保存需求核对");
        }
        Map<String, Role> roles = roles(requirements);
        Role tableRole = roles.containsKey("MAIN_TABLE") ? roles.get("MAIN_TABLE") : roles.get("HIGH_TABLE");
        if (tableRole == null || tableRole.demand() != 1) throw new BusinessException("当前用途缺少有效主桌需求");
        String usage = requirements.path("usage").asText();
        String areaBand = requirements.path("areaBand").asText();
        TableChoice table = tableChoice(usage, areaBand, requirements.path("decisionPath"));
        Role chairRole = mainChairRole(roles);
        Template chair = chairRole == null ? null : chairTemplate(chairRole.code(), requirements.path("decisionPath"), false);
        int mainDemand = chairRole == null ? 0 : chairRole.demand();
        Template sizedTable = sizeTable(table.template(), table.pattern(), mainDemand, chair);

        List<Piece> pieces = new ArrayList<>();
        pieces.add(new Piece(tableRole.code(), sizedTable, sizedTable.width(), sizedTable.depth(), 0, 0, 0, 0));
        if (chairRole != null && chairRole.demand() > 0) {
            addMainChairs(pieces, chairRole, chair, sizedTable, table.pattern());
        }
        addObservers(pieces, roles, requirements.path("decisionPath"));

        ArrayNode objects = originalObjects.deepCopy();
        ObjectNode targetZone = (ObjectNode) MeetingWizardSpaceSupport.findZone(objects, zone.path("id").asText());
        ObjectNode preferences = targetZone.with("layoutPreferences");
        preferences.put("targetSeats", (int) mainDemand);
        preferences.put("objective", "target-seats");
        preferences.remove("mixed");
        preferences.remove("fixedQuantity");

        String lastProblem = "";
        Map<String, Plan> alternatives = new LinkedHashMap<>();
        Set<String> seen = new java.util.HashSet<>();
        Set<String> visualSeen = new java.util.HashSet<>();
        MeetingRoomSemantics semantics = morphologyEnabled ? MeetingRoomSemantics.parse(zone) : null;
        List<Integer> rotations = morphologyEnabled
            ? morphology.rotations(usage, table.template().kind(), semantics)
            : List.of(0, 90, 180, 270);
        for (int rotation : rotations) {
            List<Piece> rotated = pieces.stream().map(piece -> rotate(piece, rotation)).toList();
            Bounds layout = bounds(rotated);
            Bounds room = roomBounds(zone.path("polygon"));
            List<MeetingMorphologyPlanner.Variant> variants = morphologyEnabled
                ? morphology.variants(usage, layout, room, semantics, config, rotated)
                : legacyVariants(layout, room);
            for (MeetingMorphologyPlanner.Variant variant : variants) {
                double dx = variant.dx();
                double dy = variant.dy();
                ArrayNode candidate = objects.deepCopy();
                for (Piece piece : rotated) candidate.add(furniture(wizardId, zone.path("id").asText(), requirements, roles,
                    piece, dx, dy));
                try {
                    OfficeLayoutValidationPolicy.requireConfirmedValid(candidate);
                    Plan plan = new Plan(candidate, layoutFingerprint(candidate, wizardId), variant.placement(), scoring.score(candidate, zone, requirements));
                    if (!seen.add(plan.layoutFingerprint())) continue;
                    // Formal fingerprints track exact drafts; visual fingerprints only suppress symmetric duplicates.
                    if (!visualSeen.add(visualFingerprint(candidate, wizardId))) continue;
                    String orientationKey = "round-table".equals(table.template().kind()) ? "ROUND" : Integer.toString(rotation % 180);
                    String candidateKey = plan.placement().key() + ":" + orientationKey;
                    alternatives.putIfAbsent(candidateKey + ":" + plan.layoutFingerprint(), plan);
                } catch (BusinessException invalid) {
                    lastProblem = invalid.getMessage();
                }
            }
        }
        List<Plan> ranked = new ArrayList<>(alternatives.values());
        ranked.sort(Comparator.comparingInt((Plan plan) -> plan.score().total()).reversed()
            .thenComparing(Plan::layoutFingerprint));
        List<Plan> ordered = new ArrayList<>();
        Set<String> families = new java.util.HashSet<>();
        for (Plan plan : ranked) if (families.add(diversityKey(plan))) ordered.add(plan);
        for (Plan plan : ranked) if (!ordered.contains(plan)) ordered.add(plan);
        if (!ordered.isEmpty()) {
            List<Plan> selected = new ArrayList<>(ordered.subList(0, Math.min(Math.max(1, limit), ordered.size())));
            selected.sort(Comparator.comparingInt((Plan plan) -> plan.score().total()).reversed()
                .thenComparing(Plan::layoutFingerprint));
            return List.copyOf(selected);
        }
        throw new BusinessException("当前空间放不下所需人数与家具预留，未减少席位或压缩通道；请调整需求、建筑约束或布置区后再试"
            + (lastProblem.isBlank() ? "" : "。最后校验：" + lastProblem));
    }

    private String diversityKey(Plan plan) {
        for (JsonNode item : plan.objects()) {
            if (!"primary".equals(item.path("layoutRole").asText())) continue;
            String kind = item.path("moduleSnapshot").path("kind").asText();
            int rotation = "round-table".equals(kind) ? 0 : ((int) Math.rint(item.path("rotation").asDouble()) % 180 + 180) % 180;
            return plan.placement().key() + ":" + rotation;
        }
        return plan.placement().key();
    }

    /** Product binding is intentionally excluded: selecting a SKU must not invalidate the physical layout. */
    public String layoutFingerprint(JsonNode objects, String wizardId) {
        List<JsonNode> modules = new ArrayList<>();
        for (JsonNode item : objects) {
            if ("furniture".equals(item.path("kind").asText())
                && wizardId.equals(item.path("meetingWizard").path("wizardId").asText())) modules.add(item);
        }
        modules.sort(Comparator.comparing(item -> item.path("id").asText()));
        ArrayNode snapshot = json.createArrayNode();
        for (JsonNode item : modules) {
            ObjectNode value = snapshot.addObject();
            for (String field : new String[] {"id", "zoneId", "x", "y", "w", "h", "rotation",
                "furnitureTemplateId", "layoutGroupId"}) value.set(field, item.path(field).deepCopy());
            value.put("roleCode", item.path("meetingWizard").path("roleCode").asText());
            value.put("groupId", item.path("meetingWizard").path("groupId").asText());
        }
        try {
            return MeetingWizardSpaceSupport.sha256(json.writeValueAsString(snapshot));
        } catch (JsonProcessingException error) {
            throw new BusinessException("布局指纹计算失败", error);
        }
    }

    /** Candidate-only equivalence: ignore instance identity and collapse rotations with the same visible footprint. */
    private String visualFingerprint(JsonNode objects, String wizardId) {
        List<ObjectNode> modules = new ArrayList<>();
        for (JsonNode item : objects) {
            if (!"furniture".equals(item.path("kind").asText())
                || !wizardId.equals(item.path("meetingWizard").path("wizardId").asText())) continue;
            ObjectNode value = json.createObjectNode();
            value.put("roleCode", item.path("meetingWizard").path("roleCode").asText());
            value.put("templateId", item.path("furnitureTemplateId").asText());
            for (String field : new String[] {"x", "y", "w", "h"}) value.set(field, item.path(field).deepCopy());
            value.put("rotation", visualRotation(item));
            modules.add(value);
        }
        modules.sort(Comparator.comparing(JsonNode::toString));
        ArrayNode snapshot = json.createArrayNode();
        modules.forEach(snapshot::add);
        try {
            return MeetingWizardSpaceSupport.sha256(json.writeValueAsString(snapshot));
        } catch (JsonProcessingException error) {
            throw new BusinessException("布局视觉指纹计算失败", error);
        }
    }

    private double visualRotation(JsonNode item) {
        double rotation = normalizeRotation(item.path("rotation").asDouble());
        String kind = item.path("moduleSnapshot").path("kind").asText();
        String templateId = item.path("furnitureTemplateId").asText();
        if ("round-table".equals(kind)) return 0;
        if ("oval-table".equals(kind)) return rotation % 180;
        boolean directedTable = "table-meeting-video-compact".equals(templateId) || "table-meeting-video-arc".equals(templateId);
        if ("table".equals(kind) && !directedTable) return rotation % 180;
        return rotation;
    }

    private List<MeetingMorphologyPlanner.Variant> legacyVariants(Bounds layout, Bounds room) {
        List<MeetingMorphologyPlanner.Variant> result = new ArrayList<>();
        for (double xRatio : ANCHORS) for (double yRatio : ANCHORS) {
            double dx = room.minX() + (room.maxX() - room.minX()) * xRatio - layout.centerX();
            double dy = room.minY() + (room.maxY() - room.minY()) * yRatio - layout.centerY();
            result.add(new MeetingMorphologyPlanner.Variant(dx, dy, placement(xRatio, yRatio)));
        }
        return result;
    }

    private Placement placement(double xRatio, double yRatio) {
        double dx = xRatio - 0.5, dy = yRatio - 0.5;
        if (Math.abs(dx) <= 0.15 && Math.abs(dy) <= 0.15) {
            return new Placement("CENTER", "居中", "桌椅位于房间中心区域，四周预留相对均衡");
        }
        if (Math.abs(dx) > Math.abs(dy)) {
            return dx < 0
                ? new Placement("LEFT", "靠左", "整体靠左布置，右侧保留更多连续空间")
                : new Placement("RIGHT", "靠右", "整体靠右布置，左侧保留更多连续空间");
        }
        return dy < 0
            ? new Placement("FRONT", "靠前", "整体靠前布置，后侧保留更多连续空间")
            : new Placement("BACK", "靠后", "整体靠后布置，前侧保留更多连续空间");
    }

    private Map<String, Role> roles(JsonNode requirements) {
        Map<String, Role> result = new HashMap<>();
        for (JsonNode role : requirements.path("roles")) {
            int demand = role.path("demandQty").asInt();
            if (demand < 0 || demand > 500) throw new BusinessException("单个家具角色需求数量应在 0～500 之间");
            result.put(role.path("roleCode").asText(), new Role(role.path("roleCode").asText(),
                demand, role.path("reuseQty").asInt(), role.path("purchaseIncluded").asBoolean()));
        }
        return result;
    }

    private Role mainChairRole(Map<String, Role> roles) {
        for (String code : new String[] {"VISITOR_CHAIR", "MAIN_CHAIR", "VIDEO_CHAIR", "BAR_STOOL"}) {
            if (roles.containsKey(code)) return roles.get(code);
        }
        return null;
    }

    private TableChoice tableChoice(String usage, String areaBand, JsonNode decisions) {
        String label = decision(decisions, "主家具款式");
        JsonNode option = config.path("tableOptions").path(label);
        if (option.isObject()) {
            String templateId = "MICRO".equals(areaBand) && option.hasNonNull("microTemplateId")
                ? option.path("microTemplateId").asText() : option.path("templateId").asText();
            return new TableChoice(template(templateId), option.path("pattern").asText());
        }
        String fallback = switch (usage) {
            case "ROUND_TABLE" -> "MICRO".equals(areaBand) ? "table-meeting-round-two" : "table-meeting-round";
            case "FORMAL_MEETING" -> "SMALL".equals(areaBand) ? "table-conference-four" : "table-conference-rect";
            case "VIDEO_MEETING" -> "MEDIUM".equals(areaBand) ? "table-meeting-video-arc" : "table-meeting-video-compact";
            case "HIGH_TABLE" -> "table-meeting-standing";
            default -> throw new BusinessException("当前用途尚未配置主桌预留模板");
        };
        String pattern = switch (usage) {
            case "ROUND_TABLE" -> "ROUND";
            case "FORMAL_MEETING", "VIDEO_MEETING" -> "SIDES";
            case "HIGH_TABLE" -> "STANDING";
            default -> throw new BusinessException("当前用途尚未配置布局方式");
        };
        return new TableChoice(template(fallback), pattern);
    }

    private Template chairTemplate(String roleCode, JsonNode decisions, boolean observer) {
        String label = decision(decisions, observer ? "旁听座具" : "座具搭配");
        String id = config.path("chairOptions").path(label).asText();
        if (id.isBlank()) id = config.path("defaultChairs").path(roleCode).asText();
        if (id.isBlank()) throw new BusinessException("角色 " + roleCode + " 尚未配置座椅预留模板");
        return template(id);
    }

    private String decision(JsonNode decisions, String title) {
        for (JsonNode decision : decisions) if (title.equals(decision.path("title").asText())) {
            return decision.path("optionLabel").asText();
        }
        return "";
    }

    private Template template(String id) {
        JsonNode value = config.path("templates").path(id);
        if (!value.isObject()) throw new BusinessException("缺少家具预留模板：" + id);
        return new Template(id, value.path("name").asText(), value.path("kind").asText(), value.path("category").asText(),
            value.path("widthMm").asDouble(), value.path("depthMm").asDouble(), value.path("sizeSource").asText());
    }

    private Template sizeTable(Template base, String pattern, int seats, Template chair) {
        if (seats <= 0 || chair == null || "STANDING".equals(pattern)) return base;
        double pitch = Math.max(700, chair.width() + config.path("chairGapMm").asDouble());
        double width = base.width(), depth = base.depth();
        if ("ROUND".equals(pattern) && seats > 1) {
            double centerRadius = pitch / (2 * Math.sin(Math.PI / seats));
            double radius = Math.max(base.width() / 2,
                centerRadius - config.path("seatClearanceMm").asDouble() - chair.depth() / 2);
            width = depth = Math.ceil(radius * 2);
        } else if ("SINGLE".equals(pattern)) {
            width = Math.max(width, seats * pitch);
        } else {
            int endSeats = "ENDS".equals(pattern) ? Math.min(2, seats) : 0;
            int perSide = (int) Math.ceil((seats - endSeats) / 2d);
            width = Math.max(width, perSide * pitch);
        }
        return new Template(base.id(), base.name(), base.kind(), base.category(), width, depth, base.sizeSource());
    }

    private void addMainChairs(List<Piece> pieces, Role role, Template chair, Template table, String pattern) {
        int count = role.demand();
        double clearance = config.path("seatClearanceMm").asDouble();
        double pitch = Math.max(700, chair.width() + config.path("chairGapMm").asDouble());
        if ("ROUND".equals(pattern)) {
            for (int index = 0; index < count; index++) {
                double angle = index * 2 * Math.PI / count;
                double offsetX = table.width() / 2 + clearance + chair.depth() / 2;
                double offsetY = table.depth() / 2 + clearance + chair.depth() / 2;
                pieces.add(new Piece(role.code(), chair, chair.width(), chair.depth(),
                    Math.cos(angle) * offsetX, Math.sin(angle) * offsetY,
                    normalizeRotation(Math.toDegrees(angle) + 90), index));
            }
            return;
        }
        if ("SINGLE".equals(pattern)) {
            addSide(pieces, role, chair, count, count, pitch,
                table.depth() / 2 + clearance + chair.depth() / 2, 1, 0);
            return;
        }
        int remaining = count;
        int index = 0;
        if ("ENDS".equals(pattern)) {
            int ends = Math.min(2, remaining);
            for (int end = 0; end < ends; end++) {
                int sign = end == 0 ? -1 : 1;
                pieces.add(new Piece(role.code(), chair, chair.width(), chair.depth(),
                    sign * (table.width() / 2 + clearance + chair.depth() / 2), 0, sign < 0 ? 270 : 90, index++));
            }
            remaining -= ends;
        }
        int top = remaining / 2;
        int bottom = remaining - top;
        addSide(pieces, role, chair, top, remaining, pitch,
            table.depth() / 2 + clearance + chair.depth() / 2, -1, index);
        addSide(pieces, role, chair, bottom, remaining, pitch,
            table.depth() / 2 + clearance + chair.depth() / 2, 1, index + top);
    }

    private void addSide(List<Piece> pieces, Role role, Template chair, int count, int total, double pitch,
                         double edge, int sign, int firstIndex) {
        for (int position = 0; position < count; position++) {
            double x = centered(position, count, Math.max(pitch, chair.width() + config.path("chairGapMm").asDouble()));
            pieces.add(new Piece(role.code(), chair, chair.width(), chair.depth(), x, sign * edge,
                sign < 0 ? 0 : 180, firstIndex + position));
        }
    }

    private void addObservers(List<Piece> pieces, Map<String, Role> roles, JsonNode decisions) {
        Role chairs = roles.get("OBSERVER_CHAIR");
        if (chairs == null || chairs.demand() <= 0) return;
        Role desks = roles.get("OBSERVER_DESK_PLACE");
        int deskPlaces = desks == null ? 0 : desks.demand();
        Template chair = chairTemplate("OBSERVER_CHAIR", decisions, true);
        Template desk = template("table-meeting-observer");
        double clearance = config.path("seatClearanceMm").asDouble();
        double aisle = config.path("observerAisleMm").asDouble();
        double startY = bounds(pieces).maxY() + aisle;
        int deskCount = (int) Math.ceil(deskPlaces / 2d);
        double deskY = startY + (deskCount > 0 ? desk.depth() / 2 : chair.depth() / 2);
        for (int index = 0; index < deskCount; index++) {
            pieces.add(new Piece(desks.code(), desk, desk.width(), desk.depth(),
                centered(index, deskCount, desk.width() + 100), deskY, 0, index * 2));
        }
        double chairY = deskCount > 0 ? deskY + desk.depth() / 2 + clearance + chair.depth() / 2 : deskY;
        double pitch = Math.max(700, chair.width() + config.path("chairGapMm").asDouble());
        for (int index = 0; index < chairs.demand(); index++) {
            pieces.add(new Piece(chairs.code(), chair, chair.width(), chair.depth(),
                centered(index, chairs.demand(), pitch), chairY, 180, index));
        }
    }

    private ObjectNode furniture(String wizardId, String zoneId, JsonNode requirements, Map<String, Role> roles,
                                 Piece piece, double dx, double dy) {
        ObjectNode item = json.createObjectNode();
        String groupId = "meeting-wizard:" + wizardId + ":" + piece.roleCode();
        item.put("id", "MWF-" + wizardId + "-" + piece.roleCode() + "-" + String.format("%03d", piece.index() + 1));
        item.put("kind", "furniture");
        item.put("zoneId", zoneId);
        item.put("productId", "");
        item.put("furnitureTemplateId", piece.template().id());
        item.put("x", snap(piece.centerX() + dx - piece.width() / 2));
        item.put("y", snap(piece.centerY() + dy - piece.depth() / 2));
        item.put("w", piece.width());
        item.put("h", piece.depth());
        item.put("rotation", piece.rotation());
        item.put("label", piece.template().name());
        item.put("layoutConfirmed", true);
        item.put("layoutGroupId", groupId);
        item.put("layoutRole", "MAIN_TABLE".equals(piece.roleCode()) || "HIGH_TABLE".equals(piece.roleCode()) ? "primary" : "seat");
        ObjectNode snapshot = item.putObject("moduleSnapshot");
        snapshot.put("custom", true);
        snapshot.put("id", piece.template().id());
        snapshot.put("glyphTemplateId", piece.template().id());
        snapshot.put("name", piece.template().name());
        snapshot.put("kind", piece.template().kind());
        snapshot.put("category", piece.template().category());
        snapshot.put("widthMm", piece.width());
        snapshot.put("depthMm", piece.depth());
        snapshot.put("sizeSource", piece.template().sizeSource());
        ObjectNode settings = item.putObject("layoutSettings");
        settings.put("mode", "auto");
        settings.put("layoutContext", "meeting");
        settings.put("arrangementRuleVersion", config.path("version").asText());
        ObjectNode spacing = settings.putObject("spacing");
        spacing.put("wallMm", 0);
        spacing.put("aisleMm", config.path("observerAisleMm").asDouble());
        spacing.put("gapMm", config.path("chairGapMm").asDouble());
        settings.put("seatClearanceMm", config.path("seatClearanceMm").asDouble());

        ObjectNode metadata = item.putObject("meetingWizard");
        metadata.put("wizardId", wizardId);
        metadata.put("scenarioKey", "DEFAULT");
        metadata.put("groupId", groupId);
        metadata.put("roleCode", piece.roleCode());
        metadata.put("required", true);
        metadata.put("inventoryUnitKey", piece.roleCode());
        metadata.put("sourceRuleVersion", config.path("version").asText());
        metadata.put("hardConstraintFingerprint", constraintFingerprint(requirements, piece));
        metadata.put("allocation", allocation(roles.get(piece.roleCode()), piece.index()));
        return item;
    }

    private String allocation(Role role, int index) {
        if (role == null) return "EXCLUDED";
        if (index < role.reuse()) return "REUSE";
        return role.purchaseIncluded() ? "PURCHASE" : "EXCLUDED";
    }

    private String constraintFingerprint(JsonNode requirements, Piece piece) {
        ObjectNode value = json.createObjectNode();
        value.put("roleCode", piece.roleCode());
        value.put("templateId", piece.template().id());
        value.put("widthMm", piece.width());
        value.put("depthMm", piece.depth());
        value.set("decisionPath", requirements.path("decisionPath").deepCopy());
        try {
            return MeetingWizardSpaceSupport.sha256(json.writeValueAsString(value));
        } catch (JsonProcessingException error) {
            throw new BusinessException("家具约束指纹计算失败", error);
        }
    }

    private Piece rotate(Piece piece, int rotation) {
        if (rotation == 0) return piece;
        double radians = Math.toRadians(rotation);
        double x = piece.centerX() * Math.cos(radians) - piece.centerY() * Math.sin(radians);
        double y = piece.centerX() * Math.sin(radians) + piece.centerY() * Math.cos(radians);
        return new Piece(piece.roleCode(), piece.template(), piece.width(), piece.depth(), x, y,
            normalizeRotation(piece.rotation() + rotation), piece.index());
    }

    private Bounds bounds(List<Piece> pieces) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Piece piece : pieces) {
            double radians = Math.toRadians(piece.rotation());
            double halfW = Math.abs(Math.cos(radians)) * piece.width() / 2 + Math.abs(Math.sin(radians)) * piece.depth() / 2;
            double halfH = Math.abs(Math.sin(radians)) * piece.width() / 2 + Math.abs(Math.cos(radians)) * piece.depth() / 2;
            minX = Math.min(minX, piece.centerX() - halfW); maxX = Math.max(maxX, piece.centerX() + halfW);
            minY = Math.min(minY, piece.centerY() - halfH); maxY = Math.max(maxY, piece.centerY() + halfH);
        }
        if (pieces.isEmpty()) throw new BusinessException("当前需求没有可生成的家具");
        return new Bounds(minX, minY, maxX, maxY);
    }

    private Bounds roomBounds(JsonNode polygon) {
        if (!polygon.isArray() || polygon.size() < 3) throw new BusinessException("空间缺少有效毫米轮廓");
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (JsonNode point : polygon) {
            minX = Math.min(minX, point.get(0).asDouble()); maxX = Math.max(maxX, point.get(0).asDouble());
            minY = Math.min(minY, point.get(1).asDouble()); maxY = Math.max(maxY, point.get(1).asDouble());
        }
        return new Bounds(minX, minY, maxX, maxY);
    }

    private double centered(int index, int count, double pitch) { return (index - (count - 1) / 2d) * pitch; }
    private double normalizeRotation(double value) { return ((value % 360) + 360) % 360; }
    private double snap(double value) { return Math.rint(value * 1000) / 1000; }
}


