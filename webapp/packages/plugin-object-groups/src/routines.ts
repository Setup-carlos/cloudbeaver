/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { branches, descendants, initialGroups, type IBranch } from './groups.js';

export type Kind = 'function' | 'procedure';

export interface IRoutine {
  id: number;
  kind: Kind;
  name: string;
  signature: string;
  group: string;
}

export const sample: IRoutine[] = Array.from({ length: 100 }, (_, id) => {
  if (id >= 80) {
    const name = 'sp_sync_customer_' + id;
    return { id, kind: 'procedure', name, signature: name + '(date)', group: 'customer' };
  }

  let name = 'fn_customer_get';

  if (id >= 18) {
    name = 'fn_order_total_' + id;
  } else if (id >= 2) {
    name = 'fn_customer_lookup_' + id;
  }

  return { id, kind: 'function', name, signature: name + (id === 1 ? '(varchar)' : '(integer)'), group: id >= 18 && id < 30 ? 'order' : 'none' };
});

export function filterRows(
  rows: IRoutine[],
  kind: Kind | 'all',
  group: string,
  prefix: string,
  tree: IBranch[] = branches(initialGroups),
): IRoutine[] {
  const included = descendants(tree, group);

  return rows.filter(row => (kind === 'all' || row.kind === kind) && (group === 'all' || included.has(row.group)) && row.name.startsWith(prefix));
}

export function moveRows(rows: IRoutine[], ids: Set<number>, group: string): IRoutine[] {
  return rows.map(row => (ids.has(row.id) && row.group !== group ? { ...row, group } : row));
}

export const folders: Record<Kind, string> = { function: 'poc03://public/functions', procedure: 'poc03://public/procedures' };

export function getFolderKind(node?: { folder: boolean; uri: string }): Kind | undefined {
  if (!node?.folder) {
    return undefined;
  }

  return (Object.keys(folders) as Kind[]).find(key => folders[key] === node.uri);
}
