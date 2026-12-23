// Holds the state, lays out the page and redraws it after every change.
import { date, type Lang } from './format.ts';
import { translator, type Key } from './i18n.ts';
import { flatten, keys, totalMs } from './layout.ts';
import { apply, emptyAnalysis, type Query } from './model.ts';
import { currentStep, shownPlan, steps, type Actions, type State, type Step, type T } from './state.ts';
import { fill, h } from './dom.ts';
import { nodeDetail, timeStrip } from './ui/detail.ts';
import { PlanGraph } from './ui/graph.ts';
import { Headline } from './ui/headline.ts';
import { outline } from './ui/outline.ts';
import { report } from './ui/report.ts';
import { Sidebar } from './ui/sidebar.ts';
import { Refused, type Source } from './source.ts';

const REPOSITORY = 'https://github.com/UmutKaradurmus/query-xray';
const PLAY_INTERVAL_MS = 2600;

/** PostgreSQL error codes that deserve a plain sentence next to the server's own words. */
const WHY: Record<string, Key> = { '42P11': 'onlyOneQuery', '25006': 'readOnly', '42501': 'readOnly', '57014': 'tooSlow' };

export class App implements Actions {
  private state: State;
  private readonly narrow = matchMedia('(max-width: 900px)');
  private readonly header = h('header', {});
  private readonly sidebar: Sidebar;
  private readonly stepper = h('nav', { class: 'stepper' });
  private readonly status = h('div', { class: 'status-line', role: 'status' });
  private readonly headline = new Headline();
  private readonly toolbar = h('div', { class: 'toolbar' });
  private readonly graph = new PlanGraph();
  private readonly tree = h('div', { class: 'tree' });
  private readonly below = h('div', { class: 'below' });
  private readonly stage = h('main', { class: 'stage' });
  private readonly panel = h('aside', { class: 'report' });
  private timer: number | undefined;
  private request: AbortController | undefined;

  constructor(root: HTMLElement, private readonly source: Source, queries: Query[], lang: Lang) {
    this.state = {
      lang, queries, queryId: null, sql: '', analysis: emptyAnalysis(), step: 0, selected: null, openFinding: null,
      rowsMode: 'actual', running: null, problem: null, playing: false,
    };
    this.sidebar = new Sidebar(this, source.live);
    this.stage.append(this.stepper, this.status, this.headline.element, this.toolbar, this.graph.element, this.tree, this.below);
    root.append(this.header, this.sidebar.element, this.stage, this.panel);
    this.narrow.addEventListener('change', () => this.render());
    if (queries[0]) this.pick(queries[0].id);
    else this.render();
  }

  pick(queryId: string): void {
    const query = this.state.queries.find((q) => q.id === queryId);
    if (!query) return;
    this.request?.abort();
    this.stop();
    const analysis = this.source.recorded(queryId) ?? emptyAnalysis();
    this.state = { ...this.state, queryId, sql: query.sql, analysis, running: null, problem: null };
    this.showBest();
  }

  edit(sql: string): void {
    const query = this.state.queries.find((q) => q.sql === sql);
    this.state = { ...this.state, sql, queryId: query?.id ?? null };
    this.sidebar.update(this.state, this.t());
  }

  async analyse(): Promise<void> {
    if (this.state.running || !this.state.sql.trim()) return;
    this.request?.abort();
    this.request = new AbortController();
    this.stop();
    this.state = { ...this.state, analysis: emptyAnalysis(), step: 0, selected: null, openFinding: null, problem: null, running: { phase: 'MEASURING', current: 0, total: 0 } };
    this.render();
    try {
      for await (const event of this.source.analyse(this.state.sql, this.request.signal)) {
        if (event.name === 'stage') this.state = { ...this.state, running: event.data as State['running'] };
        else if (event.name === 'problem') {
          const { detail, sqlState } = event.data as { detail: string; sqlState: string };
          this.state = { ...this.state, problem: { message: detail, sqlState } };
        }
        else this.state = { ...this.state, analysis: apply(this.state.analysis, event.name, event.data) };
        if (event.name === 'baseline') this.goTo(steps(this.state.analysis).length - 1);
        else this.render();
      }
      this.state = { ...this.state, running: null };
      this.showBest();
    } catch (error) {
      if (this.request.signal.aborted) return;
      const refused = error instanceof Refused ? error : null;
      this.state = { ...this.state, running: null, problem: { message: refused?.message || this.t()('network'), sqlState: refused?.sqlState } };
      this.render();
    }
  }

  goTo(step: number): void {
    const all = steps(this.state.analysis);
    this.state = { ...this.state, step: Math.max(0, Math.min(step, all.length - 1)) };
    const current = currentStep(this.state);
    const finding = this.state.analysis.baseline?.findings[0];
    this.state.openFinding = current.kind === 'findings' ? 0 : null;
    this.state.selected = current.kind === 'findings' && finding ? this.keyOf(finding.nodeId) : this.costliest();
    this.render();
  }

