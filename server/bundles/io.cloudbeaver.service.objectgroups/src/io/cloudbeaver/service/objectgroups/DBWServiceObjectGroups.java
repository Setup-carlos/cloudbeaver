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

import io.cloudbeaver.DBWConstants;
import io.cloudbeaver.DBWebException;
import io.cloudbeaver.WebAction;
import io.cloudbeaver.model.session.WebSession;
import io.cloudbeaver.service.DBWService;
import io.cloudbeaver.service.objectgroups.RoutineExportBuilder.ManifestEntry;
import io.cloudbeaver.service.objectgroups.RoutineKeyResolver.RoutineInfo;
import io.cloudbeaver.service.objectgroups.RoutineStaticValidator.ValidationResult;
import io.cloudbeaver.service.objectgroups.RoutineStaticValidator.ValidationSummary;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.DissolvePreview;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.GroupCatalog;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MoveResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.MutationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleApplyResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleMutationResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RulePreviewResult;
import io.cloudbeaver.service.objectgroups.db.ObjectGroupsStore.RuleRecord;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;

/**
 * Web service API for REQ-004 routine business groups.
 */
public interface DBWServiceObjectGroups extends DBWService {

    record ExportPayload(
        @NotNull String format,
        @NotNull String fileName,
        @NotNull String contentBase64,
        int succeededCount,
        int failedCount,
        @NotNull List<ManifestEntry> manifest
    ) {}

    record ValidationReport(
        @NotNull String checkLevel,
        @NotNull ValidationSummary summary,
        @NotNull List<ValidationResult> results
    ) {}

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    GroupCatalog listGroups(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    List<RoutineInfo> listRoutines(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    DissolvePreview previewDissolve(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    MutationResult saveGroup(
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
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    MoveResult moveMembers(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String targetGroupId,
        @NotNull List<String> objectIds,
        int expectedRevision
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    MutationResult dissolveGroup(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId,
        int expectedRevision
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    List<RuleRecord> listRules(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    RuleMutationResult saveRule(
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
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    MutationResult deleteRule(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String ruleId,
        int expectedRevision
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    RulePreviewResult previewRules(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    RuleApplyResult applyRules(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        int expectedRevision
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    ExportPayload exportRoutines(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId,
        @Nullable Boolean recursive,
        @NotNull String format
    ) throws DBWebException;

    @NotNull
    @WebAction(authRequired = true, requirePermissions = DBWConstants.PERMISSION_READ_CONNECTION_METADATA)
    ValidationReport validateRoutines(
        @NotNull WebSession webSession,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName,
        @NotNull String groupId,
        @Nullable Boolean recursive
    ) throws DBWebException;
}
