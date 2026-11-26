package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.officeproduct.importer.common.BusinessException;
import com.rsdp.officeproduct.importer.office.dto.MeetingWizardAnswerRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Executes the versioned V1.3 cards; the client never chooses the next node. */
@Service
@RequiredArgsConstructor
public class MeetingWizardRuleService implements InitializingBean {
    public static final String CURRENT_VERSION = "V1.3";
    public static final String REVIEW_NODE = "REVIEW";

    private final ObjectMapper json;
    private JsonNode decisionTree;
    private JsonNode quantityRules;
    private JsonNode presentations;

    @Override
    public void afterPropertiesSet() throws IOException {
        String base = "office/meeting-wizard/v1.3/";
        decisionTree = readResource(base + "decision-tree.json");
        quantityRules = readResource(base + "quantity-rules.json");
        presentations = readResource(base + "card-presentations.json");
        if (!CURRENT_VERSION.equals(decisionTree.path("version").asText())
            || !CURRENT_VERSION.equals(quantityRules.path("version").asText())
            || !CURRENT_VERSION.equals(presentations.path("version").asText())) {
            throw new IllegalStateException("Meeting wizard rule versions do not match");
        }
    }

    private JsonNode readResource(String path) throws IOException {
        try (InputStream input = new ClassPathResource(path).getInputStream()) {
            return json.readTree(input);
        }
    }

    public String currentVersion() { return CURRENT_VERSION; }
    public String initialNodeId() { return decisionTree.path("initialNodeId").asText(); }
    public ObjectNode emptyAnswers() { return json.createObjectNode(); }

    public record RulePath(String nextNodeId, List<String> visitedNodeIds) {}
    public record AnswerResult(ObjectNode answers, RulePath path) {}

    public AnswerResult answer(String areaBand, JsonNode currentAnswers, String nodeId,
                               MeetingWizardAnswerRequest request) {
        if (request == null || request.getOptionIds() == null || request.getOptionIds().size() != 1) {
            throw new BusinessException("当前卡片需要选择一个选项");
        }
        ObjectNode answers = currentAnswers != null && currentAnswers.isObject()
            ? (ObjectNode) currentAnswers : emptyAnswers();
        RulePath oldPath = path(areaBand, answers);
        int position = oldPath.visitedNodeIds().indexOf(nodeId);
        if (position < 0) throw new BusinessException("当前卡片不属于这条决策路径");

        String optionId = request.getOptionIds().get(0);
        JsonNode oldAnswer = answers.get(nodeId);
        boolean unchanged = sameAnswer(oldAnswer, optionId, request.getValues());
        ObjectNode nextAnswers = emptyAnswers();
        if (unchanged) {
            nextAnswers = answers.deepCopy();
        } else {
            for (int i = 0; i < position; i++) {
                String previousNode = oldPath.visitedNodeIds().get(i);
                nextAnswers.set(previousNode, answers.get(previousNode));
            }
            ObjectNode answer = nextAnswers.putObject(nodeId);
            answer.putArray("optionIds").add(optionId);
            if (request.getValues() != null && !request.getValues().isNull()) {
                answer.set("values", request.getValues().deepCopy());
            }
            validateOption(areaBand, nextAnswers, nodeId, optionId);
        }
        return new AnswerResult(nextAnswers, path(areaBand, nextAnswers));
    }

    private boolean sameAnswer(JsonNode answer, String optionId, JsonNode values) {
        if (answer == null || answer.path("optionIds").size() != 1
            || !optionId.equals(answer.path("optionIds").get(0).asText())) return false;
        return OfficeSpaceReviewSupport.jsonEquivalent(answer.get("values"), values);
    }

    private void validateOption(String areaBand, JsonNode answers, String nodeId, String optionId) {
        RulePath prefix = pathForValidation(areaBand, answers, nodeId);
        JsonNode node = nodeForPath(prefix, nodeId);
        findOption(node, optionId, areaBand);
    }

