// Query list and SQL. In live mode the statement can be edited; the highlighted copy lies beneath the textarea.
import { highlight } from '../highlight.ts';
import type { Actions, State, T } from '../state.ts';
import { fill, h } from '../dom.ts';

export class Sidebar {
  readonly element = h('aside', { class: 'sidebar' });
  private readonly list = h('div', { class: 'query-list' });
  private readonly lesson = h('p', { class: 'lesson' });
  private readonly caption = h('h2', {});
  private readonly code = h('code', {});
  private readonly input = h('textarea', { spellcheck: 'false', autocomplete: 'off', autocapitalize: 'off', maxlength: 10000, 'data-key': 'sql' });
  private readonly footer = h('div', { class: 'run' });

  constructor(private readonly actions: Actions, private readonly live: boolean) {
    const editor = h('div', { class: 'editor' }, h('pre', { 'aria-hidden': live ? 'true' : undefined }, this.code), live ? this.input : '');
    this.input.addEventListener('input', () => actions.edit(this.input.value));
    this.input.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
        e.preventDefault();
        actions.analyse();
      }
    });
    this.element.append(this.list, h('div', { class: 'sql' }, this.caption, editor, this.footer), this.lesson);
  }

  update(state: State, t: T): void {
    const query = state.queries.find((q) => q.id === state.queryId);
    this.caption.textContent = this.live ? t('statementLive') : t('statement');
    this.input.setAttribute('aria-label', t('statementLive'));
    this.code.innerHTML = `${highlight(state.sql)}\n`;
    if (this.input.value !== state.sql) this.input.value = state.sql;
    this.lesson.textContent = query?.lesson[state.lang] ?? '';
    this.lesson.hidden = !query;

    const choose = h('select', { 'data-key': 'query-select', 'aria-label': t('queries'), onchange: (e) => this.actions.pick((e.target as HTMLSelectElement).value) },
      ...(query ? [] : [h('option', { value: '' }, '—')]),
      ...state.queries.map((q) => h('option', { value: q.id, selected: q.id === state.queryId }, q.title[state.lang] ?? q.id)));
    fill(this.list,
      h('h2', {}, t('queries')),
      choose,
      h('ul', {}, ...state.queries.map((q) => h('li', {},
        h('button', { type: 'button', 'data-key': `query:${q.id}`, 'aria-current': q.id === state.queryId ? 'true' : undefined, onclick: () => this.actions.pick(q.id) }, q.title[state.lang] ?? q.id)))));

    fill(this.footer, ...(this.live
      ? [h('button', { type: 'button', class: 'primary', 'data-key': 'analyse', disabled: Boolean(state.running) || !state.sql.trim(), onclick: () => this.actions.analyse() },
          state.running ? t('analysing') : t('analyse')), h('span', { class: 'muted' }, t('shortcut'))]
      : [h('p', { class: 'muted' }, t('demoNote'))]));
  }
}
