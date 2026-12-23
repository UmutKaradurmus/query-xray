// Records real analyses of the curated queries for the static demo.
// Usage (with the application running): node --experimental-strip-types scripts/record.ts [http://localhost:8401]
import { mkdirSync, writeFileSync } from 'node:fs';
import { apply, emptyAnalysis, type Query, type Recording } from '../src/model.ts';
import { serverEvents } from '../src/stream.ts';

const base = process.argv[2] ?? 'http://localhost:8401';
const out = new URL('../src/recordings/', import.meta.url);
mkdirSync(out, { recursive: true });

const queries = (await (await fetch(`${base}/api/queries`)).json()) as Query[];
const recordings: Recording[] = [];
for (const query of queries) {
  const response = await fetch(`${base}/api/analyses`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ sql: query.sql }),
  });
  if (!response.ok || !response.body) throw new Error(`${query.id}: ${response.status} ${await response.text()}`);
  let analysis = emptyAnalysis();
  for await (const event of serverEvents(response.body)) {
    if (event.name === 'problem') throw new Error(`${query.id}: ${JSON.stringify(event.data)}`);
    analysis = apply(analysis, event.name, event.data);
  }
  if (!analysis.done) throw new Error(`${query.id}: stream ended early`);
  recordings.push({ query, analysis });

  const before = analysis.baseline!.plan.timing.medianMs;
  console.log(`\n${query.id}: ${before.toFixed(2)} ms; findings ${analysis.baseline!.findings.map((f) => f.code).join(' ')}`);
  for (const c of analysis.search!.candidates) console.log(`   cand ${c.cost?.toFixed(0) ?? 'x'} ${c.used ? 'used' : '-'} ${c.ddl} ${c.error ?? ''}`);
  for (const p of analysis.proofs) {
    const t = p.plan.timing;
    console.log(`   PROOF ${p.verdict} ${t.medianMs.toFixed(2)} ms [${t.minMs.toFixed(2)}-${t.maxMs.toFixed(2)}] used=${p.used} ${(p.sizeBytes / 1024).toFixed(0)} kB, insert ${[p.baseInsert, p.insert].map((s) => `${s.medianMs.toFixed(0)} [${s.minMs.toFixed(0)}-${s.maxMs.toFixed(0)}]`).join(' -> ')} ms :: ${p.ddl.join(' ; ')}`);
  }
}

// Plans repeat their node details; shorten floats so the demo stays small.
const json = JSON.stringify(recordings, (_key, value) => (typeof value === 'number' ? Math.round(value * 1000) / 1000 : value));
writeFileSync(new URL('recordings.json', out), json);
console.log(`\nwrote ${recordings.length} recordings, ${(json.length / 1024).toFixed(0)} kB`);