    /** The answer is already present, so this walks only through the target node. */
    private RulePath pathForValidation(String areaBand, JsonNode answers, String targetNodeId) {
        List<String> visited = new ArrayList<>();
        visited.add("usage");
        if (targetNodeId.equals("usage")) return new RulePath("usage", visited);
        String usage = selectedOption(answers, "usage");
        JsonNode usageOption = findOption(decisionTree.path("nodes").path("usage"), usage, areaBand);
        JsonNode branch = branch(areaBand, usageOption.path("usage").asText());
        String current = branch.path("rootNodeId").asText();
        while (true) {
            visited.add(current);
            if (current.equals(targetNodeId)) return new RulePath(current, visited);
            String selected = selectedOption(answers, current);
            JsonNode option = findOption(decisionTree.path("nodes").path(current), selected, areaBand);
            current = option.path("next").asText();
            if (REVIEW_NODE.equals(current) || current.isBlank()) {
                throw new BusinessException("决策路径配置无效");
            }
        }
    }

    private JsonNode nodeForPath(RulePath path, String nodeId) {
        return decisionTree.path("nodes").path(nodeId);
    }

    public RulePath path(String areaBand, JsonNode answers) {
        List<String> visited = new ArrayList<>();
        visited.add("usage");
        String usageAnswer = optionalSelectedOption(answers, "usage");
        if (usageAnswer == null) return new RulePath("usage", visited);
        JsonNode usageOption = findOption(decisionTree.path("nodes").path("usage"), usageAnswer, areaBand);
        JsonNode branch = branch(areaBand, usageOption.path("usage").asText());
        String current = branch.path("rootNodeId").asText();
        while (true) {
            visited.add(current);
            String selected = optionalSelectedOption(answers, current);
            if (selected == null) return new RulePath(current, visited);
            JsonNode option = findOption(decisionTree.path("nodes").path(current), selected, areaBand);
            String next = option.path("next").asText();
            if (REVIEW_NODE.equals(next)) return new RulePath(REVIEW_NODE, visited);
            if (!decisionTree.path("nodes").has(next)) throw new BusinessException("下一决策卡配置不存在");
            current = next;
        }
    }

    private String optionalSelectedOption(JsonNode answers, String nodeId) {
        JsonNode answer = answers == null ? null : answers.get(nodeId);
        if (answer == null) return null;
        if (answer.path("optionIds").size() != 1) throw new BusinessException("决策卡答案格式无效");
        return answer.path("optionIds").get(0).asText();
    }

    private String selectedOption(JsonNode answers, String nodeId) {
        String selected = optionalSelectedOption(answers, nodeId);
        if (selected == null) throw new BusinessException("请先完成上游决策卡");
        return selected;
    }

    private JsonNode findOption(JsonNode node, String optionId, String areaBand) {
        for (JsonNode option : node.path("options")) {
            if (optionId.equals(option.path("id").asText())) {

                if (option.has("areaBands") && !contains(option.path("areaBands"), areaBand)) {
                    throw new BusinessException("该选项不适用于当前面积档");
                }
                return option;
            }
        }
        throw new BusinessException("选项不存在或已不适用于当前答案");
    }

    private boolean contains(JsonNode array, String value) {
        for (JsonNode item : array) if (value.equals(item.asText())) return true;
        return false;
    }

    public JsonNode branch(String areaBand, String usage) {
        JsonNode branch = decisionTree.path("branches").get(areaBand + ":" + usage);
        if (branch == null) throw new BusinessException("当前面积档不支持该会议用途");
        return branch;
    }


    public JsonNode currentCard(String areaBand, JsonNode answers) {
        RulePath path = path(areaBand, answers);
        return cardAt(areaBand, answers, path.nextNodeId());
    }

    public String nextAfter(String areaBand, JsonNode answers, String nodeId) {
        RulePath path = path(areaBand, answers);
        int position = path.visitedNodeIds().indexOf(nodeId);
        if (position < 0 || REVIEW_NODE.equals(nodeId)) {
            throw new BusinessException("当前卡片不属于这条决策路径");
        }
        if (position + 1 < path.visitedNodeIds().size()) {
            return path.visitedNodeIds().get(position + 1);
        }
        return path.nextNodeId();
    }

