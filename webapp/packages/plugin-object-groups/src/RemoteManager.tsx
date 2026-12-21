/*
 * CloudBeaver - Cloud Database Manager
 * Copyright (C) 2020-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0.
 * you may not use this file except in compliance with the License.
 */
import { action, computed, observable, runInAction } from 'mobx';
import { observer } from 'mobx-react-lite';
import { useEffect, useState } from 'react';
import { useObservableRef } from '@cloudbeaver/core-blocks';
import { useService } from '@cloudbeaver/core-di';
import type { DialogComponentProps } from '@cloudbeaver/core-dialogs';
import type {
  ObjectGroupDissolvePreview,
  ObjectGroupRoutine,
  ObjectGroupRule,
  ObjectGroupRulePreview,
  ObjectGroupValidationReport,
} from '@cloudbeaver/core-sdk';

import { branches, descendants, nameError, type IGroup } from './groups.js';
import { isObjectGroupConflictError, ObjectGroupsApiService, ROOT_GROUP_ID } from './ObjectGroupsApiService.js';
import type { IObjectGroupScope } from './resolveScope.js';
import s from './style.module.css';
import { labels as t } from './zh.js';

export interface IRemoteManagerPayload {
  scope: IObjectGroupScope;
}

const PAGE_SIZE = 10;

