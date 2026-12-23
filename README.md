# Query Xray

Paste a slow PostgreSQL query, see its plan as a picture, the step that hurts, and the index that fixes it, proven by building it.

![Query Xray showing a join after two indexes, with the measured before and after](docs/screenshot.jpg)

Live demo (recorded runs, no backend): <https://www.umut-karadurmus.com/projects/query-xray>

## The problem

`EXPLAIN ANALYZE` answers in a tree of averages: times per loop, rows per worker, buffers that include the children.
Reading it takes practice, and the next step, "which index?", is usually a guess.
An index that looks right can be ignored by the planner, or make nothing faster while every insert pays for it.

## What it does

1. **Measures** the query: one warm-up run, one instrumented run, then repeated runs; median and spread.
2. **Explains** it: own time and own buffers per node, estimate against actual, and named findings with evidence,
   what to do and when not to.
3. **Searches**: derives index candidates from predicates, joins and ordering and asks the planner about each with
   [HypoPG](https://github.com/HypoPG/hypopg). Tries a second index on another table where one alone is not enough,
   and then also builds the leanest pair that helps, so a larger (covering) index has to earn its size when timed.
4. **Proves**: builds the best options for real inside a transaction, measures the query again the same way, measures
   index size, build time and insert cost, and rolls everything back. If no index helps, it says so.

## Quick start

```sh
docker compose up --build
```

Open <http://localhost:8401>. The first start seeds an invented online bookshop (about 5.2 million rows in six
tables, with skew, correlated columns and some indexes missing on purpose) and takes about two minutes.
Twelve prepared queries each teach one lesson; you can also type your own `SELECT`.

## Architecture

![Architecture](docs/architecture.svg)

Java 25, Spring Boot 4.2, PostgreSQL 18, a TypeScript UI without runtime dependencies. Packages by feature:

| Package | Does |
|---|---|
| `plan` | EXPLAIN JSON to a sealed node model; the per-node arithmetic |
| `condition` | parser for the expressions EXPLAIN prints |
| `findings` | rules that name problems |
| `advisor` | candidates and the planner search (no database code, tested with a fake planner) |
| `lab` | connections, measurement, hypothetical and real indexes |
| `api` | one endpoint that streams an analysis as server-sent events |

## Decisions worth a look

**Plan arithmetic** ([`PlanArithmetic`](src/main/java/dev/karadurmus/queryxray/plan/PlanArithmetic.java)).
Times and rows are per-loop averages; below a Gather the loop count includes the processes running side by side, so
summed time has to be divided again. A CTE or InitPlan hangs below the node that declares it but its cost sits
inside whichever node first read it, so it is subtracted there (from the Gather, if the Gather evaluated it before
starting workers). Estimates of partial nodes are divided by the planner's parallel divisor and are multiplied back
before comparing. Tests check that the own times add up to the root on real PostgreSQL 18 plans.

**The server parses the SQL.** Visitor SQL is only ever a bound parameter of a PL/pgSQL function that opens a cursor
on it: PostgreSQL itself refuses a second statement, DML and utility commands before anything runs. No regular
expressions, no client-side splitting. On top of that the statement runs as a role whose only grant is reading the demo
tables (system catalogs stay readable, as for any role), in a read-only transaction with `statement_timeout`, with `set_config` revoked so it cannot lift its own
limits, on a connection that is thrown away afterwards.

**The table owner never runs text it was handed.** Index candidates are a second route from the visitor to the
database: they are derived from the plan text, which repeats the visitor's own constants and field names, and only the
owner of a table may build an index on it. So a definition is not assembled from that text. The text is parsed,
checked against the catalog and written out again from a closed set of nodes
([`IndexExpression`](src/main/java/dev/karadurmus/queryxray/advisor/IndexExpression.java)): columns must exist and are
quoted, constants are decoded and quoted again or must be plain numbers, and casts, functions, operators and
`EXTRACT` fields come from short lists. Anything else yields no candidate. The statement shown is the statement tried
and built (the build only adds an index name). Below that, two more checks: the application refuses to send a string
that could be read as two statements (the JDBC driver splits at semicolons by itself), and the definition travels as a
bound parameter to a PL/pgSQL function, where PostgreSQL does not allow `COMMIT`, so whatever ran there could still
only be rolled back.

**Proof by rollback, not by copy.** `CREATE INDEX` is transactional, so an index can be built, used and rolled back.
Why not a database copy: copying hundreds of megabytes per option is slow and the copy starts with a cold cache.
The price: the build holds a `SHARE` lock, which blocks writes. That is fine on a demo database and not something to
do on a busy one.

**Planner cost chooses, the clock decides.** HypoPG makes trying a dozen candidates cheap, but its cost is an
estimate. Only real runs produce a verdict, and overlapping spreads count as "no measurable difference".

**Key order.** Equality columns first (constant conditions before join columns), then either one range column or the
`ORDER BY` columns. A column with few values and a constant condition also becomes a partial-index candidate.

## Measured

