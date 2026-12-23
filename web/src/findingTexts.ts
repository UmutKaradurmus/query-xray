// The wording of every finding. The server sends only a code and the facts.
import { compact, number, times, type Lang } from './format.ts';
import type { Finding } from './model.ts';

export interface FindingText {
  title: string;
  what: string;
  fix: string;
  notWhen: string;
}

type Facts = {
  n: (key: string) => string;
  s: (key: string) => string;
  has: (key: string) => boolean;
  is: (key: string) => boolean;
  x: (key: string) => string;
};

type Texts = Record<string, (f: Facts) => FindingText>;

const en: Texts = {
  SELECTIVE_SEQ_SCAN: (f) => ({
    title: `Whole table read for a few rows`,
    what: `The sequential scan on ${f.s('table')} read ${f.n('read')} rows and kept ${f.n('kept')}. Filter: ${f.s('filter')}`,
    fix: 'An index on the filtered columns lets PostgreSQL go straight to the matching rows.',
    notWhen: 'If the table is small or the query returns a large part of it, a sequential scan is the cheaper plan. Every index also slows writes down.',
  }),
  FILTER_AFTER_INDEX: (f) => ({
    title: `The index finds too much`,
    what: `The index on ${f.s('table')} returned rows that the filter then threw away: ${f.n('removed')} discarded, ${f.n('kept')} kept. Filter: ${f.s('filter')}`,
    fix: 'Put the filtered column into the index key, before range and ordering columns.',
    notWhen: 'If the filter keeps most rows, or the column changes all the time, the wider index is not worth its upkeep.',
  }),
  LOSSY_BITMAP: (f) => ({
    title: `Bitmap too big for memory`,
    what: `The bitmap on ${f.s('table')} degraded to page level for ${f.n('lossyBlocks')} pages, so every row on them had to be checked again.`,
    fix: 'Raise work_mem for this query, or make the index condition more selective.',
    notWhen: 'Do not raise work_mem globally for one report: every sort and hash in every session may use that much.',
  }),
  FUNCTION_ON_COLUMN: (f) => ({
    title: `A function hides the column`,
    what: f.is('indexed')
      ? `${f.s('expression')} is compared, but the index is on ${f.s('column')} itself and cannot be searched for it.`
      : `${f.s('expression')} has to be computed for every row of ${f.s('table')}; an ordinary index on ${f.s('column')} could not serve it.`,
    fix: 'Index the expression itself (it must be IMMUTABLE), or store the value in the form you search for. ANALYZE then also learns how selective the expression is.',
    notWhen: 'If only one code path uses the function, changing the query is cheaper than maintaining another index.',
  }),
  CAST_ON_COLUMN: (f) => ({
    title: `A cast hides the column`,
    what: `${f.s('expression')} converts ${f.s('column')} row by row before comparing, so an index on ${f.s('column')} is not used.`,
    fix: 'Cast the constant instead, or write a range: created_at >= day AND created_at < day + 1. A timestamptz cast to date depends on the time zone and cannot be indexed.',
    notWhen: 'If the query reads most of the table anyway, the cast only costs some CPU.',
  }),
  LEADING_WILDCARD: (f) => ({
    title: `Pattern starts with a wildcard`,
    what: `${f.s('condition')}: a B-tree is ordered from the first character, so it cannot help.`,
    fix: 'A trigram GIN index (extension pg_trgm) can serve it. This tool does not build or test GIN indexes.',
    notWhen: 'For rare searches on a small table, the scan is fine.',
  }),
  MISESTIMATE: (f) => ({
    title: f.is('under') ? `Far more rows than expected` : `Far fewer rows than expected`,
    what: `The planner expected ${f.n('estimated')} rows and got ${f.n('actual')}, off by ${f.x('factor')}.${f.has('nestedLoop') ? ' A nested loop above was chosen on the strength of that guess.' : ''}${f.has('filter') ? ` Condition: ${f.s('filter')}` : ''}`,
    fix: 'ANALYZE the table. If columns in the condition depend on each other, CREATE STATISTICS tells the planner; for expressions, extended or index statistics help.',
    notWhen: 'A wrong estimate that leads to the same plan costs nothing. Fix it when it changes a join method or an order.',
  }),
  NESTED_LOOP_MANY: (f) => ({
    title: `Nested loop over many rows`,
    what: `The inner side of this join ran ${f.n('loops')} times.`,
    fix: 'Check the row estimate of the outer side first. With a correct estimate the planner usually switches to a hash or merge join by itself.',
    notWhen: 'With a cheap, cached index lookup a long nested loop can still be the fastest plan. Turning enable_nestloop off globally is never the fix.',
  }),
  JOIN_READS_ALL: (f) => ({
    title: `Whole table read to join a few rows`,
    what: `All ${f.n('read')} rows of ${f.s('table')} were read; the join kept ${f.n('matched')}. Join condition: ${f.s('condition')}`,
    fix: 'Index the join column of this table. With few rows on the other side, a nested loop can then look up only what it needs.',
    notWhen: 'If the join matches a large part of the table, one sequential pass into a hash is faster than millions of index lookups.',
  }),
  REPEATED_SUBPLAN: (f) => ({
    title: `Subquery runs once per row`,
    what: `This correlated subquery was executed ${f.n('loops')} times.`,
    fix: 'Index the column it correlates on, or rewrite it as a join with GROUP BY or a LATERAL join.',
    notWhen: 'For a handful of outer rows with an indexed lookup, the subquery is clear and fast enough.',
  }),
  CTE_FENCE: (f) => ({
    title: `The CTE is a fence`,
    what: `${f.s('cte')} is computed in full and then filtered: ${f.n('removed')} rows removed, ${f.n('kept')} kept. Filter: ${f.s('filter')}`,
    fix: 'Drop MATERIALIZED (or add NOT MATERIALIZED) so the condition can reach the table, or move the condition inside the CTE.',
    notWhen: 'Keep the fence when the CTE is expensive and used several times, or when you deliberately stop the planner from reordering.',
  }),
  OFFSET_PAGING: (f) => ({
    title: `OFFSET reads what it skips`,
    what: `${f.n('skipped')} rows were produced and discarded to return ${f.n('returned')}.`,
    fix: 'Page by key: WHERE (created_at, id) < (last_created_at, last_id) ORDER BY created_at DESC, id DESC LIMIT 20.',
    notWhen: 'If users only ever see the first pages, or must jump to an arbitrary page number, OFFSET is acceptable.',
  }),
  SORT_SPILL: (f) => ({
    title: `Sort spills to disk`,
    what: `Sorting by ${f.s('keys')} did not fit in work_mem and used temporary files (${f.n('diskKb')} kB for one process).`,
    fix: 'Return fewer rows, read them in index order, or raise work_mem for this query only (SET LOCAL).',
    notWhen: 'A nightly report may spill. Do not size work_mem for the worst query: it applies per sort node and per process.',
  }),
  HASH_SPILL: (f) => ({
    title: `Hash table spills to disk`,
    what: `The hash table did not fit in memory and was split into ${f.n('batches')} batches written to temporary files.`,
    fix: 'Raise work_mem or hash_mem_multiplier for this query, or hash fewer and narrower rows.',
    notWhen: 'A few batches on a fast disk can be cheaper than reserving the memory for every connection.',
  }),
};

