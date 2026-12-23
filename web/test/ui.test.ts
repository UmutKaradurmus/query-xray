import { describe, expect, it } from 'vitest';
import { findingCodes, findingText, translatedCodes } from '../src/findingTexts.ts';
import { bytes, compact, ms, percent, times } from '../src/format.ts';
import { highlight, tokenize } from '../src/highlight.ts';
import { dictionaries } from '../src/i18n.ts';
import { edgeWidth, flatten, heat, keys, layout } from '../src/layout.ts';
import { apply, emptyAnalysis, type PlanNode, type Recording } from '../src/model.ts';
import { serverEvents } from '../src/stream.ts';
import recorded from '../src/recordings/recordings.json';

const recordings = recorded as unknown as Recording[];
const plans = recordings.flatMap((r) => [r.analysis.baseline!.plan, ...r.analysis.proofs.map((p) => p.plan)]);

describe('formatting', () => {
  it('uses the decimal mark and units of the language', () => {
    expect(ms('en', 0.034)).toBe('0.034 ms');
    expect(ms('tr', 33.31)).toBe('33,3 ms');
    expect(ms('tr', 1395)).toBe('1,40 sn');
    expect(percent('en', 0.84)).toBe('84%');
    expect(percent('tr', 0.84)).toBe('%84');
    expect(percent('tr', 0.002)).toBe('<%1');
    expect(times('tr', 3)).toBe('3,0 kat');
    expect(bytes('en', 98_304)).toBe('96 kB');
  });

  it('does not abbreviate a Turkish thousand as B', () => {
    expect(compact('tr', 13_000)).toContain('bin');
    expect(compact('en', 3_000_000)).toBe('3M');
  });
});

describe('highlighter', () => {
  it('keeps the statement intact and escapes markup', () => {
    const sql = "SELECT '<b> -- not a comment' FROM t -- a comment\nWHERE a <> 1";
    expect(tokenize(sql).map((t) => t.text).join('')).toBe(sql);
    expect(highlight(sql)).not.toContain('<b>');
    expect(tokenize(sql).filter((t) => t.kind === 'comment').map((t) => t.text)).toEqual(['-- a comment']);
  });
});

describe('translations', () => {
  it('are complete in both languages, with the same placeholders', () => {
    for (const [key, english] of Object.entries(dictionaries.en)) {
      const turkish = dictionaries.tr[key as keyof typeof dictionaries.en];
      expect(turkish, key).toBeTruthy();
      expect(turkish.match(/\{\w+\}/g)?.sort() ?? [], key).toEqual(english.match(/\{\w+\}/g)?.sort() ?? []);
    }
    expect(translatedCodes.tr).toEqual(translatedCodes.en);
  });

  it('cover every finding in the recordings', () => {
    for (const finding of recordings.flatMap((r) => r.analysis.baseline!.findings)) {
      expect(findingCodes).toContain(finding.code);
      for (const lang of ['en', 'tr'] as const) {
        const text = findingText(lang, finding);
        expect(text.what).not.toContain('undefined');
        expect(text.what).not.toContain('NaN');
      }
    }
  });
});

describe('plan layout', () => {
  const overlap = (a: { x: number; y: number; width: number; height: number }, b: typeof a) =>
    a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height;

  it('places no node on top of another in any recorded plan', () => {
    for (const plan of plans) {
      const { nodes, edges } = layout(plan.root);
      expect(nodes).toHaveLength(flatten(plan.root).length);
      expect(edges).toHaveLength(nodes.length - 1);
      nodes.forEach((a, i) => nodes.slice(i + 1).forEach((b) => expect(overlap(a, b)).toBe(false)));
      expect(nodes.every((n) => n.y >= 0 && n.x >= 0)).toBe(true);
      expect(edges.every((e) => e.from.x < e.to.x)).toBe(true);
    }
  });

  it('gives the scan of a table the same key before and after the index, so it can morph', () => {
    const [first] = recordings;
    const scanKey = (root: PlanNode) => keys(root).get(flatten(root).find((n) => n.relation === 'orders')!.id);
    expect(scanKey(first!.analysis.proofs[0]!.plan.root)).toBe(scanKey(first!.analysis.baseline!.plan.root));
  });

  it('draws more rows as a thicker line and more time as a hotter node', () => {
    expect(edgeWidth(1_000_000)).toBeGreaterThan(edgeWidth(14));
    expect([0, 0.1, 0.2, 0.5, 0.9].map(heat)).toEqual([0, 1, 2, 3, 4]);
  });
});

describe('recordings', () => {
  it('are complete runs whose verdicts follow from their timings', () => {
    expect(recordings.length).toBeGreaterThanOrEqual(10);
    for (const { analysis } of recordings) {
      expect(analysis.done?.measuredAt).toBeTruthy();
      const before = analysis.baseline!.plan.timing;
      for (const proof of analysis.proofs) {
        const after = proof.plan.timing;
        if (proof.verdict === 'FASTER' || proof.verdict === 'SLIGHTLY_FASTER') expect(after.maxMs).toBeLessThan(before.minMs);
        if (proof.verdict === 'NO_DIFFERENCE') expect(after.minMs <= before.maxMs && after.maxMs >= before.minMs).toBe(true);
      }
    }
  });
});

describe('server-sent events', () => {
  it('are reassembled across arbitrary chunk boundaries', async () => {
    const wire = 'event:stage\ndata:{"phase":"MEASURING"}\n\nevent:done\ndata:{"a":"ş"}\n\n';
    const bytesOfWire = new TextEncoder().encode(wire);
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        for (let i = 0; i < bytesOfWire.length; i += 7) controller.enqueue(bytesOfWire.slice(i, i + 7));
        controller.close();
      },
    });
    const events = [];
    for await (const event of serverEvents(body)) events.push(event);
    expect(events).toEqual([{ name: 'stage', data: { phase: 'MEASURING' } }, { name: 'done', data: { a: 'ş' } }]);
    expect(apply(emptyAnalysis(), 'done', events[1]!.data).done).toEqual({ a: 'ş' });
  });
});
