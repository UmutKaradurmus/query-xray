// The same plan for narrow screens: a tree read from the result downwards.
import { compact, ms, percent, type Lang } from '../format.ts';
import { heat, keys, totalMs } from '../layout.ts';
import type { PlanNode } from '../model.ts';
import type { T } from '../state.ts';
import { h } from '../dom.ts';
import { nodeTarget, nodeTitle } from './names.ts';

export function outline(root: PlanNode, reference: number, lang: Lang, t: T, selected: string | null, onSelect: (key: string) => void): HTMLElement {
  const names = keys(root);
  const total = totalMs(root);
  const list = h('ol', { class: 'outline' });
  const add = (node: PlanNode, depth: number) => {
    const key = names.get(node.id)!;
    const share = Math.min(1, node.selfMs / total);
    list.append(
      h('li', { style: `--depth:${Math.min(depth, 6)}` },
        h('button', { type: 'button', class: 'row', 'data-key': `node:${key}`, 'data-heat': heat(Math.min(1, node.selfMs / reference)), 'aria-pressed': String(selected === key), onclick: () => onSelect(key) },
          h('span', { class: 'row-name' }, h('b', {}, nodeTitle(node)), h('span', {}, nodeTarget(node))),
          h('span', { class: 'row-figures' },
            h('b', {}, node.neverExecuted ? t('neverRun') : ms(lang, node.selfMs)),
            h('span', {}, `${percent(lang, share)} · ${compact(lang, node.rows)} ↑`)))),
    );
    node.children.forEach((c) => add(c, depth + 1));
  };
  add(root, 0);
  return list;
}
