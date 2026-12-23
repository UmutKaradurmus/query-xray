// A small SQL tokenizer for colouring; it only needs to be right about strings, comments and words.

export type TokenKind = 'keyword' | 'function' | 'string' | 'number' | 'comment' | 'plain';

export interface Token {
  kind: TokenKind;
  text: string;
}

const KEYWORDS = new Set(
  ('select from where and or not in is null like ilike between join left right inner outer full cross on group by order having limit offset ' +
    'with as materialized union all distinct asc desc case when then else end exists any create index using include date timestamptz interval true false').split(' '),
);

const PATTERN = /(--[^\n]*|\/\*[\s\S]*?(?:\*\/|$))|('(?:[^']|'')*'?)|(\b\d+(?:\.\d+)?\b)|([A-Za-z_][A-Za-z0-9_]*)|([\s\S])/g;

export function tokenize(sql: string): Token[] {
  const tokens: Token[] = [];
  const push = (kind: TokenKind, text: string) => {
    const last = tokens[tokens.length - 1];
    if (last && kind === 'plain' && last.kind === 'plain') last.text += text;
    else tokens.push({ kind, text });
  };
  for (const match of sql.matchAll(PATTERN)) {
    const [text, comment, string, num, word] = match;
    if (comment) push('comment', text);
    else if (string) push('string', text);
    else if (num) push('number', text);
    else if (word) {
      if (KEYWORDS.has(word.toLowerCase())) push('keyword', text);
      else push(sql[match.index + text.length] === '(' ? 'function' : 'plain', text);
    } else push('plain', text);
  }
  return tokens;
}

const escape = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

export function highlight(sql: string): string {
  return tokenize(sql)
    .map((t) => (t.kind === 'plain' ? escape(t.text) : `<span class="t-${t.kind}">${escape(t.text)}</span>`))
    .join('');
}
