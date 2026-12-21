/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.cloudbeaver.service.objectgroups;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Pure export builder for REQ-004 V1.1 batch routine export.
 * Handles PostgreSQL text vs openGauss/DWS record::text normalization,
 * collision-free overload naming, safe ZIP paths, failure isolation, and manifest generation.
 */
public final class RoutineExportBuilder {

    private static final Set<String> WINDOWS_RESERVED = Set.of(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    );

    public record ExportSource(
        @NotNull String objectId,
        @NotNull String groupPath,
        @NotNull String objectType,
        @NotNull String name,
        @NotNull String displaySignature,
        @Nullable String definition,
        @Nullable String error
    ) {}

    public record ManifestEntry(
        @NotNull String objectId,
        @NotNull String relativePath,
        @NotNull String status,
        @Nullable String error
    ) {}

    public record ExportBundle(
        byte[] zipBytes,
        @NotNull List<ManifestEntry> manifest,
        int succeededCount,
        int failedCount
    ) {}

    private RoutineExportBuilder() {
    }

    /**
     * Normalizes function DDL from either native PostgreSQL text (no trailing semicolon)
     * or openGauss/DWS record::text tuples like (12,"CREATE OR REPLACE ...$function$;\n").
     */
    @NotNull
    public static String normalizeFunctionDef(@NotNull String raw, boolean isGaussRecord) {
        String sql = raw;
        if (isGaussRecord) {
            sql = unwrapGaussRecord(raw);
        }
        String trimmed = sql.stripTrailing();
        if (trimmed.isEmpty()) {
            return "";
        }
        while (trimmed.endsWith(";;")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).stripTrailing();
        }
        return trimmed.endsWith(";") ? trimmed + "\n" : trimmed + ";\n";
    }

    @NotNull
    static String unwrapGaussRecord(@NotNull String raw) {
        String trimmed = raw.strip();
        if (!trimmed.startsWith("(") || !trimmed.endsWith(")")) {
            return raw;
        }
        int commaIndex = trimmed.indexOf(',');
        if (commaIndex <= 1) {
            return raw;
        }
        String headerCount = trimmed.substring(1, commaIndex).strip();
        for (int i = 0; i < headerCount.length(); i++) {
            if (!Character.isDigit(headerCount.charAt(i))) {
                return raw;
            }
        }
        String body = trimmed.substring(commaIndex + 1, trimmed.length() - 1);
        if (body.length() >= 2 && body.startsWith("\"") && body.endsWith("\"")) {
            body = body.substring(1, body.length() - 1).replace("\"\"", "\"");
        }
        return body;
    }

    @NotNull
    public static String sanitizePathSegment(@Nullable String raw) {
        if (raw == null) {
            return "unnamed";
        }
        String cleaned = raw.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]+", "_").strip();
        while (cleaned.endsWith(".") || cleaned.endsWith(" ")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "unnamed";
        }
        String upper = cleaned.toUpperCase(Locale.ROOT);
        int dotIdx = upper.indexOf('.');
        String baseName = dotIdx >= 0 ? upper.substring(0, dotIdx) : upper;
        if (WINDOWS_RESERVED.contains(baseName)) {
            return "_" + cleaned;
        }
        return cleaned;
    }

    @NotNull
    public static String shortSignatureHash(@NotNull String objectId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(objectId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @NotNull
    public static ExportBundle buildZip(@NotNull List<ExportSource> sources) throws IOException {
        List<ExportSource> ordered = deduplicateAndSort(sources);
        Map<String, String> paths = assignRelativePaths(ordered);

        List<ManifestEntry> manifest = new ArrayList<>(ordered.size());
        int succeeded = 0;
        int failed = 0;

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (ExportSource src : ordered) {
                String path = paths.get(src.objectId());
                if (src.error() != null || src.definition() == null || src.definition().isBlank()) {
                    String err = sanitizeErrorMessage(src.error() != null ? src.error() : "Empty definition");
                    manifest.add(new ManifestEntry(src.objectId(), path, "FAILED", err));
                    failed++;
                    continue;
                }
                zip.putNextEntry(new ZipEntry(path));
                zip.write(src.definition().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                manifest.add(new ManifestEntry(src.objectId(), path, "OK", null));
                succeeded++;
            }

            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(formatManifestJson(manifest).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        return new ExportBundle(out.toByteArray(), manifest, succeeded, failed);
    }

    @NotNull
    public static String buildMergedSql(@NotNull List<ExportSource> sources) {
        List<ExportSource> ordered = deduplicateAndSort(sources);
        StringBuilder sb = new StringBuilder();
        for (ExportSource src : ordered) {
            if (src.error() != null || src.definition() == null || src.definition().isBlank()) {
                sb.append("-- SKIPPED ").append(src.displaySignature())
                    .append(" (").append(sanitizeErrorMessage(src.error() != null ? src.error() : "Empty definition")).append(")\n\n");
                continue;
            }
            sb.append("-- ").append(src.groupPath()).append(" | ").append(src.displaySignature()).append('\n');
            sb.append(src.definition());
            if (!src.definition().endsWith("\n")) {
                sb.append('\n');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    @NotNull
    private static List<ExportSource> deduplicateAndSort(@NotNull List<ExportSource> sources) {
        Map<String, ExportSource> unique = new LinkedHashMap<>();
        for (ExportSource src : sources) {
            unique.putIfAbsent(src.objectId(), src);
        }
        List<ExportSource> list = new ArrayList<>(unique.values());
        list.sort(Comparator
            .comparing(ExportSource::groupPath)
            .thenComparing(ExportSource::objectType)
            .thenComparing(ExportSource::name)
            .thenComparing(ExportSource::objectId));
        return list;
    }

    @NotNull
    private static Map<String, String> assignRelativePaths(@NotNull List<ExportSource> ordered) {
        Map<String, Integer> baseCounts = new HashMap<>();
        for (ExportSource src : ordered) {
            String base = buildBasePath(src);
            baseCounts.merge(base, 1, Integer::sum);
        }

        Map<String, String> assigned = new LinkedHashMap<>(ordered.size());
        for (ExportSource src : ordered) {
            String base = buildBasePath(src);
            if (baseCounts.getOrDefault(base, 0) > 1) {
                assigned.put(src.objectId(), base + "_" + shortSignatureHash(src.objectId()) + ".sql");
            } else {
                assigned.put(src.objectId(), base + ".sql");
            }
        }
        return assigned;
    }

    @NotNull
    private static String buildBasePath(@NotNull ExportSource src) {
        String safeFile = sanitizePathSegment(src.name());
        String rawGroup = src.groupPath().strip();
        if (rawGroup.isEmpty() || "/".equals(rawGroup)) {
            return safeFile;
        }
        String[] segments = rawGroup.split("/");
        List<String> safeSegments = new ArrayList<>(segments.length + 1);
        for (String seg : segments) {
            String trimmed = seg.strip();
            if (!trimmed.isEmpty()) {
                safeSegments.add(sanitizePathSegment(trimmed));
            }
        }
        safeSegments.add(safeFile);
        return String.join("/", safeSegments);
    }

    @NotNull
    private static String sanitizeErrorMessage(@NotNull String raw) {
        return raw.replace('\r', ' ').replace('\n', ' ').strip();
    }

    @NotNull
    private static String formatManifestJson(@NotNull List<ManifestEntry> entries) {
        StringBuilder sb = new StringBuilder("[\n");
        for (int i = 0; i < entries.size(); i++) {
            ManifestEntry e = entries.get(i);
            sb.append("  {\"objectId\": ").append(jsonString(e.objectId()))
                .append(", \"relativePath\": ").append(jsonString(e.relativePath()))
                .append(", \"status\": ").append(jsonString(e.status()))
                .append(", \"error\": ").append(e.error() == null ? "null" : jsonString(e.error()))
                .append('}');
            if (i + 1 < entries.size()) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append("]\n");
        return sb.toString();
    }

    @NotNull
    private static String jsonString(@NotNull String value) {
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
