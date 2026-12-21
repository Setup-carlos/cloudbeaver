/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { describe, expect, it, vi } from 'vitest';
import { GQLError, type GraphQLService } from '@cloudbeaver/core-sdk';

import { isObjectGroupConflictError, OBJECT_GROUP_CONFLICT_CODE, ObjectGroupsApiService } from './ObjectGroupsApiService.js';

const scope = {
  projectId: 'proj-1',
  connectionId: 'dws-1',
  catalogName: 'db-1',
  schemaName: 'public',
};

describe('ObjectGroupsApiService', () => {
  it('detects conflict errors by errorCode', () => {
    const conflict = new GQLError({
      message: 'Revision conflict',
      response: { errors: [{ message: 'Revision conflict', extensions: { webErrorCode: OBJECT_GROUP_CONFLICT_CODE } }], status: 200 } as never,
      request: { query: '' },
    } as never);
    expect(isObjectGroupConflictError(conflict)).toBe(true);
    expect(isObjectGroupConflictError(new Error('Network down'))).toBe(false);
  });

  it('loads catalog and routines in parallel without reading DDL', async () => {
    const objectGroupsList = vi.fn().mockResolvedValue({
      objectGroupsList: { revision: 3, groups: [], members: [] },
    });
    const objectGroupsRoutines = vi.fn().mockResolvedValue({
      objectGroupsRoutines: [
        { objectId: 'v1:f:0::1:a:0', objectType: 'f', packageName: '', name: 'a', argTypes: [], displaySignature: 'a()', description: null },
      ],
    });
    const api = new ObjectGroupsApiService({ sdk: { objectGroupsList, objectGroupsRoutines } } as unknown as GraphQLService);

    const result = await api.load(scope);

    expect(objectGroupsList).toHaveBeenCalledWith(scope);
    expect(objectGroupsRoutines).toHaveBeenCalledWith(scope);
    expect(result.catalog.revision).toBe(3);
    expect(result.routines).toHaveLength(1);
  });
});
