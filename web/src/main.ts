import './style.css';
import { App } from './app.ts';
import type { Lang } from './format.ts';
import type { Recording } from './model.ts';
import { liveSource, recordedSource, type Source } from './source.ts';

async function start(): Promise<void> {
  const requested = new URLSearchParams(location.search).get('lang') ?? navigator.language;
  const lang: Lang = requested.toLowerCase().startsWith('tr') ? 'tr' : 'en';
  let source: Source;
  if (__DEMO__) {
    const recordings = (await import('./recordings/recordings.json')).default as unknown as Recording[];
    source = recordedSource(recordings);
  } else {
    source = liveSource();
  }
  const queries = await source.queries().catch(() => []);
  new App(document.getElementById('app')!, source, queries, lang);
  document.documentElement.dataset.ready = 'true';
}

void start();
