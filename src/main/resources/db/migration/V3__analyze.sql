-- Statistics and visibility map, so plans are stable from the first query and index-only scans are possible.
VACUUM (ANALYZE) bookshop.author, bookshop.book, bookshop.customer, bookshop.orders, bookshop.order_item, bookshop.review;
