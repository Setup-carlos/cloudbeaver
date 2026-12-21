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

import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.GroupRef;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.MatchKind;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.MemberState;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.NewGroupKey;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RoutineEntry;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RuleDef;
import io.cloudbeaver.service.objectgroups.RoutineRulesEngine.RulePreview;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

public class RoutineRulesEngineTest {

    @Test
    public void matchRespectsCaseSensitivityAndOneBasedSegments() {
        RuleDef prefix = new RuleDef("r1", 10, MatchKind.PREFIX, "fn_dwd_", null, "root", "g-dwd", true);
        RuleDef seg2 = new RuleDef("r2", 20, MatchKind.SEGMENT, "_", 2, "root", null, true);
        RuleDef seg5 = new RuleDef("r3", 30, MatchKind.SEGMENT, "_", 5, "root", null, true);
        RuleDef disabled = new RuleDef("r4", 1, MatchKind.PREFIX, "fn_", null, "root", "g-other", false);

        Assertions.assertEquals("", RoutineRulesEngine.match(prefix, "fn_dwd_customer"));
        Assertions.assertNull(RoutineRulesEngine.match(prefix, "FN_DWD_customer"));
        Assertions.assertEquals("dwd", RoutineRulesEngine.match(seg2, "fn_dwd_customer"));
        Assertions.assertNull(RoutineRulesEngine.match(seg5, "fn_dwd_customer"));
        Assertions.assertNull(RoutineRulesEngine.match(seg2, "fn__empty"));
        Assertions.assertNull(RoutineRulesEngine.match(disabled, "fn_dwd_customer"));
    }

    @Test
    public void previewHonorsPriorityManualLockExcludedAndIdempotency() {
        List<RuleDef> rules = List.of(
            new RuleDef("r_general", 20, MatchKind.PREFIX, "fn_dwd_", null, "root", "g-other", true),
            new RuleDef("r_cust", 10, MatchKind.PREFIX, "fn_dwd_customer_", null, "root", "g-cust", true),
            new RuleDef("r_seg", 30, MatchKind.SEGMENT, "_", 2, "root", null, true)
        );
        List<GroupRef> groups = List.of(
            new GroupRef("g-cust", "root", "客户"),
            new GroupRef("g-other", "root", "其他")
        );
        List<RoutineEntry> routines = List.of(
            new RoutineEntry("id1", "f", "fn_dwd_customer_get"),
            new RoutineEntry("id2", "f", "fn_dwd_customer_put"),
            new RoutineEntry("id3", "f", "fn_dwd_order_add"),
            new RoutineEntry("id4", "f", "fn_mart_daily"),
            new RoutineEntry("id5", "f", "standalone"),
            new RoutineEntry("id6", "f", "fn_dwd_customer_locked")
        );
        Map<String, MemberState> members = Map.of(
            "id2", new MemberState("g-other", RoutineRulesEngine.ASSIGN_MANUAL, null),
            "id3", new MemberState("g-other", RoutineRulesEngine.ASSIGN_AUTO, "r_general"),
            "id6", new MemberState("root", RoutineRulesEngine.ASSIGN_EXCLUDED, null)
        );

        RulePreview preview = RoutineRulesEngine.preview(rules, routines, groups, members);

        Assertions.assertEquals(2, preview.lockedCount());
        Assertions.assertEquals(1, preview.unchangedCount());
        Assertions.assertEquals(1, preview.unmatchedCount());
        Assertions.assertEquals(List.of(new NewGroupKey("root", "mart")), preview.newGroups());
        Assertions.assertEquals(2, preview.assignments().size());
        Assertions.assertEquals("id1", preview.assignments().get(0).objectId());
        Assertions.assertEquals("g-cust", preview.assignments().get(0).toGroupId());
        Assertions.assertEquals("r_cust", preview.assignments().get(0).ruleId());
        Assertions.assertEquals("id4", preview.assignments().get(1).objectId());
        Assertions.assertTrue(preview.assignments().get(1).createsGroup());
        Assertions.assertEquals("mart", preview.assignments().get(1).toGroupName());
    }
}
