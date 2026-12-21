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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Deterministic rule matcher for REQ-004 V1.1 automatic routine grouping.
 * Supports case-sensitive prefix matching and 1-based delimiter segment extraction.
 * Never overrides MANUAL or EXCLUDED member assignments.
 */
public final class RoutineRulesEngine {

    public static final String ASSIGN_MANUAL = "MANUAL";
    public static final String ASSIGN_AUTO = "AUTO";
    public static final String ASSIGN_EXCLUDED = "EXCLUDED";

    public enum MatchKind {
        PREFIX,
        SEGMENT
    }

    public record RuleDef(
        @NotNull String ruleId,
        int priority,
        @NotNull MatchKind matchKind,
        @NotNull String pattern,
        @Nullable Integer segmentIndex,
        @NotNull String parentId,
        @Nullable String targetGroupId,
        boolean enabled
    ) {}

    public record RoutineEntry(
        @NotNull String objectId,
        @NotNull String objectType,
        @NotNull String name
    ) {}

    public record GroupRef(
        @NotNull String groupId,
        @NotNull String parentId,
        @NotNull String name
    ) {}

    public record MemberState(
        @NotNull String groupId,
        @NotNull String assignType,
        @Nullable String ruleId
    ) {}

    public record NewGroupKey(
        @NotNull String parentId,
        @NotNull String name
    ) {}

    public record PlannedAssignment(
        @NotNull String objectId,
        @Nullable String fromGroupId,
        @Nullable String toGroupId,
        @NotNull String toGroupName,
        @NotNull String parentId,
        @NotNull String ruleId,
        boolean createsGroup
    ) {}

    public record RulePreview(
        @NotNull List<NewGroupKey> newGroups,
        @NotNull List<PlannedAssignment> assignments,
        int lockedCount,
        int unchangedCount,
        int unmatchedCount
    ) {}

    private RoutineRulesEngine() {
    }

    /**
     * Evaluates a single rule against a routine name.
     * Returns the extracted group name for SEGMENT rules, or empty string for a matching PREFIX rule,
     * or null when the rule does not match.
     */
    @Nullable
    public static String match(@NotNull RuleDef rule, @NotNull String routineName) {
        if (!rule.enabled() || rule.pattern().isEmpty()) {
            return null;
        }
        return switch (rule.matchKind()) {
            case PREFIX -> routineName.startsWith(rule.pattern()) ? "" : null;
            case SEGMENT -> {
                Integer idx = rule.segmentIndex();
                if (idx == null || idx < 1) {
                    yield null;
                }
                String[] parts = routineName.split(Pattern.quote(rule.pattern()), -1);
                if (idx > parts.length) {
                    yield null;
                }
                String candidate = parts[idx - 1].strip();
                if (candidate.isEmpty() || candidate.contains("/")) {
                    yield null;
                }
                yield candidate;
            }
        };
    }

    @NotNull
    public static RulePreview preview(
        @NotNull List<RuleDef> rules,
        @NotNull List<RoutineEntry> routines,
        @NotNull List<GroupRef> existingGroups,
        @NotNull Map<String, MemberState> existingMembers
    ) {
        List<RuleDef> sortedRules = rules.stream()
            .filter(RuleDef::enabled)
            .sorted(Comparator.comparingInt(RuleDef::priority).thenComparing(RuleDef::ruleId))
            .toList();

        Map<String, GroupRef> groupById = new HashMap<>(existingGroups.size());
        Map<NewGroupKey, GroupRef> groupByParentAndName = new HashMap<>(existingGroups.size());
        for (GroupRef group : existingGroups) {
            groupById.put(group.groupId(), group);
            groupByParentAndName.put(new NewGroupKey(group.parentId(), group.name()), group);
        }

        List<RoutineEntry> sortedRoutines = routines.stream()
            .sorted(Comparator.comparing(RoutineEntry::objectType).thenComparing(RoutineEntry::name).thenComparing(RoutineEntry::objectId))
            .toList();

        Map<NewGroupKey, NewGroupKey> newGroups = new LinkedHashMap<>();
        List<PlannedAssignment> assignments = new ArrayList<>();
        int lockedCount = 0;
        int unchangedCount = 0;
        int unmatchedCount = 0;

        for (RoutineEntry routine : sortedRoutines) {
            MemberState current = existingMembers.get(routine.objectId());
            if (current != null && (ASSIGN_MANUAL.equals(current.assignType()) || ASSIGN_EXCLUDED.equals(current.assignType()))) {
                lockedCount++;
                continue;
            }

            boolean matched = false;
            for (RuleDef rule : sortedRules) {
                String result = match(rule, routine.name());
                if (result == null) {
                    continue;
                }

                String targetGroupId = null;
                String targetGroupName;
                String parentId;
                boolean createsGroup = false;

                if (rule.matchKind() == MatchKind.PREFIX) {
                    if (rule.targetGroupId() == null) {
                        continue;
                    }
                    GroupRef existingTarget = groupById.get(rule.targetGroupId());
                    if (existingTarget == null) {
                        continue;
                    }
                    targetGroupId = existingTarget.groupId();
                    targetGroupName = existingTarget.name();
                    parentId = existingTarget.parentId();
                } else {
                    parentId = rule.parentId();
                    targetGroupName = result;
                    NewGroupKey key = new NewGroupKey(parentId, targetGroupName);
                    GroupRef existingTarget = groupByParentAndName.get(key);
                    if (existingTarget != null) {
                        targetGroupId = existingTarget.groupId();
                    } else {
                        createsGroup = true;
                        newGroups.putIfAbsent(key, key);
                    }
                }

                matched = true;
                String fromGroupId = current == null ? null : current.groupId();
                if (targetGroupId != null && targetGroupId.equals(fromGroupId)) {
                    unchangedCount++;
                } else {
                    assignments.add(new PlannedAssignment(
                        routine.objectId(),
                        fromGroupId,
                        targetGroupId,
                        targetGroupName,
                        parentId,
                        rule.ruleId(),
                        createsGroup
                    ));
                }
                break;
            }

            if (!matched) {
                unmatchedCount++;
            }
        }

        return new RulePreview(
            List.copyOf(newGroups.values()),
            assignments,
            lockedCount,
            unchangedCount,
            unmatchedCount
        );
    }
}
