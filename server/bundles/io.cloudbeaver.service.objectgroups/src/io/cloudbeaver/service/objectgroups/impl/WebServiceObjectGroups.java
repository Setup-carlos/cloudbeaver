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
import io.cloudbeaver.service.objectgroups.RoutineExportBuilder;
import io.cloudbeaver.service.objectgroups.RoutineExportBuilder.ExportBundle;
import io.cloudbeaver.service.objectgroups.RoutineExportBuilder.ExportSource;
import io.cloudbeaver.service.objectgroups.RoutineExportBuilder.ManifestEntry;
import io.cloudbeaver.service.objectgroups.RoutineKeyResolver;
import io.cloudbeaver.service.objectgroups.RoutineKeyResolver.RoutineDefinitionResult;
import io.cloudbeaver.service.objectgroups.RoutineKeyResolver.RoutineInfo;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RoutineEntry;
import io.cloudbeaver.service.objectgroups.RoutineStaticValidator;
import io.cloudbeaver.service.objectgroups.RoutineStaticValidator.ValidationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsSchemaVersionManager;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.DissolvePreview;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.GroupCatalog;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.GroupRecord;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MemberRecord;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MoveResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MutationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ObjectGroupAccessException;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ObjectGroupConflictException;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleApplyResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleMutationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RulePreviewResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleRecord;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.SaveGroupRequest;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.SaveRuleRequest;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.ScopeKey;
import io.cloudbeaver.service.security.EmbeddedSecurityControllerFactory;
import io.cloudbeaver.service.security.db.CBDatabase;
import io.cloudbeaver.utils.WebDataSourceUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    @NotNull
    @Override
    public List<RuleRecord> listRules(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        return execute(() -> ctx.store().listRules(ctx.scope()));
    }

    @NotNull
    @Override
    public RuleMutationResult saveRule(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @Nullable String ruleId,
        int priority,
        @NotNull String matchKind,
        @NotNull String pattern,
        @Nullable Integer segmentIndex,
        @NotNull String parentId,
        @Nullable String targetGroupId,
        boolean enabled,
        int expectedRevision
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        SaveRuleRequest request = new SaveRuleRequest(
            ruleId,
            priority,
            matchKind,
            pattern,
            segmentIndex,
            parentId,
            targetGroupId,
            enabled,
            expectedRevision
        );
        return execute(() -> ctx.store().saveRule(ctx.scope(), request));
    }

    @NotNull
    @Override
    public MutationResult deleteRule(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String ruleId,
        int expectedRevision
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        return execute(() -> ctx.store().deleteRule(ctx.scope(), ruleId, expectedRevision));
    }

    @NotNull
    @Override
    public RulePreviewResult previewRules(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        List<RoutineEntry> entries = toRoutineEntries(ctx.routines());
        return execute(() -> ctx.store().previewRules(ctx.scope(), entries));
    }

    @NotNull
    @Override
    public RuleApplyResult applyRules(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        int expectedRevision
    ) throws DBWebException {
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        List<RoutineEntry> entries = toRoutineEntries(ctx.routines());
        return execute(() -> ctx.store().applyRules(ctx.scope(), entries, expectedRevision));
    }

    @NotNull
    @Override
    public ExportPayload exportRoutines(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId,
        @Nullable Boolean recursive,
        @NotNull String format
    ) throws DBWebException {
        String normalizedFormat = format.strip().toUpperCase(Locale.ROOT);
        if (!"ZIP".equals(normalizedFormat) && !"SQL".equals(normalizedFormat)) {
            throw new DBWebException("Unsupported export format: " + format);
        }
        boolean includeDescendants = recursive == null || recursive;
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        GroupCatalog catalog = execute(() -> ctx.store().list(ctx.scope(), ctx.visibleObjectIds()));
        Map<String, String> groupPaths = buildGroupPaths(catalog.groups());
        Map<String, String> memberGroupById = new HashMap<>(catalog.members().size());
        for (MemberRecord member : catalog.members()) {
            memberGroupById.put(member.objectId(), member.groupId());
        }

        Set<String> includedGroups = resolveIncludedGroups(groupId, includeDescendants, catalog.groups());
        List<RoutineInfo> selectedRoutines = new ArrayList<>();
        Set<String> targetObjectIds = new LinkedHashSet<>();
        for (RoutineInfo routine : ctx.routines()) {
            String assigned = memberGroupById.get(routine.objectId());
            boolean include = "all".equals(groupId)
                || (ObjectGroupsStore.ROOT_GROUP_ID.equals(groupId) && assigned == null)
                || (assigned != null && includedGroups.contains(assigned));
            if (include) {
                selectedRoutines.add(routine);
                targetObjectIds.add(routine.objectId());
            }
        }

        WebConnectionInfo connectionInfo = resolveConnection(webSession, projectId, connectionId);
        Map<String, RoutineDefinitionResult> defs = RoutineKeyResolver.readRoutineDefinitions(
            webSession.getProgressMonitor(),
            connectionInfo,
            catalogName,
            schemaName,
            targetObjectIds
        );

        List<ExportSource> sources = new ArrayList<>(selectedRoutines.size());
        for (RoutineInfo routine : selectedRoutines) {
            String assigned = memberGroupById.get(routine.objectId());
            String path = assigned == null ? "ungrouped" : groupPaths.getOrDefault(assigned, "ungrouped");
            RoutineDefinitionResult def = defs.get(routine.objectId());
            sources.add(new ExportSource(
                routine.objectId(),
                path,
                routine.objectType(),
                routine.name(),
                routine.displaySignature(),
                def == null ? null : def.definition(),
                def == null ? "Definition unavailable" : def.error()
            ));
        }

        String safeSchema = RoutineExportBuilder.sanitizePathSegment(schemaName);
        if ("ZIP".equals(normalizedFormat)) {
            try {
                ExportBundle bundle = RoutineExportBuilder.buildZip(sources);
                return new ExportPayload(
                    "ZIP",
                    safeSchema + "_routines.zip",
                    Base64.getEncoder().encodeToString(bundle.zipBytes()),
                    bundle.succeededCount(),
                    bundle.failedCount(),
                    bundle.manifest()
                );
            } catch (IOException e) {
                throw new DBWebException("Failed to build export archive", e);
            }
        }

        String merged = RoutineExportBuilder.buildMergedSql(sources);
        int succeeded = 0;
        int failed = 0;
        List<ManifestEntry> manifest = new ArrayList<>(sources.size());
        for (ExportSource src : sources) {
            if (src.error() != null || src.definition() == null || src.definition().isBlank()) {
                failed++;
                manifest.add(new ManifestEntry(src.objectId(), src.groupPath() + "/" + src.name() + ".sql", "FAILED", src.error()));
            } else {
                succeeded++;
                manifest.add(new ManifestEntry(src.objectId(), src.groupPath() + "/" + src.name() + ".sql", "OK", null));
            }
        }
        return new ExportPayload(
            "SQL",
            safeSchema + "_routines.sql",
            Base64.getEncoder().encodeToString(merged.getBytes(StandardCharsets.UTF_8)),
            succeeded,
            failed,
            manifest
        );
    }

    @NotNull
    @Override
    public ValidationReport validateRoutines(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId,
        @Nullable Boolean recursive
    ) throws DBWebException {
        boolean includeDescendants = recursive == null || recursive;
        ResolvedContext ctx = resolveContext(webSession, projectId, connectionId, catalogName, schemaName);
        GroupCatalog catalog = execute(() -> ctx.store().list(ctx.scope(), ctx.visibleObjectIds()));
        Map<String, String> memberGroupById = new HashMap<>(catalog.members().size());
        for (MemberRecord member : catalog.members()) {
            memberGroupById.put(member.objectId(), member.groupId());
        }
        Set<String> includedGroups = resolveIncludedGroups(groupId, includeDescendants, catalog.groups());
        Set<String> targetObjectIds = new LinkedHashSet<>();
        for (RoutineInfo routine : ctx.routines()) {
            String assigned = memberGroupById.get(routine.objectId());
            boolean include = "all".equals(groupId)
                || (ObjectGroupsStore.ROOT_GROUP_ID.equals(groupId) && assigned == null)
                || (assigned != null && includedGroups.contains(assigned));
            if (include) {
                targetObjectIds.add(routine.objectId());
            }
        }
        WebConnectionInfo connectionInfo = resolveConnection(webSession, projectId, connectionId);
        Map<String, RoutineDefinitionResult> defs = RoutineKeyResolver.readRoutineDefinitions(
            webSession.getProgressMonitor(),
            connectionInfo,
            catalogName,
            schemaName,
            targetObjectIds
        );
        List<ValidationResult> results = new ArrayList<>(targetObjectIds.size());
        for (String objectId : targetObjectIds) {
            RoutineDefinitionResult def = defs.get(objectId);
            results.add(RoutineStaticValidator.validate(
                objectId,
                def == null ? "unknown" : def.language(),
                def == null ? null : def.definition(),
                def == null ? "Definition unavailable" : def.error()
            ));
        }
        return new ValidationReport(
            RoutineStaticValidator.CHECK_LEVEL,
            RoutineStaticValidator.summarize(results),
            results
        );
    }

    private record ResolvedContext(
        @NotNull ObjectGroupsStore store,
        @NotNull ScopeKey scope,
        @NotNull List<RoutineInfo> routines,
        @NotNull Set<String> visibleObjectIds
    ) {}

    @NotNull
    private static List<RoutineEntry> toRoutineEntries(@NotNull List<RoutineInfo> routines) {
        return routines.stream()
            .map(r -> new RoutineEntry(r.objectId(), r.objectType(), r.name()))
            .toList();
    }

    @NotNull
    private static Map<String, String> buildGroupPaths(@NotNull List<GroupRecord> groups) {
        Map<String, GroupRecord> byId = new HashMap<>(groups.size());
        for (GroupRecord g : groups) {
            byId.put(g.groupId(), g);
        }
        Map<String, String> paths = new HashMap<>(groups.size());
        for (GroupRecord g : groups) {
            List<String> parts = new ArrayList<>();
            GroupRecord cursor = g;
            int guard = 0;
            while (cursor != null && guard++ < 64) {
                parts.add(0, cursor.name());
                if (ObjectGroupsStore.ROOT_GROUP_ID.equals(cursor.parentId())) {
                    break;
                }
                cursor = byId.get(cursor.parentId());
            }
            paths.put(g.groupId(), String.join("/", parts));
        }
        return paths;
    }

    @NotNull
    private static Set<String> resolveIncludedGroups(
        @NotNull String groupId,
        boolean recursive,
        @NotNull List<GroupRecord> groups
    ) {
        Set<String> included = new HashSet<>();
        if ("all".equals(groupId) || ObjectGroupsStore.ROOT_GROUP_ID.equals(groupId)) {
            return included;
        }
        included.add(groupId);
        if (!recursive) {
            return included;
        }
        Map<String, List<String>> children = new HashMap<>();
        for (GroupRecord g : groups) {
            children.computeIfAbsent(g.parentId(), k -> new ArrayList<>()).add(g.groupId());
        }
        Deque<String> queue = new ArrayDeque<>();
        queue.add(groupId);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String childId : children.getOrDefault(current, List.of())) {
                if (included.add(childId)) {
                    queue.add(childId);
                }
            }
        }
        return included;
    }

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
        return new ResolvedContext(new ObjectGroupsStore(database::openConnection), scope, routines, visibleIds);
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
