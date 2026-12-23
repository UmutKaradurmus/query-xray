// Where analyses come from: the running application, or recordings bundled into the static demo.
import type { Analysis, Query, Recording } from './model.ts';
import { serverEvents, type ServerEvent } from './stream.ts';

/** A refusal from the server, with PostgreSQL's error code when the database was the one refusing. */
export class Refused extends Error {
  constructor(message: string, readonly sqlState?: string) {
    super(message);
  }
}

export interface Source {
  live: boolean;
  queries(): Promise<Query[]>;
  recorded(queryId: string): Analysis | null;
  analyse(sql: string, signal: AbortSignal): AsyncIterable<ServerEvent>;
}

export function liveSource(): Source {
  return {
    live: true,
    queries: async () => (await fetch('api/queries')).json() as Promise<Query[]>,
    recorded: () => null,
    async *analyse(sql, signal) {
      const response = await fetch('api/analyses', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ sql }), signal });
      if (!response.ok || !response.body) {
        const problem = (await response.json().catch(() => null)) as { detail?: string; sqlState?: string } | null;
        throw new Refused(problem?.detail ?? '', problem?.sqlState);
      }
      yield* serverEvents(response.body);
    },
  };
}

export function recordedSource(recordings: Recording[]): Source {
  return {
    live: false,
    queries: async () => recordings.map((r) => r.query),
    recorded: (id) => recordings.find((r) => r.query.id === id)?.analysis ?? null,
    // The demo offers no way to start an analysis.
    async *analyse() {},
  };
}
