// The shapes the API sends, mirrored from the Java records.

export interface PlanNode {
  id: number;
  type: string;
  relation: string | null;
  alias: string | null;
  index: string | null;
  subplan: string | null;
  details: Record<string, string>;
  estimate: number;
  actual: number;
  errorFactor: number;
  underestimated: boolean;
  stoppedEarly: boolean;
  neverExecuted: boolean;
  rows: number;
  loops: number;
  processes: number;
  selfMs: number;
  totalMs: number;
  rowsRemoved: number;
  buffers: { sharedHit: number; sharedRead: number; tempRead: number; tempWritten: number };
  children: PlanNode[];
}

export interface Timing {
  medianMs: number;
  minMs: number;
  maxMs: number;
  runsMs: number[];
  planningMs: number;
}

export interface PlanReport {
  root: PlanNode;
  timing: Timing;
  planMs: number;
  executionMs: number;
  settings: Record<string, string>;
}

export interface Finding {
  code: string;
  nodeId: number;
  severity: 'HIGH' | 'MEDIUM' | 'LOW';
  share: number;
  facts: Record<string, string | number | boolean>;
}

export interface Candidate {
  ddl: string;
  cost: number | null;
  used: boolean;
  estimatedBytes: number;
  reasons: string[];
  error: string | null;
}

export type Verdict = 'FASTER' | 'SLIGHTLY_FASTER' | 'NO_DIFFERENCE' | 'SLOWER';

/** A repeated measurement: median and range. */
export interface Spread {
  medianMs: number;
  minMs: number;
  maxMs: number;
}

export interface Proof {
  ddl: string[];
  plannerCost: number;
  used: boolean;
  sizeBytes: number;
  buildMs: number;
  insert: Spread;
  baseInsert: Spread;
  verdict: Verdict;
  plan: PlanReport;
}

export interface Analysis {
  baseline: { plan: PlanReport; findings: Finding[] } | null;
  search: { baseCost: number; candidates: Candidate[] } | null;
  proofs: Proof[];
  done: { measuredAt: string; server: Record<string, string>; probeRows: number } | null;
}

export interface Query {
  id: string;
  title: Record<string, string>;
  lesson: Record<string, string>;
  sql: string;
}

export interface Recording {
  query: Query;
  analysis: Analysis;
}

export const emptyAnalysis = (): Analysis => ({ baseline: null, search: null, proofs: [], done: null });

/** Folds one server event into the analysis collected so far. */
export function apply(analysis: Analysis, event: string, data: unknown): Analysis {
  switch (event) {
    case 'baseline':
      return { ...analysis, baseline: data as Analysis['baseline'] };
    case 'search':
      return { ...analysis, search: data as Analysis['search'] };
    case 'proof':
      return { ...analysis, proofs: [...analysis.proofs, data as Proof] };
    case 'done':
      return { ...analysis, done: data as Analysis['done'] };
    default:
      return analysis;
  }
}
