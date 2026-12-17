package com.inspection.platform.mapasset;

import java.util.Map;

public record RobotMapUploadResult(Map<String, Object> asset, boolean created) {
}
