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
package io.cloudbeaver.service.objectgroups.db;

import io.cloudbeaver.service.security.db.CBDatabase;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.sql.schema.ClassLoaderScriptSource;
import org.jkiss.dbeaver.model.sql.schema.SQLSchemaManager;
import org.jkiss.dbeaver.model.sql.schema.SQLSchemaVersionManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Isolated schema version manager for REQ-004 routine groups.
 * Strictly scopes all reads and writes to MODULE_ID = 'CB_OBJGRP' so CB_CE is never modified.
 */
public class ObjectGroupsSchemaVersionManager implements SQLSchemaVersionManager {

    public static final String MODULE_ID = "CB_OBJGRP";
    public static final int CURRENT_VERSION = 2;
    private static final String CREATE_SCRIPT = "db/cb_objgrp_create";
    private static final String UPDATE_SCRIPT_PREFIX = "db/cb_objgrp_update_";

    private static final Log log = Log.getLog(ObjectGroupsSchemaVersionManager.class);
    private static final Set<CBDatabase> migratedDatabases = Collections.newSetFromMap(new WeakHashMap<>());

    public static void ensureMigrated(@NotNull DBRProgressMonitor monitor, @NotNull CBDatabase database) throws DBException {
        synchronized (ObjectGroupsSchemaVersionManager.class) {
            if (migratedDatabases.contains(database)) {
                return;
            }
            try (Connection connection = database.openConnection()) {
                SQLSchemaManager schemaManager = new SQLSchemaManager(
                    MODULE_ID,
                    new ClassLoaderScriptSource(
                        ObjectGroupsSchemaVersionManager.class.getClassLoader(),
                        CREATE_SCRIPT,
                        UPDATE_SCRIPT_PREFIX
                    ),
                    m -> connection,
                    new ObjectGroupsSchemaVersionManager(),
                    database.getDialect(),
                    CURRENT_VERSION,
                    0,
                    database.getDatabaseConfig(),
                    null
                );
                schemaManager.updateSchema(monitor);
                migratedDatabases.add(database);
                log.debug("Object groups schema verified at version " + CURRENT_VERSION);
            } catch (SQLException e) {
                throw new DBException("Error migrating object groups schema", e);
            }
        }
    }

    @Override
    public int getCurrentSchemaVersion(
        @Nullable DBRProgressMonitor monitor,
        @NotNull Connection connection,
        @Nullable String schemaName
    ) throws SQLException {
        // Never fall back to an unconditioned query on CB_SCHEMA_INFO; CB_CE shares this table.
        try (PreparedStatement stmt = connection.prepareStatement(
            "SELECT VERSION FROM {table_prefix}CB_SCHEMA_INFO WHERE MODULE_ID = ?"
        )) {
            stmt.setString(1, MODULE_ID);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }

    @Override
    public int getLatestSchemaVersion() {
        return CURRENT_VERSION;
    }

    @Override
    public void updateCurrentSchemaVersion(
        @Nullable DBRProgressMonitor monitor,
        @NotNull Connection connection,
        @NotNull String schemaName,
        int version
    ) throws SQLException {
        int updated;
        try (PreparedStatement stmt = connection.prepareStatement(
            "UPDATE {table_prefix}CB_SCHEMA_INFO SET VERSION = ?, UPDATE_TIME = CURRENT_TIMESTAMP WHERE MODULE_ID = ?"
        )) {
            stmt.setInt(1, version);
            stmt.setString(2, MODULE_ID);
            updated = stmt.executeUpdate();
        }
        if (updated == 0) {
            try (PreparedStatement stmt = connection.prepareStatement(
                "INSERT INTO {table_prefix}CB_SCHEMA_INFO (MODULE_ID, VERSION, UPDATE_TIME) VALUES (?, ?, CURRENT_TIMESTAMP)"
            )) {
                stmt.setString(1, MODULE_ID);
                stmt.setInt(2, version);
                stmt.executeUpdate();
            }
        }
    }
}
