-- =====================================================================================
--  Grafana üçün yalnız-oxuma rolu: "analytics" görünüşlərini görür, əsas cədvəlləri görmür.
--  Əvvəl analytics-views.sql işə salınmalıdır. Təkrar işə salmaq təhlükəsizdir.
--
--  PAROL BU FAYLA YAZILMIR. Skriptdən sonra parolu ayrıca verin:
--    Lokal (IntelliJ/DataGrip konsolu, saxlamadan):  ALTER ROLE grafana_reader PASSWORD 'yeni-parol';
--    Server: docs/monitoring.md → "Grafana: xəritə paneli"
-- =====================================================================================

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'grafana_reader') THEN
    CREATE ROLE grafana_reader LOGIN;
  END IF;
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO grafana_reader', current_database());
END $$;

-- yalnız oxuma, uzun sorğu bazanı yükləməsin
ALTER ROLE grafana_reader SET default_transaction_read_only = on;
ALTER ROLE grafana_reader SET statement_timeout = '10s';
ALTER ROLE grafana_reader CONNECTION LIMIT 5;

-- əsas sxemdə heç nə
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM grafana_reader;

GRANT USAGE ON SCHEMA analytics TO grafana_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA analytics TO grafana_reader;
-- analytics-views.sql yenidən işə salınanda yeni görünüşlər də oxunsun
ALTER DEFAULT PRIVILEGES IN SCHEMA analytics GRANT SELECT ON TABLES TO grafana_reader;
