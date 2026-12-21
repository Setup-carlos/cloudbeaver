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

  it('calls rule preview, apply, and export endpoints with scope params', async () => {
    const objectGroupsRules = vi.fn().mockResolvedValue({ objectGroupsRules: [] });
    const objectGroupsPreviewRules = vi.fn().mockResolvedValue({
      objectGroupsPreviewRules: { revision: 3, newGroups: [], assignments: [], lockedCount: 1, unchangedCount: 0, unmatchedCount: 0 },
    });
    const objectGroupsApplyRules = vi.fn().mockResolvedValue({
      objectGroupsApplyRules: { createdGroupCount: 0, assignedCount: 0, lockedCount: 1, unmatchedCount: 0, revision: 4 },
    });
    const objectGroupsExport = vi.fn().mockResolvedValue({
      objectGroupsExport: { format: 'ZIP', fileName: 'public_routines.zip', contentBase64: '', succeededCount: 1, failedCount: 0, manifest: [] },
    });
    const objectGroupsValidate = vi.fn().mockResolvedValue({
      objectGroupsValidate: {
        checkLevel: 'STATIC_LEXICAL_STRUCTURAL',
        summary: { passedCount: 1, failedCount: 0, warningCount: 0, skippedCount: 0, unverifiableCount: 0 },
        results: [],
      },
    });
    const api = new ObjectGroupsApiService({
      sdk: { objectGroupsRules, objectGroupsPreviewRules, objectGroupsApplyRules, objectGroupsExport, objectGroupsValidate },
    } as unknown as GraphQLService);

    await api.listRules(scope);
    const preview = await api.previewRules(scope);
    const applied = await api.applyRules(scope, 3);
    const exported = await api.exportRoutines(scope, 'g1', true, 'ZIP');
    const report = await api.validateRoutines(scope, 'g1', true);

    expect(preview.lockedCount).toBe(1);
    expect(applied.revision).toBe(4);
    expect(exported.fileName).toBe('public_routines.zip');
    expect(objectGroupsExport).toHaveBeenCalledWith({ ...scope, groupId: 'g1', recursive: true, format: 'ZIP' });
    expect(report.checkLevel).toBe('STATIC_LEXICAL_STRUCTURAL');
    expect(report.summary.passedCount).toBe(1);
  });
});
