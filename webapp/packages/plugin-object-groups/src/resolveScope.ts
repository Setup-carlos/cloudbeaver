/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { EObjectFeature, NodeManagerUtils, type NavNode } from '@cloudbeaver/core-navigation-tree';

export interface IObjectGroupScope {
  projectId: string;
  connectionId: string;
  catalogName: string;
  schemaName: string;
}

const SUPPORTED_PROVIDERS = new Set(['dws', 'gaussdb', 'postgresql']);

export function isSupportedObjectGroupDriver(driverId: string | undefined): boolean {
  if (!driverId) {
    return false;
  }

  const separatorIndex = driverId.indexOf(':');
  const providerId = (separatorIndex >= 0 ? driverId.slice(0, separatorIndex) : driverId).toLowerCase();

  return SUPPORTED_PROVIDERS.has(providerId);
}

export function resolveObjectGroupScope(
  node: Pick<NavNode, 'uri' | 'name' | 'objectFeatures'> | undefined,
  getParents: (uri: string) => readonly string[],
  getNode: (uri: string) => Pick<NavNode, 'uri' | 'name' | 'objectFeatures'> | undefined,
): IObjectGroupScope | undefined {
  if (!node?.objectFeatures.includes(EObjectFeature.schema)) {
    return undefined;
  }

  const schemaName = node.name?.trim();
  if (!schemaName) {
    return undefined;
  }

  let catalogName = '';
  let projectId: string | undefined;
  let connectionId: string | undefined;

  for (const parentUri of getParents(node.uri)) {
    const parent = getNode(parentUri);
    if (!parent) {
      continue;
    }

    if (!catalogName && parent.objectFeatures.includes(EObjectFeature.catalog) && parent.name) {
      catalogName = parent.name;
    }

    if (!connectionId && parent.objectFeatures.includes(EObjectFeature.dataSource)) {
      const parts = NodeManagerUtils.getPlainPath(parent.uri).split('/');
      if (parts.length >= 3 && parts[1] === 'datasources' && parts[0] && parts[2]) {
        projectId = decodeURIComponent(parts[0]);
        connectionId = decodeURIComponent(parts[2]);
      }
    }
  }

  if (!projectId || !connectionId) {
    return undefined;
  }

  return { projectId, connectionId, catalogName, schemaName };
}
