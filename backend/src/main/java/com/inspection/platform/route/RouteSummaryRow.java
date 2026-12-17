package com.inspection.platform.route;

public record RouteSummaryRow(
    String id,
    String name,
    String mapId,
    String status,
    String checkpointsJson,
    String createdAt,
    String updatedAt,
    boolean configured) {
}
