/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { expect, it } from 'vitest';

import { branches, dissolve, initialGroups, previewDissolve, saveGroup } from './groups.js';
import { filterRows, moveRows, sample } from './routines.js';

const original = { groups: initialGroups, rows: sample };
const leaf = { id: 'leaf', parent: 'basic', name: '联系人' };

it('renames the parent without losing the third level, IDs or members', () => {
  const added = saveGroup(original, leaf);
  const rows = moveRows(added.rows, new Set([0]), 'leaf');
  const next = saveGroup({ ...added, rows }, { id: 'customer', parent: null, name: '  客户中心 ' });
  const tree = branches(next.groups);

  expect(tree.find(group => group.id === 'leaf')?.path).toBe('客户中心 / 基础信息 / 联系人');
  expect(filterRows(next.rows, 'all', 'customer', '', tree)).toHaveLength(21);
  expect(next.rows[0]?.group).toBe('leaf');
  expect(next.rows[1]?.group).toBe('none');
});

it('previews without writing, promotes direct members and preserves the subtree', () => {
  const added = saveGroup(original, leaf);
  const rows = moveRows(moveRows(sample, new Set([0]), 'basic'), new Set([1]), 'leaf');
  const before = { ...added, rows };
  expect(previewDissolve(before, 'basic')).toMatchObject({ direct: 1, children: [leaf] });
  expect(before.groups).toHaveLength(4);
  const middle = dissolve(before, 'basic');

  expect(middle.rows[0]?.group).toBe('customer');
  expect(middle.rows[1]?.group).toBe('leaf');
  expect(middle.groups.find(item => item.id === 'leaf')?.parent).toBe('customer');
  const top = dissolve(middle, 'customer');
  expect(top.rows.filter(row => row.group === 'none')).toHaveLength(87);
  expect(top.groups.find(item => item.id === 'leaf')?.parent).toBeNull();
  expect(top.rows.map(row => row.signature)).toEqual(sample.map(row => row.signature));
});

it('blocks duplicate siblings and promotion conflicts but allows matching names in separate branches', () => {
  const added = saveGroup(original, leaf);
  const conflict = saveGroup(added, { ...leaf, id: 'other', parent: 'customer' });
  expect(previewDissolve(conflict, 'basic').conflict).toBe('联系人');
  expect(() => dissolve(conflict, 'basic')).toThrow();
  expect(() => saveGroup(added, { ...leaf, id: 'duplicate', name: ' 联系人 ' })).toThrow();
  expect(() => saveGroup(added, { ...leaf, name: '  ' })).toThrow();
  expect(() => saveGroup(added, { ...leaf, parent: 'leaf' })).toThrow();
  expect(() => dissolve(added, 'none')).toThrow();
});

it('promotes a child with the same name as the dissolving parent', () => {
  const same = saveGroup(original, { ...leaf, name: initialGroups[1]!.name });
  const next = dissolve(same, 'basic');
  expect(next.groups.find(group => group.id === 'leaf')?.parent).toBe('customer');
  expect(next.groups.some(group => group.id === 'basic')).toBe(false);
});