const tr: Texts = {
  SELECTIVE_SEQ_SCAN: (f) => ({
    title: `Birkaç satır için tüm tablo okunuyor`,
    what: `${f.s('table')} üzerindeki sıralı tarama ${f.n('read')} satır okudu, ${f.n('kept')} satır kaldı. Filtre: ${f.s('filter')}`,
    fix: 'Filtrelenen sütunlardaki bir indeks, PostgreSQL’in doğrudan eşleşen satırlara gitmesini sağlar.',
    notWhen: 'Tablo küçükse ya da sorgu tablonun büyük bir bölümünü döndürüyorsa sıralı tarama daha ucuz plandır. Ayrıca her indeks yazmayı yavaşlatır.',
  }),
  FILTER_AFTER_INDEX: (f) => ({
    title: `İndeks fazlasını getiriyor`,
    what: `${f.s('table')} indeksinden gelen satırların çoğu filtrede atıldı: ${f.n('removed')} atılan, ${f.n('kept')} kalan. Filtre: ${f.s('filter')}`,
    fix: 'Filtrelenen sütunu indeks anahtarına, aralık ve sıralama sütunlarından önceye ekle.',
    notWhen: 'Filtre satırların çoğunu tutuyorsa ya da sütun sürekli değişiyorsa, daha geniş indeks bakım maliyetine değmez.',
  }),
  LOSSY_BITMAP: (f) => ({
    title: `Bitmap belleğe sığmadı`,
    what: `${f.s('table')} bitmap’i ${f.n('lossyBlocks')} sayfada sayfa düzeyine indi; o sayfalardaki her satır yeniden denetlendi.`,
    fix: 'Bu sorgu için work_mem’i artır ya da indeks koşulunu daha seçici yap.',
    notWhen: 'Tek bir rapor için work_mem’i genel olarak yükseltme: her oturumdaki her sıralama ve hash o kadar bellek kullanabilir.',
  }),
  FUNCTION_ON_COLUMN: (f) => ({
    title: `Fonksiyon sütunu gizliyor`,
    what: f.is('indexed')
      ? `Karşılaştırılan ${f.s('expression')}; indeks ise ${f.s('column')} sütununun kendisinde, bu ifade için aranamaz.`
      : `${f.s('expression')}, ${f.s('table')} tablosunun her satırı için hesaplanmak zorunda; ${f.s('column')} üzerindeki sıradan bir indeks bunu karşılayamaz.`,
    fix: 'İfadenin kendisini indeksle (IMMUTABLE olmalı) ya da değeri arandığı biçimde sakla. ANALYZE o zaman ifadenin seçiciliğini de öğrenir.',
    notWhen: 'Fonksiyonu tek bir kod yolu kullanıyorsa, sorguyu değiştirmek yeni bir indeksi yaşatmaktan ucuzdur.',
  }),
  CAST_ON_COLUMN: (f) => ({
    title: `Tür dönüşümü sütunu gizliyor`,
    what: `${f.s('expression')}, karşılaştırmadan önce ${f.s('column')} değerini satır satır dönüştürüyor; ${f.s('column')} indeksi kullanılmıyor.`,
    fix: 'Sabiti dönüştür ya da aralık yaz: created_at >= gün AND created_at < gün + 1. timestamptz’den date’e dönüşüm saat dilimine bağlıdır ve indekslenemez.',
    notWhen: 'Sorgu zaten tablonun çoğunu okuyorsa dönüşüm yalnızca biraz işlemci harcar.',
  }),
  LEADING_WILDCARD: (f) => ({
    title: `Desen joker karakterle başlıyor`,
    what: `${f.s('condition')}: B-tree ilk karakterden başlayarak sıralıdır, burada işe yaramaz.`,
    fix: 'Trigram GIN indeksi (pg_trgm eklentisi) bunu karşılayabilir. Bu araç GIN indeksi oluşturup denemez.',
    notWhen: 'Küçük bir tabloda seyrek yapılan aramalar için tarama yeterlidir.',
  }),
  MISESTIMATE: (f) => ({
    title: f.is('under') ? `Beklenenden çok daha fazla satır` : `Beklenenden çok daha az satır`,
    what: `Planlayıcı ${f.n('estimated')} satır bekledi, ${f.n('actual')} satır geldi; ${f.x('factor')} sapma.${f.has('nestedLoop') ? ' Üstteki iç içe döngü bu tahmine güvenilerek seçildi.' : ''}${f.has('filter') ? ` Koşul: ${f.s('filter')}` : ''}`,
    fix: 'Tabloda ANALYZE çalıştır. Koşuldaki sütunlar birbirine bağlıysa CREATE STATISTICS bunu planlayıcıya anlatır; ifadeler için genişletilmiş ya da indeks istatistikleri işe yarar.',
    notWhen: 'Aynı plana götüren yanlış tahminin maliyeti yoktur. Birleştirme yöntemini ya da sırasını değiştiriyorsa düzelt.',
  }),
  NESTED_LOOP_MANY: (f) => ({
    title: `Çok satırda iç içe döngü`,
    what: `Bu birleştirmenin iç tarafı ${f.n('loops')} kez çalıştı.`,
    fix: 'Önce dış tarafın satır tahminini denetle. Tahmin doğru olunca planlayıcı çoğu zaman kendiliğinden hash ya da merge birleştirmeye geçer.',
    notWhen: 'Ucuz ve önbellekteki bir indeks erişimiyle uzun bir döngü yine en hızlı plan olabilir. enable_nestloop’u genel olarak kapatmak çözüm değildir.',
  }),
  JOIN_READS_ALL: (f) => ({
    title: `Birkaç satırla birleştirmek için tüm tablo okunuyor`,
    what: `${f.s('table')} tablosunun ${f.n('read')} satırının tamamı okundu; birleştirmeden ${f.n('matched')} satır kaldı. Birleştirme koşulu: ${f.s('condition')}`,
    fix: 'Bu tablonun birleştirme sütununu indeksle. Diğer tarafta az satır varsa iç içe döngü yalnızca gerekeni arayıp bulabilir.',
    notWhen: 'Birleştirme tablonun büyük bir bölümünü eşliyorsa, tek geçişlik sıralı okuma ve hash, milyonlarca indeks aramasından hızlıdır.',
  }),
  REPEATED_SUBPLAN: (f) => ({
    title: `Alt sorgu her satırda yeniden çalışıyor`,
    what: `Bu ilişkili alt sorgu ${f.n('loops')} kez çalıştırıldı.`,
    fix: 'İlişkilendiği sütunu indeksle ya da GROUP BY’lı birleştirme veya LATERAL ile yeniden yaz.',
    notWhen: 'Dış tarafta birkaç satır ve indeksli erişim varsa alt sorgu hem okunaklı hem yeterince hızlıdır.',
  }),
  CTE_FENCE: (f) => ({
    title: `CTE bir duvar gibi davranıyor`,
    what: `${f.s('cte')} tümüyle hesaplanıp sonra filtreleniyor: ${f.n('removed')} satır atıldı, ${f.n('kept')} kaldı. Filtre: ${f.s('filter')}`,
    fix: 'MATERIALIZED’ı kaldır (ya da NOT MATERIALIZED yaz) ki koşul tabloya ulaşabilsin; veya koşulu CTE’nin içine taşı.',
    notWhen: 'CTE pahalıysa ve birkaç kez kullanılıyorsa ya da planlayıcının sırayı değiştirmesini bilerek engelliyorsan duvarı koru.',
  }),
  OFFSET_PAGING: (f) => ({
    title: `OFFSET atladığını da okuyor`,
    what: `${f.n('returned')} satır döndürmek için ${f.n('skipped')} satır üretilip atıldı.`,
    fix: 'Anahtara göre sayfala: WHERE (created_at, id) < (son_tarih, son_id) ORDER BY created_at DESC, id DESC LIMIT 20.',
    notWhen: 'Kullanıcılar yalnızca ilk sayfaları görüyorsa ya da istedikleri sayfa numarasına atlamaları gerekiyorsa OFFSET kabul edilebilir.',
  }),
  SORT_SPILL: (f) => ({
    title: `Sıralama diske taşıyor`,
    what: `${f.s('keys')} sıralaması work_mem’e sığmadı ve geçici dosya kullandı (bir süreç için ${f.n('diskKb')} kB).`,
    fix: 'Daha az satır döndür, satırları indeks sırasıyla oku ya da yalnız bu sorgu için work_mem’i artır (SET LOCAL).',
    notWhen: 'Gece çalışan bir rapor diske taşabilir. work_mem’i en kötü sorguya göre ayarlama: her sıralama düğümü ve her süreç için ayrı uygulanır.',
  }),
  HASH_SPILL: (f) => ({
    title: `Hash tablosu diske taşıyor`,
    what: `Hash tablosu belleğe sığmadı; ${f.n('batches')} parçaya bölünüp geçici dosyalara yazıldı.`,
    fix: 'Bu sorgu için work_mem ya da hash_mem_multiplier’ı artır veya daha az ve daha dar satır hash’le.',
    notWhen: 'Hızlı bir diskte birkaç parça, belleği her bağlantıya ayırmaktan ucuz olabilir.',
  }),
};

export const findingCodes = Object.keys(en);

export function findingText(lang: Lang, finding: Finding): FindingText {
  const value = (key: string) => finding.facts[key];
  const facts: Facts = {
    n: (key) => (Number(value(key)) >= 10_000_000 ? compact(lang, Number(value(key))) : number(lang, Number(value(key)))),
    s: (key) => String(value(key) ?? ''),
    has: (key) => value(key) !== undefined,
    is: (key) => value(key) === true,
    x: (key) => times(lang, Number(value(key))),
  };
  const texts = (lang === 'tr' ? tr : en)[finding.code];
  return texts ? texts(facts) : { title: finding.code, what: '', fix: '', notWhen: '' };
}

export const translatedCodes = { en: Object.keys(en), tr: Object.keys(tr) };
