\set ON_ERROR_STOP on
BEGIN;

CREATE TEMP TABLE search_fixture (LIKE documents INCLUDING ALL);
INSERT INTO search_fixture (id, title, tags, owner, restricted, current_version, created_at, updated_at, format, extracted_text)
SELECT gen_random_uuid(), 'Fixture ' || number, 'benchmark', 'owner' || (number % 80), false, 1,
       now() - number * interval '1 minute', now() - number * interval '1 minute', 'txt',
       CASE WHEN number % 2000 = 0 THEN 'uniqueindexword' ELSE 'ordinary fixture content' END
FROM generate_series(1, 20000) AS sample(number);
SELECT gin_clean_pending_list(indexrelid::regclass)
FROM pg_index JOIN pg_class ON pg_class.oid = indexrelid JOIN pg_am ON pg_am.oid = pg_class.relam
WHERE indrelid = 'search_fixture'::regclass AND pg_am.amname = 'gin';
ANALYZE search_fixture;

EXPLAIN (ANALYZE, BUFFERS) SELECT id FROM search_fixture
WHERE NOT deleted AND search_vector @@ websearch_to_tsquery('simple', 'uniqueindexword')
ORDER BY updated_at DESC, id LIMIT 26;

EXPLAIN (ANALYZE, BUFFERS) SELECT id FROM search_fixture
WHERE NOT deleted AND owner = 'owner7'
ORDER BY updated_at DESC, id LIMIT 26;

CREATE TEMP TABLE storage_fixture (LIKE file_objects INCLUDING ALL);
INSERT INTO storage_fixture VALUES ('fixture', convert_to(repeat('Archivell document storage ', 20000), 'UTF8'));
SELECT pg_column_compression(content) AS compression, octet_length(content) AS original_bytes,
       pg_column_size(content) AS stored_bytes FROM storage_fixture;
DO $$
BEGIN
    IF (SELECT pg_column_compression(content) FROM storage_fixture) IS DISTINCT FROM 'lz4' THEN
        RAISE EXCEPTION 'Expected LZ4 for the compressible fixture';
    END IF;
END $$;

ROLLBACK;
