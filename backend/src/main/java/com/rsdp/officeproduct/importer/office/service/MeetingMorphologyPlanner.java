package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Semantic placement rules for the existing wizard furniture combinations. */
final class MeetingMorphologyPlanner {
    record Variant(double dx, double dy, MeetingWizardLayoutPlanner.Placement placement) {}
    private record Point(double x, double y) {}
    private record AxisPosition(double value, double capacity) {}
    private record Interval(double start, double end) {
        double center() { return (start + end) / 2; }
    }

    List<Integer> rotations(String usage, String tableKind, MeetingRoomSemantics semantics) {
        if ("round-table".equals(tableKind)) return List.of(0);
        if (semantics.screenNormal() == null) return List.of(0, 90, 180, 270);
        double normalX = semantics.screenNormal().x();
        double normalY = semantics.screenNormal().y();
        int rotation = (int) Math.rint(Math.toDegrees(Math.atan2(-normalX, normalY)));
        return List.of(((rotation % 360) + 360) % 360);
    }

    List<Variant> variants(String usage, MeetingWizardLayoutPlanner.Bounds layout,
                           MeetingWizardLayoutPlanner.Bounds room, MeetingRoomSemantics semantics,
                           JsonNode config, List<MeetingWizardLayoutPlanner.Piece> pieces) {
        Point areaAnchor = semantics.roomAnchor() == null ? new Point(room.centerX(), room.centerY())
            : new Point(semantics.roomAnchor().x(), semantics.roomAnchor().y());
        List<Point> desiredPoints = new ArrayList<>();
        if ("VIDEO_MEETING".equals(usage) && semantics.screenNormal() != null) {
            desiredPoints.add(videoCenter(layout, pieces, semantics));
        } else {
            desiredPoints.add(areaAnchor);
            Point roomCenter = new Point(room.centerX(), room.centerY());
            if (distance(areaAnchor, roomCenter) > 1) {
                // Concave rooms need a few deterministic fallbacks when the centroid lies in a notch.
                desiredPoints.add(roomCenter);
                desiredPoints.add(new Point(room.centerX(), room.minY() + (room.maxY() - room.minY()) * 0.25));
                desiredPoints.add(new Point(room.centerX(), room.minY() + (room.maxY() - room.minY()) * 0.75));
                desiredPoints.add(new Point(room.minX() + (room.maxX() - room.minX()) * 0.25, room.centerY()));
                desiredPoints.add(new Point(room.minX() + (room.maxX() - room.minX()) * 0.75, room.centerY()));
                double halfDepth = (layout.maxY() - layout.minY()) / 2;
                double halfWidth = (layout.maxX() - layout.minX()) / 2;
                desiredPoints.add(new Point(room.centerX(), room.minY() + halfDepth));
                desiredPoints.add(new Point(room.centerX(), room.maxY() - halfDepth));
                desiredPoints.add(new Point(room.minX() + halfWidth, room.centerY()));
                desiredPoints.add(new Point(room.maxX() - halfWidth, room.centerY()));
            }
        }
        List<Variant> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Point desired : desiredPoints) {
            List<AxisPosition> xs = positions(room.minX(), room.maxX(), layout.maxX() - layout.minX(),
                desired.x(), semantics, "vertical");
            List<AxisPosition> ys = positions(room.minY(), room.maxY(), layout.maxY() - layout.minY(),
                desired.y(), semantics, "horizontal");
            for (AxisPosition x : xs) for (AxisPosition y : ys) {
                double dx = x.value() - layout.centerX();
                double dy = y.value() - layout.centerY();
                if (!seen.add(Math.rint(dx * 1000) + ":" + Math.rint(dy * 1000))) continue;
                result.add(new Variant(dx, dy, placement(usage, semantics, desired, new Point(x.value(), y.value()), config)));
            }
        }
        return result;
    }

    private double distance(Point a, Point b) { return Math.hypot(a.x() - b.x(), a.y() - b.y()); }

    private Point videoCenter(MeetingWizardLayoutPlanner.Bounds layout, List<MeetingWizardLayoutPlanner.Piece> pieces,
                              MeetingRoomSemantics semantics) {
        var normal = semantics.screenNormal();
        var anchor = semantics.screenAnchor();
        MeetingWizardLayoutPlanner.Piece table = pieces.stream()
            .filter(piece -> "MAIN_TABLE".equals(piece.roleCode()) || "HIGH_TABLE".equals(piece.roleCode()))
            .findFirst().orElse(null);
        if (table == null) return new Point(layout.centerX(), layout.centerY());
        double centerProjection = table.centerX() * normal.x() + table.centerY() * normal.y();
        double minProjection = Double.MAX_VALUE;
        double radians = Math.toRadians(table.rotation());
        for (double x : new double[] {-table.width() / 2, table.width() / 2}) {
            for (double y : new double[] {-table.depth() / 2, table.depth() / 2}) {
                double px = table.centerX() + x * Math.cos(radians) - y * Math.sin(radians);
                double py = table.centerY() + x * Math.sin(radians) + y * Math.cos(radians);
                minProjection = Math.min(minProjection, px * normal.x() + py * normal.y());
            }
        }
        double backExtent = centerProjection - minProjection;
        double screenProjection = anchor.x() * normal.x() + anchor.y() * normal.y();
        double targetProjection = screenProjection + semantics.podiumGapMm() + backExtent;
        if (semantics.podium() != null) {
            var podium = semantics.podium();
            double depth = (podium.maxX() - podium.minX()) * Math.abs(normal.x())
                + (podium.maxY() - podium.minY()) * Math.abs(normal.y());
            targetProjection = podium.centerX() * normal.x() + podium.centerY() * normal.y()
                + depth / 2 + semantics.podiumGapMm() + backExtent;
        }
        double tangent = anchor.x() * normal.y() - anchor.y() * normal.x();
        Point tableTarget = new Point(normal.x() * targetProjection + normal.y() * tangent,
            normal.y() * targetProjection - normal.x() * tangent);
        return new Point(layout.centerX() + tableTarget.x() - table.centerX(),
            layout.centerY() + tableTarget.y() - table.centerY());
    }

    private List<AxisPosition> positions(double min, double max, double layoutSize, double desired,
                                         MeetingRoomSemantics semantics, String orientation) {
        List<Interval> intervals = new ArrayList<>();
        intervals.add(new Interval(min, max));
        boolean segmented = false;
        for (JsonNode channel : semantics.channels()) {
            if (!orientation.equals(channel.path("orientation").asText())) continue;
            double offset = channel.path("offsetMm").asDouble(Double.NaN);
            double width = channel.path("widthMm").asDouble(Double.NaN);
            double clearance = channel.path("clearanceMm").asDouble(0);
            if (!Double.isFinite(offset) || !Double.isFinite(width) || width <= 0) continue;
            segmented = true;
            double halfBand = width / 2 + Math.max(0, clearance);
            intervals = subtract(intervals, offset - halfBand, offset + halfBand);
        }
        List<AxisPosition> segments = new ArrayList<>();
        if (!segmented) return List.of(new AxisPosition(desired, max - min));
        for (Interval interval : intervals) {
            double capacity = interval.end() - interval.start();
            if (capacity + 0.001 >= layoutSize) segments.add(new AxisPosition(interval.center(), capacity));
        }
        segments.sort((a, b) -> Double.compare(b.capacity(), a.capacity()));
        List<AxisPosition> result = new ArrayList<>();
        result.add(new AxisPosition(desired, Double.MAX_VALUE));
        result.addAll(segments);
        return result;
    }

    private List<Interval> subtract(List<Interval> intervals, double start, double end) {
        List<Interval> result = new ArrayList<>();
        for (Interval interval : intervals) {
            if (end <= interval.start() || start >= interval.end()) {
                result.add(interval);
                continue;
            }
            if (start > interval.start()) result.add(new Interval(interval.start(), Math.min(start, interval.end())));
            if (end < interval.end()) result.add(new Interval(Math.max(end, interval.start()), interval.end()));
        }
        return result;
    }

    private MeetingWizardLayoutPlanner.Placement placement(String usage, MeetingRoomSemantics semantics,
                                                            Point desired, Point actual, JsonNode config) {
        String key = switch (usage) {
            case "VIDEO_MEETING" -> "VIDEO";
            case "HIGH_TABLE" -> "HIGH_TABLE";
            default -> "BOARDROOM";
        };
        String label = switch (usage) {
            case "ROUND_TABLE" -> "圆桌会议";
            case "VIDEO_MEETING" -> "视频会议";
            case "HIGH_TABLE" -> "高桌讨论";
            default -> "董事会议";
        };
        JsonNode mapping = config == null ? null : config.path("morphology").path(usage);
        if (mapping != null && mapping.isObject()) {
            key = mapping.path("key").asText(key);
            label = mapping.path("label").asText(label);
        }
        String description = switch (usage) {
            case "VIDEO_MEETING" -> semantics.screenNormal() != null
                ? "桌椅朝向屏幕墙，桌背按讲台与首排间距定位"
                : "单侧座椅朝向会议桌，组合在可用区间内居中";
            case "HIGH_TABLE" -> "高桌与吧凳形成讨论组合，位置由可用区间确定";
            default -> semantics.screenNormal() != null
                ? "会议桌长轴平行屏幕墙，组合在可用区间内对齐"
                : "围桌组合在可用区间内居中，四周保留均衡通行空间";
        };
        if (Math.abs(actual.x() - desired.x()) > 1 || Math.abs(actual.y() - desired.y()) > 1) {
            description += "；已按通道切分选择可容纳组合的区段";
        }
        return new MeetingWizardLayoutPlanner.Placement(key, label, description);
    }
}
