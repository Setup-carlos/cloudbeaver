/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { describe, expect, it } from 'vitest';
import { EObjectFeature } from '@cloudbeaver/core-navigation-tree';

import { isSupportedObjectGroupDriver, resolveObjectGroupScope } from './resolveScope.js';

describe('resolveObjectGroupScope', () => {
  it('resolves project, connection, catalog, and schema from ancestor nodes', () => {
    const nodes = new Map([
      ['node://g_Global/datasources/dws-1', { uri: 'node://g_Global/datasources/dws-1', name: 'DWS', objectFeatures: [EObjectFeature.dataSource] }],
      [
        'node://g_Global/datasources/dws-1/database/analytics',
        { uri: 'node://g_Global/datasources/dws-1/database/analytics', name: 'analytics', objectFeatures: [EObjectFeature.catalog] },
      ],
      [
        'node://g_Global/datasources/dws-1/database/analytics/schema/public',
        { uri: 'node://g_Global/datasources/dws-1/database/analytics/schema/public', name: 'public', objectFeatures: [EObjectFeature.schema] },
      ],
    ]);
    const parents = ['node://g_Global/datasources/dws-1/database/analytics', 'node://g_Global/datasources/dws-1'];

    expect(
      resolveObjectGroupScope(
        nodes.get('node://g_Global/datasources/dws-1/database/analytics/schema/public'),
        () => parents,
        uri => nodes.get(uri),
      ),
    ).toEqual({
      projectId: 'g_Global',
      connectionId: 'dws-1',
      catalogName: 'analytics',
      schemaName: 'public',
    });
  });

  it('ignores non-schema nodes even when localized names match', () => {
    expect(
      resolveObjectGroupScope(
        { uri: 'node://g_Global/datasources/pg-1/schema/public/functions', name: '函数', objectFeatures: [] },
        () => [],
        () => undefined,
      ),
    ).toBeUndefined();
  });

  it('returns undefined when no dataSource ancestor exists', () => {
    expect(
      resolveObjectGroupScope(
        { uri: 'poc03://public', name: 'public', objectFeatures: [EObjectFeature.schema] },
        () => [],
        () => undefined,
      ),
    ).toBeUndefined();
  });
});

describe('isSupportedObjectGroupDriver', () => {
  it('allows only GaussDB/DWS and PostgreSQL driver providers', () => {
    expect(isSupportedObjectGroupDriver('dws:dws-jdbc')).toBe(true);
    expect(isSupportedObjectGroupDriver('gaussdb:gaussdb-jdbc')).toBe(true);
    expect(isSupportedObjectGroupDriver('postgresql:postgres-jdbc')).toBe(true);
    expect(isSupportedObjectGroupDriver('PostgreSQL:postgres-jdbc')).toBe(true);
    expect(isSupportedObjectGroupDriver('mysql:mysql8')).toBe(false);
    expect(isSupportedObjectGroupDriver('oracle:oracle_thin')).toBe(false);
    expect(isSupportedObjectGroupDriver('h2_v2:h2-embedded')).toBe(false);
    expect(isSupportedObjectGroupDriver(undefined)).toBe(false);
  });
});
