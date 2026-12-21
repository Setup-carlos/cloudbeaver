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

import io.cloudbeaver.service.DBWBindingContext;
import io.cloudbeaver.service.WebServiceBindingBase;
import io.cloudbeaver.service.objectgroups.impl.WebServiceObjectGroups;
import org.jkiss.code.NotNull;

/**
 * GraphQL binding for REQ-004 routine business groups.
 */
public class WebServiceBindingObjectGroups extends WebServiceBindingBase<DBWServiceObjectGroups> {

    private static final String SCHEMA_FILE_NAME = "schema/service.objectgroups.graphqls";

    public WebServiceBindingObjectGroups() {
        super(DBWServiceObjectGroups.class, new WebServiceObjectGroups(), SCHEMA_FILE_NAME);
    }

    @Override
    public void bindWiring(@NotNull DBWBindingContext model) {
        model.getQueryType()
            .dataFetcher("objectGroupsList", env -> getService(env).listGroups(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName")
            ))
            .dataFetcher("objectGroupsRoutines", env -> getService(env).listRoutines(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName")
            ))
            .dataFetcher("objectGroupsPreviewDissolve", env -> getService(env).previewDissolve(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgumentVal(env, "groupId")
            ))
            .dataFetcher("objectGroupsRules", env -> getService(env).listRules(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName")
            ))
            .dataFetcher("objectGroupsPreviewRules", env -> getService(env).previewRules(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName")
            ))
            .dataFetcher("objectGroupsExport", env -> getService(env).exportRoutines(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgumentVal(env, "groupId"),
                getArgument(env, "recursive"),
                getArgumentVal(env, "format")
            ))
            .dataFetcher("objectGroupsValidate", env -> getService(env).validateRoutines(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgumentVal(env, "groupId"),
                getArgument(env, "recursive")
            ));

        model.getMutationType()
            .dataFetcher("objectGroupsSaveGroup", env -> getService(env).saveGroup(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgument(env, "groupId"),
                getArgumentVal(env, "parentId"),
                getArgumentVal(env, "name"),
                getArgument(env, "description"),
                getArgument(env, "sortOrder"),
                getArgument(env, "objectIds"),
                getArgumentVal(env, "expectedRevision")
            ))
            .dataFetcher("objectGroupsMoveMembers", env -> getService(env).moveMembers(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgumentVal(env, "targetGroupId"),
                getArgumentVal(env, "objectIds"),
                getArgumentVal(env, "expectedRevision")
            ))
            .dataFetcher("objectGroupsDissolve", env -> getService(env).dissolveGroup(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgumentVal(env, "groupId"),
                getArgumentVal(env, "expectedRevision")
            ))
            .dataFetcher("objectGroupsSaveRule", env -> getService(env).saveRule(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgument(env, "ruleId"),
                getArgumentVal(env, "priority"),
                getArgumentVal(env, "matchKind"),
                getArgumentVal(env, "pattern"),
                getArgument(env, "segmentIndex"),
                getArgumentVal(env, "parentId"),
                getArgument(env, "targetGroupId"),
                getArgumentVal(env, "enabled"),
                getArgumentVal(env, "expectedRevision")
            ))
            .dataFetcher("objectGroupsDeleteRule", env -> getService(env).deleteRule(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgumentVal(env, "ruleId"),
                getArgumentVal(env, "expectedRevision")
            ))
            .dataFetcher("objectGroupsApplyRules", env -> getService(env).applyRules(
                getWebSession(env),
                getArgumentVal(env, "projectId"),
                getArgumentVal(env, "connectionId"),
                getArgumentVal(env, "catalogName"),
                getArgumentVal(env, "schemaName"),
                getArgumentVal(env, "expectedRevision")
            ));
    }
}
