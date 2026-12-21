/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { injectable } from '@cloudbeaver/core-di';
import {
  GQLError,
  GraphQLService,
  type ObjectGroupCatalog,
  type ObjectGroupDissolvePreview,
  type ObjectGroupMoveResult,
  type ObjectGroupMutationResult,
  type ObjectGroupRoutine,
} from '@cloudbeaver/core-sdk';

import type { IObjectGroupScope } from './resolveScope.js';

export const OBJECT_GROUP_CONFLICT_CODE = 'OBJECT_GROUP_CONFLICT';
export const ROOT_GROUP_ID = 'root';

export function isObjectGroupConflictError(error: unknown): boolean {
  if (error instanceof GQLError) {
    return error.errorCode === OBJECT_GROUP_CONFLICT_CODE || error.message.toLowerCase().includes('revision conflict');
  }

  return false;
}

@injectable(() => [GraphQLService])
export class ObjectGroupsApiService {
  constructor(private readonly graphQLService: GraphQLService) {}

  async load(scope: IObjectGroupScope): Promise<{ catalog: ObjectGroupCatalog; routines: ObjectGroupRoutine[] }> {
    const [groupsResponse, routinesResponse] = await Promise.all([
      this.graphQLService.sdk.objectGroupsList(scope),
      this.graphQLService.sdk.objectGroupsRoutines(scope),
    ]);

    return {
      catalog: groupsResponse.objectGroupsList,
      routines: routinesResponse.objectGroupsRoutines,
    };
  }

  async previewDissolve(scope: IObjectGroupScope, groupId: string): Promise<ObjectGroupDissolvePreview> {
    const response = await this.graphQLService.sdk.objectGroupsPreviewDissolve({ ...scope, groupId });
    return response.objectGroupsPreviewDissolve;
  }

  async saveGroup(
    scope: IObjectGroupScope,
    params: {
      groupId?: string;
      parentId: string;
      name: string;
      description?: string;
      sortOrder?: number;
      objectIds?: string[];
      expectedRevision: number;
    },
  ): Promise<ObjectGroupMutationResult> {
    const response = await this.graphQLService.sdk.objectGroupsSaveGroup({
      ...scope,
      groupId: params.groupId,
      parentId: params.parentId,
      name: params.name,
      description: params.description,
      sortOrder: params.sortOrder,
      objectIds: params.objectIds,
      expectedRevision: params.expectedRevision,
    });

    return response.objectGroupsSaveGroup;
  }

  async moveMembers(scope: IObjectGroupScope, targetGroupId: string, objectIds: string[], expectedRevision: number): Promise<ObjectGroupMoveResult> {
    const response = await this.graphQLService.sdk.objectGroupsMoveMembers({
      ...scope,
      targetGroupId,
      objectIds,
      expectedRevision,
    });

    return response.objectGroupsMoveMembers;
  }

  async dissolve(scope: IObjectGroupScope, groupId: string, expectedRevision: number): Promise<ObjectGroupMutationResult> {
    const response = await this.graphQLService.sdk.objectGroupsDissolve({
      ...scope,
      groupId,
      expectedRevision,
    });

    return response.objectGroupsDissolve;
  }
}