    /** Returns a current or previously visited card without changing the saved progress. */
    public ObjectNode cardAt(String areaBand, JsonNode answers, String nodeId) {
        RulePath path = path(areaBand, answers);
        if (REVIEW_NODE.equals(nodeId) && REVIEW_NODE.equals(path.nextNodeId())) {
            return reviewCard(areaBand, answers);
        }
        if (!path.visitedNodeIds().contains(nodeId) || REVIEW_NODE.equals(nodeId)) {
            throw new BusinessException("当前卡片不属于这条决策路径");
        }
        ObjectNode card = decisionTree.path("nodes").path(nodeId).deepCopy();
        card.put("nodeId", nodeId);
        card.remove("nextByAreaBand");
        JsonNode presentation = presentations.path("nodes").path(nodeId);
        if ("usage".equals(nodeId)) presentation = presentation.path("byAreaBand").path(areaBand);
        for (String field : new String[] {"question", "intro", "sourcePage", "trialHint"}) {
            if (presentation.has(field)) card.set(field, presentation.get(field).deepCopy());
        }
        ArrayNode options = json.createArrayNode();
        JsonNode sourceOptions = card.path("options");
        for (JsonNode source : sourceOptions) {
            if (source.has("areaBands") && !contains(source.path("areaBands"), areaBand)) continue;
            ObjectNode option = options.addObject();
            option.put("id", source.path("id").asText());
            option.put("label", source.path("label").asText());
            JsonNode optionPresentation = presentation.path("options").path(source.path("id").asText());
            for (String field : new String[] {"description", "referenceLabel", "imageKey", "displayLabel"}) {
                if (optionPresentation.has(field)) option.set(field, optionPresentation.get(field).deepCopy());
            }
            if (source.has("effects")) option.set("effects", source.get("effects").deepCopy());
        }
        card.set("options", options);
        return card;
    }

    private ObjectNode reviewCard(String areaBand, JsonNode answers) {
        String usage = selectedOption(answers, "usage");
        String observerMode = observerMode(decisionPath(areaBand, answers));
        boolean standingOnly = hasEffect(areaBand, answers, "standingOnly");
        JsonNode variants = presentations.path("reviews").path(areaBand + ":" + usage).path("variants");
        for (JsonNode variant : variants) {
            if (variant.path("standingOnly").asBoolean() != standingOnly
                || !observerMode.equals(variant.path("observerMode").asText("NONE"))) continue;
            ObjectNode card = variant.deepCopy();
            card.put("nodeId", REVIEW_NODE);
            card.put("usage", usage);
            card.put("areaBand", areaBand);
            card.put("observerMode", observerMode);
            card.put("standingOnly", standingOnly);
            return card;
        }
        throw new BusinessException("当前分支的需求核对卡片配置不完整");
    }

