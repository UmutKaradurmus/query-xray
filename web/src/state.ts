import type { Lang } from './format.ts';
import type { Key } from './i18n.ts';
import type { Analysis, PlanReport, Proof, Query } from './model.ts';

export type Step = { kind: 'query' } | { kind: 'findings' } | { kind: 'planner' } | { kind: 'proof'; index: number };

export interface State {
  lang: Lang;
  queries: Query[];
  queryId: string | null;
  sql: string;
  analysis: Analysis;
  step: number;
  /** Stable key of the selected plan node, see layout.keys. */
  selected: string | null;
  openFinding: number | null;
  rowsMode: 'actual' | 'estimate';
  running: { phase: string; current: number; total: number } | null;
  problem: { message: string; sqlState?: string } | null;
  playing: boolean;
}

export interface Actions {
  pick(queryId: string): void;
  edit(sql: string): void;
  analyse(): void;
  goTo(step: number): void;
  togglePlay(): void;
  select(key: string): void;
  openFinding(index: number): void;
  openProof(index: number): void;
  setRowsMode(mode: State['rowsMode']): void;
  setLang(lang: Lang): void;
}

export type T = (key: Key, values?: Record<string, string | number>) => string;

export function steps(analysis: Analysis): Step[] {
  if (!analysis.baseline) return [];
  const list: Step[] = [{ kind: 'query' }];
  if (analysis.baseline.findings.length) list.push({ kind: 'findings' });
  if (analysis.search) list.push({ kind: 'planner' });
  analysis.proofs.forEach((_, index) => list.push({ kind: 'proof', index }));
  return list;
}

export function currentStep(state: State): Step {
  return steps(state.analysis)[state.step] ?? { kind: 'query' };
}

export function shownProof(state: State): Proof | null {
  const step = currentStep(state);
  return step.kind === 'proof' ? (state.analysis.proofs[step.index] ?? null) : null;
}

export function shownPlan(state: State): PlanReport | null {
  return shownProof(state)?.plan ?? state.analysis.baseline?.plan ?? null;
}