  togglePlay(): void {
    if (this.state.playing) {
      this.stop();
      this.render();
      return;
    }
    const last = steps(this.state.analysis).length - 1;
    this.state = { ...this.state, playing: true };
    this.goTo(this.state.step >= last ? 0 : this.state.step + 1);
    this.timer = window.setInterval(() => {
      if (this.state.step >= steps(this.state.analysis).length - 1) {
        this.stop();
        this.render();
      } else this.goTo(this.state.step + 1);
    }, PLAY_INTERVAL_MS);
  }

  select(key: string): void {
    this.state = { ...this.state, selected: key };
    this.render();
  }

  openFinding(index: number): void {
    const finding = this.state.analysis.baseline?.findings[index];
    if (!finding) return;
    this.stop();
    const step = steps(this.state.analysis).findIndex((s) => s.kind === 'findings');
    const open = this.state.openFinding === index ? null : index;
    this.state = { ...this.state, step, openFinding: open };
    this.state.selected = this.keyOf(finding.nodeId);
    this.render();
  }

  openProof(index: number): void {
    this.stop();
    this.goTo(steps(this.state.analysis).findIndex((s) => s.kind === 'proof' && s.index === index));
  }

  setRowsMode(rowsMode: State['rowsMode']): void {
    this.state = { ...this.state, rowsMode };
    this.render();
  }

  setLang(lang: Lang): void {
    const url = new URL(location.href);
    url.searchParams.set('lang', lang);
    history.replaceState(null, '', url);
    this.state = { ...this.state, lang };
    this.render();
  }

  /** Opens on the fastest proven option: the moment the whole analysis leads to. */
  private showBest(): void {
    const all = steps(this.state.analysis);
    const proofs = this.state.analysis.proofs;
    if (proofs.length) {
      // Timings this close cannot tell two indexes apart, so the smaller one wins.
      const fastest = Math.min(...proofs.map((p) => p.plan.timing.medianMs));
      const close = proofs.filter((p) => p.plan.timing.medianMs <= Math.max(fastest * 1.5, fastest + 0.05));
      const best = proofs.indexOf(close.reduce((a, b) => (b.sizeBytes < a.sizeBytes ? b : a)));
      this.goTo(all.findIndex((s) => s.kind === 'proof' && s.index === best));
    } else {
      this.goTo(all.findIndex((s) => s.kind === 'findings'));
    }
  }

  private stop(): void {
    window.clearInterval(this.timer);
    this.state.playing = false;
  }

  private keyOf(nodeId: number): string | null {
    const plan = this.state.analysis.baseline?.plan;
    return plan ? (keys(plan.root).get(nodeId) ?? null) : null;
  }

  private costliest(): string | null {
    const plan = shownPlan(this.state);
    if (!plan) return null;
    const node = flatten(plan.root).reduce((a, b) => (b.selfMs > a.selfMs ? b : a));
    return keys(plan.root).get(node.id) ?? null;
  }

  private t(): T {
    return translator(this.state.lang);
  }

  private render(): void {
    const t = this.t();
    const { lang, analysis } = this.state;
    document.documentElement.lang = lang;
    document.title = t('title');
    this.renderHeader(t);
    this.sidebar.update(this.state, t);
    this.renderStepper(t);
    this.renderStatus(t);
    this.headline.update(this.state, t);

    const plan = shownPlan(this.state);
    const narrow = this.narrow.matches;
    this.toolbar.hidden = !plan;
    this.graph.element.hidden = !plan || narrow;
    this.tree.hidden = !plan || !narrow;
    this.below.hidden = !plan;
    if (plan) {
      const select = (key: string) => this.select(key);
      fill(this.toolbar,
        h('div', {}, h('h2', {}, t('plan')), h('p', { class: 'caption' }, narrow ? t('planHintNarrow') : t('planHint'))),
        narrow ? null : h('div', { class: 'segmented', role: 'group', 'aria-label': t('rowsMode') },
          ...(['actual', 'estimate'] as const).map((mode) => h('button', { type: 'button', 'data-key': `mode:${mode}`, 'aria-pressed': String(this.state.rowsMode === mode), onclick: () => this.setRowsMode(mode) },
            t(mode === 'actual' ? 'actualRows' : 'estimatedRows')))));
      if (narrow) fill(this.tree, outline(plan.root, totalMs(analysis.baseline!.plan.root), lang, t, this.state.selected, select));
      else this.graph.update(plan.root, { lang, t, selected: this.state.selected, rowsMode: this.state.rowsMode, reference: totalMs(analysis.baseline!.plan.root), onSelect: select });
      const names = keys(plan.root);
      const node = flatten(plan.root).find((n) => names.get(n.id) === this.state.selected) ?? plan.root;
      const server = analysis.done?.server;
      fill(this.below,
        timeStrip(plan, totalMs(analysis.baseline!.plan.root), lang, t, this.state.selected, select),
        nodeDetail(node, plan, lang, t),
        server ? h('p', { class: 'caption environment' }, t('environment', { version: server.server_version!.split(' ')[0]!, buffers: server.shared_buffers!, mem: server.work_mem!, jit: server.jit! })) : null);
    }
    fill(this.panel, ...report(this.state, this, t));
    this.panel.hidden = !analysis.baseline;
    // On the planner step the list of candidates is the point; bring it up when the column scrolls on its own.
    if (currentStep(this.state).kind === 'planner' && !narrow) {
      const list = this.panel.querySelector<HTMLElement>('.candidates');
      if (list) this.panel.scrollTo({ top: list.offsetTop - this.panel.offsetTop - 14 });
    } else this.panel.scrollTo({ top: 0 });
  }