    public ObjectNode normalizeReview(String areaBand, JsonNode answers, JsonNode reviewInput) {
        if (!REVIEW_NODE.equals(path(areaBand, answers).nextNodeId())) {
            throw new BusinessException("请先完成当前分支的全部决策卡");
        }
        if (reviewInput == null || !reviewInput.isObject()) throw new BusinessException("需求核对内容不能为空");
        if (reviewInput.path("trainingCases").isArray() && !reviewInput.path("trainingCases").isEmpty()) {
            throw new BusinessException("培训多工况不在第一阶段范围内");
        }
        int normal = requiredNonNegative(reviewInput, "normalAttendees");
        int peak = requiredNonNegative(reviewInput, "peakAttendees");
        if (peak < 1 || normal > peak) throw new BusinessException("人数需满足 0 ≤ 常态人数 ≤ 峰值人数，且峰值大于 0");

        String usage = selectedOption(answers, "usage");
        JsonNode branch = branch(areaBand, usage);
        boolean standingOnly = hasEffect(areaBand, answers, "standingOnly");
        int seatDemand = peak;
        if ("VIDEO_MEETING".equals(usage)) {
            seatDemand = requiredNonNegative(reviewInput, "localVideoAttendees");
            if (seatDemand > peak) throw new BusinessException("本地视频用桌人数不能大于现场峰值人数");
        } else if ("HIGH_TABLE".equals(usage)) {
            seatDemand = standingOnly ? 0 : requiredNonNegative(reviewInput, "seatedAttendees");
            if (seatDemand > peak) throw new BusinessException("同时需坐人数不能大于高桌使用人数");
        }

        JsonNode roleConfig = quantityRules.path("usageRoles").get(usage);
        if (roleConfig == null) throw new BusinessException("当前用途尚未配置家具角色");
        String tableRole = roleConfig.path("tableRole").asText();
        String seatRole = roleConfig.path("seatRole").asText();
        ArrayNode decisions = decisionPath(areaBand, answers);
        String observerMode = observerMode(decisions);
        Set<String> allowedRoles = new LinkedHashSet<>();
        allowedRoles.add(tableRole);
        allowedRoles.add(seatRole);
        if (!"NONE".equals(observerMode)) {
            allowedRoles.add("OBSERVER_CHAIR");
            if ("CHAIRS_WITH_DESKS".equals(observerMode)) allowedRoles.add("OBSERVER_DESK_PLACE");
        }
        Set<String> purchaseRoles = purchaseRoles(reviewInput.get("purchaseRoles"), allowedRoles);
        Map<String, Reuse> reuseByRole = reuse(reviewInput.path("reuseItems"), allowedRoles);

        ObjectNode normalizedInput = reviewInput.deepCopy();
        if (standingOnly) normalizedInput.put("seatedAttendees", 0);
        ObjectNode result = json.createObjectNode();
        result.put("schemaVersion", 1);
        result.put("areaBand", areaBand);
        result.put("usage", usage);
        result.set("branch", branch.deepCopy());
        result.set("reviewInput", normalizedInput);
        result.put("standingOnly", standingOnly);
        result.put("observerMode", observerMode);
        result.set("decisionPath", decisions);
        ArrayNode roles = result.putArray("roles");
        addRole(roles, tableRole, 1, purchaseRoles, reuseByRole.get(tableRole));
        addRole(roles, seatRole, seatDemand, purchaseRoles, reuseByRole.get(seatRole));
        if (!"NONE".equals(observerMode)) {
            int observers = requiredNonNegative(reviewInput, "observerAttendees");
            if (observers < 1) throw new BusinessException("增设旁听座具时，旁听人数必须大于 0");
            addRole(roles, "OBSERVER_CHAIR", observers, purchaseRoles, reuseByRole.get("OBSERVER_CHAIR"));
            if ("CHAIRS_WITH_DESKS".equals(observerMode)) {
                int deskPlaces = requiredNonNegative(reviewInput, "observerDeskAttendees");
                if (deskPlaces > observers) throw new BusinessException("需要条桌位的旁听人数不能大于旁听人数");
                addRole(roles, "OBSERVER_DESK_PLACE", deskPlaces, purchaseRoles,
                    reuseByRole.get("OBSERVER_DESK_PLACE"));
            }
        }
        validateBudget(reviewInput.path("budget"));
        validateDelivery(reviewInput.path("delivery"));
        return result;
    }

