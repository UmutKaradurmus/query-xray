-- An invented online bookshop. ${scale} = 1.0 gives about 5.2 million rows.
-- Deliberately skewed and correlated, and deliberately missing some indexes: that is what there is to find.
SET LOCAL search_path = bookshop, public;
SELECT setseed(0.42);

CREATE TABLE author (
    id        bigint PRIMARY KEY,
    name      text NOT NULL,
    country   text NOT NULL
);

CREATE TABLE book (
    id           bigint PRIMARY KEY,
    author_id    bigint NOT NULL REFERENCES author,
    title        text NOT NULL,
    genre        text NOT NULL,
    price        numeric(8,2) NOT NULL,
    published_on date NOT NULL,
    isbn         varchar(13) NOT NULL
);

CREATE TABLE customer (
    id           bigint PRIMARY KEY,
    email        text NOT NULL,
    full_name    text NOT NULL,
    city         text NOT NULL,
    country      text NOT NULL,
    signed_up_at timestamptz NOT NULL
);

CREATE TABLE orders (
    id          bigint PRIMARY KEY,
    customer_id bigint NOT NULL REFERENCES customer,
    status      text NOT NULL,
    total       numeric(10,2) NOT NULL,
    created_at  timestamptz NOT NULL
);

CREATE TABLE order_item (
    id         bigint PRIMARY KEY,
    order_id   bigint NOT NULL REFERENCES orders,
    book_id    bigint NOT NULL REFERENCES book,
    quantity   integer NOT NULL,
    unit_price numeric(8,2) NOT NULL
);

CREATE TABLE review (
    id          bigint PRIMARY KEY,
    book_id     bigint NOT NULL REFERENCES book,
    customer_id bigint NOT NULL REFERENCES customer,
    rating      smallint NOT NULL,
    body        text NOT NULL,
    created_at  timestamptz NOT NULL
);

INSERT INTO author
SELECT g,
       (ARRAY['Ada','Bora','Celine','Deniz','Elif','Farid','Greta','Hugo','Ines','Jonas','Kerem','Lale','Mina','Noor','Oskar','Pia'])[1 + g % 16]
       || ' ' ||
       (ARRAY['Aksoy','Berg','Costa','Demir','Eriksen','Fischer','Güneş','Haddad','Ivanov','Jensen','Kaya','Lindqvist','Moreau','Novak','Öztürk','Petrov','Rossi','Şahin','Tanaka'])[1 + g % 19],
       (ARRAY['TR','DE','FR','GB','SE','IT','ES','NL'])[1 + (g * 7) % 8]
FROM generate_series(1, (40000 * ${scale})::int) g;

-- Book popularity is skewed: low ids are bought and reviewed far more often.
INSERT INTO book
SELECT g,
       1 + (random() * ((40000 * ${scale})::int - 1))::int,
       (ARRAY['The Silent','A Brief','Northern','The Last','Hidden','Paper','The Glass','Winter','Small','The Long'])[1 + (random() * 9)::int]
       || ' ' ||
       (ARRAY['Harbour','History','Garden','Signal','Orchard','Atlas','Letter','River','Machine','Lighthouse','Archive','Season'])[1 + (random() * 11)::int]
       || ' ' || g,
       (ARRAY['fiction','fiction','fiction','fiction','crime','crime','science','history','poetry','children','travel','cooking'])[1 + floor(random() * 12)::int],
       round((5 + random() * 45)::numeric, 2),
       date '1970-01-01' + (random() * 20000)::int,
       '978' || lpad(g::text, 10, '0')
FROM generate_series(1, (200000 * ${scale})::int) g;