Laptop with an Intel i7-12700H (20 threads), 32 GB RAM, Windows 11, Docker Desktop 27.3.1 with 16 GB;
PostgreSQL 18.7, `shared_buffers` 512 MB, `work_mem` 4 MB, JIT off; 23 December 2026. Median of 9 warm runs, fastest
to slowest in brackets. Other containers on the machine were close to idle while this was recorded (about 1 % of one
core at the median); on a loaded machine the same runs took up to twice as long. The index shown is the one the UI
opens: the smallest of those close to the fastest.

| Query | As it is | With the index | Index | Size | Insert 5,000 rows, without → with |
|---|---|---|---|---|---|
| A customer's latest orders | 35.0 ms (33.1–36.7) | 0.019 ms (0.017–0.021) | `orders (customer_id)` | 14 MB | 41 → 52 ms |
| Order totals for one customer | 116 ms (108–147) | 0.081 ms (0.078–0.103) | `order_item (order_id)` + `orders (customer_id)` | 66 MB | 126 → 155 ms |
| Case-insensitive sign-in | 53.2 ms (50.2–59.6) | 0.013 ms (0.011–0.021) | `customer ((lower(email)))` | 14 MB | 35 → 57 ms |
| Largest pending orders | 34.8 ms (32.5–37.2) | 0.022 ms (0.017–0.027) | `orders (total DESC) WHERE status = 'pending'` | 96 kB | 47 → 48 ms |
| One week of ratings | 20.9 ms (18.9–21.8) | 0.67 ms (0.66–0.71) | `review (created_at)` | 11 MB | 72 → 76 ms |
| Every order by size | 871 ms (710–1060) | 875 ms (577–1307), no measurable difference | `orders (total DESC)` | 26 MB | 65 → 68 ms |

What the alternatives showed:

- Order totals: the covering `orders (customer_id, id) INCLUDE (created_at)` in place of plain `(customer_id)` took
  0.056 ms (0.053–0.071) instead of 0.081 ms and needs 32 MB more. That is 25 µs for half as much index again, and in
  a run on a loaded machine the two came out the other way round, so the plain index is the one to keep.
- Latest orders: `(customer_id, created_at DESC)` was no faster than `(customer_id)` (both about 0.02 ms) at
  2.5 times the size. This customer has 14 orders; the second column would matter for one with thousands.
- One week of ratings: a BRIN index of 24 kB answers in 1.7 ms, against 0.67 ms with the 11 MB B-tree.
- Insert times are medians of 7 runs whose ranges often overlap; the UI shows the ranges.

Two queries get no index at all, and the tool says why: a `created_at::date` comparison (the cast is not immutable,
so it cannot be indexed) and a `MATERIALIZED` CTE (the condition never reaches the table).

`EXPLAIN ANALYZE` execution time: rows are not sent to a client, so a query returning many rows takes longer in an
application. To reproduce: start compose with `XRAY_TIMEDRUNS=9` on the app service, then
`cd web && node --experimental-strip-types scripts/record.ts`.

## Tests

```sh
./mvnw verify                  # 141 tests, about a minute; needs Docker
cd web && npm ci && npm test && npm run build:demo && npm run test:demo
```

Plan arithmetic runs against stored and freshly produced PostgreSQL plans. Integration tests use the same database
image as compose with a twentieth of the data: proof and rollback leave no index or row behind, each escape attempt
(second statement, DML, `set_config`, reading what the role may not) is refused, slow statements are cancelled, and
hostile text in constants, field, type, function and alias names leaves every relation, role and row count as it was.
The demo is driven in a headless browser under a strict content security policy at three sizes and in both languages.

## Limits

- Own demo database only. It is not a tool to point at production: it executes the query repeatedly and locks tables
  while building (at most 20 seconds per index). There is no authentication; ports are bound to 127.0.0.1.
- The proof connects as the role that owns the demo tables, because PostgreSQL lets only an owner create an index.
  That role is not a superuser and can create neither roles nor databases, but it could drop the demo data: what
  stands between it and the visitor is the rendering described above.
- B-tree and BRIN candidates only. GIN and GiST (for example `LIKE '%text%'`) are named but not tested.
- At most two indexes per option. Extended statistics and query rewrites are advised, not tried.
- The condition parser covers the common deparsed forms; an expression it does not understand yields no candidate.
- Below a Gather, wall time is the per-process average, an approximation. Which of several readers paid for a CTE is
  not reported by PostgreSQL; the reader with the most time of its own is charged.
- Insert cost is the time for 5,000 copied rows in a rolled-back transaction, shown as the median of 7 runs with
  their range. It is noisy on a laptop and ignores updates, vacuum and WAL over time.
- An expression index that already exists is not recognised as such and may be proposed again.
- One analysis at a time, so measurements do not disturb each other.

## Licence

MIT, see [LICENSE](LICENSE).

## Türkçe özet

Yavaş bir PostgreSQL sorgusunu yapıştır: planını akış olarak gör, hangi adımın zaman aldığını öğren ve çözüm
olabilecek indeksleri kanıtıyla birlikte al. Adaylar önce HypoPG ile planlayıcıya sorulur, en iyileri bir işlem
içinde gerçekten oluşturulup ölçülür ve geri alınır. Hiçbir indeks işe yaramıyorsa bunu da söyler.
`docker compose up --build` ile başlatıp <http://localhost:8401> adresini aç.