    private String observerMode(ArrayNode decisions) {
        for (JsonNode decision : decisions) {
            if ("旁听配置".equals(decision.path("title").asText())) {
                return switch (decision.path("optionLabel").asText()) {
                    case "只设主桌席" -> "NONE";
                    case "增设旁听椅" -> "CHAIRS";
                    case "旁听椅加条桌" -> "CHAIRS_WITH_DESKS";
                    default -> throw new BusinessException("旁听配置选项无效");
                };
            }
        }
        return "NONE";
    }
    private int requiredNonNegative(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || value.asInt() < 0) {
            throw new BusinessException("请填写有效的非负整数：" + field);
        }
        return value.asInt();
    }

    private Set<String> purchaseRoles(JsonNode input, Set<String> allowed) {
        if (input == null || input.isNull()) return allowed;
        if (!input.isArray()) throw new BusinessException("采购范围格式无效");
        Set<String> result = new LinkedHashSet<>();
        for (JsonNode role : input) {
            if (!role.isTextual() || !allowed.contains(role.asText())) {
                throw new BusinessException("采购范围包含当前用途不支持的家具角色");
            }
            result.add(role.asText());
        }
        return result;
    }

    private record Reuse(int requested, int confirmed) {}

    private Map<String, Reuse> reuse(JsonNode items, Set<String> allowedRoles) {
        if (items == null || items.isNull() || items.isMissingNode()) return Map.of();
        if (!items.isArray()) throw new BusinessException("复用家具格式无效");
        Map<String, Integer> requested = new HashMap<>();
        Map<String, Integer> confirmed = new HashMap<>();
        Set<String> keys = new HashSet<>();
        for (JsonNode item : items) {
            String key = item.path("reuseKey").asText();
            String role = item.path("roleCode").asText();
            int qty = item.path("qty").asInt(0);
            if (key.isBlank() || !keys.add(key) || !allowedRoles.contains(role) || qty < 1) {
                throw new BusinessException("复用家具标识、角色或数量无效");
            }
            requested.merge(role, qty, Integer::sum);
            if (item.path("dimensionsConfirmed").asBoolean()) confirmed.merge(role, qty, Integer::sum);
        }
        Map<String, Reuse> result = new HashMap<>();
        for (String role : allowedRoles) {
            result.put(role, new Reuse(requested.getOrDefault(role, 0), confirmed.getOrDefault(role, 0)));
        }
        return result;
    }

    private void addRole(ArrayNode roles, String roleCode, int demand, Set<String> purchaseRoles, Reuse reuse) {
        Reuse actual = reuse != null ? reuse : new Reuse(0, 0);
        ObjectNode role = roles.addObject();
        role.put("roleCode", roleCode);
        role.put("demandQty", demand);
        role.put("reuseQty", Math.min(demand, actual.confirmed()));
        role.put("unallocatedReuseQty", Math.max(0, actual.confirmed() - demand));
        boolean included = purchaseRoles.contains(roleCode);
        role.put("purchaseIncluded", included);
        role.put("netQty", included ? Math.max(demand - actual.confirmed(), 0) : 0);
        role.put("hasUnconfirmedReuse", actual.requested() > actual.confirmed());
    }

    private void validateBudget(JsonNode budget) {
        if (budget == null || budget.isNull() || budget.isMissingNode()) return;
        if (!budget.isObject()) throw new BusinessException("预算格式无效");
        String mode = budget.path("mode").asText("NONE");
        if (!Set.of("NONE", "SOFT", "HARD").contains(mode)) throw new BusinessException("预算类型无效");
        if (!"NONE".equals(mode)) {
            JsonNode amount = budget.get("amount");
            if (amount == null || !amount.isNumber() || BigDecimal.valueOf(amount.asDouble()).signum() <= 0) {
                throw new BusinessException("软预算或硬预算需要填写有效金额");
            }
        }
    }

    private void validateDelivery(JsonNode delivery) {
        if (delivery == null || delivery.isNull() || delivery.isMissingNode()) return;
        String requiredDate = delivery.path("requiredDate").asText();
        if (!requiredDate.isBlank()) {
            try { LocalDate.parse(requiredDate); }
            catch (DateTimeParseException error) { throw new BusinessException("最迟交付日期格式应为 yyyy-MM-dd"); }
        }
    }

    private boolean hasEffect(String areaBand, JsonNode answers, String effect) {
        RulePath path = path(areaBand, answers);
        for (String nodeId : path.visitedNodeIds()) {
            String selected = optionalSelectedOption(answers, nodeId);
            if (selected == null) continue;
            JsonNode option = findOption(decisionTree.path("nodes").path(nodeId), selected, areaBand);
            if (option.path("effects").path(effect).asBoolean()) return true;
        }
        return false;
    }

    private ArrayNode decisionPath(String areaBand, JsonNode answers) {
        ArrayNode result = json.createArrayNode();
        for (String nodeId : path(areaBand, answers).visitedNodeIds()) {
            String selected = optionalSelectedOption(answers, nodeId);
            if (selected == null) continue;
            JsonNode node = decisionTree.path("nodes").path(nodeId);
            JsonNode option = findOption(node, selected, areaBand);
            ObjectNode step = result.addObject();
            step.put("nodeId", nodeId);
            step.put("title", node.path("title").asText());
            step.put("optionId", selected);
            step.put("optionLabel", option.path("label").asText());
            if (option.has("effects")) step.set("effects", option.get("effects").deepCopy());
        }
        return result;
    }

    public String canonical(JsonNode value) {
        try {
            return json.writeValueAsString(sort(value));
        } catch (IOException error) {
            throw new BusinessException("向导答案序列化失败", error);
        }
    }

    private JsonNode sort(JsonNode value) {
        if (value == null || value.isNull()) return json.nullNode();
        if (value.isObject()) {
            ObjectNode result = json.createObjectNode();
            List<String> names = new ArrayList<>();
            value.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            for (String name : names) result.set(name, sort(value.get(name)));
            return result;
        }
        if (value.isArray()) {
            ArrayNode result = json.createArrayNode();
            for (JsonNode item : value) result.add(sort(item));
            return result;
        }
        return value.deepCopy();
    }
}