-- A city decides its country: the planner assumes the two columns are independent.
CREATE TEMP TABLE city_list (n int PRIMARY KEY, city text, country text) ON COMMIT DROP;
INSERT INTO city_list
SELECT row_number() OVER (), c, k FROM (VALUES
  ('Istanbul','TR'),('Berlin','DE'),('London','GB'),('Paris','FR'),('Ankara','TR'),('Hamburg','DE'),('Izmir','TR'),('Madrid','ES'),
  ('Rome','IT'),('Amsterdam','NL'),('Stockholm','SE'),('Manchester','GB'),('Lyon','FR'),('Munich','DE'),('Milan','IT'),('Barcelona','ES'),
  ('Bursa','TR'),('Antalya','TR'),('Cologne','DE'),('Bristol','GB'),('Marseille','FR'),('Turin','IT'),('Valencia','ES'),('Utrecht','NL'),
  ('Gothenburg','SE'),('Leeds','GB'),('Frankfurt','DE'),('Nantes','FR'),('Bologna','IT'),('Seville','ES'),('Rotterdam','NL'),('Malmo','SE'),
  ('Eskisehir','TR'),('Konya','TR'),('Leipzig','DE'),('York','GB'),('Toulouse','FR'),('Naples','IT'),('Bilbao','ES'),('Uppsala','SE')
) AS v(c, k);

INSERT INTO customer
SELECT g.id,
       initcap(f) || '.' || initcap(l) || g.id || '@example.com',
       initcap(f) || ' ' || initcap(l),
       c.city, c.country,
       timestamptz '2022-01-01 00:00:00+00' + g.id * (interval '1800 days' / (300000 * ${scale})::int)
FROM (SELECT id,
             1 + floor(power(random(), 2.2) * 40)::int AS city_n,
             (ARRAY['ada','bora','cem','deniz','elif','emre','lale','mert','nil','oya','pelin','selin','tolga','umay','yusuf','zeynep','anna','ben','clara','david'])[1 + floor(random() * 20)::int] AS f,
             (ARRAY['aksoy','arslan','aydin','demir','kaya','koc','kurt','polat','sahin','yildiz','berg','klein','martin','rossi','silva','weber'])[1 + floor(random() * 16)::int] AS l
      FROM generate_series(1, (300000 * ${scale})::int) AS id) g
JOIN city_list c ON c.n = g.city_n;

-- Append-only: created_at grows with id, so the column is correlated with the physical row order.
INSERT INTO orders
SELECT g,
       1 + floor(power(random(), 2) * ((300000 * ${scale})::int - 1))::bigint,
       CASE WHEN r < 0.003 THEN 'pending' WHEN r < 0.053 THEN 'shipped' WHEN r < 0.080 THEN 'cancelled' ELSE 'delivered' END,
       round((8 + power(random(), 3) * 400)::numeric, 2),
       timestamptz '2024-01-01 00:00:00+00' + g * (interval '1065 days' / (1200000 * ${scale})::int)
FROM (SELECT g, random() AS r FROM generate_series(1, (1200000 * ${scale})::int) g) s;

INSERT INTO order_item
SELECT g,
       1 + (g - 1) * (1200000 * ${scale})::bigint / (3000000 * ${scale})::bigint,
       1 + floor(power(random(), 3) * ((200000 * ${scale})::int - 1))::bigint,
       1 + floor(power(random(), 4) * 4)::int,
       round((5 + random() * 45)::numeric, 2)
FROM generate_series(1, (3000000 * ${scale})::int) g;

INSERT INTO review
SELECT g,
       1 + floor(power(random(), 3) * ((200000 * ${scale})::int - 1))::bigint,
       1 + floor(random() * ((300000 * ${scale})::int - 1))::bigint,
       1 + floor(power(random(), 0.5) * 5)::int,
       (ARRAY['Loved it.','Slow start, strong end.','Would read again.','Not for me.','A gift that landed well.','Better than expected.','The middle drags.'])[1 + floor(random() * 7)::int],
       timestamptz '2024-01-01 00:00:00+00' + g * (interval '1065 days' / (500000 * ${scale})::int)
FROM generate_series(1, (500000 * ${scale})::int) g;

-- The indexes a first version of the application would plausibly have. Others are missing on purpose.
CREATE INDEX orders_created_at_idx ON orders (created_at);
CREATE INDEX customer_email_idx ON customer (email);
CREATE INDEX book_author_id_idx ON book (author_id);
CREATE INDEX order_item_book_id_idx ON order_item (book_id);
