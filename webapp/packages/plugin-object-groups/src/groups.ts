/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import type { IRoutine } from './routines.js';
import { labels as t } from './zh.js';

export interface IGroup {
  id: string;
  parent: string | null;
  name: string;
}

export interface ICatalog {
  groups: IGroup[];
  rows: IRoutine[];
}

export const initialGroups: IGroup[] = [
  { id: 'customer', parent: null, name: t.customer },
  { id: 'basic', parent: 'customer', name: t.basic },
  { id: 'order', parent: null, name: t.order },
];

export interface IBranch extends IGroup {
  path: string;
  ancestors: string[];
}

export function branches(groups: IGroup[], parent: string | null = null, ancestors: string[] = [], prefix = ''): IBranch[] {
  return groups
    .filter(group => group.parent === parent)
    .flatMap(group => {
      const path = prefix + group.name;

      return [{ ...group, path, ancestors }, ...branches(groups, group.id, [...ancestors, group.id], path + ' / ')];
    });
}

export function descendants(tree: IBranch[], id: string): Set<string> {
  return new Set([id, ...tree.filter(group => group.ancestors.includes(id)).map(group => group.id)]);
}

export function nameError(groups: IGroup[], draft: IGroup): string {
  const name = draft.name.trim();

  if (!name || name.includes('/') || name === t.all || name === t.none) {
    return t.invalidName;
  }

  if (groups.some(group => group.parent === draft.parent && group.name === name && group.id !== draft.id)) {
    return t.duplicate;
  }

  return '';
}

export function saveGroup(catalog: ICatalog, draft: IGroup): ICatalog {
  const { groups } = catalog;
  const existing = groups.find(group => group.id === draft.id);

  if (nameError(groups, draft) || draft.id === 'all' || draft.id === 'none' || !draft.id) {
    throw new Error('Invalid group');
  }

  if (draft.parent !== null && !groups.some(group => group.id === draft.parent)) {
    throw new Error('Missing parent');
  }

  if (existing && existing.parent !== draft.parent) {
    throw new Error('Cannot reparent on rename');
  }

  const saved = { ...draft, name: draft.name.trim() };

  return { ...catalog, groups: existing ? groups.map(group => (group.id === draft.id ? saved : group)) : [...groups, saved] };
}

export function previewDissolve({ groups, rows }: ICatalog, id: string): { group: IGroup; children: IGroup[]; direct: number; conflict?: string } {
  const group = groups.find(item => item.id === id);

  if (!group) {
    throw new Error('Missing group');
  }

  const children = groups.filter(item => item.parent === id);
  const siblings = groups.filter(item => item.id !== id && item.parent === group.parent);
  const conflict = children.find(child => siblings.some(item => item.name === child.name));

  return { group, children, direct: rows.filter(row => row.group === id).length, conflict: conflict?.name };
}

export function dissolve(catalog: ICatalog, id: string): ICatalog {
  const { group, conflict } = previewDissolve(catalog, id);

  if (conflict) {
    throw new Error('Duplicate group name');
  }

  return {
    groups: catalog.groups.filter(item => item.id !== id).map(item => (item.parent === id ? { ...item, parent: group.parent } : item)),
    rows: catalog.rows.map(row => (row.group === id ? { ...row, group: group.parent ?? 'none' } : row)),
  };
}
