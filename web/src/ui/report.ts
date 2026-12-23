// The right-hand column: what hurts, what was tried, and what the measurements say.
import { highlight } from '../highlight.ts';
import { findingText } from '../findingTexts.ts';
import { bytes, ms, number, percent, type Lang } from '../format.ts';
import type { Candidate, Proof, Spread } from '../model.ts';
import type { Actions, State, T } from '../state.ts';
import { currentStep, steps } from '../state.ts';
import type { Key } from '../i18n.ts';
import { h } from '../dom.ts';

export function report(state: State, actions: Actions, t: T): HTMLElement[] {
  const { analysis } = state;
  if (!analysis.baseline) return [];
  const sections = [findings(state, actions, t)];
  if (analysis.proofs.length) sections.push(proofs(state, actions, t));
  if (analysis.search) sections.push(candidates(state, t));
  return sections;
}

function findings(state: State, actions: Actions, t: T): HTMLElement {
  const list = state.analysis.baseline!.findings;
  return h('section', { class: 'findings' },
    h('h2', {}, t('findings')),
    list.length === 0 ? h('p', { class: 'muted' }, t('noFindings')) : '',
    ...list.map((finding, i) => {
      const text = findingText(state.lang, finding);
      const open = state.openFinding === i;
      return h('article', { class: `finding ${finding.severity}${open ? ' open' : ''}` },
        h('button', { type: 'button', class: 'finding-head', 'data-key': `finding:${i}`, 'aria-expanded': String(open), onclick: () => actions.openFinding(i) },
          h('span', { class: 'finding-title' }, text.title),
          h('span', { class: 'finding-meta' },
            h('span', { class: `severity ${finding.severity}` }, t(`severity${finding.severity}` as Key)),
            t('shareOfTime', { p: percent(state.lang, finding.share) }))),
        open ? h('div', { class: 'finding-body' },
          h('p', {}, text.what),
          h('h4', {}, t('whatToDo')), h('p', {}, text.fix),
          h('h4', {}, t('whenNot')), h('p', {}, text.notWhen)) : '',
      );
    }),
  );
}

function sql(ddl: string): HTMLElement {
  const code = h('code', { class: 'ddl' });
  code.innerHTML = highlight(ddl.replace(/bookshop\./g, ''));
  return code;
}

function proofs(state: State, actions: Actions, t: T): HTMLElement {
  const step = currentStep(state);
  const before = state.analysis.baseline!.plan.timing;
  const scale = Math.max(before.medianMs, ...state.analysis.proofs.map((p) => p.plan.timing.medianMs));
  const option = (key: string, selected: boolean, onclick: () => void, ...content: (Node | string)[]) =>
    h('button', { type: 'button', class: 'option', 'data-key': key, 'aria-pressed': String(selected), onclick }, ...content);
  const mini = (value: number, kind: string) => h('span', { class: `mini ${kind}` }, h('i', { style: `width:${Math.max(1, (value / scale) * 100)}%` }), h('b', {}, ms(state.lang, value)));

  return h('section', { class: 'proofs' },
    h('h2', {}, t('proveIt')),
    h('p', { class: 'muted' }, t('proveIntro')),
    option('option:base', step.kind !== 'proof', () => actions.goTo(0),
      h('span', { class: 'option-title' }, t('original')), mini(before.medianMs, 'before')),
    ...state.analysis.proofs.map((proof, i) => {
      const selected = step.kind === 'proof' && step.index === i;
      return h('div', { class: `proof${selected ? ' selected' : ''}` },
        option(`option:${i}`, selected, () => actions.openProof(i),
          h('span', { class: 'option-title' }, ...proof.ddl.map(sql)),
          h('span', { class: `verdict ${proof.verdict}` }, t(`verdict${proof.verdict}` as Key)),
          mini(proof.plan.timing.medianMs, 'after')),
        selected ? proofFacts(state, proof, t) : '',
      );
    }),
  );
}

function proofFacts(state: State, proof: Proof, t: T): HTMLElement {
  const lang = state.lang;
  const rows = number(lang, state.analysis.done?.probeRows ?? 5000);
  const fact = (label: string, value: string) => h('div', {}, h('dt', {}, label), h('dd', {}, value));
  const copy = h('button', { type: 'button', class: 'copy', 'data-key': 'copy', onclick: () => {
    void navigator.clipboard?.writeText(proof.ddl.map((d) => `${d};`).join('\n')).then(() => (copy.textContent = t('copied')));
  } }, t('copy'));
  return h('div', { class: 'proof-facts' },
    proof.used ? '' : h('p', { class: 'warning' }, t('notUsed')),
    h('dl', {},
      fact(t('indexSize'), bytes(lang, proof.sizeBytes)),
      fact(t('buildTime'), ms(lang, proof.buildMs)),
      fact(t('writeCost', { n: rows }), `${ms(lang, proof.baseInsert.medianMs)} → ${ms(lang, proof.insert.medianMs)}`),
      fact(t('plannerCost'), `${number(lang, state.analysis.search!.baseCost)} → ${number(lang, proof.plannerCost)}`)),
    h('p', { class: 'spread' }, insertSpread(lang, proof, t)),
    copy);
}

/** The medians alone would look more exact than the measurement is. */
function insertSpread(lang: Lang, proof: Proof, t: T): string {
  const { insert, baseInsert } = proof;
  const range = (s: Spread) => `${ms(lang, s.minMs)} – ${ms(lang, s.maxMs)}`;
  const overlap = insert.minMs <= baseInsert.maxMs && baseInsert.minMs <= insert.maxMs;
  const text = t('insertRange', { without: range(baseInsert), with: range(insert) });
  return overlap ? `${text} ${t('insertNoise')}` : text;
}

function candidates(state: State, t: T): HTMLElement {
  const search = state.analysis.search!;
  const lang: Lang = state.lang;
  const open = currentStep(state).kind === 'planner' || (state.analysis.proofs.length === 0 && steps(state.analysis).length > 0);
  const row = (c: Candidate) => {
    const status = c.cost === null ? 'rejected' : c.used ? 'used' : 'ignored';
    return h('li', { class: status },
      sql(c.ddl),
      h('p', {},
        h('span', { class: 'status' }, c.cost === null ? t('rejected') : c.used ? t('wouldUse') : t('wouldNot')),
        c.cost === null ? ` ${c.error}` : ` ${t('cost')} ${number(lang, c.cost)} · ~${bytes(lang, c.estimatedBytes)}`,
        h('span', { class: 'reasons' }, ...c.reasons.map((r) => h('i', {}, t(`reason${r}` as Key))))));
  };
  return h('details', { class: 'candidates', open: open || undefined },
    h('summary', { 'data-key': 'candidates' }, t('candidates'), h('span', { class: 'count' }, search.candidates.length)),
    search.candidates.length
      ? h('p', { class: 'muted' }, t('candidatesIntro', { cost: number(lang, search.baseCost) }))
      : h('p', { class: 'muted' }, t('noCandidates')),
    h('ul', {}, ...search.candidates.map(row)));
}
