# PostgreSQL 18 with HypoPG (hypothetical indexes), plus the two roles the application logs in as.
FROM postgres:18
RUN apt-get update \
    && apt-get install -y --no-install-recommends postgresql-18-hypopg \
    && rm -rf /var/lib/apt/lists/*
COPY init.sql /docker-entrypoint-initdb.d/10-xray.sql
