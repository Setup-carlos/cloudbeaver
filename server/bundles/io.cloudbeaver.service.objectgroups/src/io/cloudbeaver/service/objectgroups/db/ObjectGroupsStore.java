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

import io.cloudbeaver.service.objectgroups.RoutineRulesEngine;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.GroupRef;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.MatchKind;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.MemberState;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.NewGroupKey;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.PlannedAssignment;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RoutineEntry;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RuleDef;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RulePreview;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Transactional repository for REQ-004 routine groups stored in CloudBeaver's internal management database.
 * Uses ANSI-portable SQL across H2 and PostgreSQL and guards every write with a scope-level revision check.
 */
public class ObjectGroupsStore {

    public static final String ROOT_GROUP_ID = "root";
    public static final String UNGROUPED_NAME = "未分组";
    private static final String ROOT_NAME = "/";
    private static final int MAX_GROUP_NAME_LENGTH = 128;
    private static final int MAX_DESCRIPTION_LENGTH = 512;
    private static final int MAX_TREE_DEPTH = 64;
    private static final String SQLSTATE_UNIQUE_VIOLATION = "23505";

    private static final Log log = Log.getLog(ObjectGroupsStore.class);

    @FunctionalInterface
    public interface ConnectionSupplier {
        @NotNull Connection openConnection() throws SQLException;
    }

    public static class ObjectGroupConflictException extends DBException {
        public ObjectGroupConflictException(@NotNull String message) {
            super(message);
        }

        public ObjectGroupConflictException(@NotNull String message, @NotNull Throwable cause) {
            super(message, cause);
        }
    }

    public static class ObjectGroupAccessException extends DBException {
        public ObjectGroupAccessException(@NotNull String message) {
            super(message);
        }
    }

    public record ScopeKey(
        @NotNull String ownerId,
        @NotNull String projectId,
        @NotNull String connectionId,
        @NotNull String catalogName,
        @NotNull String schemaName
    ) {}

    public record GroupRecord(
        @NotNull String groupId,
        @NotNull String parentId,
        @NotNull String name,
        @Nullable String description,
        int sortOrder
    ) {}

    public record MemberRecord(
        @NotNull String objectId,
        @NotNull String groupId
    ) {}

    public record GroupCatalog(
        int revision,
        @NotNull List<GroupRecord> groups,
        @NotNull List<MemberRecord> members
    ) {}

    public record SaveGroupRequest(
        @Nullable String groupId,
        @NotNull String parentId,
        @NotNull String name,
        @Nullable String description,
        @Nullable Integer sortOrder,
        @NotNull List<String> objectIds,
        int expectedRevision
    ) {}

    public record MutationResult(
        @NotNull String groupId,
        int revision
    ) {}

    public record MoveResult(
        @NotNull String targetGroupId,
        int movedCount,
        int unchangedCount,
        int revision
    ) {}

    public record DissolvePreview(
        @NotNull String groupId,
        @NotNull String parentId,
        int directMemberCount,
        int directChildCount,
        @NotNull List<String> conflictingChildNames
    ) {}

    public record RuleRecord(
        @NotNull String ruleId,
        int priority,
        @NotNull String matchKind,
        @NotNull String pattern,
        @Nullable Integer segmentIndex,
        @NotNull String parentId,
        @Nullable String targetGroupId,
        boolean enabled
    ) {}

    public record SaveRuleRequest(
        @Nullable String ruleId,
        int priority,
        @NotNull String matchKind,
        @NotNull String pattern,
        @Nullable Integer segmentIndex,
        @NotNull String parentId,
        @Nullable String targetGroupId,
        boolean enabled,
        int expectedRevision
    ) {}

    public record RuleMutationResult(
        @NotNull String ruleId,
        int revision
    ) {}

    public record RulePreviewNewGroup(
        @NotNull String parentId,
        @NotNull String name
    ) {}

    public record RulePreviewAssignment(
        @NotNull String objectId,
        @Nullable String fromGroupId,
        @Nullable String toGroupId,
        @NotNull String toGroupName,
        @NotNull String parentId,
        @NotNull String ruleId,
        boolean createsGroup
    ) {}

    public record RulePreviewResult(
        int revision,
        @NotNull List<RulePreviewNewGroup> newGroups,
        @NotNull List<RulePreviewAssignment> assignments,
        int lockedCount,
        int unchangedCount,
        int unmatchedCount
    ) {}

    public record RuleApplyResult(
        int createdGroupCount,
        int assignedCount,
        int lockedCount,
        int unmatchedCount,
        int revision
    ) {}

    private final ConnectionSupplier connectionSupplier;

    public ObjectGroupsStore(@NotNull ConnectionSupplier connectionSupplier) {
        this.connectionSupplier = connectionSupplier;
    }

