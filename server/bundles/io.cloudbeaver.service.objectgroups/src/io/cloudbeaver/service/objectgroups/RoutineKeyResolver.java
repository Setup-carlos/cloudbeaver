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

import io.cloudbeaver.DBWebException;
import io.cloudbeaver.model.WebConnectionInfo;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.connection.DBPDriver;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCPreparedStatement;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCResultSet;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Resolves accessible routines and builds canonical object keys from proargtypes (input-only types).
 * Avoids native array fetches (openGauss SQLSTATE 57P01) and never uses pg_get_function_identity_arguments
 * because both PostgreSQL and openGauss embed parameter names and OUT parameters in that output.
 */
public final class RoutineKeyResolver {

    private static final String KEY_VERSION = "v1";
    private static final int TYPE_BATCH_SIZE = 500;
    private static final Set<String> GAUSS_PROVIDER_IDS = Set.of("dws", "gaussdb");
    private static final Set<String> PG_PROVIDER_IDS = Set.of("postgresql");

    public record RoutineInfo(
        @NotNull String objectId,
        @NotNull String objectType,
        @NotNull String packageName,
        @NotNull String name,
        @NotNull List<String> argTypes,
        @NotNull String displaySignature,
        @Nullable String description
    ) {}

    private record RawRoutineRow(
        @NotNull String prokind,
        @NotNull String packageName,
        @NotNull String name,
        @NotNull List<Long> inputTypeOids,
        @Nullable String description
    ) {}

    private RoutineKeyResolver() {
    }

    /**
     * Builds a collision-free canonical key using length-prefixed components.
     * Independent of OIDs, parameter names, and OUT parameters.
     */
    @NotNull
    public static String buildObjectKey(
        @NotNull String packageName,
        @NotNull String prokind,
        @NotNull String routineName,
        @NotNull List<String> qualifiedArgTypes
    ) {
        StringBuilder key = new StringBuilder(64);
        key.append(KEY_VERSION).append(':').append(prokind).append(':');
        appendToken(key, packageName);
        appendToken(key, routineName);
        key.append(qualifiedArgTypes.size());
        for (String argType : qualifiedArgTypes) {
            key.append(':');
            appendToken(key, argType);
        }
        return key.toString();
    }

    @NotNull
    public static String formatDisplaySignature(@NotNull String routineName, @NotNull List<String> qualifiedArgTypes) {
        StringJoiner joiner = new StringJoiner(", ", routineName + "(", ")");
        for (String argType : qualifiedArgTypes) {
            joiner.add(argType);
        }
        return joiner.toString();
    }

    @NotNull
    public static List<Long> parseOidVector(@Nullable String rawOidVector) throws DBException {
        if (rawOidVector == null) {
            return List.of();
        }
        String trimmed = rawOidVector.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        String[] parts = trimmed.split("\\s+");
        List<Long> oids = new ArrayList<>(parts.length);
        for (String part : parts) {
            try {
                oids.add(Long.parseLong(part));
            } catch (NumberFormatException e) {
                throw new DBException("Invalid proargtypes OID token: " + part, e);
            }
        }
        return oids;
    }

    @NotNull
    public static List<RoutineInfo> listRoutines(
        @NotNull DBRProgressMonitor monitor,
        @NotNull WebConnectionInfo connectionInfo,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException {
        DBPDataSource dataSource = connectionInfo.getDataSource();
        if (dataSource == null) {
            throw new DBWebException("Connection is not open: " + connectionInfo.getId());
        }
        DBPDriver driver = connectionInfo.getDataSourceContainer().getDriver();
        String providerId = driver.getProviderId().toLowerCase(Locale.ROOT);
        boolean isGauss = GAUSS_PROVIDER_IDS.contains(providerId);
        if (!isGauss && !PG_PROVIDER_IDS.contains(providerId)) {
            throw new DBWebException("Object groups are only supported for GaussDB/DWS and PostgreSQL connections");
        }

        try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Load routine metadata for object groups")) {
            assertMatchingDatabase(session, catalogName);
            List<RawRoutineRow> rawRows = readRawRoutines(session, schemaName, isGauss);
            Set<Long> allTypeOids = new LinkedHashSet<>();
            for (RawRoutineRow row : rawRows) {
                allTypeOids.addAll(row.inputTypeOids());
            }
            Map<Long, String> resolvedTypes = resolveTypeNames(session, allTypeOids);
            List<RoutineInfo> routines = new ArrayList<>(rawRows.size());
            for (RawRoutineRow row : rawRows) {
                List<String> argTypes = new ArrayList<>(row.inputTypeOids().size());
                for (Long oid : row.inputTypeOids()) {
                    String qualifiedName = resolvedTypes.get(oid);
                    if (qualifiedName == null) {
                        throw new DBWebException("Unable to resolve parameter type OID " + oid + " for routine " + row.name());
                    }
                    argTypes.add(qualifiedName);
                }
                routines.add(new RoutineInfo(
                    buildObjectKey(row.packageName(), row.prokind(), row.name(), argTypes),
                    row.prokind(),
                    row.packageName(),
                    row.name(),
                    argTypes,
                    formatDisplaySignature(row.name(), argTypes),
                    row.description()
                ));
            }
            return routines;
        } catch (DBWebException e) {
            throw e;
        } catch (DBException | SQLException e) {
            throw new DBWebException("Failed to read routine metadata", e);
        }
    }

