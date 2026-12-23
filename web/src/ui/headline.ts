// The answer in one glance: how long the query takes now, and how long with the index.
import { ms, times, type Lang } from '../format.ts';
import type { PlanReport, Proof, Timing } from '../model.ts';
import type { State, T } from '../state.ts';
import { shownProof } from '../state.ts';
import { h } from '../dom.ts';

/** Keeps the two bars between renders, so that the second one visibly shrinks. */
export class Headline {
  readonly element = h('div', { class: 'headline' });
  private readonly before = bar('before');
  private readonly after = bar('after');
  private readonly verdict = h('p', { class: 'factor' });
  private readonly note = h('p', { class: 'caption' });

  constructor() {
    this.element.append(h('div', { class: 'bars' }, this.before.row, this.after.row), this.verdict, this.note);
  }

  update(state: State, t: T): void {
    const baseline = state.analysis.baseline?.plan;
    this.element.hidden = !baseline;
    if (!baseline) return;
    const proof = shownProof(state);
    const none = Boolean(state.analysis.done) && state.analysis.proofs.length === 0;
    const scale = Math.max(baseline.timing.maxMs, proof?.plan.timing.maxMs ?? 0);
    this.before.set(t('before'), baseline.timing, scale, state.lang);
    this.after.row.hidden = !proof;
    if (proof) this.after.set(t('after'), proof.plan.timing, scale, state.lang);
    else this.after.collapse();
    this.verdict.replaceChildren(...verdictText(baseline, proof, none, state.lang, t));
    this.verdict.className = `factor ${proof ? proof.verdict : none ? 'none' : ''}`;
    this.note.textContent = none && !proof ? t('noIndexText') : t('medianOf', { n: baseline.timing.runsMs.length });
  }
}

function verdictText(baseline: PlanReport, proof: Proof | null, none: boolean, lang: Lang, t: T): (Node | string)[] {
  if (!proof) return none ? [t('noIndexHeadline')] : [];
  const before = baseline.timing.medianMs;
  const after = proof.plan.timing.medianMs;
  if (proof.verdict === 'NO_DIFFERENCE') return [t('verdictNO_DIFFERENCE')];
  const template = t(proof.verdict === 'SLOWER' ? 'slower' : 'faster', { x: '{x}' });
  const factor = times(lang, proof.verdict === 'SLOWER' ? after / before : before / Math.max(after, 0.001));
  const [head, tail] = template.split('{x}');
  return [head ?? '', h('b', {}, factor), tail ?? ''];
}

function bar(kind: string) {
  const label = h('span', { class: 'bar-label' });
  const value = h('b', { class: 'bar-value' });
  const solid = h('i', { class: 'solid' });
  const range = h('i', { class: 'range' });
  const row = h('div', { class: `bar ${kind}` }, label, h('span', { class: 'track' }, solid, range), value);
  return {
    row,
    set(text: string, timing: Timing, scale: number, lang: Lang) {
      label.textContent = text;
      value.textContent = ms(lang, timing.medianMs);
      solid.style.width = `${(timing.medianMs / scale) * 100}%`;
      range.style.left = `${(timing.minMs / scale) * 100}%`;
      range.style.width = `${((timing.maxMs - timing.minMs) / scale) * 100}%`;
    },
    collapse() {
      solid.style.width = '100%';
      range.style.width = '0';
    },
  };
}
