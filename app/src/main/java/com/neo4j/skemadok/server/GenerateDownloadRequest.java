package com.neo4j.skemadok.server;

import java.util.Map;

/**
 * Download request carrying the target format, per-view PNG images captured by the browser
 * as base64 data URLs, and optional rendering flags.
 */
public record GenerateDownloadRequest(String format, Map<String, String> viewImages,
                                      boolean includeDataSource) {
}
