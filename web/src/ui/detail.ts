// Everything known about the selected node, and where the time of the whole plan goes.
import { compact, ms, number, percent, times, type Lang } from '../format.ts';
import { flatten, heat, keys, totalMs } from '../layout.ts';
import type { PlanNode, PlanReport } from '../model.ts';
import type { T } from '../state.ts';
import type { Key } from '../i18n.ts';
import { h } from '../dom.ts';
import { nodeTarget, nodeTitle } from './names.ts';

/** The share of each node's own time, drawn as one bar. Slivers are left out rather than shown as noise. */
/** Coloured like the graph: against the original plan's time, so a fixed query looks cool. */
export function timeStrip(plan: PlanReport, reference: number, lang: Lang, t: T, selected: string | null, onSelect: (key: string) => void): HTMLElement {
  const names = keys(plan.root);
  const total = totalMs(plan.root);
  const parts = flatten(plan.root)
    .map((node) => ({ node, share: node.selfMs / total }))
    .filter((p) => p.share >= 0.02)
    .sort((a, b) => b.share - a.share);
  return h('div', { class: 'strip-block' },
    h('p', { class: 'caption' }, t('selfTimeStrip')),
    h('div', { class: 'strip' }, ...parts.map(({ node, share }) => {
      const key = names.get(node.id)!;
      const label = `${nodeTitle(node)} ${nodeTarget(node)} · ${ms(lang, node.selfMs)} · ${percent(lang, share)}`;
      return h('button', {
        type: 'button', 'data-key': `strip:${key}`, 'data-heat': heat(Math.min(1, node.selfMs / reference)), style: `flex-grow:${share}`, title: label, 'aria-label': label,
        'aria-pressed': String(selected === key), onclick: () => onSelect(key),
      }, share >= 0.18 ? `${nodeTitle(node)} ${percent(lang, share)}` : share >= 0.07 ? percent(lang, share) : '');
    })),
  );
}

const CONDITIONS: Key[] = ['indexCond', 'recheckCond', 'hashCond', 'mergeCond', 'joinFilter', 'filter', 'sortKey', 'groupKey'];
const FACTS: Key[] = ['joinType', 'strategy', 'sortMethod', 'memory', 'disk', 'batches', 'workers'];

export function nodeDetail(node: PlanNode, plan: PlanReport, lang: Lang, t: T): HTMLElement {
  const stat = (label: string, value: string, note = '', tone = '') =>
    h('div', { class: `stat ${tone}` }, h('dt', {}, label), h('dd', {}, value, note ? h('small', {}, note) : ''));
  const buffers = node.buffers;
  const bufferText = [
    buffers.sharedHit ? t('bufferHit', { n: compact(lang, buffers.sharedHit) }) : '',
    buffers.sharedRead ? t('bufferRead', { n: compact(lang, buffers.sharedRead) }) : '',
    buffers.tempWritten ? t('bufferTemp', { n: compact(lang, buffers.tempWritten) }) : '',
  ].filter(Boolean).join(', ');
  const wrong = node.errorFactor >= 10 && !(node.stoppedEarly && !node.underestimated);

  return h('section', { class: 'detail', 'aria-live': 'polite' },
    h('h3', {}, nodeTitle(node), h('span', {}, [nodeTarget(node), node.index && node.relation ? `· ${node.index.replace(/^new:/, `${t('newIndex')}:`)}` : ''].join(' '))),
    h('dl', { class: 'stats' },
      stat(t('selfTime'), node.neverExecuted ? t('neverRun') : ms(lang, node.selfMs), percent(lang, node.selfMs / totalMs(plan.root))),
      stat(t('totalWithChildren'), ms(lang, node.totalMs)),
      stat(t('estimated'), number(lang, node.estimate), node.processes > 1 ? t('perExecution') : ''),
      stat(t('actual'), number(lang, node.actual), wrong ? t('offBy', { x: times(lang, node.errorFactor) }) : node.stoppedEarly ? t('stoppedEarly') : '', wrong ? 'wrong' : ''),
      node.loops > 1 ? stat(node.processes > 1 ? `${t('loops')} / ${t('processes')}` : t('loops'), node.processes > 1 ? `${number(lang, node.loops)} / ${node.processes}` : number(lang, node.loops)) : '',
      node.rowsRemoved >= 1 ? stat(t('removed'), number(lang, node.rowsRemoved)) : '',
      bufferText ? stat(t('buffers'), bufferText) : '',
      ...FACTS.filter((k) => node.details[k]).map((k) => stat(t(k), node.details[k]!)),
    ),
    h('dl', { class: 'conditions' }, ...CONDITIONS.filter((k) => node.details[k]).flatMap((k) => [h('dt', {}, t(k)), h('dd', {}, h('code', {}, node.details[k]!))])),
  );
}
