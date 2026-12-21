/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { expect, it } from 'vitest';
import { filterRows, folders, getFolderKind, moveRows, sample } from './routines.js';

it('moves only 12 of 18 literal prefix matches across two pages', () => {
  const hits = filterRows(sample, 'function', 'all', 'fn_customer_');
  expect(hits).toHaveLength(18);
  expect(filterRows(sample, 'function', 'all', 'customer_')).toHaveLength(0);
  expect(filterRows(sample, 'all', 'all', 'fn%')).toHaveLength(0);
  const ids = new Set(hits.slice(0, 12).map(row => row.id));
  const moved = moveRows(sample, ids, 'basic');
  expect(moved).toHaveLength(100);
  expect(moved.filter(row => row.group === 'basic').map(row => row.id)).toEqual([...ids]);
  expect(moved.slice(12)).toEqual(sample.slice(12));
  expect(filterRows(moved, 'all', 'customer', '')).toHaveLength(32);
  expect(moveRows(moved, ids, 'basic')).toEqual(moved);
});

it('keeps the other overload and the original catalog intact', () => {
  const ids = new Set([sample[0]!.id]);
  const moved = moveRows(sample, ids, 'order');
  expect(filterRows(moved, 'function', 'order', 'fn_customer_get').map(row => row.signature)).toEqual(['fn_customer_get(integer)']);
  expect(filterRows(moved, 'all', 'none', 'fn_customer_get').map(row => row.signature)).toEqual(['fn_customer_get(varchar)']);
  expect(filterRows(sample, 'all', 'none', 'fn_customer_get')).toHaveLength(2);
  expect(moveRows(moved, ids, 'none')).toEqual(sample);
});

it('only offers the prototype for the two synthetic routine folders', () => {
  expect(getFolderKind({ folder: true, uri: folders.function })).toBe('function');
  expect(getFolderKind({ folder: true, uri: folders.procedure })).toBe('procedure');
  expect(getFolderKind({ folder: true, uri: 'database://public/functions' })).toBeUndefined();
  expect(getFolderKind({ folder: false, uri: folders.function })).toBeUndefined();
  expect(getFolderKind()).toBeUndefined();
});
