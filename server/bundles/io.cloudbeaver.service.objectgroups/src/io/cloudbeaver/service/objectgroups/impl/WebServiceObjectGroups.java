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
package io.cloudbeaver.service.objectgroups.impl;

import io.cloudbeaver.DBWebException;
import io.cloudbeaver.DBWebExceptionAccessDenied;
import io.cloudbeaver.model.WebConnectionInfo;
import io.cloudbeaver.model.session.WebSession;
import io.cloudbeaver.service.objectgroups.DBWServiceObjectGroups;
import io.cloudbeaver.service.objectgroups.RoutineKeyResolver;
import io.cloudbeaver.service.objectgroups.RoutineKeyResolver.RoutineInfo;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsSchemaVersionManager;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.DissolvePreview;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.GroupCatalog;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MoveResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MutationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ObjectGroupAccessException;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ObjectGroupConflictException;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.SaveGroupRequest;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ScopeKey;
import io.cloudbeaver.service.security.EmbeddedSecurityControllerFactory;
import io.cloudbeaver.service.security.db.CBDatabase;
import io.cloudbeaver.utils.WebDataSourceUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Default implementation of {@link DBWServiceObjectGroups} backed by the internal CBDatabase.
 */
public class WebServiceObjectGroups implements DBWServiceObjectGroups {

    public static final String ERROR_CODE_CONFLICT = "OBJECT_GROUP_CONFLICT";

    @NotNull
    @Override
    public GroupCatalog listGroups(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        return execute(() -> ctx.store().list(ctx.scope(), ctx.visibleObjectIds()));
    }

    @NotNull
    @Override
    public List<RoutineInfo> listRoutines(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException {
        requireOwnerId(webSession);
        WebConnectionInfo connectionInfo = resolveConnection(webSession, projectId, connectionId);
        return RoutineKeyResolver.listRoutines(webSession.getProgressMonitor(), connectionInfo, catalogName, schemaName);
    }

    @NotNull
    @Override
    public DissolvePreview previewDissolve(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        return execute(() -> ctx.store().previewDissolve(ctx.scope(), groupId, ctx.visibleObjectIds()));
    }

    @NotNull
    @Override
    public MutationResult saveGroup(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @Nullable String groupId,
        @NotNull String parentId,
        @NotNull String name,
        @Nullable String description,
        @Nullable Integer sortOrder,
        @Nullable List<String> objectIds,
        int expectedRevision
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        SaveGroupRequest request = new SaveGroupRequest(
            groupId,
            parentId,
            name,
            description,
            sortOrder,
            objectIds == null ? List.of() : objectIds,
            expectedRevision
        );
        return execute(() -> ctx.store().saveGroup(ctx.scope(), request, ctx.visibleObjectIds()));
    }

    @NotNull
    @Override
    public MoveResult moveMembers(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String targetGroupId,
        @NotNull List<String> objectIds,
        int expectedRevision
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        return execute(() -> ctx.store().moveMembers(ctx.scope(), targetGroupId, objectIds, expectedRevision, ctx.visibleObjectIds()));
    }

    @NotNull
    @Override
    public MutationResult dissolveGroup(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId,
        int expectedRevision
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        return execute(() -> ctx.store().dissolve(ctx.scope(), groupId, expectedRevision, ctx.visibleObjectIds()));
    }

    private record ResolvedContext(
        @NotNull ObjectGroupsStore store,
        @NotNull ScopeKey scope,
        @NotNull Set<String> visibleObjectIds
    ) {}

    @NotNull
    private ResolvedContext resolveContext(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException {
        String ownerId = requireOwnerId(webSession);
        WebConnectionInfo connectionInfo = resolveConnection(webSession, projectId, connectionId);
        CBDatabase database = EmbeddedSecurityControllerFactory.getDbInstance();
        if (database == null) {
            throw new DBWebException("Internal management database is not initialized");
        }
        try {
            ObjectGroupsSchemaVersionManager.ensureMigrated(webSession.getProgressMonitor(), database);
        } catch (DBException e) {
            throw new DBWebException("Failed to initialize object groups storage", e);
        }
        // Resolve live visible routines outside the internal DB transaction so remote metadata reads never hold locks.
        List<RoutineInfo> routines = RoutineKeyResolver.listRoutines(
            webSession.getProgressMonitor(),
            connectionInfo,
            catalogName,
            schemaName
        );
        Set<String> visibleIds = new LinkedHashSet<>(routines.size());
        for (RoutineInfo routine : routines) {
            visibleIds.add(routine.objectId());
        }
        ScopeKey scope = new ScopeKey(ownerId, projectId, connectionInfo.getId(), catalogName, schemaName);
        return new ResolvedContext(new ObjectGroupsStore(database::openConnection), scope, visibleIds);
    }

    @NotNull
    private static String requireOwnerId(@NotNull WebSession webSession) throws DBWebException {
        if (!webSession.isAuthorizedInSecurityManager()) {
            throw new DBWebExceptionAccessDenied("Authentication is required for object groups");
        }
        String userId = webSession.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new DBWebExceptionAccessDenied("Authenticated user identifier is missing");
        }
        return userId;
    }

    @NotNull
    private static WebConnectionInfo resolveConnection(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId
    ) throws DBWebException {
        webSession.getAccessibleProjectById(projectId);
        return WebDataSourceUtils.getWebConnectionInfo(webSession, projectId, connectionId);
    }

    @FunctionalInterface
    private interface StoreAction<T> {
        T run() throws DBException;
    }

    @NotNull
    private static <T> T execute(@NotNull StoreAction<T> action) throws DBWebException {
        try {
            return action.run();
        } catch (ObjectGroupConflictException e) {
            throw new DBWebException(e.getMessage(), ERROR_CODE_CONFLICT, e);
        } catch (ObjectGroupAccessException e) {
            throw new DBWebExceptionAccessDenied(e.getMessage());
        } catch (DBException e) {
            throw new DBWebException(e.getMessage(), e);
        }
    }
}