function formatError(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

function downloadBase64(base64: string, fileName: string, mimeType: string) {
  const binary = atob(base64);
  const bytes = new Uint8Array(binary.length);

  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }

  const blob = new Blob([bytes], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = fileName;
  anchor.click();
  URL.revokeObjectURL(url);
}

function toClientGroups(groups: Array<{ groupId: string; parentId: string; name: string }>): IGroup[] {
  return groups.map(group => ({
    id: group.groupId,
    parent: group.parentId === ROOT_GROUP_ID ? null : group.parentId,
    name: group.name,
  }));
}

function useRemoteObjectGroups(scope: IObjectGroupScope, api: ObjectGroupsApiService) {
  const state = useObservableRef(
    () => ({
      loading: true,
      initialized: false,
      busy: false,
      error: '',
      conflict: false,
      revision: 0,
      groups: [] as IGroup[],
      routines: [] as ObjectGroupRoutine[],
      memberMap: new Map<string, string>(),
      prefix: '',
      kind: 'all' as 'all' | 'f' | 'p',
      selectedGroup: 'all',
      targetGroup: ROOT_GROUP_ID,
      selectedIds: new Set<string>(),
      page: 0,
      statusMessage: '',
      dissolvePreview: undefined as ObjectGroupDissolvePreview | undefined,
      rules: [] as ObjectGroupRule[],
      rulePreview: undefined as ObjectGroupRulePreview | undefined,
      validationReport: undefined as ObjectGroupValidationReport | undefined,
      exportRecursive: true,

      get tree() {
        return branches(this.groups);
      },

      get groupPaths() {
        const paths = new Map(this.tree.map(group => [group.id, group.path]));
        paths.set(ROOT_GROUP_ID, t.none);
        return paths;
      },

      get hits() {
        const included = descendants(this.tree, this.selectedGroup);
        return this.routines.filter(routine => {
          const groupId = this.memberMap.get(routine.objectId) ?? ROOT_GROUP_ID;
          const matchesKind = this.kind === 'all' || routine.objectType === this.kind;
          const matchesGroup =
            this.selectedGroup === 'all' || (this.selectedGroup === ROOT_GROUP_ID ? groupId === ROOT_GROUP_ID : included.has(groupId));
          const matchesPrefix = !this.prefix || routine.name.startsWith(this.prefix);
          return matchesKind && matchesGroup && matchesPrefix;
        });
      },

      get pages() {
        return Math.max(1, Math.ceil(this.hits.length / PAGE_SIZE));
      },

      get visibleRows() {
        return this.hits.slice(this.page * PAGE_SIZE, this.page * PAGE_SIZE + PAGE_SIZE);
      },

      get selectedRows() {
        return this.routines.filter(routine => this.selectedIds.has(routine.objectId));
      },

      countInGroup(groupId: string) {
        if (groupId === 'all') {
          return this.routines.length;
        }
        if (groupId === ROOT_GROUP_ID) {
          return this.routines.filter(routine => !this.memberMap.has(routine.objectId)).length;
        }
        const included = descendants(this.tree, groupId);
        return this.routines.filter(routine => {
          const assigned = this.memberMap.get(routine.objectId);
          return assigned !== undefined && included.has(assigned);
        }).length;
      },

      setFilter(patch: Partial<{ prefix: string; kind: 'all' | 'f' | 'p'; selectedGroup: string }>) {
        Object.assign(this, patch);
        this.page = 0;
        this.selectedIds = new Set();
        this.statusMessage = '';
      },

      setPage(next: number) {
        this.page = next;
      },

      setTargetGroup(groupId: string) {
        this.targetGroup = groupId;
      },

      toggleSelect(items: ObjectGroupRoutine[], checked: boolean) {
        const next = new Set(this.selectedIds);
        for (const item of items) {
          if (checked) {
            next.add(item.objectId);
          } else {
            next.delete(item.objectId);
          }
        }
        this.selectedIds = next;
        this.statusMessage = '';
      },

      clearDissolvePreview() {
        this.dissolvePreview = undefined;
      },

      clearRulePreview() {
        this.rulePreview = undefined;
      },

      clearValidationReport() {
        this.validationReport = undefined;
      },

      setExportRecursive(recursive: boolean) {
        this.exportRecursive = recursive;
      },

      async loadRules() {
        try {
          const rules = await this.api.listRules(this.scope);
          this.rules = rules;
        } catch (error) {
          this.handleError(error);
        }
      },

      async saveRule(params: {
        priority: number;
        matchKind: 'PREFIX' | 'SEGMENT';
        pattern: string;
        segmentIndex?: number;
        parentId: string;
        targetGroupId?: string;
        enabled: boolean;
      }) {
        this.busy = true;
        this.error = '';
        this.conflict = false;

        try {
          await this.api.saveRule(this.scope, { ...params, expectedRevision: this.revision });
          await Promise.all([this.load(), this.loadRules()]);
          this.rulePreview = undefined;
          return true;
        } catch (error) {
          this.handleError(error);
          return false;
        }
      },

      async deleteRule(ruleId: string) {
        this.busy = true;
        this.error = '';
        this.conflict = false;

        try {
          await this.api.deleteRule(this.scope, ruleId, this.revision);
          await Promise.all([this.load(), this.loadRules()]);
          this.rulePreview = undefined;
        } catch (error) {
          this.handleError(error);
        }
      },

      async previewRules() {
        this.busy = true;
        this.error = '';

        try {
          const preview = await this.api.previewRules(this.scope);

          runInAction(() => {
            this.rulePreview = preview;
            this.busy = false;
          });
        } catch (error) {
          this.handleError(error);
        }
      },

      async applyRules() {
        this.busy = true;
        this.error = '';
        this.conflict = false;

        try {
          const result = await this.api.applyRules(this.scope, this.revision);
          await this.load();

          runInAction(() => {
            this.rulePreview = undefined;
            this.statusMessage = `${t.applyRules}: ${result.assignedCount} ${t.count} · ${t.newGroups} ${result.createdGroupCount}`;
          });
        } catch (error) {
          this.handleError(error);
        }
      },

      async exportGroup(format: 'ZIP' | 'SQL') {
        this.busy = true;
        this.error = '';

        try {
          const result = await this.api.exportRoutines(this.scope, this.selectedGroup, this.exportRecursive, format);
          const mime = format === 'ZIP' ? 'application/zip' : 'application/sql;charset=utf-8';
          downloadBase64(result.contentBase64, result.fileName, mime);

          runInAction(() => {
            this.statusMessage = `${t.exported} ${result.succeededCount} ${t.count}${result.failedCount > 0 ? ` · ${t.failed} ${result.failedCount} ${t.count}` : ''}`;
            this.busy = false;
          });
        } catch (error) {
          this.handleError(error);
        }
      },

      async validateGroup() {
        this.busy = true;
        this.error = '';

        try {
          const report = await this.api.validateRoutines(this.scope, this.selectedGroup, this.exportRecursive);

          runInAction(() => {
            this.validationReport = report;
            this.busy = false;
          });
        } catch (error) {
          this.handleError(error);
        }
      },

      async load() {
        if (!this.initialized) {
          this.loading = true;
        } else {
          this.busy = true;
        }

        this.error = '';
        this.conflict = false;

        try {
          const data = await this.api.load(this.scope);

          runInAction(() => {
            this.revision = data.catalog.revision;
            this.groups = toClientGroups(data.catalog.groups);
            this.routines = data.routines;
            this.memberMap = new Map(data.catalog.members.map(member => [member.objectId, member.groupId]));

            if (this.selectedGroup !== 'all' && this.selectedGroup !== ROOT_GROUP_ID && !this.groups.some(g => g.id === this.selectedGroup)) {
              this.selectedGroup = 'all';
            }

            if (this.targetGroup !== ROOT_GROUP_ID && !this.groups.some(g => g.id === this.targetGroup)) {
              this.targetGroup = ROOT_GROUP_ID;
            }

            this.selectedIds = new Set([...this.selectedIds].filter(id => data.routines.some(r => r.objectId === id)));
            this.initialized = true;
            this.loading = false;
            this.busy = false;
          });
        } catch (error) {
          runInAction(() => {
            this.error = error instanceof Error ? error.message : String(error);
            this.loading = false;
            this.busy = false;
          });
        }
      },

      handleError(error: unknown) {
        this.conflict = isObjectGroupConflictError(error);
        this.error = this.conflict ? t.conflictReload : formatError(error);
        this.busy = false;
      },

      async saveGroup(params: { groupId?: string; parentId: string; name: string }) {
        this.busy = true;
        this.error = '';
        this.conflict = false;

        try {
          const result = await this.api.saveGroup(this.scope, {
            ...params,
            expectedRevision: this.revision,
          });

          await this.load();

          runInAction(() => {
            if (!params.groupId) {
              this.targetGroup = result.groupId;
            }

            this.busy = false;
          });

          return true;
        } catch (error) {
          this.handleError(error);
          return false;
        }
      },

      async moveSelected() {
        const objectIds = [...this.selectedIds];

        if (!objectIds.length) {
          return false;
        }

        this.busy = true;
        this.error = '';
        this.conflict = false;

        try {
          const result = await this.api.moveMembers(this.scope, this.targetGroup, objectIds, this.revision);

          await this.load();

          runInAction(() => {
            this.selectedIds = new Set();
            this.statusMessage = `${t.moved} ${result.movedCount} ${t.count} · ${t.unchanged} ${result.unchangedCount} ${t.count}`;
            this.busy = false;
          });

          return true;
        } catch (error) {
          this.handleError(error);
          return false;
        }
      },

      async requestDissolvePreview(groupId: string) {
        this.busy = true;
        this.error = '';

        try {
          const preview = await this.api.previewDissolve(this.scope, groupId);

          runInAction(() => {
            this.dissolvePreview = preview;
            this.busy = false;
          });
        } catch (error) {
          runInAction(() => {
            this.error = formatError(error);
            this.busy = false;
          });
        }
      },

      async confirmDissolve(groupId: string) {
        this.busy = true;
        this.error = '';
        this.conflict = false;

        try {
          await this.api.dissolve(this.scope, groupId, this.revision);
          this.dissolvePreview = undefined;

          await this.load();
          this.busy = false;
        } catch (error) {
          this.handleError(error);
        }
      },
    }),
    {
      scope: observable.ref,
      api: observable.ref,
      loading: observable.ref,
      initialized: observable.ref,
      busy: observable.ref,
      error: observable.ref,
      conflict: observable.ref,
      revision: observable.ref,
      groups: observable.ref,
      routines: observable.ref,
      memberMap: observable.ref,
      prefix: observable.ref,
      kind: observable.ref,
      selectedGroup: observable.ref,
      targetGroup: observable.ref,
      selectedIds: observable.ref,
      page: observable.ref,
      statusMessage: observable.ref,
      dissolvePreview: observable.ref,
      rules: observable.ref,
      rulePreview: observable.ref,
      validationReport: observable.ref,
      exportRecursive: observable.ref,
      tree: computed,
      groupPaths: computed,
      hits: computed,
      pages: computed,
      visibleRows: computed,
      selectedRows: computed,
      setFilter: action.bound,
      setPage: action.bound,
      setTargetGroup: action.bound,
      toggleSelect: action.bound,
      clearDissolvePreview: action.bound,
      clearRulePreview: action.bound,
      clearValidationReport: action.bound,
      setExportRecursive: action.bound,
      load: action.bound,
      loadRules: action.bound,
      saveRule: action.bound,
      deleteRule: action.bound,
      previewRules: action.bound,
      applyRules: action.bound,
      exportGroup: action.bound,
      validateGroup: action.bound,
      handleError: action.bound,
      saveGroup: action.bound,
      moveSelected: action.bound,
      requestDissolvePreview: action.bound,
      confirmDissolve: action.bound,
    },
    { scope, api },
  );

  useEffect(() => {
    void state.load();
  }, [state, scope.projectId, scope.connectionId, scope.catalogName, scope.schemaName]);

  return state;
}

export const RemoteManager = observer(function RemoteManager({ payload, resolveDialog }: DialogComponentProps<IRemoteManagerPayload>) {
  const objectGroupsApiService = useService(ObjectGroupsApiService);
  const vm = useRemoteObjectGroups(payload.scope, objectGroupsApiService);
  const [draft, setDraft] = useState<{ mode: 'create' | 'rename'; groupId?: string; parentId: string; name: string } | undefined>();
  const [showRules, setShowRules] = useState(false);
  const [ruleDraft, setRuleDraft] = useState<{
    matchKind: 'PREFIX' | 'SEGMENT';
    pattern: string;
    segmentIndex: string;
    priority: string;
    targetGroupId: string;
  }>({ matchKind: 'PREFIX', pattern: '', segmentIndex: '2', priority: '10', targetGroupId: '' });
  const activeGroup = vm.groups.find(group => group.id === vm.selectedGroup);
  const draftValidation = draft
    ? nameError(vm.groups, {
        id: draft.groupId ?? '__new__',
        parent: draft.parentId === ROOT_GROUP_ID ? null : draft.parentId,
        name: draft.name,
      })
    : '';

  const titlePrefix = payload.scope.catalogName ? `${payload.scope.catalogName}.${payload.scope.schemaName}` : payload.scope.schemaName;

  return (
    <article className={s['manager']}>
      <div className={s['bar']}>
        <h2>
          {titlePrefix} / {t.title}
        </h2>
        <button
          disabled={vm.busy || vm.loading}
          onClick={() => {
            const next = !showRules;
            setShowRules(next);

            if (next) {
              void vm.loadRules();
            }
          }}
        >
          {t.rules}
        </button>
        <button disabled={vm.busy || vm.loading} onClick={() => void vm.load()}>
          {t.reload}
        </button>
        <button onClick={() => resolveDialog()}>{t.close}</button>
      </div>

      {vm.error && (
        <div role="alert" className={s['bar']}>
          <span>{vm.error}</span>
          {vm.conflict && (
            <button disabled={vm.busy} onClick={() => void vm.load()}>
              {t.reload}
            </button>
          )}
        </div>
      )}

      {vm.loading ? (
        <p>{t.loading}</p>
      ) : (
        <div className={s['workspace']}>
          <nav className={s['tree']}>
            <button aria-pressed={vm.selectedGroup === 'all'} onClick={() => vm.setFilter({ selectedGroup: 'all' })}>
              {t.all} ({vm.countInGroup('all')})
            </button>
            {vm.tree.map(group => (
              <button
                key={group.id}
                aria-pressed={vm.selectedGroup === group.id}
                style={{ paddingLeft: `${8 + group.ancestors.length * 14}px` }}
                onClick={() => vm.setFilter({ selectedGroup: group.id })}
              >
                {group.name} ({vm.countInGroup(group.id)})
              </button>
            ))}
            <button aria-pressed={vm.selectedGroup === ROOT_GROUP_ID} onClick={() => vm.setFilter({ selectedGroup: ROOT_GROUP_ID })}>
              {t.none} ({vm.countInGroup(ROOT_GROUP_ID)})
            </button>

            <div className={s['actions']}>
              <button disabled={vm.busy} onClick={() => setDraft({ mode: 'create', parentId: ROOT_GROUP_ID, name: '' })}>
                {t.create}
              </button>
              <button
                disabled={vm.busy || !activeGroup}
                onClick={() => activeGroup && setDraft({ mode: 'create', parentId: activeGroup.id, name: '' })}
              >
                {t.child}
              </button>
              <button
                disabled={vm.busy || !activeGroup}
                onClick={() =>
                  activeGroup &&
                  setDraft({
                    mode: 'rename',
                    groupId: activeGroup.id,
                    parentId: activeGroup.parent ?? ROOT_GROUP_ID,
                    name: activeGroup.name,
                  })
                }
              >
                {t.rename}
              </button>
              <button disabled={vm.busy || !activeGroup} onClick={() => activeGroup && void vm.requestDissolvePreview(activeGroup.id)}>
                {t.dissolve}
              </button>
            </div>
          </nav>

          <div className={s['list']}>
            <div className={s['bar']}>
              <label>
                {t.prefix}{' '}
                <input type="search" placeholder={t.placeholder} value={vm.prefix} onChange={e => vm.setFilter({ prefix: e.target.value })} />
              </label>
              <select aria-label={t.type} value={vm.kind} onChange={e => vm.setFilter({ kind: e.target.value as 'all' | 'f' | 'p' })}>
                <option value="all">{t.all}</option>
                <option value="f">{t.function}</option>
                <option value="p">{t.procedure}</option>
              </select>
            </div>

            <div className={s['bar']}>
              <strong>
                {t.matches} {vm.hits.length} · {t.selected} {vm.selectedIds.size}
              </strong>
              <button disabled={!vm.hits.length} onClick={() => vm.toggleSelect(vm.hits, true)}>
                {t.selectAll}
              </button>
              <button disabled={!vm.selectedIds.size} onClick={() => vm.toggleSelect(vm.hits, false)}>
                {t.clear}
              </button>
            </div>

            <table>
              <thead>
                <tr>
                  <th>
                    <input
                      type="checkbox"
                      aria-label={t.page}
                      checked={!!vm.visibleRows.length && vm.visibleRows.every(row => vm.selectedIds.has(row.objectId))}
                      disabled={!vm.visibleRows.length}
                      onChange={e => vm.toggleSelect(vm.visibleRows, e.target.checked)}
                    />
                  </th>
                  <th>{t.signature}</th>
                  <th>{t.type}</th>
                  <th>{t.current}</th>
                </tr>
              </thead>
              <tbody>
                {vm.visibleRows.map(row => (
                  <tr key={row.objectId} aria-selected={vm.selectedIds.has(row.objectId)}>
                    <td>
                      <input
                        type="checkbox"
                        aria-label={row.displaySignature}
                        checked={vm.selectedIds.has(row.objectId)}
                        onChange={e => vm.toggleSelect([row], e.target.checked)}
                      />
                    </td>
                    <td>
                      <code>{row.displaySignature}</code>
                    </td>
                    <td>{row.objectType === 'p' ? t.procedure : t.function}</td>
                    <td>{vm.groupPaths.get(vm.memberMap.get(row.objectId) ?? ROOT_GROUP_ID)}</td>
                  </tr>
                ))}
              </tbody>
            </table>

            {!vm.hits.length && <p>{t.empty}</p>}

            <div className={s['bar']}>
              <button disabled={vm.page <= 0} onClick={() => vm.setPage(vm.page - 1)}>
                {t.previous}
              </button>
              {vm.page + 1} / {vm.pages}
              <button disabled={vm.page + 1 >= vm.pages} onClick={() => vm.setPage(vm.page + 1)}>
                {t.next}
              </button>
            </div>

            <footer className={s['bar']}>
              <label>
                {t.target}{' '}
                <select value={vm.targetGroup} onChange={e => vm.setTargetGroup(e.target.value)}>
                  {[...vm.groupPaths.entries()].map(([id, path]) => (
                    <option key={id} value={id}>
                      {path}
                    </option>
                  ))}
                </select>
              </label>
              <button className={s['primary']} disabled={vm.busy || !vm.selectedIds.size} onClick={() => void vm.moveSelected()}>
                {t.confirm}
              </button>
              <label>
                <input type="checkbox" checked={vm.exportRecursive} onChange={e => vm.setExportRecursive(e.target.checked)} /> {t.recursive}
              </label>
              <button disabled={vm.busy} onClick={() => void vm.exportGroup('ZIP')}>
                {t.exportZip}
              </button>
              <button disabled={vm.busy} onClick={() => void vm.exportGroup('SQL')}>
                {t.exportSql}
              </button>
              <button disabled={vm.busy} onClick={() => void vm.validateGroup()}>
                {t.validate}
              </button>
              <output>{vm.statusMessage}</output>
            </footer>
          </div>
        </div>
      )}

      {draft && (
        <div role="dialog" aria-label={draft.mode === 'create' ? t.create : t.rename} className={s['bar']}>
          <label>
            {t.name} <input autoFocus value={draft.name} onChange={e => setDraft({ ...draft, name: e.target.value })} />
          </label>
          {draftValidation && <small>{draftValidation}</small>}
          <button
            className={s['primary']}
            disabled={vm.busy || !!draftValidation}
            onClick={() => {
              void vm.saveGroup({ groupId: draft.groupId, parentId: draft.parentId, name: draft.name }).then(ok => {
                if (ok) {
                  setDraft(undefined);
                }
              });
            }}
          >
            {t.save}
          </button>
          <button onClick={() => setDraft(undefined)}>{t.cancel}</button>
        </div>
      )}

      {vm.dissolvePreview && (
        <div role="dialog" aria-label={t.dissolve} className={s['bar']}>
          <span>
            {t.direct} {vm.dissolvePreview.directMemberCount} · {t.children} {vm.dissolvePreview.directChildCount} · {t.promote}{' '}
            {vm.groupPaths.get(vm.dissolvePreview.parentId) ?? t.root}
          </span>
          {vm.dissolvePreview.conflictingChildNames.length > 0 && (
            <strong>
              {t.conflict}: {vm.dissolvePreview.conflictingChildNames.join(', ')}
            </strong>
          )}
          <button
            className={s['primary']}
            disabled={vm.busy || vm.dissolvePreview.conflictingChildNames.length > 0}
            onClick={() => void vm.confirmDissolve(vm.dissolvePreview!.groupId)}
          >
            {t.confirmDissolve}
          </button>
          <button onClick={() => vm.clearDissolvePreview()}>{t.cancel}</button>
        </div>
      )}

      {showRules && (
        <section aria-label={t.rules}>
          <div className={s['bar']}>
            <select
              aria-label={t.rules}
              value={ruleDraft.matchKind}
              onChange={e => setRuleDraft({ ...ruleDraft, matchKind: e.target.value as 'PREFIX' | 'SEGMENT' })}
            >
              <option value="PREFIX">{t.matchPrefix}</option>
              <option value="SEGMENT">{t.matchSegment}</option>
            </select>
            <input placeholder={t.pattern} value={ruleDraft.pattern} onChange={e => setRuleDraft({ ...ruleDraft, pattern: e.target.value })} />
            {ruleDraft.matchKind === 'SEGMENT' ? (
              <input
                type="number"
                min={1}
                style={{ width: '64px' }}
                aria-label={t.segmentIndex}
                value={ruleDraft.segmentIndex}
                onChange={e => setRuleDraft({ ...ruleDraft, segmentIndex: e.target.value })}
              />
            ) : (
              <select
                aria-label={t.target}
                value={ruleDraft.targetGroupId}
                onChange={e => setRuleDraft({ ...ruleDraft, targetGroupId: e.target.value })}
              >
                <option value="">{t.target}</option>
                {vm.tree.map(group => (
                  <option key={group.id} value={group.id}>
                    {group.path}
                  </option>
                ))}
              </select>
            )}
            <input
              type="number"
              style={{ width: '64px' }}
              aria-label={t.priority}
              value={ruleDraft.priority}
              onChange={e => setRuleDraft({ ...ruleDraft, priority: e.target.value })}
            />
            <button
              disabled={vm.busy || !ruleDraft.pattern || (ruleDraft.matchKind === 'PREFIX' && !ruleDraft.targetGroupId)}
              onClick={() => {
                void vm
                  .saveRule({
                    priority: Number(ruleDraft.priority) || 100,
                    matchKind: ruleDraft.matchKind,
                    pattern: ruleDraft.pattern,
                    segmentIndex: ruleDraft.matchKind === 'SEGMENT' ? Math.max(1, Number(ruleDraft.segmentIndex) || 1) : undefined,
                    parentId: activeGroup?.id ?? ROOT_GROUP_ID,
                    targetGroupId: ruleDraft.matchKind === 'PREFIX' ? ruleDraft.targetGroupId : undefined,
                    enabled: true,
                  })
                  .then(ok => {
                    if (ok) {
                      setRuleDraft({ ...ruleDraft, pattern: '' });
                    }
                  });
              }}
            >
              {t.addRule}
            </button>
            <button disabled={vm.busy} onClick={() => void vm.previewRules()}>
              {t.previewRules}
            </button>
          </div>

          {vm.rules.map(rule => (
            <div key={rule.ruleId} className={s['bar']}>
              <span>
                #{rule.priority} [{rule.matchKind}] <code>{rule.pattern}</code>
                {rule.matchKind === 'SEGMENT' ? ` #${rule.segmentIndex}` : ` → ${vm.groupPaths.get(rule.targetGroupId ?? '') ?? ''}`}
                {!rule.enabled ? ' (disabled)' : ''}
              </span>
              <button disabled={vm.busy} onClick={() => void vm.deleteRule(rule.ruleId)}>
                {t.deleteRule}
              </button>
            </div>
          ))}

          {vm.rulePreview && (
            <div role="dialog" aria-label={t.previewRules} className={s['bar']}>
              <span>
                {t.newGroups} {vm.rulePreview.newGroups.length} · {t.change} {vm.rulePreview.assignments.length} · {t.locked}{' '}
                {vm.rulePreview.lockedCount} · {t.unmatched} {vm.rulePreview.unmatchedCount}
              </span>
              <button className={s['primary']} disabled={vm.busy} onClick={() => void vm.applyRules()}>
                {t.applyRules}
              </button>
              <button onClick={() => vm.clearRulePreview()}>{t.cancel}</button>
            </div>
          )}
        </section>
      )}

      {vm.validationReport && (
        <section aria-label={t.validate}>
          <div className={s['bar']}>
            <strong>
              {t.validate} ({vm.validationReport.checkLevel}): {t.passed} {vm.validationReport.summary.passedCount} · {t.failed}{' '}
              {vm.validationReport.summary.failedCount} · {t.warning} {vm.validationReport.summary.warningCount} · {t.skipped}{' '}
              {vm.validationReport.summary.skippedCount} · {t.unverifiable} {vm.validationReport.summary.unverifiableCount}
            </strong>
            <button onClick={() => vm.clearValidationReport()}>{t.close}</button>
          </div>
          {vm.validationReport.results
            .filter(item => item.status !== 'PASSED')
            .slice(0, 20)
            .map(item => (
              <div key={item.objectId} className={s['bar']}>
                <span>
                  [{item.status}] {item.language}
                  {item.line ? ` L${item.line}:${item.column ?? 1}` : ''} — {item.message}
                </span>
              </div>
            ))}
        </section>
      )}
    </article>
  );
});