  private renderHeader(t: T): void {
    const done = this.state.analysis.done;
    const provenance = done ? t(this.source.live ? 'measuredNow' : 'recorded', { date: date(this.state.lang, done.measuredAt) }) : '';
    fill(this.header,
      h('div', { class: 'brand' },
        h('span', { class: 'mark', 'aria-hidden': 'true' }),
        h('h1', {}, t('title')),
        h('p', {}, t('tagline'))),
      h('p', { class: 'provenance' }, provenance),
      h('a', { class: 'source', href: REPOSITORY, target: '_blank', rel: 'noopener', 'data-key': 'source' }, t('source')),
      h('div', { class: 'segmented', role: 'group', 'aria-label': t('language') },
        ...(['en', 'tr'] as const).map((l) => h('button', { type: 'button', lang: l, 'data-key': `lang:${l}`, 'aria-pressed': String(this.state.lang === l), onclick: () => this.setLang(l) }, l.toUpperCase()))));
  }

  private renderStepper(t: T): void {
    const all = steps(this.state.analysis);
    this.stepper.hidden = all.length === 0;
    this.stepper.setAttribute('aria-label', t('steps'));
    const label = (step: Step) =>
      step.kind === 'proof' ? t('stepProof', { n: step.index + 1 }) : t(step.kind === 'query' ? 'stepQuery' : step.kind === 'findings' ? 'stepFindings' : 'stepPlanner');
    const control = (key: string, name: string, symbol: string, onclick: () => void, disabled = false) =>
      h('button', { type: 'button', class: 'control', 'data-key': key, 'aria-label': name, title: name, disabled, onclick }, symbol);
    fill(this.stepper,
      h('div', { class: 'controls' },
        control('previous', t('previous'), '‹', () => { this.stop(); this.goTo(this.state.step - 1); }, this.state.step === 0),
        control('play', this.state.playing ? t('pause') : t('play'), this.state.playing ? '❚❚' : '▶', () => this.togglePlay(), Boolean(this.state.running)),
        control('next', t('next'), '›', () => { this.stop(); this.goTo(this.state.step + 1); }, this.state.step >= all.length - 1)),
      h('ol', {}, ...all.map((step, i) => h('li', { class: i < this.state.step ? 'past' : '' },
        h('button', { type: 'button', 'data-key': `step:${i}`, 'aria-current': i === this.state.step ? 'step' : undefined, onclick: () => { this.stop(); this.goTo(i); } }, label(step))))));
    // Scroll only the step list: scrollIntoView would also move the page, or the page embedding it.
    const list = this.stepper.querySelector('ol');
    const current = list?.querySelector<HTMLElement>('[aria-current]');
    if (list && current) list.scrollLeft = current.offsetLeft - list.offsetLeft - (list.clientWidth - current.offsetWidth) / 2;
  }

  private renderStatus(t: T): void {
    const { running, problem, analysis } = this.state;
    this.status.className = `status-line${problem ? ' problem' : running ? ' running' : analysis.baseline ? '' : ' empty'}`;
    if (problem) {
      const why = problem.sqlState ? WHY[problem.sqlState] : undefined;
      fill(this.status, h('h2', {}, t('errorTitle')), why ? h('strong', {}, t(why)) : null, h('p', {}, problem.message));
    } else if (running) {
      fill(this.status, h('p', {}, t(`stage${running.phase}` as 'stagePROVING', { i: running.current, n: running.total })), h('span', { class: 'progress', 'aria-hidden': 'true' }));
    } else if (!analysis.baseline) {
      fill(this.status, h('h2', {}, t('emptyTitle')), h('p', {}, t('emptyText')));
    } else fill(this.status);
  }
}