    @NotNull
    public GroupCatalog list(@NotNull ScopeKey scope, @NotNull Set<String> visibleObjectIds) throws DBException {
        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, true);
            if (scopeId == null) {
                return new GroupCatalog(0, List.of(), List.of());
            }
            int revision = readRevision(db, scopeId);
            List<GroupRecord> groups = new ArrayList<>();
            try (PreparedStatement stmt = db.prepareStatement("""
                SELECT GROUP_ID, PARENT_ID, NAME, DESCRIPTION, SORT_ORDER
                FROM {table_prefix}CB_OBJECT_GROUP
                WHERE SCOPE_ID = ? AND GROUP_ID <> ?
                ORDER BY SORT_ORDER, NAME, GROUP_ID
                """)) {
                stmt.setString(1, scopeId);
                stmt.setString(2, ROOT_GROUP_ID);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        groups.add(new GroupRecord(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getInt(5)
                        ));
                    }
                }
            }
            List<MemberRecord> members = new ArrayList<>();
            try (PreparedStatement stmt = db.prepareStatement("""
                SELECT OBJECT_ID, GROUP_ID
                FROM {table_prefix}CB_OBJECT_GROUP_MEMBER
                WHERE SCOPE_ID = ? AND GROUP_ID <> ?
                ORDER BY OBJECT_ID
                """)) {
                stmt.setString(1, scopeId);
                stmt.setString(2, ROOT_GROUP_ID);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        String objectId = rs.getString(1);
                        if (visibleObjectIds.contains(objectId)) {
                            members.add(new MemberRecord(objectId, rs.getString(2)));
                        }
                    }
                }
            }
            return new GroupCatalog(revision, groups, members);
        });
    }

    @NotNull
    public MutationResult saveGroup(
        @NotNull ScopeKey scope,
        @NotNull SaveGroupRequest request,
        @NotNull Set<String> visibleObjectIds
    ) throws DBException {
        String normalizedName = validateAndNormalizeName(request.name());
        String normalizedDescription = normalizeDescription(request.description());
        int sortOrder = request.sortOrder() == null ? 0 : request.sortOrder();
        String requestedParentId = request.parentId().isBlank() ? ROOT_GROUP_ID : request.parentId();
        boolean isCreate = request.groupId() == null || request.groupId().isBlank();
        if (!isCreate && ROOT_GROUP_ID.equals(request.groupId())) {
            throw new DBException("Root group cannot be modified");
        }

        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = isCreate ? findOrCreateScope(db, scope, request.expectedRevision()) : findScopeId(db, scope, true);
            if (scopeId == null) {
                throw new ObjectGroupConflictException("Group scope does not exist or revision is stale");
            }
            int nextRevision = bumpRevision(db, scopeId, request.expectedRevision());
            assertGroupExists(db, scopeId, requestedParentId);

            String groupId;
            if (isCreate) {
                groupId = UUID.randomUUID().toString();
                try {
                    executeUpdate(
                        db,
                        """
                        INSERT INTO {table_prefix}CB_OBJECT_GROUP
                            (SCOPE_ID, GROUP_ID, PARENT_ID, NAME, DESCRIPTION, SORT_ORDER)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """,
                        scopeId,
                        groupId,
                        requestedParentId,
                        normalizedName,
                        normalizedDescription,
                        sortOrder
                    );
                } catch (SQLException e) {
                    if (isUniqueViolation(e)) {
                        throw new ObjectGroupConflictException("A sibling group with the same name already exists", e);
                    }
                    throw e;
                }
                if (!request.objectIds().isEmpty()) {
                    assignMembers(db, scopeId, groupId, request.objectIds(), visibleObjectIds);
                }
            } else {
                groupId = request.groupId();
                assertNoCycle(db, scopeId, groupId, requestedParentId);
                try {
                    int updated = executeUpdate(
                        db,
                        """
                        UPDATE {table_prefix}CB_OBJECT_GROUP
                        SET PARENT_ID = ?, NAME = ?, DESCRIPTION = ?, SORT_ORDER = ?
                        WHERE SCOPE_ID = ? AND GROUP_ID = ? AND GROUP_ID <> ?
                        """,
                        requestedParentId,
                        normalizedName,
                        normalizedDescription,
                        sortOrder,
                        scopeId,
                        groupId,
                        ROOT_GROUP_ID
                    );
                    if (updated != 1) {
                        throw new DBException("Group not found: " + groupId);
                    }
                } catch (SQLException e) {
                    if (isUniqueViolation(e)) {
                        throw new ObjectGroupConflictException("A sibling group with the same name already exists", e);
                    }
                    throw e;
                }
            }
            return new MutationResult(groupId, nextRevision);
        });
    }

    @NotNull
    public MoveResult moveMembers(
        @NotNull ScopeKey scope,
        @Nullable String targetGroupId,
        @NotNull List<String> objectIds,
        int expectedRevision,
        @NotNull Set<String> visibleObjectIds
    ) throws DBException {
        if (objectIds.isEmpty()) {
            throw new DBException("Selection cannot be empty");
        }
        String resolvedTarget = targetGroupId == null || targetGroupId.isBlank() ? ROOT_GROUP_ID : targetGroupId;
        Set<String> uniqueObjects = new LinkedHashSet<>(objectIds);

        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, true);
            if (scopeId == null) {
                if (expectedRevision != 0) {
                    throw new ObjectGroupConflictException("Group scope does not exist or revision is stale");
                }
                if (ROOT_GROUP_ID.equals(resolvedTarget)) {
                    for (String objectId : uniqueObjects) {
                        assertVisible(objectId, visibleObjectIds);
                    }
                    return new MoveResult(ROOT_GROUP_ID, 0, uniqueObjects.size(), 0);
                }
                throw new DBException("Target group not found: " + resolvedTarget);
            }
            int nextRevision = bumpRevision(db, scopeId, expectedRevision);
            if (!ROOT_GROUP_ID.equals(resolvedTarget)) {
                assertGroupExists(db, scopeId, resolvedTarget);
            }
            int movedCount = assignMembers(db, scopeId, resolvedTarget, uniqueObjects, visibleObjectIds);
            return new MoveResult(resolvedTarget, movedCount, uniqueObjects.size() - movedCount, nextRevision);
        });
    }

    @NotNull
    public DissolvePreview previewDissolve(
        @NotNull ScopeKey scope,
        @NotNull String groupId,
        @NotNull Set<String> visibleObjectIds
    ) throws DBException {
        if (ROOT_GROUP_ID.equals(groupId)) {
            throw new DBException("Root group cannot be dissolved");
        }
        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, false);
            if (scopeId == null) {
                throw new DBException("Group not found: " + groupId);
            }
            String parentId = readParentId(db, scopeId, groupId);
            int visibleDirectMembers = 0;
            try (PreparedStatement stmt = db.prepareStatement("""
                SELECT OBJECT_ID FROM {table_prefix}CB_OBJECT_GROUP_MEMBER
                WHERE SCOPE_ID = ? AND GROUP_ID = ?
                """)) {
                stmt.setString(1, scopeId);
                stmt.setString(2, groupId);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        if (visibleObjectIds.contains(rs.getString(1))) {
                            visibleDirectMembers++;
                        }
                    }
                }
            }
            Set<String> parentSiblingNames = new HashSet<>();
            try (PreparedStatement stmt = db.prepareStatement("""
                SELECT NAME FROM {table_prefix}CB_OBJECT_GROUP
                WHERE SCOPE_ID = ? AND PARENT_ID = ? AND GROUP_ID <> ?
                """)) {
                stmt.setString(1, scopeId);
                stmt.setString(2, parentId);
                stmt.setString(3, groupId);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        parentSiblingNames.add(rs.getString(1));
                    }
                }
            }
            int directChildCount = 0;
            List<String> conflicts = new ArrayList<>();
            try (PreparedStatement stmt = db.prepareStatement("""
                SELECT NAME FROM {table_prefix}CB_OBJECT_GROUP
                WHERE SCOPE_ID = ? AND PARENT_ID = ?
                ORDER BY NAME
                """)) {
                stmt.setString(1, scopeId);
                stmt.setString(2, groupId);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        directChildCount++;
                        String childName = rs.getString(1);
                        if (parentSiblingNames.contains(childName)) {
                            conflicts.add(childName);
                        }
                    }
                }
            }
            return new DissolvePreview(groupId, parentId, visibleDirectMembers, directChildCount, conflicts);
        });
    }

    @NotNull
    public MutationResult dissolve(
        @NotNull ScopeKey scope,
        @NotNull String groupId,
        int expectedRevision,
        @NotNull Set<String> visibleObjectIds
    ) throws DBException {
        if (ROOT_GROUP_ID.equals(groupId)) {
            throw new DBException("Root group cannot be dissolved");
        }
        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, true);
            if (scopeId == null) {
                throw new ObjectGroupConflictException("Group scope does not exist or revision is stale");
            }
            int nextRevision = bumpRevision(db, scopeId, expectedRevision);
            String parentId = readParentId(db, scopeId, groupId);

            try (PreparedStatement stmt = db.prepareStatement("""
                SELECT OBJECT_ID FROM {table_prefix}CB_OBJECT_GROUP_MEMBER
                WHERE SCOPE_ID = ? AND GROUP_ID = ?
                """)) {
                stmt.setString(1, scopeId);
                stmt.setString(2, groupId);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        assertVisible(rs.getString(1), visibleObjectIds);
                    }
                }
            }

            // Release the outgoing group's name before promoting children so a same-named child can move up.
            // Leading slash is forbidden in user-supplied group names.
            executeUpdate(
                db,
                "UPDATE {table_prefix}CB_OBJECT_GROUP SET NAME = ? WHERE SCOPE_ID = ? AND GROUP_ID = ?",
                "/" + groupId,
                scopeId,
                groupId
            );
            if (ROOT_GROUP_ID.equals(parentId)) {
                executeUpdate(
                    db,
                    "DELETE FROM {table_prefix}CB_OBJECT_GROUP_MEMBER WHERE SCOPE_ID = ? AND GROUP_ID = ?",
                    scopeId,
                    groupId
                );
            } else {
                executeUpdate(
                    db,
                    "UPDATE {table_prefix}CB_OBJECT_GROUP_MEMBER SET GROUP_ID = ? WHERE SCOPE_ID = ? AND GROUP_ID = ?",
                    parentId,
                    scopeId,
                    groupId
                );
            }
            executeUpdate(
                db,
                "UPDATE {table_prefix}CB_OBJECT_GROUP_RULE SET ENABLED = 'N', TARGET_GROUP_ID = NULL WHERE SCOPE_ID = ? AND TARGET_GROUP_ID = ?",
                scopeId,
                groupId
            );
            try {
                executeUpdate(
                    db,
                    "UPDATE {table_prefix}CB_OBJECT_GROUP SET PARENT_ID = ? WHERE SCOPE_ID = ? AND PARENT_ID = ?",
                    parentId,
                    scopeId,
                    groupId
                );
            } catch (SQLException e) {
                if (isUniqueViolation(e)) {
                    throw new ObjectGroupConflictException("Dissolving this group causes sibling name conflicts", e);
                }
                throw e;
            }
            executeUpdate(
                db,
                "DELETE FROM {table_prefix}CB_OBJECT_GROUP WHERE SCOPE_ID = ? AND GROUP_ID = ?",
                scopeId,
                groupId
            );
            return new MutationResult(groupId, nextRevision);
        });
    }

    @NotNull
    public List<RuleRecord> listRules(@NotNull ScopeKey scope) throws DBException {
        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, false);
            if (scopeId == null) {
                return List.of();
            }
            return readRules(db, scopeId);
        });
    }

    @NotNull
    public RuleMutationResult saveRule(@NotNull ScopeKey scope, @NotNull SaveRuleRequest request) throws DBException {
        String matchKindRaw = request.matchKind().strip().toUpperCase();
        MatchKind matchKind;
        try {
            matchKind = MatchKind.valueOf(matchKindRaw);
        } catch (IllegalArgumentException e) {
            throw new DBException("Unsupported matchKind: " + request.matchKind());
        }
        String pattern = request.pattern();
        if (pattern.isEmpty() || pattern.length() > 256) {
            throw new DBException("Rule pattern length must be between 1 and 256");
        }
        String parentId = request.parentId().isBlank() ? ROOT_GROUP_ID : request.parentId();
        Integer segmentIndex = request.segmentIndex();
        String targetGroupId = request.targetGroupId() == null || request.targetGroupId().isBlank() ? null : request.targetGroupId();
        if (matchKind == MatchKind.PREFIX) {
            if (targetGroupId == null || ROOT_GROUP_ID.equals(targetGroupId)) {
                throw new DBException("PREFIX rule requires a non-root targetGroupId");
            }
            segmentIndex = null;
        } else {
            if (segmentIndex == null || segmentIndex < 1) {
                throw new DBException("SEGMENT rule requires segmentIndex >= 1");
            }
            targetGroupId = null;
        }
        boolean isCreate = request.ruleId() == null || request.ruleId().isBlank();
        final Integer resolvedSegmentIndex = segmentIndex;
        final String resolvedTargetGroupId = targetGroupId;

        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = isCreate ? findOrCreateScope(db, scope, request.expectedRevision()) : findScopeId(db, scope, true);
            if (scopeId == null) {
                throw new ObjectGroupConflictException("Group scope does not exist or revision is stale");
            }
            int nextRevision = bumpRevision(db, scopeId, request.expectedRevision());
            assertGroupExists(db, scopeId, parentId);
            if (resolvedTargetGroupId != null) {
                assertGroupExists(db, scopeId, resolvedTargetGroupId);
            }
            String enabledFlag = request.enabled() ? "Y" : "N";
            String ruleId;
            if (isCreate) {
                ruleId = UUID.randomUUID().toString();
                executeUpdate(
                    db,
                    """
                    INSERT INTO {table_prefix}CB_OBJECT_GROUP_RULE
                        (SCOPE_ID, RULE_ID, PRIORITY, MATCH_KIND, PATTERN, SEGMENT_INDEX, PARENT_ID, TARGET_GROUP_ID, ENABLED)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    scopeId,
                    ruleId,
                    request.priority(),
                    matchKind.name(),
                    pattern,
                    resolvedSegmentIndex,
                    parentId,
                    resolvedTargetGroupId,
                    enabledFlag
                );
            } else {
                ruleId = request.ruleId();
                int updated = executeUpdate(
                    db,
                    """
                    UPDATE {table_prefix}CB_OBJECT_GROUP_RULE
                    SET PRIORITY = ?, MATCH_KIND = ?, PATTERN = ?, SEGMENT_INDEX = ?, PARENT_ID = ?, TARGET_GROUP_ID = ?, ENABLED = ?
                    WHERE SCOPE_ID = ? AND RULE_ID = ?
                    """,
                    request.priority(),
                    matchKind.name(),
                    pattern,
                    resolvedSegmentIndex,
                    parentId,
                    resolvedTargetGroupId,
                    enabledFlag,
                    scopeId,
                    ruleId
                );
                if (updated != 1) {
                    throw new DBException("Rule not found: " + ruleId);
                }
            }
            return new RuleMutationResult(ruleId, nextRevision);
        });
    }

    @NotNull
    public MutationResult deleteRule(@NotNull ScopeKey scope, @NotNull String ruleId, int expectedRevision) throws DBException {
        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, true);
            if (scopeId == null) {
                throw new ObjectGroupConflictException("Group scope does not exist or revision is stale");
            }
            int nextRevision = bumpRevision(db, scopeId, expectedRevision);
            int deleted = executeUpdate(
                db,
                "DELETE FROM {table_prefix}CB_OBJECT_GROUP_RULE WHERE SCOPE_ID = ? AND RULE_ID = ?",
                scopeId,
                ruleId
            );
            if (deleted != 1) {
                throw new DBException("Rule not found: " + ruleId);
            }
            return new MutationResult(ruleId, nextRevision);
        });
    }

    @NotNull
    public RulePreviewResult previewRules(@NotNull ScopeKey scope, @NotNull List<RoutineEntry> routines) throws DBException {
        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, false);
            if (scopeId == null) {
                return new RulePreviewResult(0, List.of(), List.of(), 0, 0, routines.size());
            }
            int revision = readRevision(db, scopeId);
            RulePreview preview = computeRulePreview(db, scopeId, routines);
            return toPreviewResult(revision, preview);
        });
    }

    @NotNull
    public RuleApplyResult applyRules(
        @NotNull ScopeKey scope,
        @NotNull List<RoutineEntry> routines,
        int expectedRevision
    ) throws DBException {
        return withTransaction(db -> {
            assertActiveUser(db, scope.ownerId());
            String scopeId = findScopeId(db, scope, true);
            if (scopeId == null) {
                throw new ObjectGroupConflictException("Group scope does not exist or revision is stale");
            }
            int nextRevision = bumpRevision(db, scopeId, expectedRevision);
            RulePreview preview = computeRulePreview(db, scopeId, routines);

            Map<NewGroupKey, String> createdGroupIds = new HashMap<>();
            for (NewGroupKey newGroup : preview.newGroups()) {
                validateAndNormalizeName(newGroup.name());
                assertGroupExists(db, scopeId, newGroup.parentId());
                String newId = UUID.randomUUID().toString();
                try {
                    executeUpdate(
                        db,
                        """
                        INSERT INTO {table_prefix}CB_OBJECT_GROUP
                            (SCOPE_ID, GROUP_ID, PARENT_ID, NAME, DESCRIPTION, SORT_ORDER)
                        VALUES (?, ?, ?, ?, NULL, 0)
                        """,
                        scopeId,
                        newId,
                        newGroup.parentId(),
                        newGroup.name()
                    );
                } catch (SQLException e) {
                    if (isUniqueViolation(e)) {
                        throw new ObjectGroupConflictException("Concurrent group creation conflict for: " + newGroup.name(), e);
                    }
                    throw e;
                }
                createdGroupIds.put(newGroup, newId);
            }

            int assignedCount = 0;
            for (PlannedAssignment assignment : preview.assignments()) {
                String targetId = assignment.toGroupId();
                if (targetId == null) {
                    targetId = createdGroupIds.get(new NewGroupKey(assignment.parentId(), assignment.toGroupName()));
                }
                if (targetId == null) {
                    continue;
                }
                if (assignment.fromGroupId() == null) {
                    executeUpdate(
                        db,
                        """
                        INSERT INTO {table_prefix}CB_OBJECT_GROUP_MEMBER
                            (SCOPE_ID, OBJECT_ID, GROUP_ID, ASSIGN_TYPE, RULE_ID)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                        scopeId,
                        assignment.objectId(),
                        targetId,
                        RoutineRulesEngine.ASSIGN_AUTO,
                        assignment.ruleId()
                    );
                } else {
                    executeUpdate(
                        db,
                        """
                        UPDATE {table_prefix}CB_OBJECT_GROUP_MEMBER
                        SET GROUP_ID = ?, ASSIGN_TYPE = ?, RULE_ID = ?
                        WHERE SCOPE_ID = ? AND OBJECT_ID = ?
                        """,
                        targetId,
                        RoutineRulesEngine.ASSIGN_AUTO,
                        assignment.ruleId(),
                        scopeId,
                        assignment.objectId()
                    );
                }
                assignedCount++;
            }

            return new RuleApplyResult(
                createdGroupIds.size(),
                assignedCount,
                preview.lockedCount(),
                preview.unmatchedCount(),
                nextRevision
            );
        });
    }

    @NotNull
    private RulePreview computeRulePreview(
        @NotNull Connection db,
        @NotNull String scopeId,
        @NotNull List<RoutineEntry> routines
    ) throws SQLException {
        List<RuleDef> ruleDefs = readRules(db, scopeId).stream()
            .map(r -> new RuleDef(
                r.ruleId(),
                r.priority(),
                MatchKind.valueOf(r.matchKind()),
                r.pattern(),
                r.segmentIndex(),
                r.parentId(),
                r.targetGroupId(),
                r.enabled()
            ))
            .toList();

        List<GroupRef> groups = new ArrayList<>();
        try (PreparedStatement stmt = db.prepareStatement("""
            SELECT GROUP_ID, PARENT_ID, NAME
            FROM {table_prefix}CB_OBJECT_GROUP
            WHERE SCOPE_ID = ? AND GROUP_ID <> ?
            ORDER BY SORT_ORDER, NAME, GROUP_ID
            """)) {
            stmt.setString(1, scopeId);
            stmt.setString(2, ROOT_GROUP_ID);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    groups.add(new GroupRef(rs.getString(1), rs.getString(2), rs.getString(3)));
                }
            }
        }

        Map<String, MemberState> members = new HashMap<>();
        try (PreparedStatement stmt = db.prepareStatement("""
            SELECT OBJECT_ID, GROUP_ID, ASSIGN_TYPE, RULE_ID
            FROM {table_prefix}CB_OBJECT_GROUP_MEMBER
            WHERE SCOPE_ID = ?
            """)) {
            stmt.setString(1, scopeId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    members.put(
                        rs.getString(1),
                        new MemberState(rs.getString(2), rs.getString(3), rs.getString(4))
                    );
                }
            }
        }

        return RoutineRulesEngine.preview(ruleDefs, routines, groups, members);
    }

    @NotNull
    private static List<RuleRecord> readRules(@NotNull Connection db, @NotNull String scopeId) throws SQLException {
        List<RuleRecord> rules = new ArrayList<>();
        try (PreparedStatement stmt = db.prepareStatement("""
            SELECT RULE_ID, PRIORITY, MATCH_KIND, PATTERN, SEGMENT_INDEX, PARENT_ID, TARGET_GROUP_ID, ENABLED
            FROM {table_prefix}CB_OBJECT_GROUP_RULE
            WHERE SCOPE_ID = ?
            ORDER BY PRIORITY, RULE_ID
            """)) {
            stmt.setString(1, scopeId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    int segRaw = rs.getInt(5);
                    Integer segIndex = rs.wasNull() ? null : segRaw;
                    rules.add(new RuleRecord(
                        rs.getString(1),
                        rs.getInt(2),
                        rs.getString(3),
                        rs.getString(4),
                        segIndex,
                        rs.getString(6),
                        rs.getString(7),
                        "Y".equals(rs.getString(8))
                    ));
                }
            }
        }
        return rules;
    }

    @NotNull
    private static RulePreviewResult toPreviewResult(int revision, @NotNull RulePreview preview) {
        return new RulePreviewResult(
            revision,
            preview.newGroups().stream().map(g -> new RulePreviewNewGroup(g.parentId(), g.name())).toList(),
            preview.assignments().stream()
                .map(a -> new RulePreviewAssignment(
                    a.objectId(),
                    a.fromGroupId(),
                    a.toGroupId(),
                    a.toGroupName(),
                    a.parentId(),
                    a.ruleId(),
                    a.createsGroup()
                ))
                .toList(),
            preview.lockedCount(),
            preview.unchangedCount(),
            preview.unmatchedCount()
        );
    }

    @NotNull
    private String findOrCreateScope(@NotNull Connection db, @NotNull ScopeKey scope, int expectedRevision) throws DBException, SQLException {
        String existing = findScopeId(db, scope, true);
        if (existing != null) {
            return existing;
        }
        if (expectedRevision != 0) {
            throw new ObjectGroupConflictException("Group scope does not exist or revision is stale");
        }
        String scopeId = UUID.randomUUID().toString();
        try {
            executeUpdate(
                db,
                """
                INSERT INTO {table_prefix}CB_GROUP_SCOPE
                    (SCOPE_ID, OWNER_ID, PROJECT_ID, CONNECTION_ID, CATALOG_NAME, SCHEMA_NAME, REVISION)
                VALUES (?, ?, ?, ?, ?, ?, 0)
                """,
                scopeId,
                scope.ownerId(),
                scope.projectId(),
                scope.connectionId(),
                scope.catalogName(),
                scope.schemaName()
            );
        } catch (SQLException e) {
            if (isUniqueViolation(e)) {
                throw new ObjectGroupConflictException("Scope was concurrently initialized; please reload", e);
            }
            throw e;
        }
        executeUpdate(
            db,
            """
            INSERT INTO {table_prefix}CB_OBJECT_GROUP
                (SCOPE_ID, GROUP_ID, PARENT_ID, NAME, DESCRIPTION, SORT_ORDER)
            VALUES (?, ?, ?, ?, NULL, 0)
            """,
            scopeId,
            ROOT_GROUP_ID,
            ROOT_GROUP_ID,
            ROOT_NAME
        );
        return scopeId;
    }

    @Nullable
    private String findScopeId(@NotNull Connection db, @NotNull ScopeKey scope, boolean forUpdate) throws SQLException {
        String sql = """
            SELECT SCOPE_ID FROM {table_prefix}CB_GROUP_SCOPE
            WHERE OWNER_ID = ? AND PROJECT_ID = ? AND CONNECTION_ID = ?
                AND CATALOG_NAME = ? AND SCHEMA_NAME = ?
            """ + (forUpdate ? " FOR UPDATE" : "");
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            stmt.setString(1, scope.ownerId());
            stmt.setString(2, scope.projectId());
            stmt.setString(3, scope.connectionId());
            stmt.setString(4, scope.catalogName());
            stmt.setString(5, scope.schemaName());
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private int readRevision(@NotNull Connection db, @NotNull String scopeId) throws SQLException, DBException {
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT REVISION FROM {table_prefix}CB_GROUP_SCOPE WHERE SCOPE_ID = ?"
        )) {
            stmt.setString(1, scopeId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw new DBException("Scope vanished during read");
                }
                return rs.getInt(1);
            }
        }
    }

    private int bumpRevision(@NotNull Connection db, @NotNull String scopeId, int expectedRevision) throws SQLException, DBException {
        int updated = executeUpdate(
            db,
            "UPDATE {table_prefix}CB_GROUP_SCOPE SET REVISION = REVISION + 1 WHERE SCOPE_ID = ? AND REVISION = ?",
            scopeId,
            expectedRevision
        );
        if (updated != 1) {
            throw new ObjectGroupConflictException("Revision conflict; please reload and retry");
        }
        return expectedRevision + 1;
    }

    private void assertActiveUser(@NotNull Connection db, @NotNull String userId) throws SQLException, DBException {
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT IS_ACTIVE FROM {table_prefix}CB_USER WHERE USER_ID = ?"
        )) {
            stmt.setString(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next() || !"Y".equals(rs.getString(1))) {
                    throw new ObjectGroupAccessException("User is missing or inactive");
                }
            }
        }
    }

    private void assertGroupExists(@NotNull Connection db, @NotNull String scopeId, @NotNull String groupId) throws SQLException, DBException {
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT 1 FROM {table_prefix}CB_OBJECT_GROUP WHERE SCOPE_ID = ? AND GROUP_ID = ?"
        )) {
            stmt.setString(1, scopeId);
            stmt.setString(2, groupId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw new DBException("Group not found: " + groupId);
                }
            }
        }
    }

    @NotNull
    private String readParentId(@NotNull Connection db, @NotNull String scopeId, @NotNull String groupId) throws SQLException, DBException {
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT PARENT_ID FROM {table_prefix}CB_OBJECT_GROUP WHERE SCOPE_ID = ? AND GROUP_ID = ?"
        )) {
            stmt.setString(1, scopeId);
            stmt.setString(2, groupId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw new DBException("Group not found: " + groupId);
                }
                return rs.getString(1);
            }
        }
    }

    private void assertNoCycle(
        @NotNull Connection db,
        @NotNull String scopeId,
        @NotNull String groupId,
        @NotNull String newParentId
    ) throws SQLException, DBException {
        if (groupId.equals(newParentId)) {
            throw new ObjectGroupConflictException("Cannot move a group into itself");
        }
        Map<String, String> parents = new HashMap<>();
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT GROUP_ID, PARENT_ID FROM {table_prefix}CB_OBJECT_GROUP WHERE SCOPE_ID = ?"
        )) {
            stmt.setString(1, scopeId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    parents.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        String cursor = newParentId;
        int depth = 0;
        while (!ROOT_GROUP_ID.equals(cursor)) {
            if (groupId.equals(cursor)) {
                throw new ObjectGroupConflictException("Cannot move a group into its descendant");
            }
            String next = parents.get(cursor);
            if (next == null || ++depth > MAX_TREE_DEPTH) {
                throw new ObjectGroupConflictException("Invalid group hierarchy detected");
            }
            cursor = next;
        }
    }

    private int assignMembers(
        @NotNull Connection db,
        @NotNull String scopeId,
        @NotNull String targetGroupId,
        @NotNull Iterable<String> objectIds,
        @NotNull Set<String> visibleObjectIds
    ) throws SQLException, DBException {
        int movedCount = 0;
        for (String objectId : new LinkedHashSet<>(toList(objectIds))) {
            assertVisible(objectId, visibleObjectIds);
            String currentGroupId = readMemberGroupId(db, scopeId, objectId);
            if (ROOT_GROUP_ID.equals(targetGroupId)) {
                if (currentGroupId == null) {
                    executeUpdate(
                        db,
                        "INSERT INTO {table_prefix}CB_OBJECT_GROUP_MEMBER (SCOPE_ID, OBJECT_ID, GROUP_ID, ASSIGN_TYPE, RULE_ID) VALUES (?, ?, ?, 'EXCLUDED', NULL)",
                        scopeId,
                        objectId,
                        ROOT_GROUP_ID
                    );
                    movedCount++;
                } else if (!ROOT_GROUP_ID.equals(currentGroupId)) {
                    executeUpdate(
                        db,
                        "UPDATE {table_prefix}CB_OBJECT_GROUP_MEMBER SET GROUP_ID = ?, ASSIGN_TYPE = 'EXCLUDED', RULE_ID = NULL WHERE SCOPE_ID = ? AND OBJECT_ID = ?",
                        ROOT_GROUP_ID,
                        scopeId,
                        objectId
                    );
                    movedCount++;
                }
            } else if (currentGroupId == null) {
                executeUpdate(
                    db,
                    "INSERT INTO {table_prefix}CB_OBJECT_GROUP_MEMBER (SCOPE_ID, OBJECT_ID, GROUP_ID, ASSIGN_TYPE, RULE_ID) VALUES (?, ?, ?, 'MANUAL', NULL)",
                    scopeId,
                    objectId,
                    targetGroupId
                );
                movedCount++;
            } else if (!targetGroupId.equals(currentGroupId)) {
                executeUpdate(
                    db,
                    "UPDATE {table_prefix}CB_OBJECT_GROUP_MEMBER SET GROUP_ID = ?, ASSIGN_TYPE = 'MANUAL', RULE_ID = NULL WHERE SCOPE_ID = ? AND OBJECT_ID = ?",
                    targetGroupId,
                    scopeId,
                    objectId
                );
                movedCount++;
            }
        }
        return movedCount;
    }

    @Nullable
    private String readMemberGroupId(@NotNull Connection db, @NotNull String scopeId, @NotNull String objectId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT GROUP_ID FROM {table_prefix}CB_OBJECT_GROUP_MEMBER WHERE SCOPE_ID = ? AND OBJECT_ID = ?"
        )) {
            stmt.setString(1, scopeId);
            stmt.setString(2, objectId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private void assertVisible(@NotNull String objectId, @NotNull Set<String> visibleObjectIds) throws ObjectGroupAccessException {
        if (!visibleObjectIds.contains(objectId)) {
            throw new ObjectGroupAccessException("Object is missing or not accessible");
        }
    }

    @NotNull
    private static String validateAndNormalizeName(@NotNull String rawName) throws DBException {
        String name = rawName.strip();
        if (name.isEmpty()) {
            throw new DBException("Group name cannot be empty");
        }
        if (name.length() > MAX_GROUP_NAME_LENGTH) {
            throw new DBException("Group name exceeds maximum length of " + MAX_GROUP_NAME_LENGTH);
        }
        if (name.contains("/")) {
            throw new DBException("Group name cannot contain '/'");
        }
        if (UNGROUPED_NAME.equals(name) || ROOT_GROUP_ID.equalsIgnoreCase(name)) {
            throw new DBException("Group name is reserved: " + name);
        }
        return name;
    }

    @Nullable
    private static String normalizeDescription(@Nullable String rawDescription) throws DBException {
        if (rawDescription == null) {
            return null;
        }
        String trimmed = rawDescription.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw new DBException("Group description exceeds maximum length of " + MAX_DESCRIPTION_LENGTH);
        }
        return trimmed;
    }

    private static boolean isUniqueViolation(@NotNull SQLException error) {
        SQLException current = error;
        while (current != null) {
            if (SQLSTATE_UNIQUE_VIOLATION.equals(current.getSQLState())) {
                return true;
            }
            current = current.getNextException();
        }
        return false;
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(@NotNull Connection connection) throws DBException, SQLException;
    }

    private <T> T withTransaction(@NotNull SqlWork<T> work) throws DBException {
        try (Connection db = connectionSupplier.openConnection()) {
            boolean originalAutoCommit = db.getAutoCommit();
            db.setAutoCommit(false);
            try {
                T result = work.run(db);
                db.commit();
                return result;
            } catch (DBException | SQLException | RuntimeException error) {
                try {
                    db.rollback();
                } catch (SQLException rollbackError) {
                    log.warn("Failed to roll back object groups transaction", rollbackError);
                }
                if (error instanceof DBException dbException) {
                    throw dbException;
                }
                if (error instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                throw new DBException("Object groups database operation failed", error);
            } finally {
                try {
                    db.setAutoCommit(originalAutoCommit);
                } catch (SQLException resetError) {
                    log.warn("Failed to restore auto-commit state", resetError);
                }
            }
        } catch (SQLException error) {
            throw new DBException("Object groups database connection error", error);
        }
    }

    private static int executeUpdate(@NotNull Connection db, @NotNull String sql, @NotNull Object... values) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) {
                stmt.setObject(index + 1, values[index]);
            }
            return stmt.executeUpdate();
        }
    }

    @NotNull
    private static <T> List<T> toList(@NotNull Iterable<T> items) {
        if (items instanceof List<T> list) {
            return list;
        }
        List<T> result = new ArrayList<>();
        items.forEach(result::add);
        return result;
    }
}