    private static void assertMatchingDatabase(@NotNull JDBCSession session, @NotNull String expectedCatalog) throws SQLException, DBWebException {
        if (expectedCatalog.isBlank()) {
            return;
        }
        try (JDBCPreparedStatement stmt = session.prepareStatement("SELECT current_database()");
             JDBCResultSet rs = stmt.executeQuery()) {
            if (!rs.next()) {
                throw new DBWebException("Unable to verify current database");
            }
            String actual = rs.getString(1);
            if (!expectedCatalog.equals(actual)) {
                throw new DBWebException("Active connection database '" + actual + "' does not match scope catalog '" + expectedCatalog + "'");
            }
        }
    }

    @NotNull
    private static List<RawRoutineRow> readRawRoutines(
        @NotNull JDBCSession session,
        @NotNull String schemaName,
        boolean isGauss
    ) throws SQLException, DBException {
        String sql = isGauss
            ? """
              SELECT
                  COALESCE(pk.pkgname, '') AS package_name,
                  p.prokind::text AS prokind,
                  p.proname AS routine_name,
                  p.proargtypes::text AS input_type_oids,
                  d.description AS routine_comment
              FROM pg_catalog.pg_proc p
              JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
              LEFT JOIN pg_catalog.gs_package pk ON pk.oid = p.propackageid
              LEFT JOIN pg_catalog.pg_description d ON d.objoid = p.oid AND d.objsubid = 0
              WHERE n.nspname = ?
                AND p.prokind IN ('f', 'p')
              ORDER BY COALESCE(pk.pkgname, ''), p.proname, p.prokind, p.proargtypes::text
              """
            : """
              SELECT
                  '' AS package_name,
                  p.prokind::text AS prokind,
                  p.proname AS routine_name,
                  p.proargtypes::text AS input_type_oids,
                  d.description AS routine_comment
              FROM pg_catalog.pg_proc p
              JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
              LEFT JOIN pg_catalog.pg_description d ON d.objoid = p.oid AND d.objsubid = 0
              WHERE n.nspname = ?
                AND p.prokind IN ('f', 'p')
              ORDER BY p.proname, p.prokind, p.proargtypes::text
              """;

        List<RawRoutineRow> rows = new ArrayList<>();
        try (JDBCPreparedStatement stmt = session.prepareStatement(sql)) {
            stmt.setString(1, schemaName);
            try (JDBCResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String packageName = rs.getString(1);
                    String prokind = rs.getString(2);
                    String routineName = rs.getString(3);
                    String oidVector = rs.getString(4);
                    String description = rs.getString(5);
                    rows.add(new RawRoutineRow(
                        prokind == null ? "f" : prokind,
                        packageName == null ? "" : packageName,
                        routineName,
                        parseOidVector(oidVector),
                        description
                    ));
                }
            }
        }
        return rows;
    }

    @NotNull
    private static Map<Long, String> resolveTypeNames(
        @NotNull JDBCSession session,
        @NotNull Set<Long> typeOids
    ) throws SQLException {
        if (typeOids.isEmpty()) {
            return Map.of();
        }
        List<Long> oidList = new ArrayList<>(typeOids);
        Map<Long, String> resolved = new HashMap<>(oidList.size());
        for (int start = 0; start < oidList.size(); start += TYPE_BATCH_SIZE) {
            int end = Math.min(start + TYPE_BATCH_SIZE, oidList.size());
            List<Long> batch = oidList.subList(start, end);
            String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
            String sql = """
                SELECT t.oid, n.nspname, t.typname
                FROM pg_catalog.pg_type t
                JOIN pg_catalog.pg_namespace n ON n.oid = t.typnamespace
                WHERE t.oid IN (""" + placeholders + ")";
            try (JDBCPreparedStatement stmt = session.prepareStatement(sql)) {
                for (int i = 0; i < batch.size(); i++) {
                    stmt.setLong(i + 1, batch.get(i));
                }
                try (JDBCResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        resolved.put(rs.getLong(1), rs.getString(2) + "." + rs.getString(3));
                    }
                }
            }
        }
        return resolved;
    }

    private static void appendToken(@NotNull StringBuilder out, @NotNull String value) {
        out.append(value.length()).append(':').append(value).append(':');
    }
}
