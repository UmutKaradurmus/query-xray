// The plan as a flow. Elements are kept between renders and moved, so that one plan turns into the next.
import { compact, ms, percent, times, type Lang } from '../format.ts';
import { edgeWidth, heat, layout, type Edge, type Placed } from '../layout.ts';
import type { PlanNode } from '../model.ts';
import type { T } from '../state.ts';
import { h } from '../dom.ts';
import { nodeTarget, nodeTitle } from './names.ts';

const SVG = 'http://www.w3.org/2000/svg';
const PADDING = 18;
const MIN_SCALE = 0.7;

export interface GraphOptions {
  lang: Lang;
  t: T;
  selected: string | null;
  rowsMode: 'actual' | 'estimate';
  /** Run time of the original plan. */
  reference: number;
  onSelect(key: string): void;
}

export class PlanGraph {
  readonly element = h('div', { class: 'graph' });
  private readonly canvas = h('div', { class: 'canvas' });
  private readonly sizer = h('div', { class: 'sizer' });
  private readonly svg = document.createElementNS(SVG, 'svg');
  private readonly nodes = new Map<string, HTMLButtonElement>();
  private readonly edges = new Map<string, { path: SVGPathElement; label: SVGTextElement }>();
  private size = { width: 1, height: 1 };

  constructor() {
    this.svg.setAttribute('aria-hidden', 'true');
    this.canvas.append(this.svg);
    this.sizer.append(this.canvas);
    this.element.append(this.sizer);
    new ResizeObserver(() => this.fit()).observe(this.element);
  }

  update(root: PlanNode, options: GraphOptions): void {
    const plan = layout(root, options.reference);
    this.size = { width: plan.width + 2 * PADDING, height: plan.height + 2 * PADDING };
    this.updateEdges(plan.edges, options);
    this.updateNodes(plan.nodes, options);
    this.fit();
    this.reveal(plan.nodes.find((n) => n.key === options.selected));
  }

  /** A plan wider than the pane scrolls; keep the selected node in sight. */
  private reveal(node: Placed | undefined): void {
    if (!node || !this.element.clientWidth) return;
    const scale = this.sizer.offsetWidth / this.size.width;
    const left = (node.x + PADDING) * scale;
    const right = left + node.width * scale;
    if (left < this.element.scrollLeft || right > this.element.scrollLeft + this.element.clientWidth) {
      this.element.scrollTo({ left: left - (this.element.clientWidth - node.width * scale) / 2 });
    }
  }

  private fit(): void {
    const { clientWidth, clientHeight } = this.element;
    if (!clientWidth) return;
    const scale = Math.max(MIN_SCALE, Math.min(1.3, clientWidth / this.size.width, clientHeight / this.size.height));
    const width = this.size.width * scale;
    const height = this.size.height * scale;
    this.sizer.style.width = `${width}px`;
    this.sizer.style.height = `${height}px`;
    this.canvas.style.width = `${this.size.width}px`;
    this.canvas.style.height = `${this.size.height}px`;
    this.canvas.style.transform = `scale(${scale})`;
    this.svg.setAttribute('width', String(this.size.width));
    this.svg.setAttribute('height', String(this.size.height));
  }

  private updateNodes(placed: Placed[], { lang, t, selected, onSelect }: GraphOptions): void {
    const present = new Set(placed.map((p) => p.key));
    for (const [key, element] of this.nodes) {
      if (!present.has(key)) {
        this.nodes.delete(key);
        leave(element);
      }
    }
    // Sources first, so that the keyboard walks the plan in the direction the rows flow.
    for (const p of [...placed].sort((a, b) => a.x - b.x || a.y - b.y)) {
      let element = this.nodes.get(p.key);
      if (!element) {
        element = h('button', { type: 'button', class: 'node entering', 'data-key': `node:${p.key}` });
        element.addEventListener('click', () => onSelect(p.key));
        this.nodes.set(p.key, element);
        this.canvas.append(element);
        requestAnimationFrame(() => requestAnimationFrame(() => element!.classList.remove('entering')));
      }
      const node = p.node;
      element.style.transform = `translate(${p.x + PADDING}px, ${p.y + PADDING}px)`;
      element.style.width = `${p.width}px`;
      element.style.height = `${p.height}px`;
      element.dataset.heat = String(heat(p.weight));
      element.classList.toggle('never', node.neverExecuted);
      element.setAttribute('aria-pressed', String(selected === p.key));
      const badge = node.errorFactor >= 10 && !(node.stoppedEarly && !node.underestimated);
      element.replaceChildren(
        h('span', { class: 'node-type' }, nodeTitle(node)),
        h('span', { class: 'node-target' }, nodeTarget(node)),
        h('span', { class: 'node-figures' },
          h('b', {}, node.neverExecuted ? t('neverRun') : ms(lang, node.selfMs)),
          node.neverExecuted ? '' : h('span', {}, percent(lang, p.share))),
        badge ? h('span', { class: 'node-badge', title: t('offBy', { x: times(lang, node.errorFactor) }) }, `${node.underestimated ? '↑' : '↓'}${times(lang, node.errorFactor)}`) : '',
      );
    }
  }

  private updateEdges(edges: Edge[], { lang, rowsMode }: GraphOptions): void {
    const present = new Set(edges.map((e) => e.key));
    for (const [key, { path, label }] of this.edges) {
      if (!present.has(key)) {
        this.edges.delete(key);
        path.remove();
        label.remove();
      }
    }
    for (const edge of edges) {
      let element = this.edges.get(edge.key);
      if (!element) {
        element = { path: document.createElementNS(SVG, 'path'), label: document.createElementNS(SVG, 'text') };
        this.svg.prepend(element.path);
        this.svg.append(element.label);
        this.edges.set(edge.key, element);
      }
      const { from, to } = edge;
      const x1 = from.x + from.width + PADDING;
      const y1 = from.y + from.height / 2 + PADDING;
      const x2 = to.x + PADDING;
      const y2 = to.y + to.height / 2 + PADDING;
      const bend = (x2 - x1) / 2;
      const d = `M${x1} ${y1} C${x1 + bend} ${y1} ${x2 - bend} ${y2} ${x2} ${y2}`;
      // Estimates are per execution, so they are multiplied by the loops to compare with all rows that flowed.
      const rows = rowsMode === 'actual' ? from.node.rows : from.node.estimate * (from.node.loops / Math.max(1, from.node.processes));
      element.path.setAttribute('d', d);
      element.path.style.setProperty('d', `path("${d}")`);
      element.path.style.strokeWidth = String(edgeWidth(rows));
      element.path.setAttribute('class', `edge${edge.side ? ' side' : ''}${rowsMode === 'estimate' ? ' estimate' : ''}`);
      element.label.textContent = `${rowsMode === 'estimate' ? '~' : ''}${compact(lang, rows)}`;
      element.label.setAttribute('x', String((x1 + x2) / 2));
      element.label.setAttribute('y', String((y1 + y2) / 2 - edgeWidth(rows) / 2 - 4));
    }
  }
}

function leave(element: HTMLElement): void {
  element.classList.add('leaving');
  element.removeAttribute('data-key');
  element.setAttribute('aria-hidden', 'true');
  element.tabIndex = -1;
  setTimeout(() => element.remove(), 450);
}
