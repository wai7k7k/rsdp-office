package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.officeproduct.importer.common.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Server-side meeting-space measurements and stable layout fingerprints. */
public final class MeetingWizardSpaceSupport {
    private MeetingWizardSpaceSupport() {}

    public static JsonNode findZone(JsonNode objects, String zoneId) {
        if (objects != null && objects.isArray() && zoneId != null) {
            for (JsonNode object : objects) {
                if ("zone".equals(object.path("kind").asText()) && zoneId.equals(object.path("id").asText())) {
                    return object;
                }
            }
        }
        throw new BusinessException("当前空间不存在，请刷新画布后重试");
    }

    public static BigDecimal areaSquareMeters(JsonNode zone) {
        JsonNode polygon = zone.path("polygon");
        if (!polygon.isArray() || polygon.size() < 3) throw new BusinessException("空间缺少有效轮廓");
        double twiceArea = 0;
        for (int i = 0; i < polygon.size(); i++) {
            JsonNode a = polygon.get(i);
            JsonNode b = polygon.get((i + 1) % polygon.size());
            twiceArea += a.get(0).asDouble() * b.get(1).asDouble()
                - b.get(0).asDouble() * a.get(1).asDouble();
        }
        return BigDecimal.valueOf(Math.abs(twiceArea) / 2_000_000d)
            .setScale(3, RoundingMode.HALF_UP);
    }

    public static String areaBand(BigDecimal area) {
        if (area == null || area.signum() <= 0) throw new BusinessException("空间面积无效");
        if (area.compareTo(BigDecimal.TEN) < 0) return "MICRO";
        if (area.compareTo(BigDecimal.valueOf(20)) < 0) return "SMALL";
        if (area.compareTo(BigDecimal.valueOf(45)) < 0) return "MEDIUM";
        if (area.compareTo(BigDecimal.valueOf(90)) < 0) return "LARGE";
        if (area.compareTo(BigDecimal.valueOf(180)) < 0) return "SMALL_HALL";
        return "LARGE_HALL";
    }

    public static String fingerprint(ObjectMapper mapper, JsonNode zone) {
        try {
            ObjectNode snapshot = OfficeSpaceReviewSupport.snapshot(mapper, zone);
            for (String field : new String[] {"layoutPreferences", "layoutRegions"}) {
                if (zone.hasNonNull(field)) snapshot.set(field, zone.get(field).deepCopy());
            }
            if (snapshot.path("layoutPreferences").isObject()) {
                ObjectNode preferences = (ObjectNode) snapshot.get("layoutPreferences");
                // These are planner outputs, not space inputs; channels/exclusions remain fingerprinted.
                preferences.remove("targetSeats");
                preferences.remove("objective");
                preferences.remove("mixed");
                preferences.remove("fixedQuantity");
                if (preferences.isEmpty()) snapshot.remove("layoutPreferences");
            }
            for (String field : new String[] {"sourceAnalysisId", "sourceAnalysisRevision", "evidenceKind"}) {
                if (zone.hasNonNull(field)) snapshot.set(field, zone.get(field).deepCopy());
            }
            return sha256(mapper.writeValueAsString(snapshot));
        } catch (JsonProcessingException error) {
            throw new BusinessException("空间版本计算失败", error);
        }
    }

    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }
}

